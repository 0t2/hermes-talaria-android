package me.zerot2.talaria.ui.transcript

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import me.zerot2.talaria.R
import me.zerot2.talaria.chat.AgentItem
import me.zerot2.talaria.chat.TodoList
import me.zerot2.talaria.chat.ClarificationAnswer
import me.zerot2.talaria.chat.ToolItem
import me.zerot2.talaria.chat.looksLikePath
import me.zerot2.talaria.ui.files.LocalOpenPath
import me.zerot2.talaria.ui.theme.AppStyle
import me.zerot2.talaria.ui.theme.Spacing

/** An agent the main one handed part of the work to: what it was asked, how far it is, and what it reported. */
@Composable
internal fun AgentDetails(item: AgentItem) {
    val status = stringResource(
        when (item.status) {
            "queued" -> R.string.agent_queued
            "running" -> R.string.agent_running
            "completed" -> R.string.agent_completed
            "timeout" -> R.string.agent_timeout
            "interrupted" -> R.string.agent_interrupted
            else -> R.string.agent_failed
        },
    )
    // What it is doing, then how much it has done; for a finished one, how long it took.
    val details = buildList {
        add(status)
        if (!item.finished && item.lastTool.isNotEmpty()) add(item.lastTool)
        if (item.toolCount > 0) add(pluralStringResource(R.plurals.agent_tool_calls, item.toolCount, item.toolCount))
        item.durationSeconds?.takeIf { item.finished }?.let { add(stringResource(R.string.agent_seconds, it.roundToInt().toString())) }
    }
    Column(
        Modifier.padding(start = (12 * item.depth.coerceIn(0, 3)).dp),
        verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
    ) {
        Text(item.goal.ifEmpty { stringResource(R.string.agent_untitled) }, style = MaterialTheme.typography.titleSmall)
        Text(
            details.joinToString(" · "),
            style = MaterialTheme.typography.bodySmall,
            color = when (item.status) {
                "queued", "running", "completed" -> MaterialTheme.colorScheme.onSurfaceVariant
                else -> MaterialTheme.colorScheme.error
            },
        )
        if (item.model.isNotEmpty()) Text(item.model, style = MaterialTheme.typography.labelMedium)
        if (item.summary.isNotEmpty()) SelectionContainer { Text(item.summary, style = MaterialTheme.typography.bodySmall) }
        EventFieldList(item.details)
    }
}

/** Tools whose main argument is the path of a file. */
private val FILE_TOOLS = setOf("write_file", "read_file", "patch")

/** The agent's own task list for this chat: how far it is, and the tasks on a tap. */
@Composable
internal fun TaskStrip(todos: TodoList) {
    var open by rememberSaveable { mutableStateOf(false) }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = MaterialTheme.shapes.medium,
        onClick = { open = !open },
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = Spacing.small), verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(R.string.tasks_progress, todos.done, todos.counted),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelLarge,
                )
                Chevron(open)
            }
            if (open) {
                Column(
                    modifier = Modifier
                        .heightIn(max = 220.dp)
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    for (todo in todos.items) {
                        val mark = when (todo.status) {
                            "completed" -> "✓"
                            "in_progress" -> "▸"
                            "cancelled" -> "✕"
                            else -> "○"
                        }
                        Text(
                            text = "$mark  ${todo.content}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (todo.status == "completed" || todo.status == "cancelled") {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            } else {
                                MaterialTheme.colorScheme.onSurface
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RecordedAnswer(row: ClarificationAnswer, number: Int?) {
    val answered = row.answers.isNotEmpty()
    Column(Modifier.fillMaxWidth().padding(Spacing.medium), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
        SelectionContainer {
            Text((number?.let { "$it. " } ?: "") + row.question, style = MaterialTheme.typography.titleSmall)
        }
        Surface(
            shape = MaterialTheme.shapes.small,
            color = if (answered) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(Modifier.fillMaxWidth().padding(Spacing.small), verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                val label = when {
                    answered -> R.string.clarify_answer
                    row.skipped -> R.string.clarify_skipped
                    else -> R.string.clarify_unanswered
                }
                Text(stringResource(label), style = MaterialTheme.typography.labelMedium)
                if (answered) SelectionContainer {
                    Text(
                        if (row.answers.size == 1) row.answers.first() else row.answers.joinToString("\n• ", prefix = "• "),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
internal fun ToolCall(item: ToolItem) {
    val responses = item.clarification
    var expanded by rememberSaveable(item.key) { mutableStateOf(false) }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = if (responses == null) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.medium,
    ) {
        Column {
            responses?.forEachIndexed { index, row ->
                RecordedAnswer(row, if (responses.size > 1) index + 1 else null)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .heightIn(min = 48.dp)
                    .padding(horizontal = Spacing.medium, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_tool),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Column(Modifier.weight(1f)) {
                    Text(
                        text = if (responses != null) stringResource(R.string.reply_details)
                        else item.label.ifEmpty { item.name.ifEmpty { stringResource(R.string.transcript_tool) } },
                        style = MaterialTheme.typography.labelLarge,
                    )
                    if (responses == null && item.summary.isNotEmpty()) {
                        Text(
                            text = item.summary,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = AppStyle.codeFont,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                if (item.running) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                Chevron(expanded)
            }
            AnimatedVisibility(expanded) {
                Column(
                    modifier = Modifier.padding(start = Spacing.medium, end = Spacing.medium, bottom = Spacing.medium),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    val open = LocalOpenPath.current
                    if (open != null && item.name in FILE_TOOLS && looksLikePath(item.summary, inCode = true)) {
                        TextButton(onClick = { open(item.summary) }) { Text(stringResource(R.string.files_open_file)) }
                    }
                    ToolInputAndResult(item)
                }
            }
        }
    }
}

@Composable
internal fun ToolInputAndResult(item: ToolItem) {
    EventFieldList(item.details)
    item.risk?.let { ToolRiskDetails(it) }
    if (item.arguments.isNotEmpty()) ToolText(stringResource(R.string.transcript_tool_arguments), item.arguments)
    if (!item.running) {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
            ToolText(stringResource(R.string.transcript_tool_result), item.result ?: stringResource(R.string.transcript_tool_no_result))
        }
    }
}

@Composable
private fun ToolText(label: String, text: String) {
    Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    SelectionContainer {
        Text(text, style = MaterialTheme.typography.bodySmall, fontFamily = AppStyle.codeFont)
    }
}

/** A one-line label that opens and closes [content] under it. */
@Composable
internal fun Disclosure(label: String, stateKey: String, content: @Composable () -> Unit) {
    var expanded by rememberSaveable(stateKey) { mutableStateOf(false) }
    Column {
        Row(
            modifier = Modifier
                .clickable { expanded = !expanded }
                .padding(vertical = Spacing.extraSmall),
            horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Chevron(expanded)
        }
        AnimatedVisibility(expanded) { content() }
    }
}

@Composable
internal fun Chevron(expanded: Boolean) {
    Icon(
        painter = painterResource(R.drawable.ic_expand),
        contentDescription = stringResource(if (expanded) R.string.action_collapse else R.string.action_expand),
        modifier = Modifier
            .size(20.dp)
            .rotate(if (expanded) 180f else 0f),
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun EventFieldList(fields: Map<String, String>) {
    for ((name, value) in fields) {
        Text(name.replace('_', ' '), style = MaterialTheme.typography.labelMedium)
        SelectionContainer { Text(value, style = MaterialTheme.typography.bodySmall) }
    }
}
