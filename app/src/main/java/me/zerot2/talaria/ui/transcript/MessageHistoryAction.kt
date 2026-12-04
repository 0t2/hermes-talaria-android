package me.zerot2.talaria.ui.transcript

import me.zerot2.talaria.chat.AssistantItem
import me.zerot2.talaria.chat.Link
import me.zerot2.talaria.chat.TranscriptItem
import me.zerot2.talaria.chat.UserItem
import me.zerot2.talaria.chat.storedRowId

internal data class MessageHistoryAction(
    val key: String,
    val turn: Long,
    val words: String,
    val retry: Boolean,
    val attachments: List<String?>,
)

internal fun TranscriptState.historyAction(item: TranscriptItem): MessageHistoryAction? {
    if (link != Link.Ready || running || compressing || commandRunning || pending.isNotEmpty() || waiting.isNotEmpty()) return null
    return when (item) {
        is UserItem -> item.replayableRow()?.let { MessageHistoryAction(item.key, it, item.text, retry = false, attachments = item.attachmentPaths) }
        is AssistantItem -> {
            if (item.failed || item.text.isBlank() || storedRowId(item.key) == null) return null
            val lastTurn = items.indexOfLast { it is UserItem }
            val user = items.getOrNull(lastTurn) as? UserItem ?: return null
            val turn = user.replayableRow() ?: return null
            val latest = items.subList(lastTurn + 1, items.size).lastOrNull { it is AssistantItem && (it.text.isNotBlank() || it.failed) }
            if (latest?.key == item.key) MessageHistoryAction(item.key, turn, user.text, retry = true, attachments = user.attachmentPaths) else null
        }
        else -> null
    }
}

private fun UserItem.replayableRow(): Long? =
    storedRowId(key).takeIf {
        (text.isNotBlank() || attachments.isNotEmpty()) && attachments.size == attachmentPaths.size &&
            attachments.indices.all { attachmentPaths[it] != null || attachments[it] == "image" }
    }

internal fun withRestoredTurn(text: String, draft: String): String =
    if (draft.isEmpty() || text.isEmpty()) text.ifEmpty { draft } else "$text\n\n$draft"
