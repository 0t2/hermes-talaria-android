package me.zerot2.talaria.ui.management

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.zerot2.talaria.R
import me.zerot2.talaria.management.DashboardTerminal
import me.zerot2.talaria.net.BinarySocket
import me.zerot2.talaria.net.HermesJson
import me.zerot2.talaria.net.SocketFrame
import me.zerot2.talaria.ui.SECURE_DIALOG
import me.zerot2.talaria.ui.components.BackBar
import me.zerot2.talaria.ui.theme.Spacing

@Serializable
private data class ConsoleFrame(
    val type: String, val status: String = "", val data: String = "", val message: String = "",
    val command: String = "", val prompt: String? = null,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DashboardConsoleDialog(service: DashboardTerminal, onDismiss: () -> Unit) {
    var socket by remember(service) { mutableStateOf<BinarySocket?>(null) }
    var attempt by remember(service) { mutableIntStateOf(0) }
    var ready by remember(service) { mutableStateOf(false) }
    var busy by remember(service) { mutableStateOf(false) }
    var failed by remember(service) { mutableStateOf(false) }
    var exited by remember(service) { mutableStateOf(false) }
    var prompt by remember(service) { mutableStateOf("") }
    var line by remember(service) { mutableStateOf("") }
    var confirmation by remember(service) { mutableStateOf<ConsoleFrame?>(null) }
    val output = remember(service) { mutableStateListOf<String>() }
    fun append(text: String) {
        if (text.isBlank()) return
        if (output.size >= 40) output.removeAt(0)
        output.add(text.take(50_000))
    }

    LaunchedEffect(service, attempt) {
        failed = false
        exited = false
        try {
            service.console().use { stream ->
                socket = stream
                for (frame in stream.incoming) {
                    val raw = when (frame) {
                        is SocketFrame.Text -> frame.value
                        is SocketFrame.Bytes -> frame.value.utf8()
                    }
                    val next = runCatching { HermesJson.decodeFromString<ConsoleFrame>(raw) }.getOrNull() ?: continue
                    next.prompt?.let { prompt = it }
                    when (next.type) {
                        "ready" -> ready = true
                        "output" -> append(next.data)
                        "error" -> append(next.message)
                        "clear" -> output.clear()
                        "confirm_required" -> confirmation = next
                        "complete" -> {
                            busy = false
                            if (next.status != "confirm_required") confirmation = null
                            if (next.status == "exit") exited = true
                        }
                    }
                }
                failed = !exited
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            failed = true
        } finally {
            socket = null
            ready = false
            busy = false
            confirmation = null
        }
    }

    fun send(type: String, argument: String? = null): Boolean {
        val stream = socket ?: return false
        return try {
            stream.send(buildJsonObject {
                put("type", type)
                if (argument != null) put(if (type == "confirm") "command" else "line", argument)
            }.toString())
            busy = true
            true
        } catch (_: IOException) {
            failed = true
            false
        }
    }

    fun submit() {
        val command = line.trim()
        if (ready && !failed && !busy && confirmation == null && command.isNotEmpty() && send("command", command)) {
            line = ""
        }
    }

    BasicAlertDialog(onDismissRequest = onDismiss, properties = SECURE_DIALOG) {
        Surface(Modifier.fillMaxWidth().fillMaxHeight(0.92f), shape = MaterialTheme.shapes.large) {
            Column {
                BackBar(stringResource(R.string.dashboard_console), onDismiss)
                if (!ready && !failed && !exited) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (failed || exited) {
                    Text(stringResource(if (failed) R.string.dashboard_terminal_failed else R.string.host_terminal_ended),
                        Modifier.padding(horizontal = Spacing.medium))
                    TextButton(onClick = { attempt++ }) { Text(stringResource(R.string.action_retry)) }
                }
                LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = Spacing.medium), reverseLayout = true) {
                    items(output.asReversed()) {
                        Text(it, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(vertical = 4.dp))
                    }
                }
                Row(Modifier.fillMaxWidth().padding(Spacing.small), horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    OutlinedTextField(line, { line = it.take(4096) }, Modifier.weight(1f), singleLine = true,
                        enabled = ready && !busy && !failed && confirmation == null,
                        label = { Text(prompt.ifBlank { stringResource(R.string.dashboard_console_command) }) },
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { submit() }))
                    if (busy && confirmation == null) {
                        TextButton(onClick = { send("cancel") }) { Text(stringResource(R.string.action_cancel)) }
                    } else {
                        TextButton(enabled = ready && !busy && !failed && confirmation == null && line.isNotBlank(),
                            onClick = ::submit) { Text(stringResource(R.string.dashboard_console_run)) }
                    }
                }
            }
        }
    }
    confirmation?.let { request ->
        fun cancel() { if (!busy && send("cancel")) confirmation = null }
        AlertDialog(
            onDismissRequest = ::cancel,
            properties = SECURE_DIALOG,
            title = { Text(stringResource(R.string.dashboard_console_confirm)) },
            text = { Text(request.message.ifBlank { request.command }) },
            confirmButton = {
                TextButton(enabled = !busy, onClick = { if (send("confirm", request.command)) confirmation = null }) {
                    Text(stringResource(R.string.dashboard_console_run))
                }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = ::cancel) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}
