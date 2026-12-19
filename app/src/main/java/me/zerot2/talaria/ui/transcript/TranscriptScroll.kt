package me.zerot2.talaria.ui.transcript

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.launch
import me.zerot2.talaria.chat.AssistantItem
import me.zerot2.talaria.chat.UserItem
import me.zerot2.talaria.chat.UserTag
import kotlin.math.exp

internal data class ReadingKey(val dashboard: String, val account: String, val profile: String, val chat: String)

// Process-local. A null row means the reader reached the end.
internal data class ReadingPlace(val reply: String?, val row: String?, val offset: Int = 0)
internal object ReadingPlaces : LinkedHashMap<ReadingKey, ReadingPlace>(64, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ReadingKey, ReadingPlace>) = size > 128
}

internal fun List<TranscriptRow>.latestReply(): String? {
    for (row in asReversed()) {
        when (val message = row.message) {
            is UserItem -> if (message.tag == UserTag.None || message.tag == UserTag.Redirected) return null
            is AssistantItem -> if (message.text.isNotBlank()) return row.key
            else -> Unit
        }
    }
    return null
}

internal data class ReadingTarget(val index: Int, val offset: Int)

internal fun List<TranscriptRow>.readingTarget(saved: ReadingPlace?, before: Int): ReadingTarget? {
    val reply = latestReply()
    if (saved != null && saved.reply == reply) {
        val key = saved.row ?: return null
        val index = indexOfFirst { it.key == key }
        if (index >= 0) return ReadingTarget(before + index, saved.offset)
    }
    return reply?.let { ReadingTarget(before + indexOfLast { it.key == reply }, 0) }
}

/** Changes that the reader initiated. Incoming text, tools and stored receipts are not requests. */
internal data class TranscriptScrollRequest(val prompt: String?, val waiting: Int, val command: String?) {
    fun advances(previous: TranscriptScrollRequest): Boolean =
        (prompt != null && prompt != previous.prompt) || waiting > previous.waiting ||
            (command != null && command != previous.command)
}

internal fun TranscriptState.scrollRequest() = TranscriptScrollRequest(
    (items.lastOrNull() as? UserItem)?.key?.takeIf { it.startsWith("live") },
    waiting.size,
    commandOutputs.lastOrNull()?.key,
)

internal enum class ScrollAction { Resume, Pause, Wait, Follow }

internal fun scrollAction(
    more: Boolean, moving: Boolean, backward: Boolean, paused: Boolean, automatic: Boolean = false,
) = when {
    // Never interpret our own automatic motion as a gesture.
    automatic -> ScrollAction.Wait
    !more -> ScrollAction.Resume
    moving && backward -> ScrollAction.Pause
    moving || paused -> ScrollAction.Wait
    else -> ScrollAction.Follow
}

/** About 60 ms per decay time. New lines extend the target without restarting a tween. */
internal fun followStep(remaining: Int, elapsedMs: Float): Float {
    if (remaining <= 0) return 0f
    val fraction = 1f - exp(-elapsedMs.coerceIn(0f, 50f) / 60f)
    return (remaining * fraction).coerceAtLeast(1f)
}

internal data class ReadingAnchor(
    val index: Int, val offset: Int, val count: Int, val atBottom: Boolean, val moving: Boolean,
    val turn: String? = null,
) {
    // A short opening reply already fits. A new prompt from another client ends
    // the initial hold, but remeasuring the same Markdown or reading history does not.
    fun nextTurnAtBottom(previous: ReadingAnchor?): Boolean =
        previous?.atBottom == true && !moving && turn != null && turn != previous.turn

    // A drag, fling, or a discrete jump towards history pauses following. An older
    // page being prepended changes the indices but keeps the same visible key.
    fun leftBottom(previous: ReadingAnchor?): Boolean = !atBottom && (moving ||
        previous != null && previous.count == count &&
        (index < previous.index || index == previous.index && offset < previous.offset))
}

@Composable
internal fun rememberReadingPause(list: LazyListState, initial: ReadingTarget?, turn: String?): MutableState<Boolean> {
    val currentTurn by rememberUpdatedState(turn)
    val paused = rememberSaveable { mutableStateOf(false) }
    var placed by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(list) {
        var opening = !placed && initial != null
        if (opening && initial != null) {
            paused.value = true
            list.scrollToItem(initial.index, initial.offset)
        }
        placed = true
        var automatic by mutableStateOf(false)
        var previous: ReadingAnchor? = null
        snapshotFlow {
            // Read only placed rows so a jump and its updated scroll range arrive together.
            val layout = list.layoutInfo
            val first = layout.visibleItemsInfo.firstOrNull()
            val anchor = ReadingAnchor(first?.index ?: 0, -(first?.offset ?: 0), layout.totalItemsCount,
                !list.canScrollForward, list.isScrollInProgress, currentTurn)
            Triple(anchor, automatic, paused.value)
        }.collect { (anchor, following, holding) ->
            if (anchor.count == 0) return@collect
            val before = previous
            previous = anchor
            // Streaming Markdown can initially measure just a line before growing
            // to its full height. That temporary bottom isn't a request to follow.
            if (opening && anchor.nextTurnAtBottom(before)) {
                opening = false
                paused.value = false
            }
            if (anchor.moving || !holding) opening = false
            if (opening && anchor.atBottom) return@collect
            val left = anchor.leftBottom(before)
            val action = scrollAction(!anchor.atBottom, anchor.moving || left, left, holding, following)
            when (action) {
                ScrollAction.Resume -> paused.value = false
                ScrollAction.Pause -> paused.value = true
                ScrollAction.Wait -> Unit
                // A drag cancels this child scroll, leaving the observer alive for the next one.
                ScrollAction.Follow -> if (before == null) {
                    list.requestScrollToItem(anchor.count - 1, END_OFFSET)
                } else launch {
                    automatic = true
                    try {
                        list.followLatest { paused.value }
                    } finally {
                        automatic = false
                    }
                }
            }
        }
    }
    return paused
}


private suspend fun LazyListState.followLatest(paused: () -> Boolean) {
    scroll {
        var previous = withFrameNanos { it }
        while (canScrollForward && !paused()) {
            val now = withFrameNanos { it }
            val info = layoutInfo
            val last = info.visibleItemsInfo.lastOrNull() ?: break
            // Include trailing padding. Measure again after every frame as new text arrives.
            val gap = last.offset + last.size + info.afterContentPadding - info.viewportEndOffset
            val distance = if (last.index < info.totalItemsCount - 1) {
                maxOf(gap, info.viewportSize.height / 2)
            } else gap
            val step = followStep(distance.coerceAtLeast(1), (now - previous) / 1_000_000f)
            if (scrollBy(step) == 0f) break
            previous = now
        }
    }
}
