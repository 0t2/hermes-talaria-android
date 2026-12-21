package me.zerot2.talaria.notify

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.bots.Bot
import me.zerot2.talaria.bots.parseRoster
import me.zerot2.talaria.chat.SessionPage
import me.zerot2.talaria.management.ScheduledInbox
import me.zerot2.talaria.chat.ChatActivity
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.chat.ChatStoreUnavailable
import me.zerot2.talaria.chat.SessionRow
import me.zerot2.talaria.chat.activeChats
import me.zerot2.talaria.chat.activity
import me.zerot2.talaria.chat.busy
import me.zerot2.talaria.gateway.GatewaySocket
import me.zerot2.talaria.gateway.RpcException
import me.zerot2.talaria.management.InboxEntry

/** Bind the server update and the local notification watermark to the same chat owner. */
internal suspend fun Dashboard.readChatReply(id: String, profile: String?) {
    val scope = session.dataScope(profile.orEmpty())
    ChatApi(dashboard) { profile?.ifEmpty { null } }.markRead(id)
    seen.sawChat(scope, id)
}

/**
 * Something on the dashboard that waits for the user: a request to answer, a report or a reply
 * not read yet. Unlike a [Note] it is what the server says now, not what this phone was told.
 *
 * @param profile for chats null means the selected profile. For reports null means the dashboard’s own inbox.
 * @param target the chat, or for a [NoteKind.Report] the run filed in the inbox
 * @param owner the bot's name, for an item of another profile than the one in use; empty otherwise
 * @param at when it happened, in the server's time, in Unix seconds; null when not known
 */
data class AttentionItem(
    val kind: NoteKind,
    val profile: String?,
    val target: String,
    val title: String,
    val text: String = "",
    val owner: String = "",
    val at: Double? = null,
    // Two replies can have the same timestamp and preview.
    val messageCount: Int = 0,
    val ownChat: Boolean = false,
    val credential: Boolean = false,
) {
    fun subject(dashboard: String, selected: String? = null): String =
        noteSubject(dashboard, kind == NoteKind.Report, false, target, if (kind == NoteKind.Report) profile else profile ?: selected)
}

/**
 * What waits for the user on one dashboard.
 *
 * @param items requests first, then unread items; within each, newest first
 * @param partial a part could not be read just now, so [items] may lack something
 */
data class Attention(val items: List<AttentionItem> = emptyList(), val partial: Boolean = false, val unavailable: Set<String> = emptySet()) {
    fun replyFor(id: String, owner: String?, selected: String?): AttentionItem? =
        items.firstOrNull { it.kind == NoteKind.Reply && it.target == id && (it.profile ?: selected) == owner }

}

private val ORDER = listOf(NoteKind.Request, NoteKind.Report, NoteKind.Reply, NoteKind.Room)

/**
 * Puts together what waits for the user from what the server said. No network, no storage: the
 * parts are read by [readAttention].
 *
 * @param inboxes each profile's inbox: the profile as inbox.list names it (null for the dashboard’s own), the bot's name, and its items
 * @param chats the chats of the profile in use
 * @param waiting of [chats], the ids of those where the agent waits for the user
 * @param bots the roster, without the hidden ones
 * @param botsSeen when each bot's chat was last seen on this phone, as the Bots tab keeps it
 * @param selected the profile in use; its own chat among [bots] is in [chats] already
 * @param otherChats the chats of the other bots shown, by profile; a bot whose chats could not be read is absent
 * @param otherWaiting of [otherChats], the ids of those where the agent waits for the user, by profile
 */
