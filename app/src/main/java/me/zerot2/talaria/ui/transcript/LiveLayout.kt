package me.zerot2.talaria.ui.transcript

import me.zerot2.talaria.chat.AssistantItem
import me.zerot2.talaria.chat.LiveSnapshot
import me.zerot2.talaria.chat.StoredTrace
import me.zerot2.talaria.chat.ToolItem
import me.zerot2.talaria.chat.TranscriptItem
import me.zerot2.talaria.chat.UserItem
import me.zerot2.talaria.chat.UserTag
import me.zerot2.talaria.chat.splitAttachments

/**
 * What a chat shows: the [stored] items, with the [live] ones laid over them.
 *
 * A live item takes the place of the stored item it stands for (see [standingFor]), and keeps the
 * time and reactions only the stored row has. The live items that stand for none keep their order
 * among the others: each goes before the next live item that has a place, or at the end. So a
 * notice or an agent's card stays where it happened.
 */
internal fun layOver(stored: List<TranscriptItem>, live: LiveSnapshot): List<TranscriptItem> {
    val liveItems = live.items
    if (liveItems.isEmpty()) return stored
    var shown = stored
    if (live.coversOpenTurn) {
        // The reply in progress is shown from the live side in full; the part of it the
        // server has stored so far follows the message it answers. That is usually the last
        // stored user message, but a steered or waiting message is stored after it.
        val asked = live.openPrompt?.let { splitAttachments(it).text }
        val prompt = shown.indexOfLast { it is UserItem && it.text == asked }
            .takeIf { it >= 0 } ?: shown.indexOfLast { it is UserItem }
        if (prompt >= 0) shown = shown.subList(0, prompt + 1)
    }
    val slots = standingFor(shown, liveItems, live.traces)
    val liveByKey = liveItems.associateBy { it.key }
    val standIns = slots.entries.associate { (liveKey, storedKey) -> storedKey to liveByKey.getValue(liveKey) }
    val before = HashMap<String, List<TranscriptItem>>()
    val waiting = ArrayList<TranscriptItem>()
    for (item in liveItems) {
        val slot = slots[item.key]
        if (slot == null) {
            waiting += item
        } else if (waiting.isNotEmpty()) {
            before[slot] = before[slot].orEmpty() + waiting
            waiting.clear()
        }
    }
    val all = ArrayList<TranscriptItem>(shown.size + liveItems.size)
    for (item in shown) {
        before[item.key]?.let(all::addAll)
        val replacement = standIns[item.key]
        all += if (replacement == null) item else standIn(item, replacement)
    }
    all += waiting
    return all
}

/**
 * Which stored item each live item stands for, as live key to stored key. In order of evidence:
 * - the same key (a tool call's id, a card's id);
 * - for thinking with no words, before a tool call: the stored reply that holds that call, as the
 *   call's stored copy comes right after it;
 * - the row that the turn's receipt named for the message ([StoredTrace.row]);
 * - else a stored message of the same kind that reads the same (thinking with no words: thinks
 *   the same), among the rows the receipt named for the turn, or newer than the row the client
 *   held when it sent the turn. Taken in order, the older message the older row: when only one
 *   of two is stored yet, it is the one sent first. A failed reply is stored in Hermes' own words,
 *   so it stands for a stored failed reply among those rows whatever either says; one known only
 *   by where its turn began, for one older than where the next turn began.
 *
 * Each stored item stands for one live item at most, so the same words sent twice show twice
 * until both are stored. Live items that are never stored (notices, agents' cards, messages still
 * waiting or dropped) stand for nothing.
 */
