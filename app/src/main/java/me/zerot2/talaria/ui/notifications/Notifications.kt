package me.zerot2.talaria.ui.notifications

import me.zerot2.talaria.ui.chats.relativeTime
import me.zerot2.talaria.chat.plainPreview
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.animation.animateContentSize
import androidx.compose.runtime.key
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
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
import me.zerot2.talaria.notify.readChatReply
import me.zerot2.talaria.gateway.GatewaySocket
import me.zerot2.talaria.management.ScheduledInbox
import me.zerot2.talaria.notify.Attention
import me.zerot2.talaria.notify.AttentionItem
import me.zerot2.talaria.notify.ChatNotifications
import me.zerot2.talaria.notify.Note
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
 * What waits for the user on one dashboard, for the bell and the shelf on the Chats tab and for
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
        // A cold start from a system notification has no shelf yet.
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

    /** Marks [items] read on the server where that can be said; a request is answered in its chat, not here. */
    fun markRead(items: List<AttentionItem>) {
        if (!isCurrent()) return
        val marked = items.filter { it.kind != NoteKind.Request && it !in acknowledged && marking.add(it) }
        if (marked.isEmpty()) return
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
    NoteKind.Reply -> R.drawable.ic_chat
    NoteKind.Room -> R.drawable.ic_group
}

@Composable
private fun NoteKind.label(): String = stringResource(
    when (this) {
        NoteKind.Request -> R.string.notify_channel_requests
        NoteKind.Report -> R.string.notify_channel_reports
        NoteKind.Reply -> R.string.notify_channel_replies
        NoteKind.Room -> R.string.groups_title
    },
)

/**
 * One row of either list: what it is about, its words and when.
 *
 * @param waiting it is unread or wants an answer: drawn in full strength; a recent one is drawn quieter
 * @param onRead marks it read, where that can be said
 */
