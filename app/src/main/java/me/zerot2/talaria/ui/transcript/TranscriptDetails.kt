package me.zerot2.talaria.ui.transcript

import android.icu.text.ListFormatter
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import me.zerot2.talaria.ui.components.AppBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.graphics.Color
import me.zerot2.talaria.ui.theme.AppAppearance
import me.zerot2.talaria.ui.theme.LocalAppearance
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SecondaryTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.zerot2.talaria.R
import me.zerot2.talaria.chat.AgentItem
import me.zerot2.talaria.chat.AssistantItem
import me.zerot2.talaria.chat.ToolItem
import me.zerot2.talaria.chat.TranscriptItem
import me.zerot2.talaria.ui.theme.Spacing

@Composable
internal fun ReplyDetailButton(groups: Map<TranscriptDetail, List<TranscriptItem>>, onOpen: (String) -> Unit) {
    val classic = LocalAppearance.current == AppAppearance.Classic
    val names = groups.keys.map { stringResource(it.label) }
    val detailNames = ListFormatter.getInstance(LocalConfiguration.current.locales[0]).format(names)
    val label = stringResource(R.string.photo_reply_details)
    Box(
        Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .clickable(role = Role.Button) { onOpen(groups.values.first().first().key) }
            .semantics { contentDescription = label; stateDescription = detailNames },
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = CircleShape,
            color = if (classic) Color.Transparent else MaterialTheme.colorScheme.surface,
            border = if (classic) null else BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            Row(
                Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                for ((kind, group) in groups) {
                    val running = group.any { (it is ToolItem && it.running) || (it is AgentItem && !it.finished) }
                    Icon(
                        painterResource(kind.icon), null, Modifier.size(15.dp),
                        tint = if (running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (names.size == 1) {
                    Text(
                        names.first(), modifier = Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Icon(painterResource(R.drawable.ic_chevron_end), null, Modifier.size(12.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TranscriptDetailDialog(
    groups: Map<TranscriptDetail, List<TranscriptItem>>,
    details: List<TranscriptItem>,
    control: AgentControl?,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val kind = requireNotNull(details.first().detailKind)
    val colors = MaterialTheme.colorScheme
    AppBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.surfaceContainerLow,
        contentColor = colors.onSurface,
    ) {
        BoxWithConstraints {
            Column(Modifier.fillMaxWidth().heightIn(max = maxHeight * .88f)
                .padding(start = 18.dp, end = 18.dp, bottom = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.photo_reply_details), style = MaterialTheme.typography.titleLarge)
                if (groups.size > 1) {
                    SecondaryTabRow(selectedTabIndex = groups.keys.indexOf(kind), containerColor = Color.Transparent) {
                        groups.forEach { (tab, group) ->
                            Tab(selected = tab == kind, onClick = { onSelect(group.first().key) },
                                text = { Text(stringResource(tab.label), style = MaterialTheme.typography.labelLarge, textAlign = TextAlign.Center) })
                        }
                    }
                } else Text(stringResource(kind.label), style = MaterialTheme.typography.titleSmall, color = colors.primary)
                val panel = Modifier.weight(1f, fill = false).background(
                    colors.surfaceContainerLowest,
                    MaterialTheme.shapes.medium,
                ).padding(12.dp)
                ReplyDetailContent(kind, details, control, onDismiss, panel)
                TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.action_collapse))
                }
            }
        }
    }
}

@Composable
private fun ReplyDetailContent(
    kind: TranscriptDetail, details: List<TranscriptItem>, control: AgentControl?, onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val dismiss by rememberUpdatedState(onDismiss)
    LazyColumn(
        modifier.fillMaxWidth(),
        state = key(kind) { rememberLazyListState() },
        verticalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        itemsIndexed(details, key = { _, item -> item.key }) { index, item ->
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                if (index > 0) HorizontalDivider(Modifier.padding(vertical = Spacing.extraSmall))
                Column(Modifier.fillMaxWidth().dismissOnTextTap { dismiss() }, verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                    when (item) {
                        is AssistantItem -> SelectionContainer { Text(item.reasoning) }
                        is AgentItem -> AgentDetails(item)
                        is ToolItem -> {
                            Text(item.label.ifEmpty { item.name }, style = MaterialTheme.typography.titleSmall)
                            if (item.summary.isNotEmpty()) Text(item.summary, style = MaterialTheme.typography.bodySmall)
                            if (item.running) Text(stringResource(R.string.agent_running))
                            ToolInputAndResult(item)
                        }
                        else -> Unit
                    }
                }
                if (item is AgentItem && item.subagentId != null && control != null) {
                    DelegateControls(item, control)
                }
            }
        }
    }
}

/** Observe short taps before selectable text handles them. Leave drags and long presses to Compose. */
private fun Modifier.dismissOnTextTap(dismiss: () -> Unit): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        do {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val point = event.changes.singleOrNull() ?: return@awaitEachGesture
            if (point.id != down.id || (point.position - down.position).getDistance() > viewConfiguration.touchSlop ||
                point.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis
            ) return@awaitEachGesture
            if (!point.pressed) dismiss()
        } while (point.pressed)
    }
}