internal fun standingFor(stored: List<TranscriptItem>, liveItems: List<TranscriptItem>, traces: Map<String, StoredTrace>): Map<String, String> {
    val storedByKey = stored.associateBy { it.key }
    val taken = HashSet<String>()
    val slots = HashMap<String, String>()
    for (item in liveItems) {
        if (item.key in storedByKey && taken.add(item.key)) slots[item.key] = item.key
    }
    val storedIndex = stored.withIndex().associate { (i, it) -> it.key to i }
    liveItems.forEachIndexed { i, item ->
        if (item.key in slots || !isThinkingOnly(item)) return@forEachIndexed
        val call = slots[(liveItems.getOrNull(i + 1) as? ToolItem)?.key] ?: return@forEachIndexed
        val holder = storedIndex[call]?.let { stored.getOrNull(it - 1) } ?: return@forEachIndexed
        if (isThinkingOnly(holder) && taken.add(holder.key)) slots[item.key] = holder.key
    }
    for (item in liveItems) {
        if (item.key in slots || !isStoredMessage(item)) continue
        val row = traces[item.key]?.row ?: (item as? AssistantItem)?.storedRow ?: continue
        val key = "m$row"
        val target = storedByKey[key] ?: continue
        if (sameKind(item, target) && taken.add(key)) slots[item.key] = key
    }
    // A failed reply's stored copy says nothing it can be told by, so where it is matters alone:
    // the turns the receipt named first, then a turn known only by where it began, up to where
    // the next turn began. A turn that failed before storing anything must not take a later one's.
    for (precise in listOf(true, false)) {
        liveItems.forEachIndexed { i, item ->
            if (item.key in slots || !isFailed(item)) return@forEachIndexed
            val trace = traces[item.key]?.takeIf { it.rows.isNotEmpty() == precise } ?: return@forEachIndexed
            val before = if (precise) null else nextTurnStart(liveItems, i, traces)
            val match = stored.firstOrNull {
                val row = rowOf(it.key)
                it.key !in taken && isFailed(it) && trace.admits(row) && (before == null || before(row))
            } ?: return@forEachIndexed
            taken += match.key
            slots[item.key] = match.key
        }
    }
    for (item in liveItems) {
        if (item.key in slots || !isStoredMessage(item)) continue
        val trace = traces[item.key] ?: continue
        val words = wordsOf(item) ?: continue
        val match = stored.firstOrNull {
            it.key !in taken && sameKind(item, it) && isStoredMessage(it) && wordsOf(it) == words && trace.admits(rowOf(it.key))
        } ?: continue
        taken += match.key
        slots[item.key] = match.key
    }
    return slots
}

/**
 * Where the turn after the live item at [index] began, as a test of a row being older: the row
 * stored for the next message sent, or the newest row the client held when it sent it. Null when
 * no later message says.
 */
private fun nextTurnStart(liveItems: List<TranscriptItem>, index: Int, traces: Map<String, StoredTrace>): ((Long?) -> Boolean)? {
    for (next in liveItems.subList(index + 1, liveItems.size)) {
        if (next !is UserItem) continue
        val trace = traces[next.key] ?: continue
        trace.row?.let { start -> return { row -> row != null && row < start } }
        trace.after?.let { held -> return { row -> row != null && row <= held } }
    }
    return null
}

private fun StoredTrace.admits(row: Long?): Boolean = when {
    row == null -> false
    rows.isNotEmpty() -> row in rows
    else -> after != null && row > after!!
}

private fun isStoredMessage(item: TranscriptItem): Boolean = when (item) {
    is UserItem -> item.tag != UserTag.Queued && item.tag != UserTag.Dropped
    is AssistantItem -> !item.failed
    else -> false
}

private fun isFailed(item: TranscriptItem) = item is AssistantItem && item.failed

/** A reply that is thinking alone: what a model thought before it called a tool. */
private fun isThinkingOnly(item: TranscriptItem) =
    item is AssistantItem && !item.failed && item.text.isBlank() && item.media.isEmpty() && item.reasoning.isNotBlank()

private fun sameKind(a: TranscriptItem, b: TranscriptItem) = (a is UserItem && b is UserItem) || (a is AssistantItem && b is AssistantItem)

/** What a message says; for thinking with no words, what it thinks, marked so as never to equal words. */
private fun wordsOf(item: TranscriptItem): String? = when (item) {
    is UserItem -> item.text.trim()
    is AssistantItem -> item.text.trim().ifEmpty { item.reasoning.trim().takeIf { it.isNotEmpty() }?.let { "\u0000$it" }.orEmpty() }
    else -> null
}?.takeIf { it.isNotEmpty() }

/** The row a stored item was built from: `m<row>`, with a commentary's `c<n>` or a repeat's `@<row>` after it. */
private fun rowOf(key: String): Long? = STORED_ITEM_KEY.matchEntire(key)?.groupValues?.get(1)?.toLongOrNull()

private val STORED_ITEM_KEY = Regex("m(\\d+)(?:c\\d+)?(?:@\\d+)?")

/** The live [replacement] in the place of the stored [item]: under its key, with what only the stored row knows. */
private fun standIn(item: TranscriptItem, replacement: TranscriptItem): TranscriptItem = when {
    item is ToolItem && replacement is ToolItem -> replacement.copy(
        label = replacement.label.ifEmpty { item.label }, summary = replacement.summary.ifEmpty { item.summary },
        arguments = replacement.arguments.ifEmpty { item.arguments }, result = replacement.result ?: item.result,
    )
    // Only the stored row says when a message was written, and keeps the reactions given to it.
    replacement is AssistantItem && item is AssistantItem -> replacement.copy(
        key = item.key, time = replacement.time.takeIf { it != 0.0 } ?: item.time,
        reactions = replacement.reactions.ifEmpty { item.reactions },
    )
    replacement is UserItem && item is UserItem -> replacement.copy(
        key = item.key, time = replacement.time.takeIf { it != 0.0 } ?: item.time,
        reactions = replacement.reactions.ifEmpty { item.reactions },
    )
    else -> replacement
}
