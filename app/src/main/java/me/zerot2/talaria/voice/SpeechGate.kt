package me.zerot2.talaria.voice

import kotlin.math.max
import kotlin.math.sqrt
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import okio.ByteString

/** How likely one frame of [SpeechGate.FRAME] samples is to be somebody speaking, from 0 to 1. Fed frames in order. */
internal fun interface SpeechDetector {
    fun speech(frame: FloatArray): Float
}

/** How likely the last eight seconds of a turn (see [TurnFeatures.lastSeconds]) are to be a finished one, from 0 to 1. */
internal fun interface TurnJudge {
    fun finished(audio: FloatArray): Float
}

/**
 * Tells from the microphone's sound when someone has started and has finished speaking, so that
 * nobody has to press a button to say "that was all".
 *
 * Fed 16-bit mono PCM in the order it was recorded. [detector] says, frame by frame, whether that
 * is somebody speaking. Speech has ended once it has been quiet for [pauseMillis]; with a [judge],
 * already at a pause whose sentence clearly sounds finished. The judge is asked only after
 * [judgeFromMillis] of speech, and at each of [judgeAtMillis] into a pause, so that a short
 * hesitation in the middle of a thought is not taken for the end. With [pauseMillis] zero only the
 * button ends it.
 */
internal class SpeechGate(
    private val detector: SpeechDetector = LoudnessDetector(),
    private val pauseMillis: Int = DEFAULT_PAUSE,
    private val judge: TurnJudge? = null,
    private val startAfterMillis: Int = 200,
    private val judgeAtMillis: List<Int> = listOf(800, 1600),
    private val judgeFromMillis: Int = 1500,
    private val giveUpAfterMillis: Int = 8000,
    private val longestMillis: Int = MAX_RECORDING_BYTES / 2 / MIC_RATE * 1000,
) {
    enum class Heard {
        /** Nobody has spoken yet. */
        Nothing,
        Speaking,

        /** They spoke, and have stopped. */
        Ended,

        /** Nobody spoke for [giveUpAfterMillis]. */
        Quiet,
    }

    /** How loud the last sound was, from 0 to 1, for a meter. */
    var level = 0f
        private set

    /** Somebody has spoken since the start. */
    var started = false
        private set

    private val frame = FloatArray(FRAME)
    private var filled = 0

    /** The last eight seconds, for the judge, and how much of it is this turn. */
    private val recent = FloatArray(TurnFeatures.SAMPLES)
    private var written = 0L
    private var turn = 0

    private var voiced = 0
    private var silent = 0
    private var waited = 0
    private var lasted = 0
    private var asked = 0
    private var finished = false

    fun feed(pcm: ByteArray, length: Int = pcm.size): Heard {
        val samples = length / 2
        var squares = 0.0
        for (i in 0 until samples) {
            val sample = ((pcm[2 * i].toInt() and 0xff) or (pcm[2 * i + 1].toInt() shl 8)).toShort().toInt()
            squares += sample.toDouble() * sample
            val value = sample / 32768f
            recent[(written % recent.size).toInt()] = value
            written++
            if (started) turn++
            frame[filled++] = value
            if (filled == FRAME) {
                filled = 0
                step()
            }
        }
        if (samples > 0) level = (sqrt(squares / samples) / FULL_LEVEL).toFloat().coerceIn(0f, 1f)
        return verdict()
    }

    private fun step() {
        if (finished) return
        val chance = detector.speech(frame)
        // Once speaking, a softer frame still counts: the end of a word is quieter than its start.
        val speaking = chance >= if (started) STAY else START
        if (started) lasted += FRAME_MILLIS
        if (speaking) {
            voiced += FRAME_MILLIS
            silent = 0
            asked = 0
            if (!started && voiced >= startAfterMillis) {
                started = true
                // The turn began with these frames, and a little before them.
                turn = minOf(written, (voiced + BEFORE_MILLIS).toLong() * MIC_RATE / 1000).toInt()
            }
            return
        }
        silent += FRAME_MILLIS
        if (!started) {
            waited += FRAME_MILLIS
            // A click or a cough is not the start of a sentence.
            if (silent >= 300) voiced = 0
            return
        }
        val judge = judge ?: return
        val next = judgeAtMillis.getOrNull(asked) ?: return
        if (pauseMillis > 0 && voiced >= judgeFromMillis && silent >= next) {
            asked++
            // A judge that fails leaves it to the pause.
            finished = runCatching { judge.finished(lastTurn()) }.getOrDefault(0f) >= FINISHED
        }
    }

    private fun lastTurn(): FloatArray {
        val size = recent.size
        val ordered = FloatArray(size)
        val end = (written % size).toInt()
        // Oldest first: the ring from where it will next be written.
        if (written >= size) {
            recent.copyInto(ordered, 0, end, size)
            recent.copyInto(ordered, size - end, 0, end)
        } else {
            recent.copyInto(ordered, 0, 0, end)
        }
        return TurnFeatures.lastSeconds(ordered, minOf(written, size.toLong()).toInt()).also { audio ->
            // Before the turn is not part of it.
            val before = TurnFeatures.SAMPLES - minOf(turn, TurnFeatures.SAMPLES)
            audio.fill(0f, 0, before)
        }
    }

    private fun verdict() = when {
        started && (finished || (pauseMillis > 0 && silent >= pauseMillis) || lasted >= longestMillis) -> Heard.Ended
        started -> Heard.Speaking
        waited >= giveUpAfterMillis -> Heard.Quiet
        else -> Heard.Nothing
    }

    companion object {
        /** Samples in one frame: 32 ms, what Silero VAD takes at 16 kHz. */
        const val FRAME = 512
        const val FRAME_MILLIS = FRAME * 1000 / MIC_RATE

        /** The pause that ends speech unless the user chose another. */
        const val DEFAULT_PAUSE = 3000

        /** The pauses the user can choose, zero being "only when I press". */
        val PAUSES = listOf(1000, 1500, 2000, 3000, 5000, 8000, 0)

        private const val START = 0.5f
        private const val STAY = 0.35f
        /** Sure enough that it is finished: when unsure, the chosen pause decides. */
        private const val FINISHED = 0.8f
        private const val BEFORE_MILLIS = 200
        private const val FULL_LEVEL = 8000.0
    }
}

