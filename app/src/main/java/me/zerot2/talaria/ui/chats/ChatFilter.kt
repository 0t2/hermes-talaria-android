package me.zerot2.talaria.ui.chats

import me.zerot2.talaria.R
import me.zerot2.talaria.chat.ChatActivity
import me.zerot2.talaria.chat.SessionRow
import me.zerot2.talaria.chat.UnsentStore

enum class ChatFilter(val label: Int) {
    NeedsYou(R.string.chats_needs_you),
    Unread(R.string.chat_unread),
    Running(R.string.status_running),
    Approvals(R.string.chat_activity_approval),
    Drafts(R.string.work_drafts),
    Idle(R.string.work_idle),
}

internal fun ChatListState.needsYou(id: String): Boolean =
    id in connections || activityAvailable && (activity[id] == ChatActivity.Waiting || activity[id] == ChatActivity.NeedsApproval)

internal fun ChatListState.matches(chat: SessionRow, drafts: Set<String>): Boolean = when (activityFilter) {
    null -> true
    ChatFilter.NeedsYou -> needsYou(chat.id)
    ChatFilter.Approvals -> activityAvailable && activity[chat.id] == ChatActivity.NeedsApproval
    ChatFilter.Running -> activityAvailable && activity[chat.id] == ChatActivity.Running
    ChatFilter.Unread -> chat.unread
    ChatFilter.Drafts -> chat.id in drafts
    ChatFilter.Idle -> activityAvailable && chat.id !in activity && chat.id !in connections
}

// Read only when the user asks for drafts. Queued and unconfirmed sends are not drafts.
internal suspend fun UnsentStore.draftsIn(scope: String, chats: List<SessionRow>): Set<String> = buildSet {
    for (chat in chats) {
        val saved = read(scope, chat.id) ?: continue
        if (saved.draft.isNotBlank() || saved.pastes.isNotEmpty() || saved.hostFiles.isNotEmpty()) add(chat.id)
    }
}

internal class SearchDestination(val label: String, val group: String, val aliases: String = "", val open: () -> Unit) {
    fun matches(query: String) = query.trim().let { term ->
        term.isNotEmpty() && (label.contains(term, ignoreCase = true) || aliases.contains(term, ignoreCase = true))
    }
}
