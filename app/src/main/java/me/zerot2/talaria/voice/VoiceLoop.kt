package me.zerot2.talaria.voice

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

internal enum class VoicePhase {
    /** Nothing is going on; the button starts a conversation. */
    Idle,

    /** The microphone is open and waits for the user to speak, or hears them speaking. */
    Listening,

    /** The words are being made out. */
    Recognising,

    /** The bot is working on what was said. */
    Waiting,

    /** The bot's reply is being read out. */
    Speaking,
}

/**
 * A spoken conversation with one bot, driven by one button: listen, send what was heard as an
 * ordinary message, read the reply out, and listen again, until nobody says anything or the user
 * ends it. Nothing here touches the microphone, the network or the speaker itself.
 *
 * @param hear records one utterance and returns its words, empty when nobody spoke; it reports
 * what it makes out meanwhile, and is told through the deferred that the user says they have finished
 * @param ask sends the words to the bot and returns its reply; `interrupted` says the user cut the
 * last reply or the last piece of work short to say this
 * @param say reads a reply out, and calls `sounding` once the first of it can be heard
 * @param stopWork stops the bot's work in progress
 */
internal class VoiceLoop(
    private val scope: CoroutineScope,
    private val hear: suspend (partial: (String) -> Unit, finished: CompletableDeferred<Unit>) -> String,
    private val ask: suspend (words: String, context: String, interrupted: Boolean) -> String,
    private val say: suspend (text: String, sounding: () -> Unit) -> Unit,
    private val stopWork: () -> Unit,
) {
    var phase by mutableStateOf(VoicePhase.Idle)
        private set

    /**
     * The reply can be heard: [phase] is [VoicePhase.Speaking] from when its sound is asked for, and
     * this only once the sound arrives, so that a face does not move its lips to silence.
     */
    var sounding by mutableStateOf(false)
        private set

    /** What the user said last, or what has been made out of what they are saying. */
    var heard by mutableStateOf("")
        private set

    /** The bot's last reply. */
    var reply by mutableStateOf("")
        private set

    /** Why the conversation stopped, when something went wrong. */
    var error by mutableStateOf<Throwable?>(null)
        private set

    /** The reply could not be read out; it is still shown. */
    var unspoken by mutableStateOf<Throwable?>(null)
        private set

    /** The conversation ended by itself because nobody spoke. */
    var wentQuiet by mutableStateOf(false)
        private set

    private var running: Job? = null
    private var finished: CompletableDeferred<Unit>? = null
    private var step: Deferred<*>? = null
    private var interrupted = false
    private val exchanges = ArrayDeque<String>()

    /** The one button: what a press means depends on what is going on. */
    fun press() {
        when (phase) {
            VoicePhase.Idle -> start()
            // "That was all": send what was said without waiting for the pause.
            VoicePhase.Listening -> finished?.complete(Unit)
            VoicePhase.Recognising -> Unit
            // Stop the work, and listen for what to do instead.
            VoicePhase.Waiting -> {
                interrupted = true
                stopWork()
                step?.cancel()
            }
            // Stop reading, and listen.
            VoicePhase.Speaking -> {
                interrupted = true
                step?.cancel()
            }
        }
    }

    fun start() {
        if (running != null) return
        error = null
        unspoken = null
        wentQuiet = false
        launch { converse() }
    }

    /** Started only once [running] names it, so that work which ends at once is not taken to be still going. */
    private fun launch(work: suspend () -> Unit) {
        val job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                work()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e
            } finally {
                phase = VoicePhase.Idle
                sounding = false
                finished = null
                running = null
            }
        }
        running = job
        job.start()
    }

    /** Ends the conversation. Work the bot has begun goes on; the microphone and the speaker are let go. */
    fun end() {
        running?.cancel()
    }

    private suspend fun converse() {
        while (true) {
            // What was said and answered last stays on screen until something new is made out.
            phase = VoicePhase.Listening
            val done = CompletableDeferred<Unit>()
            finished = done
            val words = hear({ if (it.isNotBlank()) heard = it }, done.also { it.invokeOnCompletion { if (phase == VoicePhase.Listening) phase = VoicePhase.Recognising } }).trim()
            finished = null
            if (words.isEmpty()) {
                wentQuiet = true
                return
            }
            answer(words)
        }
    }

    private suspend fun answer(words: String) {
        heard = words
        phase = VoicePhase.Waiting
        val cut = interrupted
        interrupted = false
        val answer = interruptible { ask(words, exchanges.joinToString("\n"), cut) } ?: return
        reply = answer
        exchanges += "User: $words\nAssistant: $answer"
        while (exchanges.size > 3) exchanges.removeFirst()
        if (answer.isBlank()) return
        phase = VoicePhase.Speaking
        unspoken = null
        try {
            interruptible { say(answer) { sounding = true } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The words are on screen; the conversation goes on.
            unspoken = e
        } finally {
            sounding = false
        }
    }

    /** Runs [block] so that a press of the button can cut it short; null when one did. */
    private suspend fun <T : Any> interruptible(block: suspend () -> T): T? = supervisorScope {
        val work = async { block() }
        step = work
        try {
            work.await()
        } catch (e: CancellationException) {
            // Cut short by the button, unless the whole conversation was ended.
            ensureActive()
            null
        } finally {
            step = null
        }
    }
}
