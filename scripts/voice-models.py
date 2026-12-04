#!/usr/bin/env python3
"""Rebuilds the Voice tab's two LiteRT models in app/src/main/assets/voice/ from their published ONNX files.

- silero_vad.tflite: Silero VAD (MIT), only its 16 kHz branch, float32. Hears whether a 32 ms frame is speech.
- smart_turn.tflite: Pipecat Smart Turn v3.2 (BSD 2-clause), from the fp32 release, int8 weights with float
  computation. Says whether a pause ends the sentence.

Each converted model is compared with the ONNX it came from before it is written: on noise, and on the WAV files
of --samples (16 kHz mono 16-bit) when given. With --samples the script also writes, next to each WAV, the Whisper
features of its last eight seconds as transformers makes them (`<name>.features`, float32 little-endian), which
TurnFeaturesTest compares with the app's own when TALARIA_VOICE_SAMPLES names that folder.

Run it in a virtual environment of its own (Python 3.12), outside the repository, for example:

    uv venv --python 3.12 /tmp/voice-models && VIRTUAL_ENV=/tmp/voice-models uv pip install \\
        tensorflow==2.22.0 tf_keras==2.22.0 onnx2tf==2.6.9 onnx==1.20.1 onnxslim==0.1.99 onnxruntime==1.26.0 \\
        onnx_graphsurgeon==0.6.1 sng4onnx==2.0.1 ai-edge-litert==2.3.0 ai-edge-quantizer==0.10.1 \\
        transformers==5.25.1 psutil h5py
    /tmp/voice-models/bin/python -I scripts/voice-models.py --work /tmp/voice-models-work [--samples DIR]
"""
import argparse
import glob
import hashlib
import shutil
import subprocess
import sys
import urllib.request
import wave
from pathlib import Path

import numpy as np
import onnx
import onnxruntime as ort
from onnx import helper, numpy_helper, shape_inference, TensorProto

SOURCES = {
    "silero_vad.onnx": ("https://github.com/snakers4/silero-vad/raw/master/src/silero_vad/data/silero_vad.onnx",
                        "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31"),
    # The fp32 release converts exactly; the int8 one is quantized in a way TFLite does not take.
    "smart_turn_fp32.onnx": ("https://huggingface.co/pipecat-ai/smart-turn-v3/resolve/main/smart-turn-v3.2-gpu.onnx",
                             "a9710b3a6973d58e650d1bb4ef59fb924264d992cdef3e0021149087f7eaf39b"),
}
ASSETS = Path(__file__).resolve().parent.parent / "app/src/main/assets/voice"
WINDOW = 8 * 16000


def fetch(work: Path, name: str) -> Path:
    url, digest = SOURCES[name]
    path = work / name
    if not path.exists():
        urllib.request.urlretrieve(url, path)
    actual = hashlib.sha256(path.read_bytes()).hexdigest()
    if actual != digest:
        sys.exit(f"{name}: sha256 {actual}, expected {digest}")
    return path


def onnx2tf(source: Path, out: Path, *args: str) -> None:
    shutil.rmtree(out, ignore_errors=True)
    subprocess.run([str(Path(sys.executable).parent / "onnx2tf"), "-i", str(source), "-o", str(out), "-n", *args],
                   check=True, stdout=subprocess.DEVNULL)


def silero_16k(source: Path, dest: Path) -> None:
    """Silero chooses its 8 or 16 kHz network with an If on `sr`; TFLite takes neither the If nor the free shapes."""
    m = onnx.load(source)
    branch = next(a.g for n in m.graph.node if n.op_type == "If" for a in n.attribute if a.name == "then_branch")
    assert "sr" not in {i for n in branch.node for i in n.input}
    nodes = list(branch.node) + [helper.make_node("Identity", [branch.output[0].name], ["output"]),
                                 helper.make_node("Identity", [branch.output[1].name], ["stateN"])]
    graph = helper.make_graph(
        nodes, "silero_vad_16k",
        [helper.make_tensor_value_info("input", TensorProto.FLOAT, [1, 576]),
         helper.make_tensor_value_info("state", TensorProto.FLOAT, [2, 1, 128])],
        [helper.make_tensor_value_info("output", TensorProto.FLOAT, [1, 1]),
         helper.make_tensor_value_info("stateN", TensorProto.FLOAT, [2, 1, 128])],
        initializer=list(branch.initializer))
    out = helper.make_model(graph, opset_imports=m.opset_import, ir_version=m.ir_version)
    onnx.checker.check_model(out)
    onnx.save(out, dest)


