package me.zerot2.talaria.voice

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * What Smart Turn hears: the log-mel spectrogram that Whisper's feature extractor makes of the
 * last eight seconds, as `WhisperFeatureExtractor(chunk_length=8)` does with `do_normalize=True`
 * in Smart Turn's own `inference.py`. 80 mel bands by 800 frames of 10 ms, band after band.
 */
internal object TurnFeatures {
    private const val WINDOW = 400
    private const val HOP = 160
    private const val BINS = WINDOW / 2 + 1

    const val SAMPLES = 8 * MIC_RATE
    const val BANDS = 80
    const val FRAMES = SAMPLES / HOP

    /** A periodic Hann window, as `np.hanning(401)[:-1]`. */
    private val window = DoubleArray(WINDOW) { 0.5 - 0.5 * cos(2 * PI * it / WINDOW) }
    private val filters: Array<DoubleArray> = melFilters()
    private val fourier = Fourier(WINDOW)

    /**
     * The features of [audio], which is 16 kHz mono and as long as [SAMPLES]: shorter speech is
     * padded with silence before it, longer speech is cut to its end (see [lastSeconds]).
     */
    fun of(audio: FloatArray): FloatArray {
        require(audio.size == SAMPLES)
        // Zero mean and unit variance over the whole window, silence included, as transformers does.
        var mean = 0.0
        for (v in audio) mean += v
        mean /= SAMPLES
        var variance = 0.0
        for (v in audio) variance += (v - mean) * (v - mean)
        variance /= SAMPLES
        val scale = 1 / sqrt(variance + 1e-7)
        // Centred frames: half a window reflected in at either end.
        val half = WINDOW / 2
        val padded = DoubleArray(SAMPLES + WINDOW) { i ->
            var j = i - half
            if (j < 0) j = -j else if (j >= SAMPLES) j = 2 * SAMPLES - 2 - j
            (audio[j] - mean) * scale
        }
        val out = FloatArray(BANDS * FRAMES)
        val frame = DoubleArray(WINDOW)
        val re = DoubleArray(WINDOW)
        val im = DoubleArray(WINDOW)
        val power = DoubleArray(BINS)
        var loudest = Double.NEGATIVE_INFINITY
        // Whisper drops the last frame, so that 8 s are 800 frames.
        for (t in 0 until FRAMES) {
            val start = t * HOP
            for (n in 0 until WINDOW) frame[n] = padded[start + n] * window[n]
            fourier.transform(frame, re, im)
            for (k in 0 until BINS) power[k] = re[k] * re[k] + im[k] * im[k]
            for (m in 0 until BANDS) {
                val filter = filters[m]
                var sum = 0.0
                for (k in 0 until BINS) sum += filter[k] * power[k]
                val level = log10(max(sum, 1e-10))
                if (level > loudest) loudest = level
                out[m * FRAMES + t] = level.toFloat()
            }
        }
        val floor = (loudest - 8).toFloat()
        for (i in out.indices) out[i] = (max(out[i], floor) + 4f) / 4f
        return out
    }

    /** The end of [audio] as Smart Turn takes it: the last eight seconds, with silence before when there is less. */
    fun lastSeconds(audio: FloatArray, length: Int = audio.size): FloatArray {
        val out = FloatArray(SAMPLES)
        val kept = min(length, SAMPLES)
        audio.copyInto(out, SAMPLES - kept, length - kept, length)
        return out
    }

    /** Slaney-style mel filters with Slaney normalisation, from 0 to 8 kHz, as transformers' `mel_filter_bank`. */
    private fun melFilters(): Array<DoubleArray> {
        val logStep = 27.0 / ln(6.4)
        fun toMel(hz: Double) = if (hz >= 1000) 15 + ln(hz / 1000) * logStep else 3 * hz / 200
        fun toHz(mel: Double) = if (mel >= 15) 1000 * exp((mel - 15) / logStep) else 200 * mel / 3
        val top = toMel(MIC_RATE / 2.0)
        val edges = DoubleArray(BANDS + 2) { toHz(top * it / (BANDS + 1)) }
        val bins = DoubleArray(BINS) { MIC_RATE / 2.0 * it / (BINS - 1) }
        return Array(BANDS) { m ->
            val norm = 2 / (edges[m + 2] - edges[m])
            DoubleArray(BINS) { k ->
                val down = (bins[k] - edges[m]) / (edges[m + 1] - edges[m])
                val up = (edges[m + 2] - bins[k]) / (edges[m + 2] - edges[m + 1])
                max(0.0, min(down, up)) * norm
            }
        }
    }
}

/**
 * A discrete Fourier transform of real input for any length, by splitting it into its smallest
 * factors (400 is 2·2·2·2·5·5). Not thread-safe: it reuses its buffers.
 */
internal class Fourier(private val size: Int) {
    private val cosines = DoubleArray(size) { cos(2 * PI * it / size) }
    private val sines = DoubleArray(size) { -sin(2 * PI * it / size) }
    private var input = DoubleArray(0)
    private val gatheredRe = DoubleArray(size)
    private val gatheredIm = DoubleArray(size)

    /** The spectrum of [x] into [re] and [im], all of length [size]. */
    fun transform(x: DoubleArray, re: DoubleArray, im: DoubleArray) {
        input = x
        split(0, 1, size, re, im, 0)
    }

    /** The transform of the [n] samples of the input from [start], [stride] apart, into the output at [at]. */
    private fun split(start: Int, stride: Int, n: Int, re: DoubleArray, im: DoubleArray, at: Int) {
        if (n == 1) {
            re[at] = input[start]
            im[at] = 0.0
            return
        }
        val p = smallestFactor(n)
        val twiddle = size / n
        if (p == n) {
            for (k in 0 until n) {
                var sr = 0.0
                var si = 0.0
                for (j in 0 until n) {
                    val w = (j * k * twiddle) % size
                    val v = input[start + j * stride]
                    sr += v * cosines[w]
                    si += v * sines[w]
                }
                re[at + k] = sr
                im[at + k] = si
            }
            return
        }
        val m = n / p
        for (r in 0 until p) split(start + r * stride, stride * p, m, re, im, at + r * m)
        // Each output k + q·m mixes the p sub-transforms at k.
        for (k in 0 until m) {
            for (r in 0 until p) {
                gatheredRe[r] = re[at + r * m + k]
                gatheredIm[r] = im[at + r * m + k]
            }
            for (q in 0 until p) {
                val out = k + q * m
                var sr = 0.0
                var si = 0.0
                for (r in 0 until p) {
                    val w = (r * out * twiddle) % size
                    val c = cosines[w]
                    val s = sines[w]
                    sr += gatheredRe[r] * c - gatheredIm[r] * s
                    si += gatheredRe[r] * s + gatheredIm[r] * c
                }
                re[at + out] = sr
                im[at + out] = si
            }
        }
    }

    private fun smallestFactor(n: Int): Int {
        var f = 2
        while (f * f <= n) {
            if (n % f == 0) return f
            f++
        }
        return n
    }
}
