package me.zerot2.talaria.ui.notifications

import me.zerot2.talaria.ui.chats.relativeTime
import me.zerot2.talaria.chat.plainPreview
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.runtime.key
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberUpdatedState
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.notify.collectInbox
import me.zerot2.talaria.notify.readChatReply
import me.zerot2.talaria.gateway.GatewaySocket
import me.zerot2.talaria.management.ScheduledInbox
import me.zerot2.talaria.notify.Attention
import me.zerot2.talaria.notify.AttentionItem
import me.zerot2.talaria.notify.ChatNotifications
import me.zerot2.talaria.notify.Note
import me.zerot2.talaria.notify.NO_CHAT
import me.zerot2.talaria.notify.NoteKind
import me.zerot2.talaria.notify.isAttentionFailure
import me.zerot2.talaria.notify.withCredentials
import me.zerot2.talaria.notify.readAttention
import me.zerot2.talaria.ui.components.BackBar
import me.zerot2.talaria.ui.components.EmptyState
import me.zerot2.talaria.ui.theme.Spacing

/**
 * @param attention what waits for the user, as last read; null until the first read ends
 * @param error the last read failed altogether: [attention] is the one before it
 */
internal data class AttentionState(val attention: Attention? = null, val refreshing: Boolean = false, val error: Throwable? = null)

/**
 * What waits for the user on one dashboard, for the bell on the Chats tab and for
 * the list of notifications. Kept with the dashboard's list screens, so both show one reading.
 */