internal fun attention(
    inboxes: List<Triple<String?, String, List<InboxEntry>>>,
    chats: List<SessionRow>,
    waiting: Set<String>,
    bots: List<Bot>,
    botsSeen: Map<String, Double>,
    selected: String?,
    untitled: String = "",
    otherChats: Map<String, List<SessionRow>> = emptyMap(),
    otherWaiting: Map<String, Set<String>> = emptyMap(),
    running: Set<String> = emptySet(),
    otherRunning: Map<String, Set<String>> = emptyMap(),
): List<AttentionItem> {
    val items = mutableListOf<AttentionItem>()
    for (chat in chats) {
        if (chat.archived) continue
        val title = chat.title?.takeIf { it.isNotBlank() } ?: chat.preview.take(60).ifBlank { untitled }
        val at = chat.lastActive ?: chat.startedAt
        if (chat.id in waiting) items += AttentionItem(NoteKind.Request, null, chat.id, title, at = at)
        else if (chat.unread && chat.id !in running) items += AttentionItem(NoteKind.Reply, null, chat.id, title, chat.preview, at = at, messageCount = chat.messageCount)
    }
    for ((profile, owner, entries) in inboxes) {
        for (entry in entries) {
            if (!entry.unread || entry.running == true) continue
            items += AttentionItem(NoteKind.Report, profile, entry.sessionId, entry.title, entry.preview.orEmpty(), owner, entry.deliveredAt)
        }
    }
    for (bot in bots) {
        if (bot.hidden || bot.profile == (selected ?: "default")) continue
        val asks = otherWaiting[bot.profile].orEmpty()
        for (chat in otherChats[bot.profile].orEmpty()) {
            if (chat.archived) continue
            val title = chat.title?.takeIf { it.isNotBlank() } ?: chat.preview.take(60).ifBlank { untitled }
            val at = chat.lastActive ?: chat.startedAt
            if (chat.id in asks) items += AttentionItem(NoteKind.Request, bot.profile, chat.id, title, owner = bot.title, at = at)
            else if (chat.unread && chat.id !in otherRunning[bot.profile].orEmpty()) items += AttentionItem(
                NoteKind.Reply, bot.profile, chat.id, title, chat.preview, bot.title, at,
                messageCount = chat.messageCount, ownChat = bot.chat?.id == chat.id,
            )
        }
    }
    for (bot in bots) {
        val chat = bot.chat?.takeIf { it.messageCount > 0 } ?: continue
        if (bot.hidden || bot.profile == (selected ?: "default")) continue
        // The server said whether this chat is unread: that is what counts.
        if (otherChats[bot.profile].orEmpty().any { it.id == chat.id }) continue
        // As the Bots tab decides it: a bot never seen here counts as seen.
        val last = botsSeen[bot.profile] ?: continue
        if (chat.id in otherWaiting[bot.profile].orEmpty()) {
            items += AttentionItem(NoteKind.Request, bot.profile, chat.id, bot.title, owner = bot.title, at = chat.lastActive, ownChat = true)
        } else if (chat.id !in otherRunning[bot.profile].orEmpty() && chat.lastActive > last) items += AttentionItem(NoteKind.Reply, bot.profile, chat.id, bot.title, chat.preview, bot.title, chat.lastActive, chat.messageCount, ownChat = true)
    }
    return items.distinctBy { it.subject("", selected) }
        .sortedWith(compareBy<AttentionItem> { ORDER.indexOf(it.kind) }.thenByDescending { it.at ?: 0.0 })
}

/**
 * Whether [e] is one of the ways a part of [readAttention] fails to be read: Hermes out of reach
 * or refusing, a chat store that is damaged, or an answer that is not what Hermes sends. Anything
 * else is a fault of the app's own, and is not kept quiet.
 */
internal fun isAttentionFailure(e: Exception): Boolean =
    e is HermesException || e is RpcException || e is ChatStoreUnavailable || e is IllegalArgumentException

/**
 * Reads what waits for the user on [on]: the inbox of the profile in use and of every bot shown,
 * the chats of the profile in use and of the other bots with those that wait for an answer, and
 * the bots' own chats. Whether another bot's chat waits is asked of a gateway that serves that bot
 * too; one that does not says nothing, and the chat is then listed by its unread flag alone.
 * One part failing leaves the others: the result is then [Attention.partial].
 *
 * @throws Exception one that [isAttentionFailure] holds for, when nothing could be read at all
 */
