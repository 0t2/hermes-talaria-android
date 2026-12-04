package me.zerot2.talaria.ui.transcript

import androidx.compose.foundation.layout.Column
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
import me.zerot2.talaria.chat.BackgroundProcess
import me.zerot2.talaria.chat.ContextBreakdown
import me.zerot2.talaria.ui.errorText

internal enum class DiagnosticPage { Context, Processes }

@Composable
internal fun SessionDiagnosticsDialog(page: DiagnosticPage, model: TranscriptViewModel, dismiss: () -> Unit) = key(model, page) {
    var showActions by remember { mutableStateOf(false) }
    if (showActions) ChatActionsDialog(model) { showActions = false }
    else DiagnosticContent(page, model, dismiss) { showActions = true }
}

@Composable
private fun DiagnosticContent(page: DiagnosticPage, model: TranscriptViewModel, dismiss: () -> Unit, actions: () -> Unit) {
    var context by remember { mutableStateOf<ContextBreakdown?>(null) }
    var rows by remember { mutableStateOf<List<BackgroundProcess>>(emptyList()) }
    var selected by remember { mutableStateOf<BackgroundProcess?>(null) }
    var error by remember { mutableStateOf<Exception?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    fun refresh(kill: BackgroundProcess? = null) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                if (kill != null) model.killProcess(kill.id)
                when (page) {
                    DiagnosticPage.Context -> context = model.contextBreakdown()
                    DiagnosticPage.Processes -> rows = model.processes()
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e }
            finally { busy = false }
        }
    }
    LaunchedEffect(Unit) { refresh() }
    AlertDialog(onDismissRequest = dismiss, title = { Text(stringResource(
        if (page == DiagnosticPage.Context) R.string.chat_context_details else R.string.chat_processes)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            TextButton(onClick = actions) { Text(stringResource(R.string.parity_chat)) }
            if (busy) LinearProgressIndicator()
            error?.let { Text(errorText(it), color = MaterialTheme.colorScheme.error) }
            context?.let { data ->
                if (data.categories.isEmpty() && data.files.isEmpty()) Text(stringResource(R.string.chat_no_context))
                for (category in data.categories) Text(stringResource(R.string.chat_context_tokens, category.label, category.tokens))
                for (source in data.files) SelectionContainer { Text(stringResource(R.string.chat_context_source,
                    source.path.ifBlank { source.label }, source.tokens, source.status)) }
            }
            if (page == DiagnosticPage.Processes && rows.isEmpty() && error == null && !busy)
                Text(stringResource(R.string.chat_no_processes))
            for (row in rows) {
                SelectionContainer { Text(listOfNotNull(row.command.ifBlank { row.id }, row.cwd, row.status, row.tail).joinToString("\n")) }
                if (row.status == "running") TextButton(onClick = { selected = row }, enabled = !busy) { Text(stringResource(R.string.chat_terminate)) }
            }
        } }, confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.action_close)) } },
        dismissButton = { TextButton(onClick = { refresh() }, enabled = !busy) { Text(stringResource(R.string.action_refresh)) } })
    selected?.let { row ->
        AlertDialog(onDismissRequest = { selected = null }, title = { Text(stringResource(R.string.chat_terminate)) },
            text = { Text(row.command.ifBlank { row.id }) },
            confirmButton = { Button(onClick = { selected = null; refresh(row) }) { Text(stringResource(R.string.chat_terminate)) } },
            dismissButton = { TextButton(onClick = { selected = null }) { Text(stringResource(R.string.action_cancel)) } })
    }
}
