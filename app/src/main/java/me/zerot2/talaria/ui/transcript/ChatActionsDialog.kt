package me.zerot2.talaria.ui.transcript

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import me.zerot2.talaria.chat.RewindSnapshot
import me.zerot2.talaria.chat.RewindTurn
import me.zerot2.talaria.R
import me.zerot2.talaria.management.Operation
import me.zerot2.talaria.ui.SECURE_DIALOG
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.ui.management.OperationDialog
import me.zerot2.talaria.ui.management.ResultNode

@Composable
internal fun ChatActionsDialog(model: TranscriptViewModel, close: () -> Unit) = key(model) {
    var snapshot by remember { mutableStateOf<RewindSnapshot?>(null) }
    var target by remember { mutableStateOf<RewindTurn?>(null) }
    var editing by remember { mutableStateOf<Operation?>(null) }
    var last by remember { mutableStateOf<Operation?>(null) }
    var result by remember { mutableStateOf<JsonElement?>(null) }
    var error by remember { mutableStateOf<Exception?>(null) }
    var busy by remember { mutableStateOf(false) }
    val controls by model.sessionControls.collectAsState()
    val scope = rememberCoroutineScope()
    fun run(read: suspend () -> JsonElement) {
        busy = true
        error = null
        scope.launch {
            try { result = read() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e }
            finally { busy = false }
        }
    }
    AlertDialog(onDismissRequest = close, properties = SECURE_DIALOG,
        title = { Text(stringResource(last?.label ?: R.string.parity_chat)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            if (busy) LinearProgressIndicator()
            error?.let { Text(errorText(it), color = MaterialTheme.colorScheme.error) }
            val content = if (last?.route == "session.control.read" && controls != null) controls else result
            content?.let { ResultNode("", it, 0, null) }
            ChatConnectorCard(model, automatic = false)
            if (model.hasServerQueue) TextButton(enabled = !busy, onClick = {
                last = null
                run { model.serverQueue() }
            }) { Text(stringResource(R.string.parity_queue)) }
            TextButton(enabled = !busy, onClick = {
                busy = true
                error = null
                scope.launch {
                    try { snapshot = model.rewindSnapshot() }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = e }
                    finally { busy = false }
                }
            }) { Text(stringResource(R.string.parity_rewind)) }
            snapshot?.let { read ->
                if (read.turns.isEmpty()) Text(stringResource(R.string.parity_no_turns))
                read.turns.asReversed().forEach { turn ->
                    TextButton(enabled = !busy, onClick = { target = turn }) { Text("#" + turn.id + " " + turn.preview) }
                }
            }
            for (action in model.chatActions) TextButton(enabled = !busy, onClick = { editing = action }) {
                Text(stringResource(action.label))
            }
        } }, confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.action_close)) } })
    target?.let { turn ->
        AlertDialog(onDismissRequest = { target = null }, properties = SECURE_DIALOG,
            title = { Text(stringResource(R.string.parity_rewind)) }, text = { Text(turn.preview.ifBlank { "#" + turn.id }) },
            confirmButton = { TextButton(onClick = {
                val read = requireNotNull(snapshot)
                target = null
                snapshot = null
                run { model.rewind(read, turn.id) }
            }) { Text(stringResource(R.string.parity_rewind)) } },
            dismissButton = { TextButton(onClick = { target = null }) { Text(stringResource(R.string.action_cancel)) } })
    }
    editing?.let { action ->
        val choices = if (action.route == "clarify.lock") model.clarificationChoices() else result
        OperationDialog(action, model.profile ?: stringResource(R.string.native_profile_current), choices, emptyMap(), { editing = null }) {
            editing = null
            last = action
            run { model.chatAction(action, it) }
        }
    }
}
