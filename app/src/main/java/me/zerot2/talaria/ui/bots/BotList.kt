package me.zerot2.talaria.ui.bots

import me.zerot2.talaria.bots.Bot
import me.zerot2.talaria.chat.ActiveChatSession
import me.zerot2.talaria.chat.ChatActivity

/** How the Bots tab groups its bots, as the chat list groups chats. */
internal enum class BotSection {
    /** Pinned by the user, here or on another client. */
    Pinned,

    /** Talked to in the last [RECENT_DAYS] days. */
    Recent,

    /** Never talked to, or not for a while. */
    Others,
}

internal const val RECENT_DAYS = 30

/**
 * The bots to show, by section, in the roster's own order within each (most recently active first).
 * A [query] keeps the bots whose name, profile or description contain it; an empty section is left out.
 *
 * @param now Unix seconds
 */
internal fun botSections(bots: List<Bot>, now: Double, query: String? = null): List<Pair<BotSection, List<Bot>>> {
    val shown = bots.filter { it.matches(query) }
    val since = now - RECENT_DAYS * 86_400.0
    return shown.groupBy { bot ->
        val last = bot.chat?.takeIf { it.messageCount > 0 }?.lastActive ?: 0.0
        when {
            bot.pinned -> BotSection.Pinned
            last > 0 && last >= since -> BotSection.Recent
            else -> BotSection.Others
        }
    }.toList().sortedBy { it.first.ordinal }
}

/** Whether a search for [query] keeps the bot: its name, profile or description contains it. A blank query keeps every bot. */
internal fun Bot.matches(query: String?): Boolean {
    val wanted = query?.trim().orEmpty()
    return wanted.isEmpty() || listOf(title, profile, description).any { it.contains(wanted, ignoreCase = true) }
}

/**
 * What the Hidden section at the end of the Bots tab shows of the bots hidden from it, as Hermes
 * Desktop's roster does: nothing unless the user opened it, or a search matches some of them.
 *
 * @param expanded the user opened the section
 * @return the rows to show, and whether the section's heading is there at all
 */
internal fun hiddenSection(hidden: List<Bot>, expanded: Boolean, query: String?): Pair<Boolean, List<Bot>> {
    if (query.isNullOrBlank()) return (hidden.isNotEmpty()) to (if (expanded) hidden else emptyList())
    val found = hidden.filter { it.matches(query) }
    return found.isNotEmpty() to found
}

/**
 * Whether the bot has said something the user has not seen: its chat moved on after the last time
 * the user saw it here. A bot never seen before counts as seen (so that the first visit is not all
 * bold), and so does a chat whose last word was the user's.
 *
 * @param seen when each bot's chat was last seen, as its `lastActive`, by profile
 * @param lastWasMine the newest message is the user's own, where known
 */
internal fun Bot.unread(seen: Map<String, Double>, lastWasMine: Boolean = false): Boolean {
    val chat = chat?.takeIf { it.messageCount > 0 } ?: return false
    if (lastWasMine) return false
    val last = seen[profile] ?: return false
    return chat.lastActive > last
}

/**
 * What the bot is doing now: its own chat answering or waiting for an approval, as the live
 * sessions say, else a background worker that reported in the last [WORKER_FRESH_SECONDS].
 */
internal fun Bot.activity(live: List<ActiveChatSession>, now: Double): ChatActivity? {
    val own = chat?.id?.let { id -> live.firstOrNull { it.sessionKey == id } }
    when (own?.status) {
        "starting", "working", "streaming", "resuming" -> return ChatActivity.Running
        "waiting" -> return if (own.requiresApproval) ChatActivity.NeedsApproval else ChatActivity.Waiting
    }
    return ChatActivity.Running.takeIf { workerActive > 0 && now - workerActive <= WORKER_FRESH_SECONDS }
}

/** Workers report at least once a minute; twice that and a little is still running. */
internal const val WORKER_FRESH_SECONDS = 150
