package me.zerot2.talaria.ui.transcript

import me.zerot2.talaria.chat.AssistantItem
import me.zerot2.talaria.chat.LiveSnapshot
import me.zerot2.talaria.chat.NoticeItem
import me.zerot2.talaria.chat.Reaction
import me.zerot2.talaria.chat.StoredTrace
import me.zerot2.talaria.chat.ToolItem
import me.zerot2.talaria.chat.TranscriptItem
import me.zerot2.talaria.chat.UserItem
import me.zerot2.talaria.chat.UserTag
import me.zerot2.talaria.chat.splitAttachments

/** Built alongside a REST transcript. A replay can hide the end of it without changing these positions. */
internal class StoredHistory(
    val items: List<TranscriptItem>,
    val unfinished: Boolean = true,
    val preview: me.zerot2.talaria.chat.PreviewBookmark? = null,
) {
    val positions: Map<String, Int>
    val newestRow: Long

    init {
        var last = 0L
        val indexByKey = HashMap<String, Int>(items.size)
        items.forEachIndexed { index, item ->
            indexByKey[item.key] = index
            rowOf(item.key)?.let { last = maxOf(last, it) }
        }
        positions = indexByKey
        newestRow = last
    }
}

/**
 * What a chat shows: the [stored] items, with the [live] ones laid over them.
 *
 * A live item takes the place of the stored item it stands for (see [standingFor]), and keeps the
 * time and reactions only the stored row has. The live items that stand for none keep their order
 * among the others: each goes before the next live item that has a place, or at the end. So a
 * notice or an agent's card stays where it happened.
 */
internal fun layOver(
    history: StoredHistory, live: LiveSnapshot, reactions: Map<String, List<Reaction>> = emptyMap(),
): List<TranscriptItem> {
    val stored = history.items
    var liveItems = live.items
    val inputs = live.resumedInputs
    if (liveItems.isEmpty() && inputs.isEmpty() && reactions.isEmpty()) return stored
    var shown = stored
    val replaying = liveItems.isNotEmpty() && live.coversOpenTurn
    if (replaying || inputs.isNotEmpty()) {
        // The reply in progress is shown from the live side in full; the part of it the
        // server has stored so far follows the message it answers. That is usually the last
        // stored user message, but a steered or waiting message is stored after it.
        val opener = inputs.firstOrNull { it.tag == UserTag.None }
        val asked = opener?.text ?: live.openPrompt?.let { splitAttachments(it).text }
        // Legacy gateways also persist the waiting prompt as an ordinary user row.
        val waiting = liveItems.filterIsInstance<UserItem>().lastOrNull { it.tag == UserTag.Queued }
        val end = if (waiting != null && (shown.lastOrNull() as? UserItem)?.text == waiting.text &&
            (shown.last() as UserItem).tag == UserTag.None) shown.size - 1 else shown.size
        // Never replace an earlier finished answer just because the question was repeated.
        val last = shown.subList(0, end).indexOfLast {
            it is UserItem && it.tag != UserTag.Steered && isStoredMessage(it)
        }
        val prompt = when {
            last < 0 || (inputs.isNotEmpty() && live.running && !history.unfinished) -> -1
            asked != null && (shown[last] as UserItem).text != asked -> -1
            else -> last
        }
        // The page may start mid-turn, after the opening row. Count only the steers
        // from this turn, not identical text from an earlier completed exchange.
        val tail = when {
            prompt >= 0 -> shown.subList(prompt + 1, shown.size)
            last < 0 && history.unfinished -> shown
            else -> emptyList()
        }
        val replaceTail = replaying && prompt >= 0
        if (inputs.isEmpty()) {
            if (replaceTail) liveItems = replayWithSteers(tail, liveItems)
        } else {
            val storedSteers = tail.filterIsInstance<UserItem>().filter { it.tag == UserTag.Steered }
                .map { it.text }.toMutableList()
            val split = live.resumedAfter.coerceIn(0, liveItems.size)
            val replay = liveItems.subList(0, split)
            val later = liveItems.subList(split, liveItems.size)
            liveItems = buildList {
                if (opener != null && prompt < 0) add(opener)
                // Place saved steers at their tool boundaries before adding the missing
                // occurrences. A later identical follow-up must not consume one of them.
                addAll(if (replaceTail) replayWithSteers(tail, replay) else replay)
                for (item in inputs) {
                    if (item.tag == UserTag.Steered && !storedSteers.remove(item.text)) add(item)
                }
                addAll(later)
            }
        }
        if (replaceTail) shown = shown.subList(0, prompt + 1)
    }
    val slots = standingFor(history, shown, liveItems, live.traces)
    if (slots.isEmpty() && reactions.isEmpty()) return joined(shown, liveItems)
    val replacements = HashMap<String, TranscriptItem>(slots.size)
    val extra = ArrayList<Pair<Int, TranscriptItem>>(liveItems.size - slots.size)
    // Walking backwards gives every unstored item its next stored neighbour, or the end.
    var next = shown.size
    for (item in liveItems.asReversed()) {
        val key = slots[item.key]
        if (key == null) {
            extra += next to (reactions[item.key]?.let { item.withReactions(it) } ?: item)
        } else {
            next = history.positions.getValue(key)
            replacements[key] = standIn(shown[next], item)
        }
    }
    // The UI keys a replacement by the stored row, and an unmatched live message by
    // its own key. Apply even an empty reaction list, which clears an older reaction.
    for ((key, list) in reactions) {
        val index = history.positions[key]?.takeIf { it < shown.size } ?: continue
        replacements[key] = (replacements[key] ?: shown[index]).withReactions(list)
    }
    // Receipts can arrive out of order. Keep the original order within each group of extras.
    extra.reverse()
    extra.sortBy { it.first }
    return OverlaidTranscript(history, shown.size + extra.size, replacements, extra)
}

