package me.zerot2.talaria.voice

import android.content.Context
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.tensorflow.lite.Interpreter

/**
 * The two models that listen on the phone, run with LiteRT: Silero VAD (MIT), which says frame by
 * frame whether somebody speaks, and Pipecat's Smart Turn v3.2 (BSD 2-clause), which says whether
 * a pause ends the sentence. Both are in `assets/voice/` with their licences, converted from the
 * published ONNX files by `scripts/voice-models.py`.
 *
 * Loaded once, the first time they are needed, and kept for as long as the app runs: a model is
 * never closed under a conversation that may still be using it. An interpreter runs one thing at a
 * time, so each is used under its own lock; Silero's memory travels with each detector.
 */
internal class VoiceModels(private val vad: Interpreter, turn: Interpreter?) {
    /** A detector for one recording. */
    fun detector(): SpeechDetector = SileroDetector(vad)

    /** Null when Smart Turn could not be loaded. */
    val judge: TurnJudge? = turn?.let(::SmartTurnJudge)

    companion object {
        private val lock = Mutex()
        private var loaded: Result<VoiceModels>? = null

        /** The models, or null when even Silero cannot be loaded here: a conversation then listens by loudness. */
        suspend fun get(context: Context): VoiceModels? = lock.withLock {
            val result = loaded ?: withContext(Dispatchers.Default) {
                runCatching { load { name -> map(context, "voice/$name") } }
            }.also { loaded = it }
            result.getOrNull()
        }

        fun load(read: (String) -> ByteBuffer): VoiceModels {
            // One thread each: they run a few times a second on audio, beside everything else.
            fun open(name: String) = Interpreter(read(name), Interpreter.Options().setNumThreads(1))
            val vad = open("silero_vad.tflite")
            return VoiceModels(vad, runCatching { open("smart_turn.tflite") }.getOrNull())
        }

        /** An asset mapped from the APK, where it is stored uncompressed (see `noCompress` in the build). */
        private fun map(context: Context, name: String): ByteBuffer = context.assets.openFd(name).use { file ->
            FileInputStream(file.fileDescriptor).use { stream ->
                stream.channel.map(FileChannel.MapMode.READ_ONLY, file.startOffset, file.declaredLength)
            }
        }
    }
}

private fun floats(count: Int): ByteBuffer = ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder())

/** Silero VAD v5 at 16 kHz: 512 new samples a frame, after the last 64 of the frame before. */
internal class SileroDetector(private val model: Interpreter) : SpeechDetector {
    private val audio = floats(CONTEXT + SpeechGate.FRAME)
    private val state = floats(STATE)
    private val chance = floats(1)
    private val nextState = floats(STATE)
    private val tail = FloatArray(CONTEXT)
    private val inputs = arrayOfNulls<Any>(2)
    private val outputs = HashMap<Int, Any>()

    override fun speech(frame: FloatArray): Float {
        require(frame.size == SpeechGate.FRAME)
        // What the last frame ended with goes first.
        audio.clear()
        audio.asFloatBuffer().put(tail).put(frame)
        frame.copyInto(tail, 0, SpeechGate.FRAME - CONTEXT)
        synchronized(model) {
            inputs[model.getInputIndex("input")] = audio.rewind()
            inputs[model.getInputIndex("state")] = state.rewind()
            outputs[model.getOutputIndex("output")] = chance.rewind()
            outputs[model.getOutputIndex("stateN")] = nextState.rewind()
            model.runForMultipleInputsOutputs(inputs, outputs)
        }
        state.rewind()
        nextState.rewind()
        state.put(nextState)
        return chance.getFloat(0)
    }

    private companion object {
        const val CONTEXT = 64
        const val STATE = 2 * 128
    }
}

/** Smart Turn v3: the chance that the turn is complete, from the Whisper features of its last eight seconds. */
internal class SmartTurnJudge(private val model: Interpreter) : TurnJudge {
    private val input = floats(TurnFeatures.BANDS * TurnFeatures.FRAMES)
    private val output = floats(1)

    override fun finished(audio: FloatArray): Float {
        val features = TurnFeatures.of(audio)
        synchronized(model) {
            input.clear()
            input.asFloatBuffer().put(features)
            output.rewind()
            model.run(input, output)
            // The model ends in a sigmoid: this is already a probability.
            return output.getFloat(0)
        }
    }
}