internal class AttentionViewModel(
    val selected: String?,
    private val isCurrent: () -> Boolean,
    private val load: suspend (GatewaySocket?) -> Attention,
    private val write: suspend (AttentionItem) -> Unit,
    private val sawBot: (String, String) -> Unit,
    private val forget: (Set<String>) -> Unit,
    credentials: me.zerot2.talaria.notify.CredentialRequests? = null,
    private val account: String = "",
    private val credentialLabel: String = "",
    private val collect: suspend (String, String?, Boolean) -> List<AttentionItem> = { _, _, _ -> emptyList() },
) : ViewModel() {
    private var server by mutableStateOf(AttentionState())
    private var targets by mutableStateOf(emptyList<me.zerot2.talaria.notify.CredentialTarget>())
    val state: AttentionState get() = if (targets.isEmpty()) server else server.copy(
        attention = (server.attention ?: Attention()).withCredentials(targets, account, selected, credentialLabel)
    )

    init {
        credentials?.let { source ->
            viewModelScope.launch {
                source.pending.collect { targets = it.values.toList() }
            }
        }
    }

    private var reading: Job? = null
    private val marking = mutableSetOf<AttentionItem>()
    // Keep successful reads only while Hermes is still returning that exact unread version.
    private val acknowledged = mutableSetOf<AttentionItem>()
    private var queued: AttentionItem? = null

    fun opening(item: AttentionItem) {
        queued = item.takeIf { it.kind == NoteKind.Reply }
    }

    /** History is visible. A slow refresh must not tie the read to the lifetime of the transcript. */
    fun opened(id: String, profile: String?, alreadyRead: Boolean = false) {
        if (!isCurrent()) return
        val fallback = queued?.takeIf { it.target == id && (it.profile ?: selected) == profile }
        if (fallback != null) queued = null
        if (state.attention != null || fallback != null) {
            readVisible(id, profile, fallback, alreadyRead)
            return
        }
        // A cold start from a system notification has no loaded notification list yet.
        refresh()
        viewModelScope.launch {
            reading?.join()
            if (isCurrent()) readVisible(id, profile, null, alreadyRead)
        }
    }

    private fun readVisible(id: String, profile: String?, fallback: AttentionItem?, alreadyRead: Boolean) {
        val current = state.attention ?: Attention()
        if (current.items.any { it.target == id && (it.profile ?: selected) == profile && it.kind == NoteKind.Request }) return
        val reply = current.replyFor(id, profile, selected) ?: fallback
        if (reply != null && !alreadyRead) {
            markRead(listOf(reply))
            return
        }
        if (reply != null) {
            // The transcript already wrote the mark. Hide the same revision during late refreshes.
            acknowledged.add(reply)
            failed = failed - reply
            server.attention?.let { server = server.copy(attention = it.copy(items = it.items - reply)) }
        }
        if (profile != null) sawBot(profile, id)
    }

    /** A returning screen must not reuse a read started before a report was opened. */
    fun refresh(changeSocket: GatewaySocket? = null, restart: Boolean = false) {
        if (marking.isNotEmpty()) return
        if (restart) reading?.cancel() else if (reading?.isActive == true) return
        server = server.copy(refreshing = true)
        reading = viewModelScope.launch {
            server = try {
                val result = load(changeSocket)
                if (!result.partial && acknowledged.isNotEmpty()) acknowledged.retainAll(result.items.toSet())
                AttentionState(result.copy(items = result.items.filterNot { it in marking || it in acknowledged }))
            } catch (e: Exception) {
                // A damaged chat store or an answer Hermes does not send is shown as any failed read is.
                if (!isAttentionFailure(e)) throw e
                server.copy(refreshing = false, error = e)
            }
        }
    }

    var failed by mutableStateOf<List<AttentionItem>>(emptyList())
        private set

    private var preparing by mutableStateOf(false)
    private var writing by mutableStateOf(false)
    val busy get() = preparing || writing
    var revision by mutableStateOf(0)
        private set
    var batchMessage by mutableStateOf<Int?>(null)
    var pending by mutableStateOf<List<AttentionItem>?>(null)
    var pendingLabel by mutableStateOf("")
    fun prepare(own: String, filter: String?, reportsOnly: Boolean, label: String) {
        if (busy || !isCurrent()) return
        preparing = true
        batchMessage = null
        viewModelScope.launch {
            try {
                val items = collect(own, filter, reportsOnly)
                if (!isCurrent()) return@launch
                val readable = Attention(items).withCredentials(targets, account, selected, credentialLabel)
                    .items.filterNot { it.kind == NoteKind.Request }
                if (readable.isEmpty()) batchMessage = R.string.inbox_none
                else {
                    pendingLabel = label
                    pending = readable
                }
            } catch (e: Exception) {
                if (!isAttentionFailure(e)) throw e
                batchMessage = R.string.read_failed
            } finally { preparing = false }
        }
    }

    /** Marks [items] read on the server where that can be said; a request is answered in its chat, not here. */
    fun markRead(items: List<AttentionItem>) {
        if (!isCurrent()) return
        val marked = Attention(items).withCredentials(targets, account, selected, credentialLabel)
            .items.filter { it.kind != NoteKind.Request && it !in acknowledged && marking.add(it) }
        if (marked.isEmpty()) return
        writing = true
        batchMessage = null
        failed = failed - marked.toSet()
        // Gone from the list at once; the next read says what the server made of it.
        server.attention?.let { now -> server = server.copy(attention = now.copy(items = now.items - marked.toSet())) }
        viewModelScope.launch {
            val failures = mutableListOf<AttentionItem>()
            for (item in marked) {
                if (!isCurrent()) break
                try {
                    write(item)
                    if (item.kind == NoteKind.Reply) acknowledged.add(item)
                } catch (e: Exception) {
                    if (!isAttentionFailure(e)) throw e
                    failures += item
                }
            }
            // A refresh that started before PATCH completed may still carry the old unread flag.
            reading?.join()
            marking.removeAll(marked.toSet())
            writing = marking.isNotEmpty()
            revision++
            if (!isCurrent()) return@launch
            failed = (failed + failures).distinct()
            if (failures.isNotEmpty()) server.attention?.let { now ->
                val restored = (now.items + failures).distinctBy { Triple(it.profile, it.target, it.kind == NoteKind.Report) }
                server = server.copy(attention = now.copy(items = restored))
            }
            refresh()
        }
    }

    /** Forgets the recent notifications of this dashboard that are shown: [notes]. */
    fun clear(notes: List<Note>) = forget(notes.mapTo(HashSet()) { it.subject })
}

/** The notes of [dashboard] that say nothing [attention] does not say already, newest first. */
internal fun recentNotes(notes: List<Note>, dashboard: String, attention: Attention?, selected: String? = null): List<Note> {
    val waiting = attention?.items.orEmpty().mapTo(HashSet()) { it.subject(dashboard, selected) }
    return notes.filter { it.dashboard == dashboard && it.subject !in waiting }
}

@DrawableRes
private fun NoteKind.icon(): Int = when (this) {
    NoteKind.Request -> R.drawable.ic_bell
    NoteKind.Report -> R.drawable.ic_schedule
    NoteKind.Reply, NoteKind.Message -> R.drawable.ic_chat
    NoteKind.Room -> R.drawable.ic_group
}

