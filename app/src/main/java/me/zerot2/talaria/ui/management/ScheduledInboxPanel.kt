package me.zerot2.talaria.ui.management

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.rememberLazyListState
import kotlinx.coroutines.flow.Flow
import me.zerot2.talaria.ui.components.BackBar
import me.zerot2.talaria.ui.theme.Spacing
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

/**
 * @param open the report to show at once: it is marked read, expanded and scrolled to
 * @param loadAtOnce reads the inbox when shown, without waiting to be asked
 * @param fill takes the height it is given, for a screen of its own
 * @param refreshes each element asks for the inbox to be read again: a new report came in
 * @param onListed the inbox was just read
 * @param onRead a report was just marked read
 */
@Composable
internal fun ScheduledInboxPanel(
    service: ScheduledInbox,
    dashboardHistory: suspend (String) -> String?,
    open: String? = null,
    loadAtOnce: Boolean = false,
    fill: Boolean = false,
    refreshes: Flow<Unit>? = null,
    onListed: suspend (InboxPage) -> Unit = {},
    onRead: (String) -> Unit = {},
    openChat: (String, String) -> Unit,
) = key(service) {
    var page by remember { mutableStateOf<InboxPage?>(null) }
    var limit by remember { mutableIntStateOf(50) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Exception?>(null) }
    val scope = rememberCoroutineScope()
    val list = rememberLazyListState()
    val listed by rememberUpdatedState(onListed)
    val read by rememberUpdatedState(onRead)
    suspend fun load(id: String? = null, markRead: Boolean = false) {
        if (busy) return
        busy = true
        error = null
        try {
            if (id != null) {
                service.mark(id, markRead)
                if (markRead) read(id)
            }
            page = service.list(limit).also { listed(it) }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { error = e }
        finally { busy = false }
    }
    fun refresh(id: String? = null, read: Boolean = false) {
        scope.launch { load(id, read) }
    }
    LaunchedEffect(open, loadAtOnce) {
        if (!loadAtOnce && open == null) return@LaunchedEffect
        load()
        val asked = page?.items?.distinctBy { it.sessionId }?.indexOfFirst { it.sessionId == open } ?: -1
        if (asked < 0) return@LaunchedEffect
        list.scrollToItem(asked)
    }
    LaunchedEffect(refreshes) { refreshes?.collect { load() } }
    val prefs = (LocalContext.current.applicationContext as TalariaApplication).container.preferences
    Column(if (fill) Modifier.fillMaxSize() else Modifier) {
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
            LazyColumn(if (fill) Modifier.weight(1f, fill = false) else Modifier.heightIn(max = 480.dp), state = list) {
                items(rows.distinctBy { it.sessionId }, key = { it.sessionId }) { entry ->
                    InboxReport(entry, prefs.expandedReports || entry.sessionId == open, { id -> service.report(id, dashboardHistory) }, busy,
                        onDisplayed = {
                            if (entry.sessionId == open && entry.unread && entry.running != true) refresh(entry.sessionId, true)
                        },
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

/**
 * The inbox as a screen of its own, opened from the scheduled tasks and from a report's notification.
 *
 * @param others the other profiles with unread reports, by the name to show and the count; [onOther] opens the inbox of one
 */
@Composable
internal fun ScheduledInboxScreen(others: List<Pair<String, Int>>, onOther: (Int) -> Unit, onBack: () -> Unit, panel: @Composable () -> Unit) {
    Scaffold(topBar = { BackBar(stringResource(R.string.reports_inbox), onBack) }) { inner ->
        Column(Modifier.padding(inner).padding(horizontal = Spacing.large).fillMaxSize()) {
            others.forEachIndexed { index, (name, count) ->
                TextButton(onClick = { onOther(index) }) { Text(stringResource(R.string.reports_inbox_other, name, count)) }
            }
            panel()
        }
    }
}

@Composable
private fun InboxReport(
    entry: InboxEntry, defaultExpanded: Boolean, report: suspend (String) -> String?,
    busy: Boolean, onDisplayed: () -> Unit, onOpen: () -> Unit, onMark: () -> Unit,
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
                        if (body != null || entry.preview != null) onDisplayed()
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
