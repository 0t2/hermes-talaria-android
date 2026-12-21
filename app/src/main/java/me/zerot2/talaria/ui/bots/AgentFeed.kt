package me.zerot2.talaria.ui.bots

import androidx.compose.foundation.combinedClickable
import me.zerot2.talaria.ui.chats.ChatActionMenu
import me.zerot2.talaria.ui.chats.ChatListActions
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.notify.readChatReply
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import me.zerot2.talaria.net.HermesJson
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.painterResource
import me.zerot2.talaria.ui.chats.SearchDestination
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.bots.Bot
import me.zerot2.talaria.bots.BOT_CHAT_TITLE
import me.zerot2.talaria.chat.*
import me.zerot2.talaria.ui.chats.ChatFilter
import me.zerot2.talaria.ui.chats.ChatSources
import me.zerot2.talaria.ui.chats.chatListOrder
import me.zerot2.talaria.ui.chats.chatTitle
import me.zerot2.talaria.ui.chats.relativeTime
import me.zerot2.talaria.ui.components.BotAvatar
import me.zerot2.talaria.ui.navigation.combinedRead

internal data class Topic(val bot: Bot, val row: SessionRow, val activity: ChatActivity? = null, val fixed: Boolean = false, val project: String? = null)

internal val topicOrder = compareBy<Topic, SessionRow>(chatListOrder) { it.row }
    .thenBy { if (it.row.pinned) it.bot.profile else "" }

/** Includes pinned topics and the fixed chat, even when the agent is folded or filtered. */
internal fun agentActivityTimes(bots: List<Bot>, topics: List<Topic>): Map<String, Double> {
    val newest = bots.associateTo(mutableMapOf()) { bot ->
        val fixed = bot.chat?.takeIf { it.messageCount > 0 }
        bot.profile to maxOf(fixed?.lastActive ?: 0.0, fixed?.startedAt ?: 0.0)
    }
    for ((bot, row) in topics) {
        newest[bot.profile] = maxOf(newest[bot.profile] ?: 0.0, row.lastActive ?: row.startedAt)
    }
    return newest
}

// A chat pin changes only the chat list. Only a bot pin moves the agent into the pinned section.
internal fun agentsByActivity(bots: List<Bot>, newest: Map<String, Double>): List<Bot> {
    return bots.sortedWith(compareByDescending<Bot> { it.pinned }
        .thenByDescending { newest[it.profile] ?: 0.0 }
        .thenBy { it.title.lowercase() }
        .thenBy { it.profile })
}

internal val Topic.unreadReply: Boolean get() = row.unread && activity == null
internal val Topic.waiting: Boolean get() = activity == ChatActivity.Waiting || activity == ChatActivity.NeedsApproval

internal fun topicRows(bot: Bot, rows: List<SessionRow>): List<SessionRow> =
    rows.filter { !it.archived && it.title != BOT_CHAT_TITLE && it.id != bot.chat?.id }
        .distinctBy { it.id }.sortedByDescending { it.lastActive ?: it.startedAt }

internal fun Topic.matches(filter: ChatFilter?, query: String?): Boolean {
    val word = query.orEmpty().trim()
    if (project?.contains(word, true) != true && !bot.matches(word) && !row.title.orEmpty().contains(word, true) && !row.preview.contains(word, true)) return false
    return when (filter) {
        ChatFilter.NeedsYou -> activity == ChatActivity.Waiting || activity == ChatActivity.NeedsApproval
        ChatFilter.Unread -> unreadReply
        ChatFilter.Running -> activity == ChatActivity.Running
        else -> true
    }
}

internal class FeedActions(
    val dash: Dashboard,
    val grouped: Boolean,
    val switch: (Boolean) -> Unit,
    val notificationCount: Int,
    val hasRequests: Boolean,
    val notifications: () -> Unit,
    val allHosts: () -> Unit,
    val more: (Bot) -> Unit,
    val open: (Bot, SessionRow?) -> Unit,
    val move: ((String, String) -> Unit)? = null,
    val changed: () -> Unit = {},
    val deleted: (String, String) -> Unit = { _, _ -> },
    val searchHistory: (String) -> Unit = {},
    val selected: (String, String) -> Boolean = { _, _ -> false },
    val commands: @Composable () -> List<SearchDestination> = { emptyList() },
)

