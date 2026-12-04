package me.zerot2.talaria.ui.transcript

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.zerot2.talaria.R
import me.zerot2.talaria.chat.AgentAction
import me.zerot2.talaria.chat.AgentItem
import me.zerot2.talaria.chat.AgentResponse
import me.zerot2.talaria.ui.errorText

internal typealias AgentControl = suspend (String, AgentAction, String) -> AgentResponse

@Composable
internal fun DelegateControls(item: AgentItem, control: AgentControl) {
    val id = item.subagentId ?: return
    var action by remember(id) { mutableStateOf<AgentAction?>(null) }
    Row {
        AgentAction.entries.filter { it == AgentAction.Tail || !item.finished }.forEach { choice ->
            TextButton(onClick = { action = choice }) { Text(stringResource(choice.label())) }
        }
    }
    action?.let { choice -> key(id, choice) {
        val scope = rememberCoroutineScope()
        var words by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        var response by remember { mutableStateOf<AgentResponse?>(null) }
        var error by remember { mutableStateOf<Exception?>(null) }
        AlertDialog(onDismissRequest = { action = null }, title = { Text(stringResource(choice.label())) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(item.goal)
                if (choice == AgentAction.Steer && response == null) OutlinedTextField(words, { words = it },
                    label = { Text(stringResource(R.string.agent_instruction)) })
                if (busy) CircularProgressIndicator()
                error?.let { Text(errorText(it), color = MaterialTheme.colorScheme.error) }
                response?.let { reply ->
                    if (!reply.available) Text(stringResource(R.string.agent_not_available))
                    else if (choice == AgentAction.Tail) SelectionContainer { Text((if (reply.truncated) "…\n" else "") + reply.text) }
                    else Text(stringResource(R.string.native_completed))
                }
            } },
            confirmButton = { if (response == null) Button(enabled = !busy && (choice != AgentAction.Steer || words.isNotBlank()),
                onClick = {
                    busy = true
                    scope.launch {
                        try { response = control(id, choice, words) }
                        catch (e: CancellationException) { throw e }
                        catch (e: Exception) { error = e }
                        finally { busy = false }
                    }
                }) { Text(stringResource(choice.label())) } },
            dismissButton = { TextButton(onClick = { action = null }) { Text(stringResource(R.string.action_close)) } })
    } }
}

private fun AgentAction.label() = when (this) {
    AgentAction.Tail -> R.string.agent_tail
    AgentAction.Stop -> R.string.agent_stop
    AgentAction.Steer -> R.string.agent_steer
}