@Composable
private fun NoteKind.label(): String = stringResource(
    when (this) {
        NoteKind.Request -> R.string.notify_channel_requests
        NoteKind.Report -> R.string.notify_channel_reports
        NoteKind.Reply -> R.string.notify_channel_replies
        NoteKind.Room -> R.string.groups_title
        NoteKind.Message -> R.string.notify_message
    },
)

/**
 * One row of either list: what it is about, its words and when.
 *
 * @param waiting it is unread or wants an answer: drawn in full strength; a recent one is drawn quieter
 * @param onRead marks it read, where that can be said
 */
@Composable
internal fun NotificationRow(
    kind: NoteKind, title: String, text: String, owner: String, at: Long?, waiting: Boolean, profile: String?,
    onOpen: () -> Unit, onRead: (() -> Unit)? = null,
) {
    val scheme = MaterialTheme.colorScheme
    val about = kind.label()
    ReadGesture(onRead, onOpen) { action ->
        Row(
            action.fillMaxWidth().padding(horizontal = Spacing.large, vertical = Spacing.small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(36.dp).background(
                    when {
                        !waiting -> scheme.surfaceContainerHigh
                        kind == NoteKind.Request -> scheme.tertiaryContainer
                        else -> scheme.secondaryContainer
                    },
                    CircleShape,
                ).semantics { contentDescription = about },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(kind.icon()), contentDescription = null, modifier = Modifier.size(20.dp),
                    tint = when {
                        !waiting -> scheme.onSurfaceVariant
                        kind == NoteKind.Request -> scheme.onTertiaryContainer
                        else -> scheme.onSecondaryContainer
                    },
                )
            }
            Column(Modifier.weight(1f).padding(start = Spacing.medium)) {
                Text(
                    title, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (waiting) FontWeight.SemiBold else null,
                    color = if (waiting) scheme.onSurface else scheme.onSurfaceVariant,
                )
                // A request without words of its own still says what it is.
                val source = if (kind == NoteKind.Report) me.zerot2.talaria.management.reportProfileLabel(profile) else owner
                val words = listOf(source, text.ifBlank { if (kind == NoteKind.Request) about else "" }).filter { it.isNotBlank() }.joinToString(" · ")
                if (words.isNotEmpty()) {
                    Text(words.replace('\n', ' '), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                }
            }
            if (at != null && at > 0) {
                Text(relativeTime(at / 1000.0), modifier = Modifier.padding(start = Spacing.small), style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
            }
            if (waiting && kind == NoteKind.Request) {
                Text(stringResource(R.string.notifications_review) + " ›", Modifier.padding(start = Spacing.small),
                    style = MaterialTheme.typography.labelLarge, color = scheme.primary)
            }
            if (onRead != null) {
                IconButton(onClick = onRead) { Icon(painterResource(R.drawable.ic_check), stringResource(R.string.notify_action_read)) }
            }
        }
    }
}

@Composable
private fun SectionHeading(text: String, action: (@Composable () -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().padding(start = Spacing.large, end = Spacing.small), verticalAlignment = Alignment.CenterVertically) {
        Text(
            text, modifier = Modifier.weight(1f).padding(top = Spacing.large, bottom = Spacing.extraSmall).semantics { heading() },
            style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
        )
        action?.invoke()
    }
}

internal fun inboxDay(at: Long?, today: LocalDate = LocalDate.now()): Int =
    when (at?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDate() }) {
        today -> R.string.chats_today
        today.minusDays(1) -> R.string.inbox_yesterday
        else -> R.string.inbox_earlier
    }

internal const val INBOX_TAB = "inboxTab"