def smart_turn_gemm(source: Path, dest: Path) -> None:
    """One 8 s window, and every MatMul by a constant weight as a Gemm between reshapes: TFLite then makes
    FULLY_CONNECTED ops, whose weights it quantizes, where it would otherwise leave BATCH_MATMUL in float."""
    m = onnx.load(source)
    for d, v in zip(m.graph.input[0].type.tensor_type.shape.dim, [1, 80, 800]):
        d.ClearField("dim_param")
        d.dim_value = v
    m = shape_inference.infer_shapes(m)
    ranks = {vi.name: len(vi.type.tensor_type.shape.dim) for vi in list(m.graph.value_info) + list(m.graph.input)}
    weights = {i.name: numpy_helper.to_array(i) for i in m.graph.initializer}
    nodes = []
    for n in m.graph.node:
        w = weights.get(n.input[1]) if n.op_type == "MatMul" else None
        # Every such product is of the window's 400 encoder frames: [1, 400, k] by [k, out].
        if w is not None and w.ndim == 2 and ranks.get(n.input[0]) == 3:
            k, width = w.shape
            flat, back = n.output[0] + "_flat_shape", n.output[0] + "_shape"
            m.graph.initializer.extend([numpy_helper.from_array(np.array([-1, k], np.int64), flat),
                                        numpy_helper.from_array(np.array([1, 400, width], np.int64), back)])
            nodes += [helper.make_node("Reshape", [n.input[0], flat], [n.output[0] + "_flat"]),
                      helper.make_node("Gemm", [n.output[0] + "_flat", n.input[1]], [n.output[0] + "_gemm"]),
                      helper.make_node("Reshape", [n.output[0] + "_gemm", back], [n.output[0]])]
        else:
            nodes.append(n)
    del m.graph.node[:]
    m.graph.node.extend(nodes)
    del m.graph.value_info[:]
    m = shape_inference.infer_shapes(m)
    onnx.checker.check_model(m)
    onnx.save(m, dest)


def read_wav(path: str) -> np.ndarray:
    with wave.open(path) as w:
        assert w.getframerate() == 16000 and w.getnchannels() == 1 and w.getsampwidth() == 2, path
        return np.frombuffer(w.readframes(w.getnframes()), np.int16).astype(np.float32) / 32768


def last_window(x: np.ndarray) -> np.ndarray:
    x = x[-WINDOW:]
    return np.pad(x, (WINDOW - len(x), 0))


def check_silero(tflite: Path, reference: Path, clips: list) -> None:
    from ai_edge_litert.interpreter import Interpreter
    model = Interpreter(model_path=str(tflite))
    model.allocate_tensors()
    ins = {d["name"]: d["index"] for d in model.get_input_details()}
    outs = {d["name"]: d["index"] for d in model.get_output_details()}
    session = ort.InferenceSession(str(reference))
    worst = 0.0
    for name, x in clips:
        ctx = np.zeros(64, np.float32)
        sa = sb = np.zeros((2, 1, 128), np.float32)
        for i in range(0, len(x) - 512, 512):
            frame = np.concatenate([ctx, x[i:i + 512]]).astype(np.float32)[None]
            ctx = frame[0, -64:]
            a, sa = session.run(None, {"input": frame, "state": sa, "sr": np.array(16000, np.int64)})
            model.set_tensor(ins["input"], frame)
            model.set_tensor(ins["state"], sb)
            model.invoke()
            b, sb = model.get_tensor(outs["output"]), model.get_tensor(outs["stateN"])
            worst = max(worst, float(abs(a - b).max()))
    print(f"silero: largest difference from ONNX {worst:.2e}")
    if worst > 1e-3:
        sys.exit("silero: the TFLite model does not match")


