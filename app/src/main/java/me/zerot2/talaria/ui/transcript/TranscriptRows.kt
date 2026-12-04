package me.zerot2.talaria.ui.transcript

import androidx.compose.runtime.Immutable
import me.zerot2.talaria.R
import me.zerot2.talaria.chat.AgentItem
import me.zerot2.talaria.chat.AssistantItem
import me.zerot2.talaria.chat.NoticeItem
import me.zerot2.talaria.chat.ToolItem
import me.zerot2.talaria.chat.TranscriptItem
import me.zerot2.talaria.chat.UserItem

internal enum class TranscriptDetail(val label: Int, val icon: Int) {
    Thinking(R.string.transcript_thinking, R.drawable.ic_thinking),
    Delegation(R.string.transcript_delegation, R.drawable.ic_group),
    Terminal(R.string.transcript_terminal, R.drawable.ic_terminal),

    /** Every other tool the agent used: folded away like the rest, so that a long run of them takes no room in the chat. */
    Tools(R.string.transcript_tool, R.drawable.ic_tool),
}

internal val TranscriptItem.detailKind: TranscriptDetail?
    get() = when (this) {
        is AssistantItem -> if (reasoning.isNotEmpty()) TranscriptDetail.Thinking else null
        is AgentItem -> TranscriptDetail.Delegation
        is ToolItem -> when (name) {
            "delegate_task" -> TranscriptDetail.Delegation
            "terminal" -> TranscriptDetail.Terminal
            else -> TranscriptDetail.Tools
        }
        else -> null
    }

// Never changed once made: said so that a row is compared by what it holds, and one that holds the same is not drawn again.
@Immutable
internal data class TranscriptRow(val message: TranscriptItem?, val details: List<TranscriptItem>) {
    val key: String get() = message?.key ?: details.first().key
    val detailGroups: Map<TranscriptDetail, List<TranscriptItem>> =
        if (details.isEmpty()) emptyMap() else details.groupBy { requireNotNull(it.detailKind) }.toSortedMap()

    /** When the row's message was stored, in Unix seconds; 0 when it is not known. */
    val time: Double
        get() = when (message) {
            is UserItem -> message.time
            is AssistantItem -> message.time
            is NoticeItem -> message.time
            else -> 0.0
        }

    fun containsKey(key: String) = message?.key == key || details.any { it.key == key }
    fun detailGroup(key: String) = detailGroups.values.firstOrNull { group -> group.any { it.key == key } }
}

/** Keep a turn's details with its assistant, including when tools or notices precede the reply. */
internal fun transcriptRows(items: List<TranscriptItem>): List<TranscriptRow> {
    val rows = mutableListOf<TranscriptRow>()
    val pending = mutableListOf<TranscriptItem>()
    var lastAssistant = -1

    fun finishTurn() {
        if (pending.isNotEmpty()) {
            if (lastAssistant < 0) rows += TranscriptRow(null, pending.toList())
            else {
                val reply = rows[lastAssistant]
                rows[lastAssistant] = reply.copy(details = reply.details + pending)
            }
            pending.clear()
        }
        lastAssistant = -1
    }

    for (item in items) {
        if (item is UserItem) finishTurn()
        if (item.detailKind != null) {
            pending += item
            if (item !is AssistantItem || (item.text.isEmpty() && item.media.isEmpty() && !item.failed && item.reactions.isEmpty())) continue
        }
        if (item is AssistantItem) {
            lastAssistant = rows.size
            rows += TranscriptRow(item, pending.toList())
            pending.clear()
        } else {
            rows += TranscriptRow(item, emptyList())
        }
    }
    finishTurn()
    return rows
}
