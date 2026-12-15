package me.zerot2.talaria.ui.bots

import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import me.zerot2.talaria.ui.chats.ChatActionMenu
import me.zerot2.talaria.ui.chats.ChatListActions
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.notify.readChatReply
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.painterResource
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
import me.zerot2.talaria.ui.chats.chatTitle
import me.zerot2.talaria.ui.chats.relativeTime
import me.zerot2.talaria.ui.components.BotAvatar
import me.zerot2.talaria.ui.navigation.combinedRead

internal data class Topic(val bot: Bot, val row: SessionRow, val activity: ChatActivity? = null, val fixed: Boolean = false)

internal fun topicRows(bot: Bot, rows: List<SessionRow>): List<SessionRow> =
    rows.filter { !it.archived && it.title != BOT_CHAT_TITLE && it.id != bot.chat?.id }
        .distinctBy { it.id }.sortedByDescending { it.lastActive ?: it.startedAt }

internal fun Topic.matches(filter: ChatFilter?, query: String?): Boolean {
    val word = query.orEmpty().trim()
    if (!bot.matches(word) && !row.title.orEmpty().contains(word, true) && !row.preview.contains(word, true)) return false
    return when (filter) {
        ChatFilter.NeedsYou -> activity == ChatActivity.Waiting || activity == ChatActivity.NeedsApproval
        ChatFilter.Unread -> row.unread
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
    val history: () -> Unit,
    val allHosts: () -> Unit,
    val project: () -> Unit,
    val more: (Bot) -> Unit,
    val open: (Bot, SessionRow?) -> Unit,
    val move: ((String, String) -> Unit)? = null,
    val changed: () -> Unit = {},
    val deleted: (String, String) -> Unit = { _, _ -> },
    val searchHistory: (String) -> Unit = {},
)

internal data class TopicPage(val rows: List<SessionRow>, val activity: Map<String, ChatActivity>, val more: Boolean, val stale: Boolean = false)

@Composable
internal fun rememberTopics(dash: Dashboard, bots: List<Bot>, refresh: Int): Map<String, TopicPage?> {
    val profiles = bots.map { it.profile }.sorted()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val pages = remember(dash, dash.session.accountScope, profiles) { mutableStateMapOf<String, TopicPage?>() }
    LaunchedEffect(pages, lifecycle, refresh) {
        if (profiles.isEmpty()) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            val limit = Semaphore(3)
            val lastRead = mutableMapOf<String, Long>()
            while (isActive) {
                val now = android.os.SystemClock.elapsedRealtime()
                profiles.filter { profile -> lastRead[profile]?.let { now - it >= 30_000 } != false }.map { profile ->
                    launch {
                        limit.withPermit {
                            val page = combinedRead { ChatApi(dash.dashboard) { profile }.sessions(0, sources = ChatSources.OWN_QUERY) }
                            val prior = pages[profile]
                            pages[profile] = if (page == null) prior?.copy(stale = true) else {
                                lastRead[profile] = now
                                TopicPage(page.sessions, prior?.activity.orEmpty(), page.total > ChatApi.SESSION_PAGE_SIZE)
                            }
                        }
                    }
                }.joinAll()
                // One short-lived socket for all profiles. A missing status must not hide history.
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
                                pages[profile] = page.copy(stale = true)
                                continue
                            }
                            pages[profile] = page.copy(activity = page.rows.mapNotNull { row ->
                                active.activity(row)?.let { row.id to it }
                            }.toMap())
                            if (page.activity.keys.any { it !in pages[profile]!!.activity }) {
                                lastRead.remove(profile)
                                completed = true
                            }
                        }
                    } finally { socket.close() }
                } catch (e: Exception) {
                    currentCoroutineContext().ensureActive()
                    for (profile in profiles) pages[profile] = pages[profile]?.copy(stale = true)
                }
                if (!completed) delay(if (pages.values.any { !it?.activity.isNullOrEmpty() }) 6_000 else 30_000)
            }
        }
    }
    return pages
}