@Composable
private fun NotificationRow(
    kind: NoteKind, title: String, text: String, owner: String, at: Long?, waiting: Boolean,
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
                val words = listOf(owner, text.ifBlank { if (kind == NoteKind.Request) about else "" }).filter { it.isNotBlank() }.joinToString(" · ")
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

/**
 * The list of notifications: what waits for the user now, as the server says it, and under it
 * what this phone was told lately.
 *
 * @param onOpen opens the chat, the room or the report in its inbox
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun NotificationsScreen(
    onPrivate: () -> Unit,
    viewModel: AttentionViewModel,
    dashboard: String,
    notes: List<Note>,
    onOpen: (kind: NoteKind, profile: String?, target: String, title: String, room: Boolean) -> Unit,
    onBack: () -> Unit,
) {
    val state = viewModel.state
    val waiting = state.attention?.items.orEmpty()
    val recent = remember(notes, dashboard, state.attention, viewModel.selected) { recentNotes(notes, dashboard, state.attention, viewModel.selected) }
    val readable = waiting.filter { it.kind != NoteKind.Request }
    Scaffold(
        topBar = {
            BackBar(stringResource(R.string.notifications_title), onBack) {
                if (readable.isNotEmpty()) {
                    // Leave room for the inbox button even with a long translation.
                    TextButton(onClick = { viewModel.markRead(readable) }, modifier = Modifier.widthIn(max = 156.dp)) {
                        Text(stringResource(R.string.notifications_mark_all))
                    }
                }
                IconButton(onClick = onPrivate) {
                    Icon(painterResource(R.drawable.ic_lock_outline), stringResource(R.string.private_inbox), Modifier.size(22.dp))
                }
            }
        },
    ) { inner ->
        PullToRefreshBox(isRefreshing = state.refreshing && state.attention != null, onRefresh = { viewModel.refresh() }, modifier = Modifier.padding(inner).fillMaxSize()) {
            // Always a list, so that pulling down reads again from an empty one too.
            LazyColumn(Modifier.fillMaxSize()) {
                if (viewModel.failed.isNotEmpty()) item(key = "retry-read") {
                    TextButton(onClick = { viewModel.markRead(viewModel.failed) }) {
                        Text(stringResource(R.string.read_failed) + " (" + viewModel.failed.size + ") · " + stringResource(R.string.action_retry))
                    }
                }
                if (state.error != null || state.attention?.partial == true) item(key = "partial") {
                    Text(
                        stringResource(R.string.notifications_partial),
                        modifier = Modifier.padding(horizontal = Spacing.large, vertical = Spacing.small),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                    )
                }
                for ((heading, rows) in sections(waiting)) {
                    item(key = "heading:$heading") { SectionHeading(stringResource(heading) + " " + rows.size) }
                    items(rows, key = { "w:${it.kind}:${it.profile}:${it.target}" }) { item ->
                        Box(Modifier.animateItem()) {
                            NotificationRow(
                                item.kind, item.title, item.text, item.owner, item.at?.let { (it * 1000).toLong() }, waiting = true,
                                onOpen = {
                                    viewModel.opening(item)
                                    onOpen(item.kind, item.profile, item.target, item.title, false)
                                },
                                onRead = if (item.kind == NoteKind.Request) null else ({ viewModel.markRead(listOf(item)) }),
                            )
                        }
                    }
                }
                if (recent.isNotEmpty()) {
                    item(key = "recent") {
                        SectionHeading(stringResource(R.string.notifications_recent)) {
                            TextButton(onClick = { viewModel.clear(recent) }) { Text(stringResource(R.string.notifications_clear_recent)) }
                        }
                    }
                    items(recent, key = { "r:${it.subject}" }) { note ->
                        NotificationRow(
                            note.kind, note.title, note.text, owner = "", at = note.at, waiting = false,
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

/** How many of what waits the shelf shows before "See all". */
internal const val SHELF_ROWS = 3

/**
 * The shelf on the Chats tab: what waits for the user and is not in the chat list itself, which
 * is reports and other bots' replies. Drawn only when there is something.
 */
@Composable
internal fun AttentionShelf(
    items: List<AttentionItem>,
    total: Int,
    onOpen: (AttentionItem) -> Unit,
    onRead: (AttentionItem) -> Unit,
    onAll: () -> Unit,
) {
    if (items.isEmpty()) return
    val groups = sections(items)
    Column(Modifier.animateContentSize()) {
        for ((heading, rows) in groups) {
            SectionHeading(stringResource(heading))
            OutlinedCard(Modifier.fillMaxWidth().padding(horizontal = Spacing.medium), colors = androidx.compose.material3.CardDefaults.outlinedCardColors(containerColor = Color.Transparent)) {
                for (item in rows.take(SHELF_ROWS)) key(item.kind, item.profile, item.target) {
                    NotificationRow(
                        item.kind, item.title, item.text, item.owner, item.at?.let { (it * 1000).toLong() }, waiting = true,
                        onOpen = { onOpen(item) }, onRead = if (item.kind == NoteKind.Request) null else ({ onRead(item) }),
                    )
                }
            }
        }
        if (total > groups.sumOf { minOf(it.second.size, SHELF_ROWS) }) {
            TextButton(onClick = onAll, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.notifications_see_all, total)) }
        }
    }
}

private fun sections(items: List<AttentionItem>): List<Pair<Int, List<AttentionItem>>> {
    val (requests, unread) = items.partition { it.kind == NoteKind.Request }
    return listOf(R.string.notifications_shelf to requests, R.string.notifications_unread to unread)
        .filter { it.second.isNotEmpty() }
}

/** [dash]'s [AttentionViewModel], kept with its list screens: the Chats tab and the list of notifications share it. */
@Composable
internal fun attentionViewModel(
    container: me.zerot2.talaria.AppContainer, dash: Dashboard, socket: () -> GatewaySocket? = { null },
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
            load = { readAttention(dash, untitled, changeSocket = it) },
            sawBot = { profile, id -> roster.readOwnChat(profile, id, null) },
            forget = { container.notificationLog.remove(it) },
            write = { item ->
                when (item.kind) {
                    NoteKind.Report -> {
                        ScheduledInbox(session, dash.socketHttp, item.profile ?: selected).mark(item.target, true)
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

/** Where a notification leads: a report to its inbox, a room to the group chat, anything else to its chat. */
internal fun attentionRoute(kind: NoteKind, profile: String?, target: String, title: String, room: Boolean): Any = when {
    kind == NoteKind.Report -> me.zerot2.talaria.ui.InboxRoute(profile, target)
    room -> me.zerot2.talaria.ui.GroupRoute(target, title)
    else -> me.zerot2.talaria.ui.TranscriptRoute(target, title, profile)
}
