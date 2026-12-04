package me.zerot2.talaria.ui.management

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Date
import me.zerot2.talaria.TalariaApplication
import me.zerot2.talaria.management.InboxEntry
import me.zerot2.talaria.chat.reportPreview
import me.zerot2.talaria.ui.files.FileViewer
import me.zerot2.talaria.ui.files.LocalOpenPath
import me.zerot2.talaria.ui.transcript.ReportBody
import me.zerot2.talaria.management.InboxPage
import me.zerot2.talaria.R
import me.zerot2.talaria.gateway.RpcException
import me.zerot2.talaria.management.ScheduledInbox
import me.zerot2.talaria.ui.errorText

@Composable
internal fun ScheduledInboxPanel(service: ScheduledInbox, dashboardHistory: suspend (String) -> String?, openChat: (String, String) -> Unit) = key(service) {
    var page by remember { mutableStateOf<InboxPage?>(null) }
    var limit by remember { mutableIntStateOf(50) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Exception?>(null) }
    val scope = rememberCoroutineScope()
    fun refresh(id: String? = null, read: Boolean = false) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                if (id != null) service.mark(id, read)
                page = service.list(limit)
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e }
            finally { busy = false }
        }
    }
    val prefs = (LocalContext.current.applicationContext as TalariaApplication).container.preferences
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.reports_expanded_by_default))
            Switch(checked = prefs.expandedReports, onCheckedChange = prefs::changeReportExpansion)
        }
        TextButton(enabled = !busy, onClick = { refresh() }) { Text(stringResource(R.string.parity_inbox)) }
        if (busy) LinearProgressIndicator()
        error?.let { e -> Text(if (e is RpcException && e.code == -32601) stringResource(R.string.parity_inbox_unavailable)
            else errorText(e), color = MaterialTheme.colorScheme.error) }
        page?.let { inbox ->
            inbox.unreadCount?.let { Text(stringResource(R.string.inbox_unread_total, it)) }
            val rows = inbox.items
            if (rows.isEmpty()) Text(stringResource(R.string.parity_inbox_empty))
            LazyColumn(Modifier.heightIn(max = 480.dp)) {
                items(rows.distinctBy { it.sessionId }, key = { it.sessionId }) { entry ->
                    InboxReport(entry, prefs.expandedReports, { id -> service.report(id, dashboardHistory) }, busy,
                        onOpen = { openChat(entry.sessionId, entry.title) },
                        onMark = { refresh(entry.sessionId, entry.unread) })
                }
            }
            if (rows.size == limit && limit < ScheduledInbox.MAX_ITEMS) TextButton(enabled = !busy, onClick = { limit += 50; refresh() }) {
                Text(stringResource(R.string.parity_inbox_more))
            }
        }
    }
}

@Composable
private fun InboxReport(
    entry: InboxEntry, defaultExpanded: Boolean, report: suspend (String) -> String?,
    busy: Boolean, onOpen: () -> Unit, onMark: () -> Unit,
) {
    var expanded by rememberSaveable(entry.sessionId, defaultExpanded) { mutableStateOf(defaultExpanded) }
    Column {
        TextButton(onClick = onOpen) { Text(entry.title) }
        entry.deliveredAt?.takeIf { it > 0 }?.let {
            Text(DateFormat.getDateTimeInstance().format(Date((it * 1000).toLong())))
        }
        entry.running?.let { Text(stringResource(if (it) R.string.inbox_running else R.string.inbox_finished)) }
        key(entry.sessionId, entry.deliveredAt, entry.running, entry.preview) {
            var loaded by remember { mutableStateOf(false) }
            var body by remember { mutableStateOf<String?>(null) }
            var error by remember { mutableStateOf<Exception?>(null) }
            var attempt by remember { mutableIntStateOf(0) }
            LaunchedEffect(expanded, attempt) {
                if (expanded && !loaded) {
                    error = null
                    try {
                        body = report(entry.sessionId)
                        loaded = true
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        error = e
                    }
                }
            }
            val full = body
            val shown = full ?: entry.preview
            if (expanded && shown != null) {
                var opened by remember { mutableStateOf<String?>(null) }
                CompositionLocalProvider(LocalOpenPath provides { path: String -> opened = path }) { ReportBody(shown, entry.sessionId, sessionId = entry.sessionId) }
                opened?.let { FileViewer(it, entry.sessionId, onDismiss = { opened = null }) }
            } else shown?.let { Text(remember(it) { reportPreview(it) }, maxLines = 3, overflow = TextOverflow.Ellipsis) }
            if (expanded && !loaded && error == null) LinearProgressIndicator()
            if (expanded) error?.let {
                Text(errorText(it), color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { attempt++ }) { Text(stringResource(R.string.action_retry)) }
            }
        }
        TextButton(onClick = { expanded = !expanded }) {
            Text(stringResource(if (expanded) R.string.report_less else R.string.report_more))
        }
        TextButton(enabled = !busy, onClick = onMark) {
            Text(stringResource(if (entry.unread) R.string.parity_inbox_read else R.string.parity_inbox_unread))
        }
    }
}
