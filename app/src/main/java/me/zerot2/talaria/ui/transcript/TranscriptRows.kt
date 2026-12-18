package me.zerot2.talaria.ui.transcript

import androidx.compose.runtime.Immutable
import me.zerot2.talaria.R
import me.zerot2.talaria.chat.AgentItem
import me.zerot2.talaria.chat.AssistantItem
import me.zerot2.talaria.chat.NoticeItem
import me.zerot2.talaria.chat.ToolItem
import me.zerot2.talaria.chat.TranscriptItem
import me.zerot2.talaria.chat.UserItem
import me.zerot2.talaria.chat.UserTag

/** Two immutable snapshots in order, without copying all the earlier rows on each update. */
internal fun <T> joined(earlier: List<T>, latest: List<T>): List<T> = when {
    earlier.isEmpty() -> latest
    latest.isEmpty() -> earlier
    else -> JoinedList(earlier, latest)
}

private class JoinedList<T>(private val earlier: List<T>, private val latest: List<T>) : AbstractList<T>(), RandomAccess {
    override val size = earlier.size + latest.size
    override fun get(index: Int): T = if (index < earlier.size) earlier[index] else latest[index - earlier.size]

    // Before the first receipt the whole history is the prefix remembered by Messages.
    override fun subList(fromIndex: Int, toIndex: Int): List<T> = when {
        fromIndex == 0 && toIndex == earlier.size -> earlier
        fromIndex == earlier.size && toIndex == size -> latest
        fromIndex == 0 && toIndex in (earlier.size + 1) until size ->
            JoinedList(earlier, latest.subList(0, toIndex - earlier.size))
        else -> super.subList(fromIndex, toIndex)
    }

    override fun equals(other: Any?): Boolean = when {
        this === other -> true
        other is JoinedList<*> && earlier === other.earlier -> latest == other.latest
        else -> super.equals(other)
    }

    override fun hashCode() = super.hashCode()
}

/** Keep queued messages in the changing tail with the reply they follow. */
internal fun latestTurnStart(items: List<TranscriptItem>) =
    items.indexOfLast { it is UserItem && it.tag != UserTag.Queued }.coerceAtLeast(0)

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
            "clarify" -> if (clarification != null) null else TranscriptDetail.Tools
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
        if (item is UserItem || (item is ToolItem && item.clarification != null)) finishTurn()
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