internal suspend fun readAttention(
    on: Dashboard,
    untitled: String = "",
    changeSocket: GatewaySocket? = null,
): Attention {
    val session = on.session
    val selected = session.profile
    val unavailable = mutableSetOf<String>()
    var partial = false
    var failure: Exception? = null
    val chats = try {
        ChatApi(on.dashboard) { selected }.sessions(offset = 0).sessions
    } catch (e: Exception) {
        if (!isAttentionFailure(e)) throw e
        partial = true
        failure = e
        emptyList()
    }
    val socket = changeSocket ?: try {
        session.withTicket { server, ticket -> GatewaySocket.open(on.socketHttp, server, ticket) }
    } catch (e: Exception) {
        if (!isAttentionFailure(e)) throw e
        failure?.let { first -> throw if (e is HermesException) e else first }
        partial = true
        null
    }
    try {
        var roster: List<Bot> = emptyList()
        var inboxes: List<Triple<String?, String, List<InboxEntry>>> = emptyList()
        if (socket != null) try {
            val read = ScheduledReports.read(socket, selected)
            roster = read.roster.orEmpty()
            // A server without an inbox has none to show: its reports are told as chats are.
            // InboxRoute and ForProfile interpret null as the host's own profile. Preserve
            // the exact owner even when the user has that bot selected right now.
            inboxes = read.inboxes.orEmpty().map { Triple(it.profile, it.title, it.page.items) }
            read.inboxes?.let { all ->
                val loaded = all.mapTo(mutableSetOf()) { it.profile ?: "default" }
                roster.filterNot { it.hidden || it.profile in loaded }.mapTo(unavailable) { it.profile }
                on.reports.counted(all.map { InboxUnread(it.profile, it.title, it.page.unreadCount ?: it.page.items.count { item -> item.unread }) })
            }
        } catch (e: Exception) {
            if (!isAttentionFailure(e)) throw e
            failure?.let { first -> throw if (e is HermesException) e else first }
            partial = true
        }
        val activity = if (socket == null || chats.isEmpty()) ChatSignals() else try {
            chatSignals(socket, selected, chats)
        } catch (e: Exception) {
            if (!isAttentionFailure(e)) throw e
            partial = true
            ChatSignals()
        }
        val shown = roster.filter { !it.hidden && it.profile != (selected ?: "default") }.take(OTHER_BOTS_MAX)
        // Each call names its own profile. Bound the concurrent activity checks on the shared socket.
        val calls = Semaphore(3)
        val others = coroutineScope {
            shown.map { bot ->
                async {
                    val rows = try {
                        ChatApi(on.dashboard) { bot.profile }.sessions(offset = 0).sessions
                    } catch (e: Exception) {
                        if (!isAttentionFailure(e)) throw e
                        return@async null
                    }
                    val signals = if (socket == null || rows.isEmpty() && bot.chat == null) ChatSignals() else try {
                        calls.withPermit { chatSignals(socket, bot.profile, rows, bot.chat?.id) }
                    } catch (e: Exception) {
                        if (!isAttentionFailure(e)) throw e
                        // A gateway that does not serve this bot (profile_mismatch) says nothing about its activity.
                        ChatSignals()
                    }
                    Triple(bot.profile, rows, signals)
                }
            }.awaitAll()
        }
        shown.filterIndexed { i, _ -> others[i] == null }.mapTo(unavailable) { it.profile }
        if (unavailable.isNotEmpty()) partial = true
        val otherChats = others.filterNotNull().associate { it.first to it.second }
        val otherWaiting = others.filterNotNull().associate { it.first to it.third.waiting }
        val otherRunning = others.filterNotNull().associate { it.first to it.third.running }
        val seen = on.cache.read(session.dataScope, BOTS_SEEN_KEY, MapSerializer(String.serializer(), Double.serializer())).orEmpty()
        return Attention(attention(inboxes, chats, activity.waiting, roster.filterNot { it.hidden }, seen, selected,
            untitled, otherChats, otherWaiting, activity.running, otherRunning), partial, unavailable)
    } finally {
        if (changeSocket == null) socket?.close()
    }
}

private data class ChatSignals(val waiting: Set<String> = emptySet(), val running: Set<String> = emptySet())

