package me.zerot2.talaria.notify

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.bots.Bot
import me.zerot2.talaria.chat.ChatActivity
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.chat.SessionRow
import me.zerot2.talaria.chat.activeChats
import me.zerot2.talaria.chat.activity
import me.zerot2.talaria.gateway.GatewaySocket
import me.zerot2.talaria.gateway.RpcException
import me.zerot2.talaria.management.InboxEntry

/**
 * Something on the dashboard that waits for the user: a request to answer, a report or a reply
 * not read yet. Unlike a [Note] it is what the server says now, not what this phone was told.
 *
 * @param profile whose chat or inbox it is; null for the profile the dashboard is used as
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
) {
    fun subject(dashboard: String): String = noteSubject(dashboard, kind == NoteKind.Report, false, target)
}

/**
 * What waits for the user on one dashboard.
 *
 * @param items requests first, then reports, then replies; within each, newest first
 * @param partial a part could not be read just now, so [items] may lack something
 */
data class Attention(val items: List<AttentionItem> = emptyList(), val partial: Boolean = false) {
    /** What the Chats tab does not already show in its own list: the rest is there in bold, or in its card of waiting chats. */
    fun beyondChatList(): List<AttentionItem> = items.filter { it.kind == NoteKind.Report || it.profile != null }
}

private val ORDER = listOf(NoteKind.Request, NoteKind.Report, NoteKind.Reply, NoteKind.Room)

/**
 * Puts together what waits for the user from what the server said. No network, no storage: the
 * parts are read by [readAttention].
 *
 * @param inboxes each profile's inbox: the profile as requests name it (null: the one in use), the bot's name, and its items
 * @param chats the chats of the profile in use
 * @param waiting of [chats], the ids of those where the agent waits for the user
 * @param bots the roster, without the hidden ones
 * @param botsSeen when each bot's chat was last seen on this phone, as the Bots tab keeps it
 * @param selected the profile in use; its own chat among [bots] is in [chats] already
 * @param otherChats the chats of the other bots shown, by profile; a bot whose chats could not be read is absent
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
): List<AttentionItem> {
    val items = mutableListOf<AttentionItem>()
    for (chat in chats) {
        if (chat.archived) continue
        val title = chat.title?.takeIf { it.isNotBlank() } ?: chat.preview.take(60).ifBlank { untitled }
        val at = chat.lastActive ?: chat.startedAt
        if (chat.id in waiting) items += AttentionItem(NoteKind.Request, null, chat.id, title, at = at)
        else if (chat.unread) items += AttentionItem(NoteKind.Reply, null, chat.id, title, chat.preview, at = at)
    }
    for ((profile, owner, entries) in inboxes) {
        for (entry in entries) {
            if (!entry.unread || entry.running == true) continue
            items += AttentionItem(NoteKind.Report, profile, entry.sessionId, entry.title, entry.preview.orEmpty(), owner.takeIf { profile != null }.orEmpty(), entry.deliveredAt)
        }
    }
    for (bot in bots) {
        if (bot.hidden || bot.profile == selected) continue
        for (chat in otherChats[bot.profile].orEmpty()) {
            if (chat.archived || !chat.unread) continue
            val title = chat.title?.takeIf { it.isNotBlank() } ?: chat.preview.take(60).ifBlank { untitled }
            items += AttentionItem(NoteKind.Reply, bot.profile, chat.id, title, chat.preview, bot.title, chat.lastActive ?: chat.startedAt)
        }
    }
    for (bot in bots) {
        val chat = bot.chat?.takeIf { it.messageCount > 0 } ?: continue
        if (bot.hidden || bot.profile == selected || chats.any { it.id == chat.id }) continue
        // The server said whether this chat is unread: that is what counts.
        if (otherChats[bot.profile].orEmpty().any { it.id == chat.id }) continue
        // As the Bots tab decides it: a bot never seen here counts as seen.
        val last = botsSeen[bot.profile] ?: continue
        if (chat.lastActive > last) items += AttentionItem(NoteKind.Reply, bot.profile, chat.id, bot.title, chat.preview, bot.title, chat.lastActive)
    }
    return items.distinctBy { it.kind to it.target }
        .sortedWith(compareBy<AttentionItem> { ORDER.indexOf(it.kind) }.thenByDescending { it.at ?: 0.0 })
}

/**
 * Reads what waits for the user on [on]: the inbox of the profile in use and of every bot shown,
 * the chats of the profile in use with those that wait for an answer, the other bots' chats, and
 * the bots' own chats.
 * One part failing leaves the others: the result is then [Attention.partial].
 *
 * @throws HermesException when nothing could be read at all
 */
internal suspend fun readAttention(on: Dashboard, untitled: String = ""): Attention {
    val session = on.session
    val selected = session.profile
    var partial = false
    var failure: Exception? = null
    val chats = try {
        ChatApi(on.dashboard) { selected }.sessions(offset = 0).sessions
    } catch (e: HermesException) {
        partial = true
        failure = e
        emptyList()
    }
    var roster: List<Bot> = emptyList()
    var inboxes: List<Triple<String?, String, List<InboxEntry>>> = emptyList()
    try {
        val socket = session.withTicket { server, ticket -> GatewaySocket.open(on.socketHttp, server, ticket) }
        try {
            val read = ScheduledReports.read(socket, selected)
            roster = read.roster.orEmpty()
            // A server without an inbox has none to show: its reports are told as chats are.
            inboxes = read.inboxes.orEmpty().map { Triple(it.profile.takeIf { name -> name != selected }, it.title, it.page.items) }
            read.inboxes?.let { all ->
                on.reports.counted(all.map { InboxUnread(it.profile, it.title, it.page.unreadCount ?: it.page.items.count { item -> item.unread }) })
            }
        } finally {
            socket.close()
        }
    } catch (e: HermesException) {
        if (failure != null) throw e
        partial = true
    } catch (_: RpcException) {
        if (failure != null) throw failure
        partial = true
    }
    val waiting = if (chats.isEmpty()) emptySet() else try {
        val live = activeChats(session, on.socketHttp, selected, chats)
        chats.filter { live.activity(it).let { doing -> doing == ChatActivity.NeedsApproval || doing == ChatActivity.Waiting } }.mapTo(HashSet()) { it.id }
    } catch (_: HermesException) {
        partial = true
        emptySet()
    } catch (_: RpcException) {
        partial = true
        emptySet()
    }
    val shown = roster.filter { !it.hidden && it.profile != selected }.take(OTHER_BOTS_MAX)
    val otherChats = coroutineScope {
        shown.map { bot ->
            async {
                try {
                    bot.profile to ChatApi(on.dashboard) { bot.profile }.sessions(offset = 0).sessions
                } catch (_: HermesException) {
                    null
                }
            }
        }.awaitAll()
    }
    if (otherChats.any { it == null }) partial = true
    val seen = on.cache.read(session.dataScope, BOTS_SEEN_KEY, MapSerializer(String.serializer(), Double.serializer())).orEmpty()
    return Attention(attention(inboxes, chats, waiting, roster.filterNot { it.hidden }, seen, selected, untitled, otherChats.filterNotNull().toMap()), partial)
}

/** Each bot's chats are one request: no more bots than this are asked. */
private const val OTHER_BOTS_MAX = 12

/** Where the Bots tab keeps when each bot's chat was last seen (`BotsViewModel.SEEN_KEY`). */
internal const val BOTS_SEEN_KEY = "bots-seen"
