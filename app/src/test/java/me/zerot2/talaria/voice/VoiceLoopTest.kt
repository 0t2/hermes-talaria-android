package me.zerot2.talaria.voice

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VoiceLoopTest {
    private val said = ArrayList<String>()
    private val asked = ArrayList<Triple<String, String, Boolean>>()
    private var stops = 0

    /** What the user will say, in order; null hangs until the test lets it go. */
    private val utterances = ArrayDeque<CompletableDeferred<String>>()
    private var listening: CompletableDeferred<Unit>? = null
    private var replying: CompletableDeferred<String>? = null
    private var speaking: CompletableDeferred<Unit>? = null

    private fun TestScope.loop(replies: (String) -> String = { "re: $it" }, speech: suspend (String) -> Unit = { said += it }) = VoiceLoop(
        scope = backgroundScope + UnconfinedTestDispatcher(testScheduler),
        hear = { _, finished ->
            listening = finished
            utterances.removeFirstOrNull()?.await() ?: ""
        },
        ask = { words, context, interrupted ->
            asked += Triple(words, context, interrupted)
            replying?.await() ?: replies(words)
        },
        say = { text, sounding -> speech(text); sounding(); speaking?.await(); Unit },
        stopWork = { stops++ },
    )

    private operator fun kotlinx.coroutines.CoroutineScope.plus(dispatcher: kotlinx.coroutines.CoroutineDispatcher) =
        kotlinx.coroutines.CoroutineScope(coroutineContext + dispatcher)

    private fun says(words: String) = CompletableDeferred(words)

    @Test fun listensSendsReadsOutAndListensAgainUntilNobodySpeaks() = runTest {
        utterances += says("turn on the lights")
        utterances += says("and the heating")
        val loop = loop()
        loop.press()
        assertEquals(VoicePhase.Idle, loop.phase)
        assertTrue(loop.wentQuiet)
        assertEquals(listOf("turn on the lights", "and the heating"), asked.map { it.first })
        assertEquals(listOf("re: turn on the lights", "re: and the heating"), said)
        // The second message carries what was said before it, for a "yes" or an "and that one too".
        assertEquals("", asked[0].second)
        assertEquals("User: turn on the lights\nAssistant: re: turn on the lights", asked[1].second)
        assertEquals("and the heating", loop.heard)
        assertEquals("re: and the heating", loop.reply)
    }

    @Test fun aPressWhileListeningSaysThatWasAll() = runTest {
        val words = CompletableDeferred<String>()
        utterances += words
        val loop = loop()
        loop.press()
        assertEquals(VoicePhase.Listening, loop.phase)
        loop.press()
        assertTrue(listening!!.isCompleted)
        assertEquals(VoicePhase.Recognising, loop.phase)
        words.complete("done")
        assertEquals(listOf("done"), asked.map { it.first })
    }

    @Test fun aPressWhileTheBotWorksStopsItAndTheNextMessageSaysSo() = runTest {
        utterances += says("delete everything")
        utterances += says("no, only the drafts")
        replying = CompletableDeferred()
        val loop = loop()
        loop.press()
        assertEquals(VoicePhase.Waiting, loop.phase)
        replying = null
        loop.press()
        assertEquals(1, stops)
        assertTrue(said.single() == "re: no, only the drafts")
        assertEquals(listOf(false, true), asked.map { it.third })
        // What was cut short left no exchange behind.
        assertEquals("", asked[1].second)
    }

    @Test fun aPressWhileReadingStopsReadingAndListens() = runTest {
        utterances += says("tell me a long story")
        val next = CompletableDeferred<String>()
        utterances += next
        speaking = CompletableDeferred()
        val loop = loop()
        loop.press()
        assertEquals(VoicePhase.Speaking, loop.phase)
        speaking = null
        loop.press()
        assertEquals(VoicePhase.Listening, loop.phase)
        assertEquals(0, stops)
        next.complete("shorter")
        assertEquals(listOf(false, true), asked.map { it.third })
    }

    @Test fun aReplyThatCannotBeReadOutIsStillShownAndTheConversationGoesOn() = runTest {
        utterances += says("hello")
        utterances += says("again")
        val loop = loop(speech = { throw IOException("no voice") })
        loop.press()
        assertEquals(listOf("hello", "again"), asked.map { it.first })
        assertEquals("re: again", loop.reply)
        assertTrue(loop.unspoken is IOException)
        assertNull(loop.error)
    }

    @Test fun aFailedMessageEndsTheConversationAndSaysWhy() = runTest {
        utterances += says("hello")
        utterances += says("never heard")
        val loop = loop(replies = { throw IOException("offline") })
        loop.press()
        assertEquals(VoicePhase.Idle, loop.phase)
        assertTrue(loop.error is IOException)
        assertFalse(loop.wentQuiet)
        assertEquals(1, asked.size)
    }

    @Test fun endingLetsGoOfEverything() = runTest {
        utterances += CompletableDeferred()
        val loop = loop()
        loop.press()
        assertEquals(VoicePhase.Listening, loop.phase)
        loop.end()
        assertEquals(VoicePhase.Idle, loop.phase)
        assertFalse(loop.wentQuiet)
        // It can be started again.
        utterances += says("hi")
        loop.press()
        assertEquals(listOf("hi"), asked.map { it.first })
    }

    @Test fun theReplyIsSoundingOnlyOnceItsSoundArrives() = runTest {
        utterances += says("hello")
        utterances += CompletableDeferred()
        val sound = CompletableDeferred<Unit>()
        val done = CompletableDeferred<Unit>()
        val loop = VoiceLoop(backgroundScope + UnconfinedTestDispatcher(testScheduler),
            hear = { _, _ -> utterances.removeFirstOrNull()?.await() ?: "" },
            ask = { words, _, _ -> "re: $words" },
            say = { _, sounding -> sound.await(); sounding(); done.await() },
            stopWork = { stops++ })
        loop.press()
        assertEquals(VoicePhase.Speaking, loop.phase)
        assertFalse(loop.sounding)
        sound.complete(Unit)
        assertTrue(loop.sounding)
        done.complete(Unit)
        assertEquals(VoicePhase.Listening, loop.phase)
        assertFalse(loop.sounding)
        loop.end()
    }

    @Test fun aHungReplyCanBeEnded() = runTest {
        utterances += says("wait")
        val loop = VoiceLoop(backgroundScope + UnconfinedTestDispatcher(testScheduler),
            hear = { _, _ -> utterances.removeFirstOrNull()?.await() ?: "" },
            ask = { _, _, _ -> awaitCancellation() }, say = { _, _ -> }, stopWork = { stops++ })
        loop.press()
        assertEquals(VoicePhase.Waiting, loop.phase)
        loop.end()
        assertEquals(VoicePhase.Idle, loop.phase)
        assertEquals(0, stops)
    }
}
