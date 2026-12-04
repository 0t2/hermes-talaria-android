package me.zerot2.talaria.voice

import kotlin.math.PI
import kotlin.math.sin
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okio.ByteString.Companion.toByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechGateTest {
    /** A tenth of a second of a tone as loud as [amplitude], which is what the microphone delivers at a time. */
    private fun sound(amplitude: Int) = ByteArray(3200).also { bytes ->
        for (i in 0 until 1600) {
            val sample = (amplitude * sin(2 * PI * 220 * i / 16000)).toInt()
            bytes[2 * i] = sample.toByte()
            bytes[2 * i + 1] = (sample shr 8).toByte()
        }
    }

    private val room = sound(80)
    private val voice = sound(5000)

    /** Speech is whatever is loud, as a model would say of a voice and of silence. */
    private val loud = SpeechDetector { frame -> if (frame.maxOf { kotlin.math.abs(it) } > 0.05f) 0.9f else 0.05f }

    /** Feeds [chunks] tenths of [sound] and returns what was last heard. */
    private fun SpeechGate.hear(sound: ByteArray, chunks: Int): SpeechGate.Heard {
        var heard = SpeechGate.Heard.Nothing
        repeat(chunks) { heard = feed(sound) }
        return heard
    }

    @Test fun speechEndsAfterTheChosenPause() {
        val gate = SpeechGate(loud, pauseMillis = 1000)
        gate.hear(room, 5)
        assertEquals(SpeechGate.Heard.Speaking, gate.hear(voice, 10))
        assertEquals(SpeechGate.Heard.Speaking, gate.hear(room, 9))
        assertEquals(SpeechGate.Heard.Ended, gate.hear(room, 2))
    }

    @Test fun aLongerPauseLetsTheUserThink() {
        val gate = SpeechGate(loud, pauseMillis = 3000)
        gate.hear(voice, 10)
        // Two and a half seconds of thinking, and on.
        assertEquals(SpeechGate.Heard.Speaking, gate.hear(room, 25))
        assertEquals(SpeechGate.Heard.Speaking, gate.hear(voice, 10))
        assertEquals(SpeechGate.Heard.Speaking, gate.hear(room, 29))
        assertEquals(SpeechGate.Heard.Ended, gate.hear(room, 2))
    }

    @Test fun withNoPauseOnlyTheButtonEndsIt() {
        val gate = SpeechGate(loud, pauseMillis = 0, judge = { error("not asked when only the button ends it") })
        gate.hear(voice, 10)
        assertEquals(SpeechGate.Heard.Speaking, gate.hear(room, 300))
    }

    @Test fun aFinishedSentenceIsSentAtTheFirstShortPause() {
        var asked = 0
        val gate = SpeechGate(loud, pauseMillis = 5000, judge = { asked++; 0.9f })
        gate.hear(voice, 20)
        assertEquals(SpeechGate.Heard.Speaking, gate.hear(room, 7))
        assertEquals(SpeechGate.Heard.Ended, gate.hear(room, 2))
        assertEquals(1, asked)
    }

    @Test fun aSentenceThatOnlyMightBeFinishedWaitsForThePause() {
        val gate = SpeechGate(loud, pauseMillis = 3000, judge = { 0.6f })
        gate.hear(voice, 20)
        assertEquals(SpeechGate.Heard.Speaking, gate.hear(room, 29))
        assertEquals(SpeechGate.Heard.Ended, gate.hear(room, 2))
    }

    @Test fun aFewWordsAndAPauseAreNotJudged() {
        val gate = SpeechGate(loud, pauseMillis = 3000, judge = { error("not asked after a few words") })
        gate.hear(voice, 8)
        assertEquals(SpeechGate.Heard.Speaking, gate.hear(room, 29))
        assertEquals(SpeechGate.Heard.Ended, gate.hear(room, 2))
    }

    @Test fun aLongerHesitationIsAskedAboutAgain() {
        val answers = mutableListOf(0.3f, 0.9f)
        val gate = SpeechGate(loud, pauseMillis = 5000, judge = { answers.removeFirst() })
        gate.hear(voice, 20)
        assertEquals(SpeechGate.Heard.Speaking, gate.hear(room, 15))
        assertEquals(1, answers.size)
        assertEquals(SpeechGate.Heard.Ended, gate.hear(room, 2))
        assertTrue(answers.isEmpty())
    }

    @Test fun anUnfinishedSentenceWaitsForThePause() {
        var asked = 0
        val gate = SpeechGate(loud, pauseMillis = 3000, judge = { asked++; 0.1f })
        gate.hear(voice, 20)
        assertEquals(SpeechGate.Heard.Speaking, gate.hear(room, 20))
        // Asked twice a pause, and again at the next.
        assertEquals(2, asked)
        gate.hear(voice, 5)
        assertEquals(SpeechGate.Heard.Speaking, gate.hear(room, 29))
        assertEquals(4, asked)
        assertEquals(SpeechGate.Heard.Ended, gate.hear(room, 2))
    }

    @Test fun aJudgeThatFailsLeavesItToThePause() {
        val gate = SpeechGate(loud, pauseMillis = 1500, judge = { throw IllegalStateException("broken") })
        gate.hear(voice, 20)
        assertEquals(SpeechGate.Heard.Speaking, gate.hear(room, 14))
        assertEquals(SpeechGate.Heard.Ended, gate.hear(room, 2))
    }

    @Test fun theJudgeHearsTheTurnAtTheEndOfEightSeconds() {
        var heard: FloatArray? = null
        val gate = SpeechGate(loud, pauseMillis = 3000, judge = { heard = it; 0.9f })
        gate.hear(room, 30)
        gate.hear(voice, 20)
        gate.hear(room, 9)
        val audio = heard!!
        assertEquals(TurnFeatures.SAMPLES, audio.size)
        // Two seconds of speech and the pause after it, at the end; nothing from before the turn.
        assertTrue(audio.takeLast(16000 * 3).any { kotlin.math.abs(it) > 0.1f })
        assertTrue(audio.take(TurnFeatures.SAMPLES - 16000 * 4).all { it == 0f })
    }

    @Test fun aRoomInWhichNobodySpeaksIsGivenUp() {
        val gate = SpeechGate(loud)
        assertEquals(SpeechGate.Heard.Nothing, gate.hear(room, 79))
        assertEquals(SpeechGate.Heard.Quiet, gate.hear(room, 2))
        assertFalse(gate.started)
    }

    @Test fun aClickIsNotTheStartOfASentence() {
        val gate = SpeechGate(loud)
        gate.hear(room, 3)
        val click = ByteArray(3200).also { voice.copyInto(it, 0, 0, 320) }
        assertEquals(SpeechGate.Heard.Nothing, gate.feed(click))
        gate.hear(room, 5)
        assertEquals(SpeechGate.Heard.Nothing, gate.feed(click))
        assertFalse(gate.started)
    }

    @Test fun someoneWhoNeverPausesIsTakenAtTheirWordAfterTwoMinutes() {
        val gate = SpeechGate(loud, pauseMillis = 0)
        var heard = SpeechGate.Heard.Nothing
        var fed = 0
        while (heard != SpeechGate.Heard.Ended && fed < 1300) {
            heard = gate.feed(voice)
            fed++
        }
        assertEquals(SpeechGate.Heard.Ended, heard)
        assertTrue("ended after about two minutes, was ${fed / 10} s", fed in 1195..1210)
    }

    @Test fun byLoudnessASteadyNoiseIsTheRoomHoweverLoud() {
        val gate = SpeechGate(LoudnessDetector())
        val fan = sound(1500)
        assertEquals(SpeechGate.Heard.Nothing, gate.hear(fan, 79))
        assertEquals(SpeechGate.Heard.Quiet, gate.hear(fan, 2))
    }

    @Test fun byLoudnessSpeechOverANoisyRoomStartsAndEnds() {
        val gate = SpeechGate(LoudnessDetector(), pauseMillis = 1000)
        val fan = sound(1500)
        gate.hear(fan, 10)
        gate.hear(voice, 8)
        assertTrue(gate.started)
        assertEquals(SpeechGate.Heard.Speaking, gate.hear(fan, 9))
        assertEquals(SpeechGate.Heard.Ended, gate.hear(fan, 2))
    }

    @Test fun onlyTheSpokenPartOfARecordingPasses() = runBlocking {
        val stopped = CompletableDeferred<Unit>()
        val recorded = List(20) { room } + List(6) { voice } + List(14) { room }
        val passed = recorded.map { it.toByteString() }.asFlow().whileSpoken(SpeechGate(loud, pauseMillis = 1000), stopped).toList()
        assertTrue(stopped.isCompleted)
        // Up to half a second before the first word, the words, and the pause that ended them.
        assertTrue("passed ${passed.size}", passed.size in 6 + 10..5 + 6 + 11)
    }

    @Test fun aSilentRecordingIsEmpty() = runBlocking {
        val stopped = CompletableDeferred<Unit>()
        val passed = List(85) { room.toByteString() }.asFlow().whileSpoken(SpeechGate(loud), stopped).toList()
        assertTrue(stopped.isCompleted)
        assertTrue(passed.isEmpty())
    }
}
