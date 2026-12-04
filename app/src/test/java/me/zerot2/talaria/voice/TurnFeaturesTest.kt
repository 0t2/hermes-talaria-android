package me.zerot2.talaria.voice

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class TurnFeaturesTest {
    @Test fun theFourierTransformMatchesTheDefinition() {
        for (size in listOf(400, 12, 7, 1)) {
            val random = Random(size)
            val x = DoubleArray(size) { random.nextDouble(-1.0, 1.0) }
            val re = DoubleArray(size)
            val im = DoubleArray(size)
            Fourier(size).transform(x, re, im)
            for (k in 0 until size) {
                var sr = 0.0
                var si = 0.0
                for (n in 0 until size) {
                    sr += x[n] * cos(2 * PI * k * n / size)
                    si -= x[n] * sin(2 * PI * k * n / size)
                }
                assertEquals("re[$k] of $size", sr, re[k], 1e-9)
                assertEquals("im[$k] of $size", si, im[k], 1e-9)
            }
        }
    }

    @Test fun eightSecondsAreEightyBandsByEightHundredFrames() {
        val features = TurnFeatures.of(FloatArray(TurnFeatures.SAMPLES) { (0.3 * sin(2 * PI * 440 * it / 16000)).toFloat() })
        assertEquals(80 * 800, features.size)
        // Whisper's scaling: the loudest is at most 8 decades above the quietest, and (log + 4) / 4.
        val top = features.max()
        assertTrue(features.all { it >= top - 2f - 1e-5f })
    }

    @Test fun aToneLightsTheBandItIsIn() {
        val low = band(300.0)
        val high = band(4000.0)
        assertTrue("300 Hz in band $low, 4 kHz in band $high", low < high)
        assertTrue(low in 5..15)
        assertTrue(high in 60..72)
    }

    private fun band(hz: Double): Int {
        val features = TurnFeatures.of(FloatArray(TurnFeatures.SAMPLES) { sin(2 * PI * hz * it / 16000).toFloat() })
        val middle = TurnFeatures.FRAMES / 2
        return (0 until TurnFeatures.BANDS).maxBy { features[it * TurnFeatures.FRAMES + middle] }
    }

    @Test fun silenceIsEvenAndFinite() {
        val features = TurnFeatures.of(FloatArray(TurnFeatures.SAMPLES))
        assertTrue(features.all { it.isFinite() && abs(it - features[0]) < 1e-5f })
    }

    /**
     * Where `TALARIA_VOICE_SAMPLES` names a folder of WAV files with the `.features` that
     * `scripts/voice-models.py --samples` wrote beside them: the app's features are transformers' own.
     */
    @Test fun theFeaturesAreWhisperFeatureExtractors() {
        val folder = System.getenv("TALARIA_VOICE_SAMPLES")?.let(::File)
        assumeTrue(folder?.isDirectory == true)
        val pairs = folder!!.listFiles { f -> f.extension == "wav" }!!.sorted().map { it to File(it.path.removeSuffix(".wav") + ".features") }.filter { it.second.exists() }
        assumeTrue(pairs.isNotEmpty())
        for ((wav, reference) in pairs) {
            val bytes = wav.readBytes()
            val data = (12 until bytes.size - 8).first { String(bytes, it, 4) == "data" }
            val pcm = bytes.copyOfRange(data + 8, bytes.size)
            val samples = FloatArray(pcm.size / 2) { ((pcm[2 * it].toInt() and 0xff) or (pcm[2 * it + 1].toInt() shl 8)).toShort() / 32768f }
            val ours = TurnFeatures.of(TurnFeatures.lastSeconds(samples))
            val theirs = ByteBuffer.wrap(reference.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().let { b -> FloatArray(b.remaining()).also(b::get) }
            assertEquals(theirs.size, ours.size)
            val worst = ours.indices.maxOf { abs(ours[it] - theirs[it]) }
            println("${wav.name}: largest difference from transformers $worst")
            assertTrue("${wav.name}: $worst", worst < 1e-3f)
        }
    }

    @Test fun theLastEightSecondsAreKeptAndShorterSpeechIsPaddedBefore() {
        val short = FloatArray(16000) { 1f }
        val padded = TurnFeatures.lastSeconds(short)
        assertEquals(TurnFeatures.SAMPLES, padded.size)
        assertTrue(padded.take(TurnFeatures.SAMPLES - 16000).all { it == 0f })
        assertTrue(padded.takeLast(16000).all { it == 1f })
        val long = FloatArray(TurnFeatures.SAMPLES + 5) { it.toFloat() }
        assertEquals(5f, TurnFeatures.lastSeconds(long)[0])
    }
}