@Serializable
internal data class FeedFolder(
    val id: String, val label: String, val isNoProject: Boolean = false, val sessionIds: List<String> = emptyList(),
)

internal data class TopicPage(
    val rows: List<SessionRow>, val activity: Map<String, ChatActivity>, val more: Boolean,
    val checking: Set<String> = emptySet(), val stale: Boolean = false, val total: Int = rows.size, val folders: List<FeedFolder>? = null,
    val active: List<ActiveChatSession> = emptyList(),
)

/** Project membership is scoped to one profile. Tags never change the chat order. */
internal fun projectTags(folders: List<FeedFolder>): Map<String, String> = buildMap {
    for (folder in folders) {
        if (folder.isNoProject || folder.label.isBlank()) continue
        for (id in folder.sessionIds) if (id !in this) put(id, folder.label)
    }
}

private const val TOPIC_WINDOW_SECONDS = 3600.0

/** Topics are already sorted newest first and exclude pinned and fixed chats. */
internal fun topicPreviewSize(rows: List<Topic>, now: Double): Int {
    val recent = rows.count { (it.row.lastActive ?: it.row.startedAt) >= now - TOPIC_WINDOW_SECONDS }
    return if (recent > 0) recent else minOf(3, rows.size)
}

/** Count only replies outside this agent's visible, unpinned topics. */
internal fun hiddenReplies(rows: List<Topic>, shown: Int) =
    rows.subList(shown, rows.size).count { it.unreadReply }

/** The API appends pins beyond each page window. Overlap the last partial
 * window when necessary and discard every id already in the preview. */
internal suspend fun olderUnread(page: TopicPage, read: suspend (Int) -> SessionPage): List<SessionRow> {
    val size = ChatApi.SESSION_PAGE_SIZE
    val seen = page.rows.mapTo(hashSetOf()) { it.id }
    val unread = mutableListOf<SessionRow>()
    val start = maxOf(size, page.rows.count { !it.pinned } / size * size)
    for (offset in start until page.total step size) {
        val next = read(offset)
        for (row in next.sessions) {
            if (seen.add(row.id) && row.unread && !row.pinned) unread.add(row)
        }
        if (next.sessions.size < size || offset + size >= next.total) break
    }
    return unread
}

/** Scan older pages only for mounted groups, without blocking the initial list or its activity refresh. */
@Composable
internal fun olderReplies(feed: FeedActions, bot: Bot, page: TopicPage, retry: Int): Int {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val older by produceState(emptyList<SessionRow>(), feed.dash, bot.profile, page.rows, page.total, retry, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val api = ChatApi(feed.dash.dashboard) { bot.profile }
            // Refresh older pages less often than active chats. A read on a
            // different client may leave the first page completely unchanged.
            while (isActive) {
                combinedRead {
                    olderUnread(page) { api.sessions(it, sources = ChatSources.OWN_QUERY) }
                }?.let { value = it }
                delay(120_000)
            }
        }
    }
    if (older.isEmpty()) return 0
    val loaded = page.rows.mapTo(hashSetOf()) { it.id }
    return topicRows(bot, older).count { row ->
        row.id !in loaded && !feed.selected(bot.profile, row.id) && page.active.activity(row) == null
    }
}

/** Hermes can append pins after the requested page. Check the last regular slot. */
internal suspend fun readTopicRows(now: Double, read: suspend (Int) -> SessionPage): SessionPage {
    val size = ChatApi.SESSION_PAGE_SIZE
    var page = read(0)
    val rows = page.sessions.toMutableList()
    var offset = size
    while (offset < page.total) {
        val edge = page.sessions.getOrNull(size - 1) ?: break
        if ((edge.lastActive ?: edge.startedAt) < now - TOPIC_WINDOW_SECONDS) break
        page = read(offset)
        rows.addAll(page.sessions)
        offset += size
    }
    return SessionPage(rows.distinctBy { it.id }, page.total)
}

@Composable
internal fun rememberFeedTime(): Double {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val time by produceState(System.currentTimeMillis() / 1000.0, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (isActive) {
                value = System.currentTimeMillis() / 1000.0
                delay(30_000)
            }
        }
    }
    return time
}