// Navigation resolves the enum by its serialized class name when building the graph.
@androidx.annotation.Keep
internal enum class InboxTab(val label: Int) {
    Overview(R.string.inbox_overview), Reports(R.string.inbox_reports), Recent(R.string.inbox_recent)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NotificationsScreen(
    onPrivate: () -> Unit,
    viewModel: AttentionViewModel,
    dashboard: String,
    notes: List<Note>,
    tab: InboxTab,
    onTab: (InboxTab) -> Unit,
    own: String,
    profiles: List<String>,
    initialFilter: String?,
    reports: @Composable (String?, (String?) -> Unit, Int) -> Unit,
    onOpen: (kind: NoteKind, profile: String?, target: String, title: String, room: Boolean) -> Unit,
    onBack: () -> Unit,
) {
    val saved = rememberSaveableStateHolder()
    var overviewFilter by rememberSaveable { mutableStateOf<String?>(null) }
    var reportFilter by rememberSaveable { mutableStateOf(initialFilter) }
    val filter = if (tab == InboxTab.Reports) reportFilter else overviewFilter
    val recent = recentNotes(notes, dashboard, viewModel.state.attention, viewModel.selected).filter { !it.room || it.roomSeen }
    var clear by remember { mutableStateOf<List<Note>?>(null) }
    var menu by remember { mutableStateOf(false) }
    var choosing by remember { mutableStateOf(false) }
    val label = if (filter == null) stringResource(R.string.notifications_mark_all)
        else stringResource(R.string.inbox_bot_read, "@$filter")
    val pending = viewModel.pending
    val clearing = clear
    if (pending != null || clearing != null) {
        fun dismiss() { viewModel.pending = null; clear = null }
        AlertDialog(onDismissRequest = { dismiss() },
            title = { Text(if (pending != null) viewModel.pendingLabel else stringResource(R.string.notifications_clear_recent)) },
            text = { Text(if (pending != null) stringResource(R.string.inbox_batch_confirm, pending.size)
                else stringResource(R.string.inbox_clear_confirm)) },
            dismissButton = { TextButton(onClick = { dismiss() }) { Text(stringResource(R.string.action_cancel)) } },
            confirmButton = { TextButton(onClick = {
                dismiss()
                if (pending != null) viewModel.markRead(pending) else clearing?.let(viewModel::clear)
            }) { Text(stringResource(R.string.action_ok)) } })
    }
    LaunchedEffect(tab, filter) { viewModel.batchMessage = null }
    Scaffold(topBar = {
        Column {
            BackBar(stringResource(R.string.tab_inbox), onBack) {
                TextButton(onClick = onPrivate) {
                    Icon(painterResource(R.drawable.ic_lock_outline), stringResource(R.string.private_inbox), Modifier.size(20.dp))
                    Text(stringResource(R.string.inbox_private))
                }
                Box {
                    IconButton(enabled = !viewModel.busy, onClick = { menu = true }) {
                        Icon(painterResource(R.drawable.ic_more), stringResource(R.string.action_more))
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        if (tab != InboxTab.Recent) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.inbox_filter)) },
                                leadingIcon = { Icon(painterResource(R.drawable.ic_expand), null) },
                                onClick = { menu = false; choosing = true })
                            HorizontalDivider()
                            DropdownMenuItem(text = { Text(label) },
                                leadingIcon = { Icon(painterResource(R.drawable.ic_check), null) },
                                onClick = { menu = false; viewModel.prepare(own, filter, tab == InboxTab.Reports, label) })
                        } else {
                            DropdownMenuItem(text = { Text(stringResource(R.string.notifications_clear_recent)) },
                                enabled = recent.isNotEmpty(), onClick = { menu = false; clear = recent })
                        }
                    }
                    DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
                        (listOf(null) + profiles).forEach { name ->
                            DropdownMenuItem(text = { Text(name?.let { "@$it" } ?: stringResource(R.string.inbox_all_bots)) },
                                onClick = {
                                    choosing = false
                                    if (tab == InboxTab.Reports) reportFilter = name else overviewFilter = name
                                })
                        }
                    }
                }
            }
            SecondaryTabRow(selectedTabIndex = tab.ordinal) {
                InboxTab.entries.forEach { page ->
                    Tab(selected = page == tab, onClick = { onTab(page) }, text = { Text(stringResource(page.label)) })
                }
            }
            if (viewModel.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            viewModel.batchMessage?.let { Text(stringResource(it), Modifier.padding(Spacing.small)) }
            if (viewModel.failed.isNotEmpty()) {
                TextButton(enabled = !viewModel.busy, onClick = { viewModel.markRead(viewModel.failed) }) {
                    Text(stringResource(R.string.read_failed) + " (" + viewModel.failed.size + ") · " + stringResource(R.string.action_retry))
                }
            }
        }
    }) { inner ->
        Box(Modifier.padding(inner)) {
            saved.SaveableStateProvider(tab.name) {
                if (tab == InboxTab.Reports) reports(reportFilter, { reportFilter = it }, viewModel.revision)
                else AttentionList(viewModel, dashboard, notes, own, tab == InboxTab.Recent, overviewFilter, { choosing = true }, onOpen)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AttentionList(
    viewModel: AttentionViewModel, dashboard: String, notes: List<Note>, own: String, history: Boolean,
    filter: String?, choose: () -> Unit,
    onOpen: (NoteKind, String?, String, String, Boolean) -> Unit,
) {
    val state = viewModel.state
    val all = state.attention?.items.orEmpty()
    fun profile(item: AttentionItem) = (item.profile ?: if (item.kind == NoteKind.Report) own else viewModel.selected).orEmpty().ifEmpty { own }
    val waiting = if (history) emptyList() else all.filter { filter == null || profile(it) == filter }
    val recent = recentNotes(notes, dashboard, state.attention, viewModel.selected)
        .filter { if (history) !it.room || it.roomSeen else it.room && !it.roomSeen && filter == null }
    Column {
        if (history) {
            Text(stringResource(R.string.inbox_retention), Modifier.padding(Spacing.small), style = MaterialTheme.typography.bodySmall)
        } else {
            TextButton(onClick = choose, modifier = Modifier.padding(horizontal = Spacing.small)) {
                Text(filter?.let { "@$it" } ?: stringResource(R.string.inbox_all_bots), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(painterResource(R.drawable.ic_expand), null)
            }
        }
        PullToRefreshBox(isRefreshing = state.refreshing && state.attention != null, onRefresh = { viewModel.refresh() }, modifier = Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize()) {
                if (state.error != null || state.attention?.partial == true) item(key = "partial") {
                    Text(
                        stringResource(R.string.notifications_partial) + state.attention?.unavailable.orEmpty().joinToString("") { " @$it" },
                        modifier = Modifier.padding(horizontal = Spacing.large, vertical = Spacing.small),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                    )
                }
                if (state.error != null || state.attention?.partial == true) item(key = "refresh") {
                    TextButton(onClick = { viewModel.refresh() }) { Text(stringResource(R.string.action_retry)) }
                }
                for ((heading, rows) in sections(waiting)) {
                    item(key = "heading:$heading") { SectionHeading(stringResource(heading) + " " + rows.size) }
                    items(rows, key = { "w:${it.kind}:${it.profile}:${it.target}" }) { item ->
                        Box(Modifier.animateItem()) {
                            NotificationRow(
                                item.kind, item.title, item.text, item.owner, item.at?.let { (it * 1000).toLong() }, waiting = true, profile = item.profile,
                                onOpen = {
                                    viewModel.opening(item)
                                    onOpen(item.kind, item.profile, item.target, item.title, false)
                                },
                                onRead = if (item.kind == NoteKind.Request) null else ({ viewModel.markRead(listOf(item)) }),
                            )
                        }
                    }
                }
                val groups = recent.groupBy { if (history) inboxDay(it.at) else R.string.inbox_rooms }
                for ((label, group) in groups) {
                    item(key = "recent:$label") { SectionHeading(stringResource(label)) }
                    items(group, key = { "r:${it.subject}" }) { note ->
                        NotificationRow(
                            note.kind, note.title, note.text, owner = note.profile.takeIf { it.isNotBlank() }?.let { "@$it" }.orEmpty(), at = note.at, waiting = false, profile = note.profile,
                            onOpen = { onOpen(note.kind, noteProfile(note), note.target, note.title, note.room) },
                        )
                    }
                }
                if (waiting.isEmpty() && recent.isEmpty() && state.attention != null) item(key = "empty") {
                    EmptyState(stringResource(R.string.notifications_empty), Modifier.fillParentMaxSize(), icon = R.drawable.ic_bell_outline)
                }
            }
        }
    }
}

/** The bell at the top of the Chats tab, with how many things wait for the user. */
@Composable
internal fun NotificationBell(count: Int, hasRequests: Boolean, onClick: () -> Unit) {
    val label = if (count > 0) LocalResources.current.getQuantityString(R.plurals.notify_summary, count, count) else stringResource(R.string.notifications_title)
    IconButton(onClick = onClick, modifier = Modifier.semantics { contentDescription = label }) {
        BadgedBox(badge = { if (count > 0) Badge(containerColor = if (hasRequests) MaterialTheme.colorScheme.error else Color(0xFFA34312), contentColor = Color.White) { Text(if (count > 99) "99+" else count.toString()) } }) {
            Icon(painterResource(if (count > 0) R.drawable.ic_bell else R.drawable.ic_bell_outline), contentDescription = null)
        }
    }
}

private fun sections(items: List<AttentionItem>): List<Pair<Int, List<AttentionItem>>> {
    val (requests, unread) = items.partition { it.kind == NoteKind.Request }
    return listOf(R.string.notifications_shelf to requests, R.string.notifications_unread to unread.sortedByDescending { it.at })
        .filter { it.second.isNotEmpty() }
}

/** [dash]'s [AttentionViewModel], kept with its list screens: the Chats tab and the list of notifications share it. */
@Composable
internal fun attentionViewModel(
    container: me.zerot2.talaria.AppContainer, dash: Dashboard, watch: Boolean = true, socket: () -> GatewaySocket? = { null },
): AttentionViewModel {
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext as android.app.Application
    val untitled = stringResource(R.string.chat_untitled)
    val roster = me.zerot2.talaria.ui.navigation.rosterViewModel(dash)
    val model = androidx.lifecycle.viewmodel.compose.viewModel(
        me.zerot2.talaria.ui.navigation.keptOwner(dash),
        key = "attention:${dash.id}:${dash.session.dataScope}",
    ) {
        val session = dash.session
        val selected = session.profile
        val scope = session.dataScope
        AttentionViewModel(
            selected = selected,
            credentials = session.credentialRequests,
            account = session.accountScope,
            credentialLabel = context.getString(R.string.credentials_pending),
            isCurrent = { session.dataScope == scope },
            collect = { own, filter, reports -> dash.collectInbox(own, filter, reports) },
            load = { readAttention(dash, untitled, changeSocket = it) },
            sawBot = { profile, id -> roster.readOwnChat(profile, id, null) },
            forget = { container.notificationLog.remove(it) },
            write = { item ->
                when (item.kind) {
                    NoteKind.Report -> {
                        ScheduledInbox(session, dash.socketHttp, item.profile).mark(item.target, true)
                        ChatNotifications.cancelReports(context, dash.id, item.profile, setOf(item.target))
                    }
                    else -> {
                        val whose = item.profile ?: selected
                        // A bot's hidden chat is counted from the roster, even when Hermes
                        // has no unread row for it. Advance that local mark independently.
                        if (whose != null && item.ownChat) roster.readOwnChat(whose, item.target, item.at, knownOwn = true)
                        dash.readChatReply(item.target, whose)
                        if (whose != null && !item.ownChat) roster.readOwnChat(whose, item.target, item.at)
                        ChatNotifications.cancel(context, dash.id, item.target, whose.orEmpty())
                    }
                }
            },
        )
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    if (!watch) return model
    val currentSocket by rememberUpdatedState(socket)
    // All entrances use the same server count. Refresh promptly on local deliveries,
    // and while visible check for changes made on another device too.
    LaunchedEffect(model, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            launch {
                combine(dash.reports.unread, container.notificationLog.notes) { _, _ -> Unit }
                    .drop(1).collect { model.refresh(currentSocket()) }
            }
            model.refresh(currentSocket(), restart = true)
            while (isActive) {
                delay(30_000)
                model.refresh(currentSocket())
            }
        }
    }
    return model
}

/**
 * The profile a note's notification opened its chat or inbox with, for the list to open the same
 * one. A chat's note names its profile, the dashboard's own as an empty name: that stays the
 * dashboard's own, whichever profile is in use by now. A report's note with no name is of the
 * dashboard's own inbox, as its notification is.
 */
internal fun noteProfile(note: Note): String? = if (note.kind == NoteKind.Report) note.profile.ifEmpty { null } else note.profile

/** Where a notification leads: a report to its inbox, a room to the group chat, anything else to its chat. Null for a message that is in no chat. */
internal fun attentionRoute(kind: NoteKind, profile: String?, target: String, title: String, room: Boolean): Any? = when {
    kind == NoteKind.Message && target.startsWith(NO_CHAT) -> null
    kind == NoteKind.Report -> me.zerot2.talaria.ui.InboxRoute(profile, target)
    room -> me.zerot2.talaria.ui.GroupRoute(target, title)
    else -> me.zerot2.talaria.ui.TranscriptRoute(target, title, profile)
}
