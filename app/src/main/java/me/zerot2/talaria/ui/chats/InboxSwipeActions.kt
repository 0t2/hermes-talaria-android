package me.zerot2.talaria.ui.chats

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import me.zerot2.talaria.R
import me.zerot2.talaria.chat.SessionRow
import me.zerot2.talaria.ui.theme.Spacing

/** Only the row currently being dragged can expose actionable buttons. */
internal class InboxSwipes {
    var active by mutableStateOf<AnchoredDraggableState<Boolean>?>(null)
    val isOpen get() = active?.settledValue == true
    fun close() { active = null }
}

@Composable
internal fun SwipeableChatRow(
    chat: SessionRow,
    selected: Boolean,
    archived: Boolean,
    swipes: InboxSwipes,
    onOpen: () -> Unit,
    onMore: () -> Unit,
    onPin: () -> Unit,
    onArchive: () -> Unit,
    preview: String? = null,
    previewLoading: Boolean = false,
    avatar: Boolean = true,
    showPin: Boolean = true,
    running: Boolean = false,
    waiting: Boolean = false,
) {
    val pin = stringResource(if (chat.pinned) R.string.chat_unpin else R.string.chat_pin)
    val archive = stringResource(if (archived) R.string.chat_unarchive else R.string.chat_archive)
    val trayWidth = 168.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.5f)
    val initialWidth = with(LocalDensity.current) { trayWidth.toPx() }
    val drag = remember(swipes) {
        AnchoredDraggableState(false, DraggableAnchors { false at 0f; true at -initialWidth })
    }
    val interactions = remember { MutableInteractionSource() }
    val active = swipes.active === drag
    val actionable = active && drag.settledValue
    val displaced by remember(drag) { derivedStateOf { drag.offset != 0f } }
    LaunchedEffect(swipes, drag) {
        interactions.interactions.collect { if (it is DragInteraction.Start) swipes.active = drag }
    }
    LaunchedEffect(active, drag) {
        if (!active && drag.offset != 0f) drag.animateTo(false)
    }
    DisposableEffect(swipes, drag) {
        onDispose { if (swipes.active === drag) swipes.close() }
    }
    fun pick(action: () -> Unit) {
        swipes.close()
        action()
    }

    val showTray = active || displaced
    val clip = if (showTray) Modifier.clipToBounds() else Modifier
    Box(Modifier.fillMaxWidth().then(clip).anchoredDraggable(
        state = drag, orientation = Orientation.Horizontal, interactionSource = interactions,
    )) {
        val tray = Modifier.align(Alignment.CenterEnd).width(trayWidth).onSizeChanged { size ->
            val openOffset = -size.width.toFloat()
            if (drag.anchors.positionOf(true) != openOffset) {
                drag.updateAnchors(DraggableAnchors { false at 0f; true at openOffset })
            }
        }
        if (showTray) {
            val colors = MaterialTheme.colorScheme
            Row(
                modifier = tray
                    .offset { IntOffset((drag.offset - drag.anchors.positionOf(true)).roundToInt(), 0) }
                    .then(if (actionable) Modifier else Modifier.clearAndSetSemantics {})
                    .padding(start = 2.dp, end = Spacing.small),
                horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
            ) {
                SwipeAction(pin, R.drawable.ic_pin, colors.secondaryContainer, colors.onSecondaryContainer,
                    actionable, { pick(onPin) }, Modifier.weight(1f))
                SwipeAction(archive, R.drawable.ic_archive, colors.surfaceContainerHighest, colors.onSurface,
                    actionable, { pick(onArchive) }, Modifier.weight(1f))
            }
        } else {
            // Measure the anchor width in narrow panes without composing hidden buttons.
            Spacer(tray)
        }
        val shortcuts = Modifier.semantics {
            if (!actionable) customActions = listOf(
                CustomAccessibilityAction(pin) { pick(onPin); true },
                CustomAccessibilityAction(archive) { pick(onArchive); true },
            )
        }
        Box(Modifier.fillMaxWidth().offset { IntOffset(drag.offset.roundToInt(), 0) }) {
            ChatRow(chat, selected = selected, preview = preview, previewLoading = previewLoading, modifier = shortcuts,
                avatar = avatar, showPin = showPin, running = running, waiting = waiting,
                onClick = { if (drag.offset != 0f) swipes.close() else pick(onOpen) },
                onLongClick = { pick(onMore) })
        }
    }
}

@Composable
private fun SwipeAction(label: String, icon: Int, fill: Color, ink: Color, enabled: Boolean, click: () -> Unit, modifier: Modifier) {
    Column(
        modifier.clip(MaterialTheme.shapes.medium).background(fill).clickable(enabled = enabled, role = Role.Button, onClick = click)
            .heightIn(min = 48.dp).padding(horizontal = 3.dp, vertical = Spacing.extraSmall),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Icon(painterResource(icon), null, modifier = Modifier.size(18.dp), tint = ink)
        Text(label, style = MaterialTheme.typography.labelSmall, color = ink, maxLines = 2,
            overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
    }
}