/** Keep the rows that determine each agent's height with the roster's scroll position. */
internal class AgentFeedState {
    val pages = mutableStateMapOf<String, TopicPage?>()
    val limits = mutableStateMapOf<String, Int>()

    fun retainProfiles(profiles: Set<String>) {
        pages.keys.retainAll(profiles)
        limits.keys.retainAll(profiles)
    }
}

internal enum class RetryPhase { Idle, Loading, Connecting, Updated, Partial }

/** Only explicit retries show progress. Polling must never restart a completed retry. */
internal class TopicRetry {
    var request by mutableIntStateOf(0)
        private set
    var phase by mutableStateOf(RetryPhase.Idle)
        private set
    val busy get() = phase == RetryPhase.Loading || phase == RetryPhase.Connecting

    fun start() {
        if (busy) return
        phase = RetryPhase.Loading
        request++
    }

    fun progress(id: Int, next: RetryPhase) {
        if (id == request && busy) phase = next
    }

    fun dismiss() {
        if (!busy) phase = RetryPhase.Idle
    }
}

@Composable
internal fun RefreshTopics(dash: Dashboard, bots: List<Bot>, refresh: Int, feedState: AgentFeedState, retry: TopicRetry) {
    val profiles = bots.map { it.profile }.sorted()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val pages = feedState.pages
    val request = retry.request
    LaunchedEffect(feedState, dash, profiles, lifecycle, refresh, request) {
        feedState.retainProfiles(profiles.toSet())
        if (profiles.isEmpty()) {
            retry.progress(request, RetryPhase.Idle)
            return@LaunchedEffect
        }
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            retry.progress(request, RetryPhase.Loading)
            val limit = Semaphore(3)
            val lastRead = mutableMapOf<String, Long>()
            val foldersRead = mutableSetOf<String>()
            while (isActive) {
                val now = android.os.SystemClock.elapsedRealtime()
                profiles.filter { profile -> lastRead[profile]?.let { now - it >= 30_000 } != false }.map { profile ->
                    launch {
                        limit.withPermit {
                            val page = combinedRead {
                                val api = ChatApi(dash.dashboard) { profile }
                                readTopicRows(System.currentTimeMillis() / 1000.0) { offset ->
                                    api.sessions(offset, sources = ChatSources.OWN_QUERY)
                                }
                            }
                            val prior = pages[profile]
                            pages[profile] = if (page == null) prior?.copy(checking = emptySet(), stale = true) else {
                                lastRead[profile] = now
                                // Keep existing dots steady while checking newly unread revisions.
                                val previous = prior?.rows.orEmpty().associateBy { it.id }
                                val checking = page.sessions.filter { row ->
                                    row.unread && (previous[row.id] != row || row.id in prior?.checking.orEmpty())
                                }.mapTo(hashSetOf()) { it.id }
                                TopicPage(page.sessions, prior?.activity.orEmpty(), page.total > page.sessions.size,
                                    checking = checking, total = page.total, folders = prior?.takeIf { it.rows == page.sessions }?.folders)
                            }
                        }
                    }
                }.joinAll()
                // One short-lived socket for all profiles. A missing status must not hide history.
                retry.progress(request, RetryPhase.Connecting)
                var completed = false
                try {
                    val socket = dash.session.withTicket { server, ticket -> me.zerot2.talaria.gateway.GatewaySocket.open(dash.socketHttp, server, ticket) }
                    try {
                        for (profile in profiles) {
                            val page = pages[profile] ?: continue
                            if (page.rows.isEmpty()) continue
                            val active = try {
                                activeChats(socket, profile, page.rows)
                            } catch (_: me.zerot2.talaria.gateway.RpcException) {
                                // A single-profile gateway can refuse this owner while serving others.
                                pages[profile] = page.copy(checking = emptySet(), stale = true)
                                continue
                            }
                            pages[profile] = page.copy(checking = emptySet(), active = active, activity = page.rows.mapNotNull { row ->
                                active.activity(row)?.let { row.id to it }
                            }.toMap())
                            if (page.activity.keys.any { it !in pages[profile]!!.activity }) {
                                lastRead.remove(profile)
                                completed = true
                            }
                        }
                        retry.progress(request, if (pages.values.any { it == null || it.stale }) RetryPhase.Partial else RetryPhase.Updated)
                        // Project metadata is optional. Only ask for new pages, after activity is available.
                        for (profile in profiles) {
                            val page = pages[profile] ?: continue
                            if (page.rows.isEmpty() || (page.folders != null && profile in foldersRead)) continue
                            val folders = try {
                                val result = socket.call("projects.tree", buildJsonObject {
                                    put("profile", profile)
                                    put("preview_limit", 1)
                                }, timeoutMillis = 5_000)
                                result["projects"]?.let { HermesJson.decodeFromJsonElement<List<FeedFolder>>(it) }
                            } catch (_: Exception) {
                                currentCoroutineContext().ensureActive()
                                null
                            }
                            pages[profile] = page.copy(folders = folders.orEmpty())
                            foldersRead.add(profile)
                        }
                    } finally { socket.close() }
                } catch (e: Exception) {
                    currentCoroutineContext().ensureActive()
                    for (profile in profiles) pages[profile] = pages[profile]?.copy(checking = emptySet(), stale = true)
                    retry.progress(request, RetryPhase.Partial)
                }
                if (!completed) delay(if (pages.values.any { !it?.activity.isNullOrEmpty() }) 6_000 else 30_000)
            }
        }
    }
}