def check_smart_turn(tflite: Path, reference: Path, clips: list, extractor) -> None:
    from ai_edge_litert.interpreter import Interpreter
    model = Interpreter(model_path=str(tflite))
    model.allocate_tensors()
    i, o = model.get_input_details()[0]["index"], model.get_output_details()[0]["index"]
    session = ort.InferenceSession(str(reference))
    worst = 0.0
    for name, x in clips:
        f = extractor(last_window(x))
        a = session.run(None, {"input_features": f})[0].item()
        model.set_tensor(i, f)
        model.invoke()
        b = model.get_tensor(o).item()
        worst = max(worst, abs(a - b))
        print(f"smart turn: {name}: fp32 ONNX {a:.3f}, int8 TFLite {b:.3f}")
    # Quantized weights move the chance a little; a conversion gone wrong moves it everywhere.
    if worst > 0.15:
        sys.exit("smart turn: the TFLite model strays from the ONNX one")


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--work", type=Path, required=True, help="a folder for downloads and intermediate files")
    parser.add_argument("--samples", help="a folder of 16 kHz mono WAV files to compare on")
    args = parser.parse_args()
    work = args.work
    work.mkdir(parents=True, exist_ok=True)

    from transformers import WhisperFeatureExtractor
    from ai_edge_quantizer import quantizer, recipe
    whisper = WhisperFeatureExtractor(chunk_length=8)

    def features(window: np.ndarray) -> np.ndarray:
        return whisper(window, sampling_rate=16000, return_tensors="np", padding="max_length", max_length=WINDOW,
                       truncation=True, do_normalize=True).input_features.astype(np.float32)

    rng = np.random.default_rng(0)
    clips = [(f"noise {k}", (rng.standard_normal(16000 * 4) * 0.05).astype(np.float32)) for k in range(3)]
    for path in sorted(glob.glob(f"{args.samples}/*.wav")) if args.samples else []:
        x = read_wav(path)
        clips.append((Path(path).name, x))
        features(last_window(x)).astype("<f4").tofile(Path(path).with_suffix(".features"))

    silero = fetch(work, "silero_vad.onnx")
    silero_16k(silero, work / "silero_16k.onnx")
    subprocess.run([sys.executable, "-I", "-m", "onnxslim", str(work / "silero_16k.onnx"), str(work / "silero_16k_slim.onnx")],
                   check=True, stdout=subprocess.DEVNULL)
    onnx2tf(work / "silero_16k_slim.onnx", work / "silero_tf", "-kat", "input", "state")
    silero_tflite = work / "silero_tf/silero_16k_slim_float32.tflite"
    check_silero(silero_tflite, silero, clips)

    turn = fetch(work, "smart_turn_fp32.onnx")
    smart_turn_gemm(turn, work / "smart_turn_gemm.onnx")
    onnx2tf(work / "smart_turn_gemm.onnx", work / "turn_tf", "-kat", "input_features")
    q = quantizer.Quantizer(str(work / "turn_tf/smart_turn_gemm_float32.tflite"))
    q.load_quantization_recipe(recipe.weight_only_wi8_afp32())
    turn_tflite = work / "smart_turn.tflite"
    q.quantize().export_model(str(turn_tflite), overwrite=True)
    check_smart_turn(turn_tflite, turn, clips, features)

    shutil.copyfile(silero_tflite, ASSETS / "silero_vad.tflite")
    shutil.copyfile(turn_tflite, ASSETS / "smart_turn.tflite")
    for path in (ASSETS / "silero_vad.tflite", ASSETS / "smart_turn.tflite"):
        print(f"{path.name}: {path.stat().st_size} bytes, sha256 {hashlib.sha256(path.read_bytes()).hexdigest()}")


if __name__ == "__main__":
    main()