// A tool step can advance the unread flag long before the corresponding answer is ready.
private suspend fun chatSignals(socket: GatewaySocket, profile: String?, chats: List<SessionRow>, own: String? = null, batch: Boolean = false): ChatSignals {
    val live = activeChats(socket, profile, chats)
    val waiting = mutableSetOf<String>()
    val running = mutableSetOf<String>()
    for (chat in chats) {
        when (live.activity(chat)) {
            ChatActivity.NeedsApproval, ChatActivity.Waiting -> waiting.add(chat.id)
            ChatActivity.Running -> running.add(chat.id)
            null -> Unit
        }
    }
    // Bot Chat can be hidden from the session list. Its durable id comes from profiles.list.
    if (own != null && chats.none { it.id == own }) {
        if (live.any { it.sessionKey == own && it.status == "waiting" }) waiting.add(own)
        else if (live.busy(own)) running.add(own)
    }
    // On an explicit bulk read, leave ambiguous live handles alone too. Older
    // dashboards can omit started_at, so a row may have no exact activity match.
    if (batch) for (entry in live) {
        if (entry.status == "waiting" || entry.status == "approval") waiting += entry.sessionKey
        else if (entry.status in setOf("starting", "working", "streaming", "resuming")) running += entry.sessionKey
    }
    return ChatSignals(waiting, running)
}

/** Each bot's chats are one request: no more bots than this are asked. */
private const val OTHER_BOTS_MAX = 12

/** Where the Bots tab keeps when each bot's chat was last seen (`BotsViewModel.SEEN_KEY`). */
internal const val BOTS_SEEN_KEY = "bots-seen"


// Hermes can append the same pins to several windows. Advance by the requested
// size, not by the number of returned rows. Bound the scan by its first total.
internal suspend fun allInboxChats(load: suspend (Int) -> SessionPage): List<SessionRow> {
    val first = load(0)
    val rows = first.sessions.toMutableList()
    for (offset in ChatApi.SESSION_PAGE_SIZE until first.total step ChatApi.SESSION_PAGE_SIZE) {
        rows.addAll(load(offset).sessions)
    }
    return rows.distinctBy { it.id }
}

/** Take a snapshot before asking for confirmation. A failed page aborts before any write. */
internal suspend fun Dashboard.collectInbox(own: String, filter: String?, reportsOnly: Boolean): List<AttentionItem> {
    val selected = session.profile
    val current = selected ?: own
    val socket = session.withTicket { server, ticket -> GatewaySocket.open(socketHttp, server, ticket) }
    try {
        val roster = parseRoster(socket.call("profiles.list")).filterNot { it.hidden }
        val profiles = (listOf(current) + roster.map { it.profile }).distinct().filter { filter == null || filter == it }
        val inboxes = mutableListOf<Triple<String?, String, List<InboxEntry>>>()
        val rows = mutableMapOf<String, List<SessionRow>>()
        val signals = mutableMapOf<String, ChatSignals>()
        for (name in profiles) {
            val profile = name.takeUnless { it == current && selected == null }
            val bot = roster.find { it.profile == name }
            try {
                // The server counts unread runs over its entire 200-item window.
                val page = ScheduledInbox.list(socket, profile, ScheduledInbox.MAX_ITEMS, 30_000L)
                inboxes += Triple(profile, bot?.title.orEmpty(), page.items)
            } catch (e: RpcException) {
                if (reportsOnly || e.code != -32601) throw e
            }
            if (reportsOnly) continue
            val api = ChatApi(dashboard) { profile }
            val chats = allInboxChats { api.sessions(it) }
            rows[name] = chats
            signals[name] = try {
                chatSignals(socket, profile, chats, bot?.chat?.id, batch = true)
            } catch (e: RpcException) {
                if (e.code != -32601 && "profile_mismatch" !in e.data.toString() && "profile_mismatch" !in e.message.orEmpty()) throw e
                ChatSignals()
            }
        }
        val seen = cache.read(session.dataScope, BOTS_SEEN_KEY, MapSerializer(String.serializer(), Double.serializer())).orEmpty()
        return attention(inboxes, rows[current].orEmpty(), signals[current]?.waiting.orEmpty(),
            roster.filter { it.profile in rows && it.profile != current }, seen, selected,
            otherChats = rows, otherWaiting = signals.mapValues { it.value.waiting },
            running = signals[current]?.running.orEmpty(), otherRunning = signals.mapValues { it.value.running })
            .filter { it.kind != NoteKind.Request }
    } finally { socket.close() }
}
