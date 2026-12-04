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
    val wanted = query?.trim().orEmpty()
    val shown = if (wanted.isEmpty()) bots else bots.filter { bot ->
        listOf(bot.title, bot.profile, bot.description).any { it.contains(wanted, ignoreCase = true) }
    }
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
        "waiting" -> if (own.requiresApproval) return ChatActivity.NeedsApproval
    }
    return ChatActivity.Running.takeIf { workerActive > 0 && now - workerActive <= WORKER_FRESH_SECONDS }
}

/** Workers report at least once a minute; twice that and a little is still running. */
internal const val WORKER_FRESH_SECONDS = 150