/**
 * Speech as what stays well above the room's own level, for when Silero VAD cannot be loaded. The
 * room's level is the quietest frame of the last four seconds, so a fan, an engine or a microphone
 * that hisses is the room and not somebody speaking, however loud it is.
 */
internal class LoudnessDetector : SpeechDetector {
    private val room = ArrayDeque<Double>()

    override fun speech(frame: FloatArray): Float {
        var squares = 0.0
        for (v in frame) squares += v.toDouble() * v
        val loudness = sqrt(squares / frame.size) * 32768
        room.addLast(loudness)
        if (room.size > ROOM_WINDOW) room.removeFirst()
        return if (loudness > max(LEAST_SPEECH, room.min() * 3)) 1f else 0f
    }

    private companion object {
        /** Quieter than this is never speech, however quiet the room. */
        const val LEAST_SPEECH = 600.0

        /** Four seconds of frames. */
        const val ROOM_WINDOW = 4000 / SpeechGate.FRAME_MILLIS
    }
}

/**
 * The part of a recording in which someone speaks: nothing passes until they start (but for the
 * half second before, so that the first syllable is whole), and [stopped] is completed when they
 * have finished or nobody spoke at all. A recording of silence is therefore empty.
 */
internal fun Flow<ByteString>.whileSpoken(gate: SpeechGate, stopped: CompletableDeferred<Unit>, onLevel: (Float) -> Unit = {}): Flow<ByteString> = flow {
    val before = ArrayDeque<ByteString>()
    var over = false
    collect { chunk ->
        // The microphone may deliver a little more before it has stopped.
        if (over) return@collect
        val heard = gate.feed(chunk.toByteArray())
        onLevel(gate.level)
        if (gate.started) {
            while (before.isNotEmpty()) emit(before.removeFirst())
            emit(chunk)
        } else {
            before.addLast(chunk)
            if (before.size > 5) before.removeFirst()
        }
        if (heard == SpeechGate.Heard.Ended || heard == SpeechGate.Heard.Quiet) {
            over = true
            stopped.complete(Unit)
        }
    }
}