@Composable
internal fun FeedHeader(
    actions: FeedActions, filter: ChatFilter?, select: (ChatFilter?) -> Unit,
    search: () -> Unit,
) {
    var choosing by remember { mutableStateOf(false) }
    Column {
        Row(Modifier.fillMaxWidth().padding(start = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                TextButton(onClick = { choosing = true }) {
                    Text(stringResource(if (actions.grouped) R.string.feed_agents else R.string.feed_recent),
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Icon(painterResource(R.drawable.ic_expand), stringResource(R.string.work_filter))
                }
                DropdownMenu(choosing, { choosing = false }) {
                    for (grouped in listOf(true, false)) {
                        DropdownMenuItem(
                            text = { Text(stringResource(if (grouped) R.string.feed_agents else R.string.feed_recent)) },
                            trailingIcon = { if (actions.grouped == grouped) Icon(painterResource(R.drawable.ic_check), null) },
                            onClick = { choosing = false; actions.switch(grouped) },
                        )
                    }
                    HorizontalDivider()
                    for (choice in listOf(null, ChatFilter.NeedsYou, ChatFilter.Running, ChatFilter.Unread)) {
                        DropdownMenuItem(
                            text = { Text(stringResource(choice?.label ?: R.string.chats_source_all)) },
                            trailingIcon = { if (filter == choice) Icon(painterResource(R.drawable.ic_check), null) },
                            onClick = { choosing = false; select(choice) },
                        )
                    }
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text(stringResource(R.string.feed_all_hosts)) },
                        onClick = { choosing = false; actions.allHosts() })
                }
            }
            IconButton(onClick = search) { Icon(painterResource(R.drawable.ic_search), stringResource(R.string.work_search)) }
            if (me.zerot2.talaria.ui.navigation.LocalMinimalMode.current) me.zerot2.talaria.ui.notifications.NotificationBell(actions.notificationCount, actions.hasRequests, actions.notifications)
        }
        if (filter != null) {
            FilterChip(selected = true, modifier = Modifier.padding(start = 16.dp),
                onClick = { select(null) },
                label = { Text(stringResource(filter.label)) },
                trailingIcon = { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.action_close)) })
        }
    }
}

