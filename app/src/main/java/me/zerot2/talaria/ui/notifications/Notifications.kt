package me.zerot2.talaria.ui.notifications

import me.zerot2.talaria.ui.chats.relativeTime
import me.zerot2.talaria.chat.plainPreview
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.notify.readChatReply
import me.zerot2.talaria.gateway.GatewaySocket
import me.zerot2.talaria.management.ScheduledInbox
import me.zerot2.talaria.notify.Attention
import me.zerot2.talaria.notify.AttentionItem
import me.zerot2.talaria.notify.BOTS_SEEN_KEY
import me.zerot2.talaria.notify.ChatNotifications
import me.zerot2.talaria.notify.Note
import me.zerot2.talaria.notify.NoteKind
import me.zerot2.talaria.notify.NotificationLog
import me.zerot2.talaria.notify.isAttentionFailure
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
    private val context: android.app.Application,
    private val dash: Dashboard,
    private val log: NotificationLog,
    private val untitled: String,
) : ViewModel() {
    var state by mutableStateOf(AttentionState())
        private set

    private var reading: Job? = null

    private var marking = 0

    /** A returning screen must not reuse a read started before a report was opened. */
    fun refresh(changeSocket: GatewaySocket? = null, restart: Boolean = false) {
        if (marking > 0) return
        if (restart) reading?.cancel() else if (reading?.isActive == true) return
        state = state.copy(refreshing = true)
        reading = viewModelScope.launch {
            state = try {
                AttentionState(readAttention(dash, untitled, changeSocket = changeSocket))
            } catch (e: Exception) {
                // A damaged chat store or an answer Hermes does not send is shown as any failed read is.
                if (!isAttentionFailure(e)) throw e
                state.copy(refreshing = false, error = e)
            }
        }
    }

    val selected get() = dash.session.profile
    var failed by mutableStateOf<List<AttentionItem>>(emptyList())
        private set

    /** Marks [items] read on the server where that can be said; a request is answered in its chat, not here. */
    fun markRead(items: List<AttentionItem>) {
        val marked = items.filter { it.kind != NoteKind.Request }
        if (marked.isEmpty()) return
        // Stop an earlier response from reinstating the old badge while writes are in flight.
        reading?.cancel()
        val keys = marked.map { it.subject(dash.id, selected) }.toSet()
        failed = failed.filterNot { it.subject(dash.id, selected) in keys }
        marking++
        state.attention?.let { now ->
            state = state.copy(refreshing = false, attention = now.copy(items = now.items - marked.toSet()))
        }
        viewModelScope.launch {
            try {
                markOnServer(marked)
            } finally {
                marking--
                if (marking == 0) refresh()
            }
        }
    }

    private suspend fun markOnServer(marked: List<AttentionItem>) {
        val session = dash.session
        val selected = session.profile
        for (item in marked) {
            try {
                when (item.kind) {
                    NoteKind.Report -> {
                        ScheduledInbox(session, dash.socketHttp, item.profile).mark(item.target, true)
                        ChatNotifications.cancelReports(context, dash.id, item.profile, setOf(item.target))
                    }
                    else -> {
                        val whose = item.profile ?: selected
                        dash.readChatReply(item.target, whose)
                        if (item.fixed && item.profile != null && item.at != null) {
                            // A bot's own chat is unread by what the Bots tab last saw of it.
                            val marks = MapSerializer(String.serializer(), Double.serializer())
                            val seen = dash.cache.read(session.dataScope, BOTS_SEEN_KEY, marks).orEmpty()
                            dash.cache.write(session.dataScope, BOTS_SEEN_KEY, marks, seen + (item.profile to maxOf(item.at, seen[item.profile] ?: 0.0)))
                        }
                        ChatNotifications.cancel(context, dash.id, item.target, whose.orEmpty())
                    }
                }
            } catch (error: Exception) {
                if (!isAttentionFailure(error)) throw error
                failed = failed + item
                state.attention?.let { now ->
                    state = state.copy(attention = now.copy(items = (now.items + item).distinctBy { it.subject(dash.id, selected) }))
                }
            }
        }
    }

    /** Forgets the recent notifications of this dashboard that are shown: [notes]. */
    fun clear(notes: List<Note>) = log.remove(notes.mapTo(HashSet()) { it.subject })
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
    Row(
        Modifier.fillMaxWidth().clickable {
            onOpen()
        }.padding(horizontal = Spacing.large, vertical = Spacing.small),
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
            val words = listOf(owner, plainPreview(text).ifBlank { if (kind == NoteKind.Request) about else "" }).filter { it.isNotBlank() }.joinToString(" · ")
            if (words.isNotEmpty()) {
                Text(words.replace('\n', ' '), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
            }
        }
        if (at != null && at > 0) {
            Text(relativeTime(at / 1000.0), modifier = Modifier.padding(start = Spacing.small), style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
        }
        if (onRead != null) {
            IconButton(onClick = onRead) { Icon(painterResource(R.drawable.ic_check), stringResource(R.string.notify_action_read)) }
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
                if (waiting.isNotEmpty()) {
                    item(key = "unread") {
                        val counts = waiting.groupingBy { it.kind }.eachCount()
                        SectionHeading(counts.map { (kind, count) -> kind.label() + " " + count }.joinToString(" · "))
                    }
                    items(waiting, key = { "w:${it.kind}:${it.profile}:${it.target}" }) { item ->
                        NotificationRow(
                            item.kind, item.title, item.text, item.owner, item.at?.let { (it * 1000).toLong() }, waiting = true,
                            onOpen = { onOpen(item.kind, item.profile, item.target, item.title, false) },
                            onRead = if (item.kind == NoteKind.Request) null else ({ viewModel.markRead(listOf(item)) }),
                        )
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
internal fun NotificationBell(count: Int, onClick: () -> Unit) {
    val label = if (count > 0) LocalResources.current.getQuantityString(R.plurals.notify_summary, count, count) else stringResource(R.string.notifications_title)
    IconButton(onClick = onClick, modifier = Modifier.semantics { contentDescription = label }) {
        BadgedBox(badge = { if (count > 0) Badge { Text(if (count > 99) "99+" else count.toString()) } }) {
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
    Column {
        SectionHeading(stringResource(R.string.notifications_shelf))
        OutlinedCard(Modifier.fillMaxWidth().padding(horizontal = Spacing.medium), colors = androidx.compose.material3.CardDefaults.outlinedCardColors(containerColor = Color.Transparent)) {
            for (item in items.take(SHELF_ROWS)) {
                NotificationRow(
                    item.kind, item.title, item.text, item.owner, item.at?.let { (it * 1000).toLong() }, waiting = true,
                    onOpen = { onOpen(item) }, onRead = if (item.kind == NoteKind.Request) null else ({ onRead(item) }),
                )
            }
            if (total > minOf(items.size, SHELF_ROWS)) {
                TextButton(onClick = onAll, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.notifications_see_all, total)) }
            }
        }
    }
}

/** [dash]'s [AttentionViewModel], kept with its list screens: the Chats tab and the list of notifications share it. */
@Composable
internal fun attentionViewModel(
    container: me.zerot2.talaria.AppContainer, dash: Dashboard, socket: () -> GatewaySocket? = { null },
): AttentionViewModel {
    val context = androidx.compose.ui.platform.LocalContext.current.applicationContext as android.app.Application
    val untitled = stringResource(R.string.chat_untitled)
    val model = androidx.lifecycle.viewmodel.compose.viewModel(
        me.zerot2.talaria.ui.navigation.keptOwner(dash),
        key = "attention:${dash.id}:${dash.session.dataScope}",
    ) { AttentionViewModel(context, dash, container.notificationLog, untitled) }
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