@Composable
internal fun FeedHeader(
    actions: FeedActions, state: BotsState, filter: ChatFilter?, select: (ChatFilter?) -> Unit,
    search: () -> Unit, onNewRoom: () -> Unit, onManage: (Bot?) -> Unit,
) {
    var creating by remember { mutableStateOf(false) }
    Column {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            SingleChoiceSegmentedButtonRow(Modifier.weight(1f)) {
                listOf(R.string.feed_agents, R.string.feed_recent).forEachIndexed { i, label ->
                    SegmentedButton(selected = actions.grouped == (i == 0), onClick = { actions.switch(i == 0) },
                        shape = SegmentedButtonDefaults.itemShape(i, 2), icon = {}) {
                        Text(stringResource(label), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            IconButton(onClick = search) { Icon(painterResource(R.drawable.ic_search), stringResource(R.string.action_search)) }
            Box {
                IconButton(onClick = { creating = true }) { Icon(painterResource(R.drawable.ic_add), stringResource(R.string.chat_new)) }
                DropdownMenu(creating, { creating = false }) {
                    state.bots.forEach { bot ->
                        DropdownMenuItem(text = { Text(bot.title) }, onClick = { creating = false; actions.open(bot, null) })
                    }
                    HorizontalDivider()
                    if (state.groups.supported && state.groups.canCreate) DropdownMenuItem(
                        text = { Text(stringResource(R.string.group_new)) }, onClick = { creating = false; onNewRoom() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.bot_new)) }, onClick = { creating = false; onManage(null) })
                    DropdownMenuItem(text = { Text(stringResource(R.string.project_new)) }, onClick = { creating = false; actions.project() })
                }
            }
            me.zerot2.talaria.ui.notifications.NotificationBell(actions.notificationCount, actions.hasRequests, actions.notifications)
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (choice in listOf(null, ChatFilter.NeedsYou, ChatFilter.Running, ChatFilter.Unread)) {
                    FilterChip(selected = filter == choice, onClick = { select(choice) },
                        label = { Text(stringResource(choice?.label ?: R.string.chats_source_all)) })
                }
                TextButton(onClick = actions.allHosts) { Text(stringResource(R.string.feed_all_hosts)) }
            }
            IconButton(onClick = actions.history) {
                Icon(painterResource(R.drawable.ic_archive), stringResource(R.string.feed_history))
            }
        }
    }
}

@Composable
internal fun TopicRow(
    topic: Topic, nested: Boolean, avatar: ImageBitmap? = null,
    onMenu: ((Topic) -> Unit)? = null, onClick: () -> Unit,
) {
    val row = topic.row
    val label = if (topic.fixed) stringResource(R.string.feed_fixed) else chatTitle(row, stringResource(R.string.chat_untitled))
    val status = topic.activity?.let { stringResource(it.label()) }
    Row(Modifier.fillMaxWidth().combinedClickable(
        onClick = onClick, onLongClickLabel = stringResource(R.string.action_more),
        onLongClick = onMenu?.let { show -> { show(topic) } },
    ).heightIn(min = 48.dp)
        .padding(start = if (nested) 64.dp else 18.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!nested) {
            val bot = topic.bot
            BotAvatar(bot.profile, bot.color, bot.title, 38.dp, image = avatar,
                modifier = Modifier.clearAndSetSemantics {}, textStyle = MaterialTheme.typography.titleMedium)
        }
        if (row.pinned) Icon(painterResource(R.drawable.ic_pin), stringResource(R.string.chat_pinned), Modifier.size(16.dp))
        Column(Modifier.weight(1f)) {
            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (row.unread) FontWeight.Bold else FontWeight.Medium)
            val detail = listOfNotNull(topic.bot.title.takeUnless { nested }, status).joinToString(" · ")
            if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = if (status != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(relativeTime(row.lastActive ?: row.startedAt), style = MaterialTheme.typography.labelSmall,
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
