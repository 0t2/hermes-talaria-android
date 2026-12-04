package me.zerot2.talaria.ui.transcript

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.size
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import me.zerot2.talaria.R
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.ui.theme.Spacing
import me.zerot2.talaria.voice.Speech
import me.zerot2.talaria.voice.SpeechPlayback
import me.zerot2.talaria.voice.playSpeech
import java.io.File

/** Audio recording and calls take priority over any chat in this process. Main-thread only. */
internal object VoiceUse {
    private val capture = mutableSetOf<Any>()
    private var reader: ReplyReader? = null

    fun beginCapture(owner: Any) {
        capture += owner
        reader?.stop()
    }

    fun endCapture(owner: Any) {
        capture -= owner
    }

    fun beginReading(next: ReplyReader): Boolean {
        if (capture.isNotEmpty()) return false
        if (reader !== next) reader?.stop()
        reader = next
        return true
    }

    fun endReading(old: ReplyReader) {
        if (reader === old) reader = null
    }
}

internal class ReplyReader(private val scope: CoroutineScope, private val cache: File) {
    private data class Reading(val speech: Speech, val text: String)

    private val controls = MutableStateFlow(SpeechPlayback())
    private val queue = ArrayDeque<Reading>()
    private var job: Job? = null
    var playing by mutableStateOf(false)
        private set
    var paused by mutableStateOf(false)
        private set
    var speed by mutableFloatStateOf(1f)
        private set
    var error by mutableStateOf<Throwable?>(null)
        private set

    fun read(speech: Speech, text: String, enqueue: Boolean = false) {
        if (text.isBlank()) return
        if (!enqueue) stop()
        if (!VoiceUse.beginReading(this)) return
        error = null
        if (queue.size >= 20) queue.removeFirst()
        queue.addLast(Reading(speech, text))
        if (job?.isActive == true) return
        playing = true
        job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                while (queue.isNotEmpty()) {
                    val next = queue.removeFirst()
                    playSpeech(next.speech, next.text, cache, controls)
                }
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: Exception) {
                error = failure
                queue.clear()
            } finally {
                // An old canceled job may unwind after a new one starts.
                if (job === coroutineContext[Job]) {
                    job = null
                    playing = false
                    paused = false
                    controls.value = SpeechPlayback(speed = speed)
                    VoiceUse.endReading(this@ReplyReader)
                }
            }
        }
        job?.start()
    }

    fun togglePause() {
        paused = !paused
        controls.value = SpeechPlayback(paused, speed)
    }

    fun stepSpeed() {
        speed = when (speed) {
            1f -> 1.25f
            1.25f -> 1.5f
            1.5f -> 2f
            else -> 1f
        }
        controls.value = SpeechPlayback(paused, speed)
    }

    fun stop() {
        queue.clear()
        job?.cancel()
        job = null
        playing = false
        paused = false
        controls.value = SpeechPlayback(speed = speed)
        VoiceUse.endReading(this)
    }

    fun dismissError() {
        error = null
    }
}

@Composable
internal fun rememberReplyReader(owner: Any): ReplyReader {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val reader = remember(owner, scope) { ReplyReader(scope, context.cacheDir) }
    LifecycleResumeEffect(reader) { onPauseOrDispose { reader.stop() } }
    DisposableEffect(reader) { onDispose { reader.stop() } }
    return reader
}

@Composable
internal fun ReadAloudControls(reader: ReplyReader) {
    if (reader.playing) {
        Row(Modifier.padding(horizontal = Spacing.medium), horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
            TextButton(onClick = reader::togglePause) {
                Text(stringResource(if (reader.paused) R.string.read_aloud_resume else R.string.read_aloud_pause))
            }
            TextButton(onClick = reader::stepSpeed) { Text(stringResource(R.string.read_aloud_speed, reader.speed)) }
            TextButton(onClick = reader::stop) { Text(stringResource(R.string.read_aloud_stop)) }
        }
    }
    reader.error?.let { failure ->
        Row(Modifier.padding(horizontal = Spacing.medium), verticalAlignment = Alignment.CenterVertically) {
            Text(errorText(failure), Modifier.weight(1f), color = MaterialTheme.colorScheme.error)
            TextButton(onClick = reader::dismissError) { Text(stringResource(R.string.action_close)) }
        }
    }
}
