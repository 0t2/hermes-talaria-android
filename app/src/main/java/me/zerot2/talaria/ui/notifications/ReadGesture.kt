package me.zerot2.talaria.ui.notifications

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import me.zerot2.talaria.R
import kotlin.math.roundToInt

/** Only readable rows take horizontal drags. Requests and history are ordinary links. */
@Composable
internal fun ReadGesture(onRead: (() -> Unit)?, onOpen: () -> Unit, content: @Composable (Modifier) -> Unit) {
    if (onRead == null) {
        // A horizontal drag ending inside a link must not count as a tap.
        content(Modifier.draggable(rememberDraggableState { }, Orientation.Horizontal).clickable(onClick = onOpen))
        return
    }
    val label = stringResource(R.string.notify_action_read)
    val haptics = LocalHapticFeedback.current
    var menu by remember { mutableStateOf(false) }
    var width by remember { mutableFloatStateOf(0f) }
    var drag by remember { mutableFloatStateOf(0f) }
    val offset by animateFloatAsState(drag, if (drag == 0f) tween(160) else snap(), label = "read")
    Box(Modifier.fillMaxWidth().clipToBounds().onSizeChanged { width = it.width.toFloat() }) {
        if (offset < 0f) Box(Modifier.matchParentSize().background(Color(0xFF207443)), contentAlignment = Alignment.CenterEnd) {
            Icon(painterResource(R.drawable.ic_check), null, Modifier.padding(16.dp), tint = Color.White)
        }
        content(
            Modifier.offset { IntOffset(offset.roundToInt(), 0) }
                .background(MaterialTheme.colorScheme.surface)
                .draggable(
                    state = rememberDraggableState { drag = (drag + it).coerceIn(-width, 0f) },
                    orientation = Orientation.Horizontal,
                    onDragStopped = {
                        if (width > 0 && -drag >= width * 0.4f) {
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onRead()
                        }
                        drag = 0f
                    },
                )
                .combinedClickable(onClick = onOpen, onLongClick = { menu = true })
                .semantics { customActions = listOf(CustomAccessibilityAction(label) { onRead(); true }) },
        )
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text(label) }, onClick = { menu = false; onRead() })
        }
    }
}