@Composable
internal fun TopicRow(
    topic: Topic, nested: Boolean, avatar: ImageBitmap? = null,
    selected: Boolean = false, dash: Dashboard? = null, onMenu: ((Topic) -> Unit)? = null, onClick: () -> Unit,
) {
    val row = topic.row
    val label = if (topic.fixed) stringResource(R.string.feed_fixed) else chatTitle(row, stringResource(R.string.chat_untitled))
    // The list has no failure field. Check only a visible unread reply, using the bounded preview.
    val failed by produceState(false, dash, topic.bot.profile, row, topic.unreadReply) {
        value = false
        if (dash != null && topic.unreadReply) value = combinedRead {
            ChatApi(dash.dashboard) { topic.bot.profile }.latestPreview(row.id)?.failed
        } == true
    }
    val status = if (failed) stringResource(R.string.agent_failed) else topic.activity?.let { stringResource(it.label()) }
    val markColor = if (failed) MaterialTheme.colorScheme.error else if (topic.waiting) androidx.compose.ui.graphics.Color(0xFFD97725) else MaterialTheme.colorScheme.primary
    Row(Modifier.fillMaxWidth().then(if (selected) Modifier.background(MaterialTheme.colorScheme.secondaryContainer) else Modifier).combinedClickable(
        onClick = onClick, onLongClickLabel = stringResource(R.string.action_more),
        onLongClick = onMenu?.let { show -> { show(topic) } },
    ).heightIn(min = 48.dp)
        .padding(start = if (nested) 34.dp else 18.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!nested) {
            val bot = topic.bot
            BotAvatar(bot.profile, bot.color, bot.title, 38.dp, image = avatar,
                modifier = Modifier.clearAndSetSemantics {}, textStyle = MaterialTheme.typography.titleMedium)
        }
        if (nested || topic.waiting || topic.unreadReply) Box(Modifier.size(7.dp).then(
            if (topic.waiting || topic.unreadReply) Modifier.background(markColor, CircleShape) else Modifier))
        if (row.pinned) Icon(painterResource(R.drawable.ic_pin), stringResource(R.string.chat_pinned), Modifier.size(16.dp))
        Column(Modifier.weight(1f)) {
            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (topic.unreadReply || topic.waiting) FontWeight.Bold else FontWeight.Medium)
            val detail = if (nested) "" else listOfNotNull(topic.bot.title, status).joinToString(" · ")
            if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (status != null) markColor else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        topic.project?.let { project ->
            Text(project, Modifier.widthIn(max = 76.dp).background(MaterialTheme.colorScheme.surfaceVariant,
                MaterialTheme.shapes.extraSmall).padding(horizontal = 6.dp, vertical = 2.dp),
                maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (nested && topic.activity == ChatActivity.Running) CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
        else if (nested && status != null) Text(status, style = MaterialTheme.typography.labelSmall, color = markColor)
        else Text(relativeTime(row.lastActive ?: row.startedAt), style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Keep the write alive after the sheet closes and bind it to the row's original agent. */
@Composable
internal fun TopicActions(
    feed: FeedActions, topic: Topic?, dismiss: () -> Unit, reload: () -> Unit,
    pin: (Bot, Boolean) -> Unit, manage: (Bot) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var failure by remember { mutableStateOf<HermesException?>(null) }
    failure?.let { error ->
        AlertDialog(onDismissRequest = { failure = null }, text = { Text(me.zerot2.talaria.ui.errorText(error)) },
            confirmButton = { TextButton(onClick = { failure = null }) { Text(stringResource(R.string.action_ok)) } })
    }
    if (topic == null) return
    val profile = topic.bot.profile
    fun change(write: suspend ChatApi.() -> Unit) {
        scope.launch {
            try {
                ChatApi(feed.dash.dashboard) { profile }.write()
                reload()
                feed.changed()
            } catch (e: HermesException) {
                failure = e
            }
        }
    }
    ChatActionMenu(
        chat = topic.row, dismiss = dismiss,
        manageAgent = if (topic.fixed) ({ manage(topic.bot) }) else null,
        actions = ChatListActions(
            onRename = { row, title -> change { rename(row.id, title.trim()) } },
            onPin = { row, pinned -> if (topic.fixed) pin(topic.bot, pinned) else change { setPinned(row.id, pinned) } },
            onUnread = { row, unread -> change {
                if (unread) setUnread(row.id, true) else feed.dash.readChatReply(row.id, profile)
            } },
            onArchive = { row, archive -> change { setArchived(row.id, archive) } },
            onDelete = { row -> change { delete(row.id); feed.deleted(profile, row.id) } },
            onMove = feed.move?.let { move -> { row -> move(profile, row.id) } },
        ),
    )
}
