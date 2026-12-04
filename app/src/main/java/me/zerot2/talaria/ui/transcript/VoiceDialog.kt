package me.zerot2.talaria.ui.transcript

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.*
import me.zerot2.talaria.R
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.voice.*

@Composable
internal fun VoiceDialog(speech: Speech, reply: String, ask: suspend (String) -> String, append: (String) -> Unit, dismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var stop by remember { mutableStateOf<CompletableDeferred<Unit>?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var words by remember { mutableStateOf("") }
    var partial by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<Exception?>(null) }
    var permissionDenied by remember { mutableStateOf(false) }
    var liveOptions by remember { mutableStateOf(false) }
    val start = {
        permissionDenied = false
        error = null
        words = ""
        partial = ""
        val end = CompletableDeferred<Unit>()
        stop = end
        VoiceUse.beginCapture(end)
        job = scope.launch {
            try { words = speech.transcribe(microphone(end)) { partial = it } }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e }
            finally { VoiceUse.endCapture(end); stop = null; partial = ""; job = null }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed && job == null) start() else permissionDenied = !allowed
    }
    val reader = rememberReplyReader(speech)
    LifecycleResumeEffect(speech) { onPauseOrDispose { job?.cancel() } }
    AlertDialog(onDismissRequest = dismiss, title = { Text(stringResource(R.string.voice_title)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            if (liveOptions) {
                LiveVoicePanel(speech.live, ask) { liveOptions = false }
            } else if (job == null) {
                TextButton(onClick = { liveOptions = true }) { Text(stringResource(R.string.voice_live_options)) }
                TextButton(onClick = {
                    if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) start()
                    else permission.launch(Manifest.permission.RECORD_AUDIO)
                }) { Text(stringResource(R.string.voice_dictate)) }
                if (reply.isNotBlank()) TextButton(onClick = { reader.read(speech, reply) }) {
                    Text(stringResource(R.string.voice_play))
                }
                ReadAloudControls(reader)
            } else {
                LinearProgressIndicator()
                TextButton(onClick = {
                    val end = stop
                    if (end != null && !end.isCompleted) end.complete(Unit) else job?.cancel()
                }) { Text(stringResource(if (stop?.isCompleted == false) R.string.voice_finish else R.string.action_cancel)) }
            }
            if (partial.isNotBlank()) Text(partial)
            if (words.isNotBlank()) OutlinedTextField(words, { words = it }, label = { Text(stringResource(R.string.voice_transcript)) })
            if (permissionDenied) Text(stringResource(R.string.voice_permission))
            error?.let { Text(errorText(it), color = MaterialTheme.colorScheme.error) }
        } },
        confirmButton = { TextButton(enabled = !liveOptions && words.isNotBlank() && job == null, onClick = { append(words); dismiss() }) {
            Text(stringResource(R.string.voice_append))
        } },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.action_close)) } },
    )
}
