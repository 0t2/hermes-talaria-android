package me.zerot2.talaria.ui.management

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.ui.res.painterResource
import me.zerot2.talaria.chat.plainPreview
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import kotlinx.coroutines.flow.first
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
 * @param open the only run to show when opened from a notification. It is expanded and marked read
 * @param loadAtOnce reads the inbox when shown, without waiting to be asked
 * @param fill takes the height it is given, for a screen of its own
 * @param refreshes each element asks for the inbox to be read again: a new report came in
 * @param onListed the inbox was just read
 * @param onRead a report was just marked read
 */
@Composable
internal fun ScheduledInboxPanel(
    service: me.zerot2.talaria.management.InboxService,
    dashboardHistory: suspend (String) -> String?,
    profile: String?,
    open: String? = null,
    loadAtOnce: Boolean = false,
    fill: Boolean = false,
    refreshes: Flow<Unit>? = null,
    onListed: suspend (InboxPage) -> Unit = {},
    onRead: (String) -> Unit = {},
    openJob: ((String) -> Unit)? = null,
    openChat: (String, String) -> Unit,
) = key(service, open) {
    var handled by rememberSaveable(open) { mutableStateOf(false) }
    var page by remember { mutableStateOf<InboxPage?>(null) }
    var limit by remember { mutableIntStateOf(if (open == null) 50 else ScheduledInbox.MAX_ITEMS) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Exception?>(null) }
    val scope = rememberCoroutineScope()
    val listed by rememberUpdatedState(onListed)
    val read by rememberUpdatedState(onRead)
    var failedMark by remember { mutableStateOf<String?>(null) }
    suspend fun load(id: String? = null, markRead: Boolean = false) {
        if (busy) return
        busy = true
        error = null
        try {
            if (id != null) {
                failedMark = id.takeIf { markRead }
                service.mark(id, markRead)
                failedMark = null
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
        if (loadAtOnce || open != null) load()
    }
    LaunchedEffect(refreshes) { refreshes?.collect { load() } }
    val prefs = (LocalContext.current.applicationContext as TalariaApplication).container.preferences
    Column(if (fill) Modifier.fillMaxSize() else Modifier) {
        if (open != null && !busy && (error != null || page?.rows(open)?.isEmpty() == true)) {
            TextButton(onClick = {
                if (open != null && failedMark == open) refresh(open, true) else refresh()
            }) { Text(stringResource(R.string.action_retry)) }
        }
        if (open == null) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.reports_expanded_by_default), Modifier.weight(1f))
                Switch(checked = prefs.expandedReports, onCheckedChange = prefs::changeReportExpansion)
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                if (fill) Text(page?.unreadCount?.let { stringResource(R.string.inbox_unread_total, it) }.orEmpty(),
                    Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                TextButton(enabled = !busy, onClick = { refresh() }) {
                    Text(stringResource(if (fill) R.string.action_refresh else R.string.parity_inbox))
                }
            }
        }
        if (busy) LinearProgressIndicator()
        error?.let { e -> Text(if (e is RpcException && e.code == -32601) stringResource(R.string.parity_inbox_unavailable)
            else errorText(e), color = MaterialTheme.colorScheme.error) }
        // The ID can be older than the last list page. Never infer read status from a missing row.
        if (open != null && (page?.rows(open)?.isEmpty() == true || (error as? RpcException)?.code == -32601)) {
            TextButton(onClick = { openChat(open, open) }) { Text(stringResource(R.string.native_open_chat)) }
            var body by remember { mutableStateOf<String?>(null) }
            var missing by remember { mutableStateOf(false) }
            LaunchedEffect(open, busy) {
                if (!busy) try {
                    body = service.report(open, dashboardHistory)
                    missing = body.isNullOrBlank()
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = e }
            }
            if (missing) Text(stringResource(R.string.report_missing))
            body?.let { text -> LazyColumn { item { ReportBody(text, open, sessionId = open) } } }
        }
        page?.let { inbox ->
            if (!fill && open == null) inbox.unreadCount?.let { Text(stringResource(R.string.inbox_unread_total, it)) }
            val rows = inbox.rows(open)
            if (rows.isEmpty() && open == null) Text(stringResource(R.string.parity_inbox_empty))
            LazyColumn(if (fill) Modifier.weight(1f, fill = false) else Modifier.heightIn(max = 480.dp),
                verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                items(rows, key = { it.sessionId }) { entry ->
                    InboxReport(entry, profile, prefs.expandedReports || entry.sessionId == open, { id -> service.report(id, dashboardHistory) }, busy = busy,
                        onLoaded = {
                            if (!handled && entry.sessionId == open && entry.unread && entry.running != true) {
                                handled = true
                                refresh(entry.sessionId, true)
                            }
                        },
                        onJob = openJob,
                        onOpen = { openChat(entry.sessionId, entry.title) },
                        onMark = { handled = true; refresh(entry.sessionId, entry.unread) })
                }
            }
            if (open == null && inbox.items.size == limit && limit < ScheduledInbox.MAX_ITEMS) TextButton(enabled = !busy, onClick = { limit += 50; refresh() }) {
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
internal fun ScheduledInboxScreen(
    owner: String?, others: List<Pair<String, Int>>, onOther: (Int) -> Unit, onBack: () -> Unit,
    onAll: (() -> Unit)?, panel: @Composable () -> Unit,
) {
    val title = stringResource(if (onAll != null) R.string.notify_channel_reports else R.string.reports_inbox)
    Scaffold(topBar = {
        BackBar(listOfNotNull(title, owner?.takeIf { it.isNotBlank() }).joinToString(" · "), onBack) {
            if (onAll != null) TextButton(onClick = onAll) { Text(stringResource(R.string.reports_inbox)) }
        }
    }) { inner ->
        Column(Modifier.padding(inner).padding(horizontal = Spacing.large).fillMaxSize()) {
            if (onAll == null && others.isNotEmpty()) Row(Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                others.forEachIndexed { index, (name, count) ->
                    AssistChip(onClick = { onOther(index) }, label = { Text(if (count > 0) stringResource(R.string.reports_inbox_other, name, count) else name) })
                }
            }
            panel()
        }
    }
}

@Composable
internal fun InboxReport(
    entry: InboxEntry, profile: String?, defaultExpanded: Boolean, report: suspend (String) -> String?,
    onLoaded: () -> Unit, busy: Boolean, onJob: ((String) -> Unit)?, onOpen: () -> Unit, onMark: () -> Unit,
    showSource: Boolean = true, avatar: (@Composable () -> Unit)? = null,
) {
    var expanded by rememberSaveable(entry.sessionId, defaultExpanded) { mutableStateOf(defaultExpanded) }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Spacing.medium), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClickLabel = stringResource(R.string.native_open_chat),
                onClick = onOpen), verticalAlignment = Alignment.CenterVertically) {
                Text(entry.title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                Icon(painterResource(R.drawable.ic_chevron_end), null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val delivered = entry.deliveredAt?.takeIf { it > 0 }?.let {
                DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date((it * 1000).toLong()))
            }
            val status = entry.running?.let { stringResource(if (it) R.string.inbox_running else R.string.inbox_finished) }
            val detail = listOfNotNull(delivered, status).joinToString(" · ")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                if (showSource) avatar?.invoke()
                if (showSource || expanded) Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Text(me.zerot2.talaria.management.reportProfileLabel(profile),
                        Modifier.padding(horizontal = 6.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall)
                }
                if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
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
                val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
                LaunchedEffect(loaded, expanded, lifecycle) {
                    if (expanded && loaded && !body.isNullOrBlank()) {
                        lifecycle.currentStateFlow.first { it == androidx.lifecycle.Lifecycle.State.RESUMED }
                        onLoaded()
                    }
                }
                val full = body
                val shown = full ?: entry.preview
                if (expanded && shown != null) {
                    var opened by remember { mutableStateOf<String?>(null) }
                    CompositionLocalProvider(LocalOpenPath provides { path: String -> opened = path }) { ReportBody(shown, entry.sessionId, sessionId = entry.sessionId) }
                    opened?.let { FileViewer(it, entry.sessionId, onDismiss = { opened = null }) }
                } else shown?.let { Text(remember(it) { plainPreview(reportPreview(it)) }, maxLines = 3, overflow = TextOverflow.Ellipsis) }
                if (expanded && !loaded && error == null) LinearProgressIndicator()
                if (expanded) error?.let {
                    Text(errorText(it), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { attempt++ }) { Text(stringResource(R.string.action_retry)) }
                }
            }
            FlowRow {
                TextButton(onClick = { expanded = !expanded }) {
                    Text(stringResource(if (expanded) R.string.report_less else R.string.report_more))
                }
                if (expanded && onJob != null && !entry.jobId.isNullOrBlank()) {
                    TextButton(onClick = { onJob(entry.jobId) }) { Text(stringResource(R.string.cron_title)) }
                }
                TextButton(enabled = !busy, onClick = onMark) {
                    Text(stringResource(if (entry.unread) R.string.parity_inbox_read else R.string.parity_inbox_unread))
                }
            }
        }
    }
}