/** Steers are stored between tools but are not part of the assistant delta stream.
 * Match each live steer at most once, even when two messages have identical text. */
private fun replayWithSteers(tail: List<TranscriptItem>, replay: List<TranscriptItem>): List<TranscriptItem> {
    if (tail.none { it is UserItem && it.tag == UserTag.Steered }) return replay
    val tools = replay.withIndex().filter { it.value is ToolItem }.associate { it.value.key to it.index }
    val steers = replay.filterIsInstance<UserItem>().filter { it.tag == UserTag.Steered }.toMutableList()
    val missing = mutableMapOf<Int, MutableList<UserItem>>()
    var cursor = 0
    for (item in tail) {
        if (item is ToolItem) tools[item.key]?.let { cursor = maxOf(cursor, it + 1) }
        if (item !is UserItem || item.tag != UserTag.Steered) continue
        val match = steers.indexOfFirst { it.text == item.text }
        if (match >= 0) steers.removeAt(match) else missing.getOrPut(cursor) { mutableListOf() }.add(item)
    }
    if (missing.isEmpty()) return replay
    return buildList {
        replay.forEachIndexed { i, item ->
            missing[i]?.let { addAll(it) }
            add(item)
        }
        missing[replay.size]?.let { addAll(it) }
    }
}

private fun TranscriptItem.withReactions(list: List<Reaction>): TranscriptItem = when (this) {
    is AssistantItem -> copy(reactions = list)
    is UserItem -> copy(reactions = list)
    else -> this
}

/** Resolve a visible index without copying the stored rows between live replacements. */
private class OverlaidTranscript(
    private val history: StoredHistory,
    override val size: Int,
    private val replacements: Map<String, TranscriptItem>,
    private val extra: List<Pair<Int, TranscriptItem>>,
) : AbstractList<TranscriptItem>(), RandomAccess {
    // An insertion moves one place to the right for each earlier insertion.
    private val positions = IntArray(extra.size) { extra[it].first + it }

    override fun get(index: Int): TranscriptItem {
        if (index !in indices) throw IndexOutOfBoundsException("Index $index, size $size")
        val match = positions.binarySearch(index)
        if (match >= 0) return extra[match].second
        val preceding = -match - 1
        val original = history.items[index - preceding]
        return replacements[original.key] ?: original
    }

    // Messages remembers the prefix before the latest turn. Keep just its edits so the
    // comparison below also applies to that prefix and it cannot retain an old live tail.
    override fun subList(fromIndex: Int, toIndex: Int): List<TranscriptItem> {
        if (fromIndex != 0 || toIndex !in 0..size) return super.subList(fromIndex, toIndex)
        if (toIndex == 0) return emptyList()
        if (toIndex == size) return this
        val match = positions.binarySearch(toIndex)
        val inserted = if (match >= 0) match else -match - 1
        val storedEnd = toIndex - inserted
        return OverlaidTranscript(history, toIndex,
            replacements.filterKeys { history.positions.getValue(it) < storedEnd }, extra.take(inserted))
    }

    // Compose compares both the entire state and the remembered prefix. When the base
    // snapshot and the edited slots coincide, all other positions are equal by construction.
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other is OverlaidTranscript && history === other.history && size == other.size &&
            positions.contentEquals(other.positions) && replacements.keys == other.replacements.keys
        ) return replacements == other.replacements && extra == other.extra
        return super.equals(other)
    }

    override fun hashCode() = super.hashCode()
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
 *   so it stands for a stored failed reply whatever either says, where it can only be its own
 *   (see [bindFailures]).
 *
 * Each stored item stands for one live item at most, so the same words sent twice show twice
 * until both are stored. Live items that are never stored (notices, agents' cards, messages still
 * waiting or dropped) stand for nothing.
 */
