package me.zerot2.talaria.ui.transcript

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.launch
import me.zerot2.talaria.chat.UserItem
import kotlin.math.exp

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
    // lastScrolledBackward can still describe the drag before a jump until our first frame.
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

@Composable
internal fun rememberReadingPause(list: LazyListState): MutableState<Boolean> {
    val paused = rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(list) {
        var automatic by mutableStateOf(false)
        snapshotFlow {
            scrollAction(list.canScrollForward, list.isScrollInProgress, list.lastScrolledBackward, paused.value, automatic)
        }.collect { action ->
            when (action) {
                ScrollAction.Resume -> paused.value = false
                ScrollAction.Pause -> paused.value = true
                ScrollAction.Wait -> Unit
                // A drag cancels this child scroll, leaving the observer alive for the next one.
                ScrollAction.Follow -> launch {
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
            // The end marker follows the last row by one gap. For longer
            // distances approach a screen at a time, measuring again each frame.
            val gap = last.offset + last.size + info.mainAxisItemSpacing - info.viewportEndOffset
            val distance = if (last.index < info.totalItemsCount - 2) {
                maxOf(gap, info.viewportSize.height / 2)
            } else gap
            val step = followStep(distance.coerceAtLeast(1), (now - previous) / 1_000_000f)
            if (scrollBy(step) == 0f) break
            previous = now
        }
    }
}
