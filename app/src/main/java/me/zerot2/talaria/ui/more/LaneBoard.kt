package me.zerot2.talaria.ui.more

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.gestures.snapping.SnapLayoutInfoProvider
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import me.zerot2.talaria.R
import me.zerot2.talaria.ops.BoardColumn
import me.zerot2.talaria.ops.KanbanTask
import me.zerot2.talaria.ops.Workflow
import me.zerot2.talaria.ui.theme.Spacing

/** A card being carried to another column. Positions are in window coordinates. */
private class Carried(val task: KanbanTask, val from: String, val grab: Offset, val width: Int) {
    var pointer by mutableStateOf(Offset.Zero)
}

/**
 * The board: its columns side by side, scrolled one column at a time. A long press lifts a card,
 * which can then be dropped on any column the workflow allows; carrying it to an edge scrolls on.
 * On a book-style device with a vertical fold, one column sits on each side of the fold.
 *
 * @param picked the tasks picked for a change to several at once; null when not picking
 * @param drop called when a card is dropped on a column it may move to
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
internal fun LaneBoard(
    columns: List<BoardColumn>,
    selected: String?,
    select: (String) -> Unit,
    open: (KanbanTask) -> Unit,
    refresh: () -> Unit,
    modifier: Modifier,
    hinge: Rect? = currentWindowAdaptiveInfoV2().windowPosture.hingeList.firstOrNull {
        it.isVertical && (it.isSeparating || it.isOccluding || !it.isFlat)
    }?.bounds,
    workflow: Workflow = Workflow(),
    picked: Set<String>? = null,
    pick: (KanbanTask) -> Unit = {},
    drop: (KanbanTask, String) -> Unit = { _, _ -> },
) {
    var left by remember { mutableFloatStateOf(0f) }
    val names = columns.map { it.name }
    BoxWithConstraints(modifier.fillMaxSize().onGloballyPositioned { left = it.positionInWindow().x }) {
        val density = LocalDensity.current
        val start = with(density) { ((hinge?.left ?: 0f) - left).toDp() }
        val end = with(density) { ((hinge?.right ?: 0f) - left).toDp() }
        val pair = hinge != null && start > 0.dp && end < maxWidth
        // A phone shows one column and the edge of the next; a wide window shows several.
        val side = if (pair) 0.dp else Spacing.medium
        val gap = if (pair) end - start else Spacing.small
        val width = when {
            pair -> start
            maxWidth < 600.dp -> maxWidth - side * 2 - 28.dp
            else -> 320.dp
        }
        val step = with(density) { (width + gap).toPx() }
        val scroll = rememberScrollState()
        val scope = rememberCoroutineScope()
        val picking = picked != null
        var carried by remember { mutableStateOf<Carried?>(null) }
        val bounds = remember { mutableStateMapOf<String, Rect>() }
        var area by remember { mutableStateOf(Rect.Zero) }
        fun over(c: Carried?): String? = c?.let { bounds.entries.firstOrNull { (_, r) -> c.pointer.x in r.left..r.right }?.key }
        val target = over(carried)
        val haptic = LocalHapticFeedback.current

        val snap = remember(step, scroll) {
            object : SnapLayoutInfoProvider {
                override fun calculateApproachOffset(velocity: Float, decayOffset: Float) = 0f
                override fun calculateSnapOffset(velocity: Float): Float {
                    val now = scroll.value / step
                    val last = ceil(scroll.maxValue / step)
                    val index = when {
                        velocity > 400f -> floor(now) + 1
                        velocity < -400f -> ceil(now) - 1
                        else -> now.roundToInt().toFloat()
                    }.coerceIn(0f, last)
                    return (index * step).coerceAtMost(scroll.maxValue.toFloat()) - scroll.value
                }
            }
        }

        // Open on the chosen column, and follow a chip tap.
        val shown by rememberUpdatedState(selected)
        LaunchedEffect(names, step) {
            val index = names.indexOf(shown).coerceAtLeast(0)
            // Until the row is laid out there is nowhere to scroll to.
            if (index > 0) snapshotFlow { scroll.maxValue }.first { it > 0 && it != Int.MAX_VALUE }
            scroll.scrollTo((index * step).roundToInt())
        }
        // The column a settled scroll comes to rest on becomes the chosen one, unless it is still in view.
        LaunchedEffect(names, step) {
            snapshotFlow { scroll.isScrollInProgress }.collect { moving ->
                if (moving || names.isEmpty() || carried != null) return@collect
                val first = (scroll.value / step).roundToInt().coerceIn(0, names.lastIndex)
                val visible = ((constraints.maxWidth + with(density) { gap.toPx() }) / step).toInt().coerceAtLeast(1)
                if (names.indexOf(shown) !in first until first + visible) select(names[first])
            }
        }
        // Holding a card at an edge brings in the next column that way, one column at a time.
        LaunchedEffect(carried != null) {
            val edge = with(density) { 48.dp.toPx() }
            while (carried != null) {
                val x = carried?.pointer?.x ?: break
                val now = (scroll.value / step).roundToInt()
                val next = when {
                    x < area.left + edge -> now - 1
                    x > area.right - edge -> now + 1
                    else -> null
                }
                if (next != null && next in names.indices && (next < now || scroll.value < scroll.maxValue)) {
                    scroll.animateScrollTo((next * step).roundToInt().coerceAtMost(scroll.maxValue))
                    delay(450)
                } else withFrameNanos {}
            }
            // Come to rest on a column after the drop.
            scroll.animateScrollTo(((scroll.value / step).roundToInt() * step).roundToInt().coerceAtMost(scroll.maxValue))
        }

        Column {
            val chips = rememberLazyListState()
            LaunchedEffect(selected) { if (selected in names) chips.animateScrollToItem(names.indexOf(selected)) }
            LazyRow(state = chips, horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                contentPadding = PaddingValues(horizontal = Spacing.medium)) {
                itemsIndexed(columns, key = { _, col -> col.name }) { index, col ->
                    FilterChip(selected = col.name == selected, onClick = { scope.launch {
                        select(col.name)
                        scroll.animateScrollTo((index * step).roundToInt().coerceAtMost(scroll.maxValue))
                    } }, label = { Text("${statusLabel(col.name)} · ${col.tasks.size}") })
                }
            }
            Box(Modifier.fillMaxSize().onGloballyPositioned { area = it.boundsInWindow() }) {
                Row(
                    Modifier.fillMaxSize()
                        .horizontalScroll(scroll, enabled = carried == null, flingBehavior = rememberSnapFlingBehavior(snap))
                        .padding(horizontal = side, vertical = Spacing.small),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                ) {
                    for (column in columns) key(column.name) {
                        val from = carried?.from
                        val allowed = from != null && workflow.canDrop(from, column.name)
                        Lane(
                            column = column,
                            modifier = Modifier.width(width).fillMaxHeight()
                                .onGloballyPositioned { bounds[column.name] = it.boundsInWindow() },
                            state = when {
                                carried == null || from == column.name -> LaneState.Idle
                                allowed && target == column.name -> LaneState.Over
                                allowed -> LaneState.Open
                                else -> LaneState.Closed
                            },
                            carrying = carried?.task?.id,
                            picked = picked,
                            open = { if (picking) pick(it) else open(it) },
                            refresh = refresh,
                            lift = if (picking) null else { task, grab, coords ->
                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                carried = Carried(task, column.name, grab, coords.size.width).also { it.pointer = coords.localToWindow(grab) }
                            },
                            carry = { coords, local -> carried?.pointer = coords.localToWindow(local) },
                            release = { cancelled ->
                                val c = carried
                                carried = null
                                val to = over(c)
                                if (!cancelled && c != null && to != null && workflow.canDrop(c.from, to)) drop(c.task, to)
                            },
                            moveTargets = workflow.targets(column.name),
                            moveTo = drop,
                        )
                    }
                }
                carried?.let { c ->
                    val x = (c.pointer.x - c.grab.x - area.left).roundToInt()
                    val y = (c.pointer.y - c.grab.y - area.top).roundToInt()
                    Box(Modifier.offset { IntOffset(x, y) }.width(with(density) { c.width.toDp() })
                        .graphicsLayer { rotationZ = 2f; scaleX = 1.03f; scaleY = 1.03f }) {
                        TaskCard(c.task, Modifier.shadow(12.dp, CardShape))
                    }
                }
            }
        }
    }
}

private enum class LaneState { Idle, Open, Over, Closed }

private val LaneShape = RoundedCornerShape(20.dp)
internal val CardShape = RoundedCornerShape(14.dp)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Lane(
    column: BoardColumn,
    modifier: Modifier,
    state: LaneState,
    carrying: String?,
    picked: Set<String>?,
    open: (KanbanTask) -> Unit,
    refresh: () -> Unit,
    lift: ((KanbanTask, Offset, LayoutCoordinates) -> Unit)?,
    carry: (LayoutCoordinates, Offset) -> Unit,
    release: (cancelled: Boolean) -> Unit,
    moveTargets: List<String>,
    moveTo: (KanbanTask, String) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.alpha(if (state == LaneState.Closed) 0.45f else 1f)
            .then(if (state == LaneState.Over) Modifier.border(BorderStroke(2.dp, colors.primary), LaneShape) else Modifier),
        shape = LaneShape,
        color = when (state) {
            LaneState.Over -> colors.primaryContainer
            LaneState.Open -> colors.surfaceContainerHighest
            else -> colors.surfaceContainer
        },
    ) {
        Column {
            Row(Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.medium), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                StatusDot(column.name)
                Text(statusLabel(column.name), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                Text(column.tasks.size.toString(), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
            }
            PullToRefreshBox(isRefreshing = false, onRefresh = refresh, modifier = Modifier.fillMaxSize()) {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Spacing.small, end = Spacing.small, bottom = 88.dp),
                    verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    if (column.tasks.isEmpty()) item {
                        Text(stringResource(R.string.board_lane_empty), Modifier.fillMaxWidth().padding(Spacing.medium),
                            style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
                    }
                    items(column.tasks, key = { it.id }) { task ->
                        var coords by remember { mutableStateOf<LayoutCoordinates?>(null) }
                        // The gesture outlives a recomposition; it must call the newest callbacks.
                        val onLift by rememberUpdatedState(lift)
                        val onCarry by rememberUpdatedState(carry)
                        val onRelease by rememberUpdatedState(release)
                        val moveLabels = moveTargets.associateWith { statusLabel(it) }
                        val moveAction = stringResource(R.string.board_move_to)
                        TaskCard(
                            task = task,
                            picked = picked?.contains(task.id),
                            modifier = Modifier
                                .alpha(if (task.id == carrying) 0.3f else 1f)
                                .onGloballyPositioned { coords = it }
                                .then(if (lift == null) Modifier else Modifier.pointerInput(task.id) {
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = { at -> coords?.let { onLift?.invoke(task, at, it) } },
                                        onDrag = { change, _ ->
                                            change.consume()
                                            coords?.let { onCarry(it, change.position) }
                                        },
                                        onDragEnd = { onRelease(false) },
                                        onDragCancel = { onRelease(true) },
                                    )
                                })
                                // Moving without dragging, for TalkBack and switch access.
                                .semantics {
                                    customActions = moveTargets.map { status ->
                                        CustomAccessibilityAction(moveAction.format(moveLabels[status])) { moveTo(task, status); true }
                                    }
                                },
                            onClick = { open(task) },
                        )
                    }
                }
            }
        }
    }
}

/** A task on the board: its title, what the worker last said, and who has it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TaskCard(task: KanbanTask, modifier: Modifier = Modifier, picked: Boolean? = null, onClick: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.fillMaxWidth()
            .then(if (picked != null) Modifier.semantics { selected = picked } else Modifier)
            .then(if (onClick != null) Modifier.combinedClickable(onClick = onClick) else Modifier),
        shape = CardShape,
        color = if (picked == true) colors.secondaryContainer else colors.surfaceContainerLowest,
        border = BorderStroke(if (picked == true) 2.dp else 1.dp, if (picked == true) colors.secondary else colors.outlineVariant),
    ) {
        Column(Modifier.padding(Spacing.medium), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            val warnings = task.warnings?.takeIf { it.count > 0 }
            if (task.priority != 0 || warnings != null || task.status == "running" || picked != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    if (picked != null) Checkbox(checked = picked, onCheckedChange = null, modifier = Modifier.size(20.dp))
                    if (task.status == "running") {
                        CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.status_running), style = MaterialTheme.typography.labelSmall, color = colors.primary)
                    }
                    if (task.priority != 0) Text(priorityLabel(task.priority), style = MaterialTheme.typography.labelSmall,
                        color = if (task.priority > 0) colors.tertiary else colors.onSurfaceVariant)
                    if (warnings != null) {
                        Icon(painterResource(R.drawable.ic_error_outline), contentDescription = null, Modifier.size(14.dp), tint = severityColor(warnings.highestSeverity))
                        Text(pluralStringResource(R.plurals.board_warnings, warnings.count, warnings.count), style = MaterialTheme.typography.labelSmall,
                            color = severityColor(warnings.highestSeverity))
                    }
                }
            }
            Text(task.title, style = MaterialTheme.typography.titleSmall, maxLines = 3, overflow = TextOverflow.Ellipsis)
            (task.latestSummary ?: task.body)?.takeIf { it.isNotBlank() }?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val who = task.assignee?.takeIf { it.isNotBlank() }
                if (who != null) {
                    AssigneeAvatar(who, 20.dp)
                    Text(who, style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                } else {
                    Text(stringResource(R.string.board_unassigned), style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                }
                Spacer(Modifier.weight(1f))
                task.progress?.takeIf { it.total > 0 }?.let {
                    Text(stringResource(R.string.board_subtasks, it.done, it.total), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                }
                if (task.commentCount > 0) {
                    Icon(painterResource(R.drawable.ic_chat), contentDescription = null, Modifier.size(14.dp), tint = colors.onSurfaceVariant)
                    Text(task.commentCount.toString(), style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
                }
            }
        }
    }
}