private fun standingFor(
    history: StoredHistory, stored: List<TranscriptItem>, liveItems: List<TranscriptItem>, traces: Map<String, StoredTrace>,
): Map<String, String> {
    fun position(key: String) = history.positions[key]?.takeIf { it < stored.size }
    val taken = HashSet<String>()
    val slots = HashMap<String, String>()
    for (item in liveItems) {
        if (position(item.key) != null && taken.add(item.key)) slots[item.key] = item.key
    }
    liveItems.forEachIndexed { i, item ->
        if (item.key in slots || !isThinkingOnly(item)) return@forEachIndexed
        val call = slots[(liveItems.getOrNull(i + 1) as? ToolItem)?.key] ?: return@forEachIndexed
        val holder = position(call)?.let { stored.getOrNull(it - 1) } ?: return@forEachIndexed
        if (isThinkingOnly(holder) && taken.add(holder.key)) slots[item.key] = holder.key
    }
    for (item in liveItems) {
        if (item.key in slots || !isStoredMessage(item)) continue
        val row = traces[item.key]?.row ?: (item as? AssistantItem)?.storedRow ?: continue
        val key = "m$row"
        val target = position(key)?.let { stored[it] } ?: continue
        if (sameKind(item, target) && taken.add(key)) slots[item.key] = key
    }
    for (item in liveItems) {
        if (item.key in slots || !isStoredMessage(item)) continue
        val trace = traces[item.key] ?: continue
        if (trace.rows.isEmpty() && (trace.after ?: Long.MAX_VALUE) >= history.newestRow) continue
        val words = wordsOf(item) ?: continue
        fun matches(candidate: TranscriptItem) = candidate.key !in taken && isStoredMessage(candidate) &&
            wordsOf(candidate) == words && trace.admits(rowOf(candidate.key))
        // A steer that missed a failed turn can be stored as the next ordinary prompt.
        val match = stored.firstOrNull { sameKind(item, it) && matches(it) }
            ?: if (item is UserItem && item.tag == UserTag.Steered && trace.row == null) {
                stored.firstOrNull { it is UserItem && matches(it) }
            } else null
        if (match == null) continue
        taken += match.key
        slots[item.key] = match.key
    }
    if (liveItems.any(::isFailed)) bindFailures(stored, liveItems, traces, slots, taken)
    return slots
}

/**
 * A failed reply's stored copy is in Hermes' words, so only where it is tells which it is. One of a
 * turn whose receipt named its rows stands for a stored failed reply among them. Any other stands
 * for the first stored failed reply after its turn's user message and before the next stored
 * user message of anyone's: Hermes stores a turn's message, then the row that closes a failed
 * turn, before the next message. Its turn's message must be placed for sure (by a receipt, or by
 * its words) for it to stand for anything, so a failure is never moved into another turn; one
 * whose message is not placed shows twice instead.
 *
 * Known gap: a message whose turn failed before anything was stored, sent again in the same words
 * and failing again without a receipt, takes the second message's stored row by its words, and
 * its failure then the second failure's row.
 */
private fun bindFailures(
    stored: List<TranscriptItem>, liveItems: List<TranscriptItem>, traces: Map<String, StoredTrace>,
    slots: MutableMap<String, String>, taken: MutableSet<String>,
) {
    for (item in liveItems) {
        val trace = traces[item.key]?.takeIf { it.rows.isNotEmpty() } ?: continue
        if (item.key in slots || !isFailed(item)) continue
        val match = stored.firstOrNull { it.key !in taken && isFailed(it) && trace.admits(rowOf(it.key)) } ?: continue
        taken += match.key
        slots[item.key] = match.key
    }
    val messageRows = stored.filter(::isStoredUserRow).mapNotNull { rowOf(it.key) }.sorted()
    liveItems.forEachIndexed { i, item ->
        if (item.key in slots || !isFailed(item) || traces[item.key]?.rows?.isNotEmpty() == true) return@forEachIndexed
        // A steer never starts the turn it was sent into; one that never reached it is stored as the next turn's message.
        val asked = liveItems.subList(0, i).lastOrNull { it is UserItem && isStoredMessage(it) && it.tag != UserTag.Steered }
            ?: return@forEachIndexed
        val from = slots[asked.key]?.let(::rowOf) ?: traces[asked.key]?.row ?: return@forEachIndexed
        val until = messageRows.firstOrNull { it > from }
        val match = stored.firstOrNull {
            val row = rowOf(it.key)
            it.key !in taken && isFailed(it) && row != null && row > from && (until == null || row < until)
        } ?: return@forEachIndexed
        taken += match.key
        slots[item.key] = match.key
    }
}

/** A stored item made from a user's row: a message, or one Hermes shows as a notice (a scheduled report, a server-started turn). */
private fun isStoredUserRow(item: TranscriptItem) = rowOf(item.key) != null &&
    (item is UserItem || item is NoticeItem && item.kind in USER_ROW_NOTICES)

private val USER_ROW_NOTICES = setOf(
    "cron_report", "model_switch", "personality_switch", "auto_continue",
    "async_delegation_complete", "process_complete", "internal_notification",
)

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

private fun sameKind(a: TranscriptItem, b: TranscriptItem) =
    (a is UserItem && b is UserItem && (a.tag == UserTag.Steered) == (b.tag == UserTag.Steered)) ||
        (a is AssistantItem && b is AssistantItem)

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
