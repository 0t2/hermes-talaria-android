package me.zerot2.talaria.ui.more

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import me.zerot2.talaria.R
import me.zerot2.talaria.ui.components.BotAvatar
import me.zerot2.talaria.ui.theme.Spacing

@Composable
internal fun statusLabel(status: String): String = stringResource(
    when (status) {
        "triage" -> R.string.status_triage
        "todo" -> R.string.status_todo
        "scheduled" -> R.string.status_scheduled
        "ready" -> R.string.status_ready
        "running" -> R.string.status_running
        "blocked" -> R.string.status_blocked
        "review" -> R.string.status_review
        "done" -> R.string.status_done
        "archived" -> R.string.status_archived
        else -> R.string.status_other
    },
)

/** The colour that marks a column: quiet for waiting work, the accent for work under way. */
@Composable
internal fun statusColor(status: String): Color = when (status) {
    "ready", "running" -> MaterialTheme.colorScheme.primary
    "blocked" -> MaterialTheme.colorScheme.error
    "review" -> MaterialTheme.colorScheme.tertiary
    "done", "archived" -> MaterialTheme.colorScheme.outline
    else -> MaterialTheme.colorScheme.secondary
}

@Composable
internal fun StatusDot(status: String, modifier: Modifier = Modifier) {
    Surface(modifier.size(8.dp), shape = CircleShape, color = statusColor(status)) {}
}

@Composable
internal fun AssigneeAvatar(name: String, size: Dp = 24.dp) {
    // An assignee is a profile: the bot's chosen colour, as on the Bots tab, where it is known.
    BotAvatar(name, me.zerot2.talaria.ui.components.LocalChatProfileColors.current[name].orEmpty(), name, size)
}

/** The colour of a problem's severity. */
@Composable
internal fun severityColor(severity: String?): Color = when (severity) {
    "error", "critical" -> MaterialTheme.colorScheme.error
    else -> MaterialTheme.colorScheme.tertiary
}

/**
 * Picks who works on a task. The first row gives it to no one.
 *
 * @param onPick called with a profile name, or `""` for no one
 */
@Composable
internal fun AssigneeDialog(current: String?, choices: AssigneeChoices, onPick: (String) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.board_assign_title)) },
        text = {
            LazyColumn {
                item {
                    AssigneeOption(null, current.isNullOrBlank(), stringResource(R.string.board_unassigned), null) { onPick("") }
                }
                items(choices.names, key = { it }) { name ->
                    val profile = choices.profile(name)
                    val detail = profile?.description?.takeIf { it.isNotBlank() } ?: profile?.model
                    AssigneeOption(name, name == current, name, detail) { onPick(name) }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun AssigneeOption(name: String?, selected: Boolean, label: String, detail: String?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.RadioButton, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
    ) {
        RadioButton(selected = selected, onClick = null)
        if (name != null) AssigneeAvatar(name, 32.dp) else Box(Modifier.size(32.dp))
        Column(Modifier.weight(1f)) {
            Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
    }
}

/**
 * Asks for the note a move needs: what was done, for `done`; why it waits, for `blocked`.
 */
@Composable
internal fun MoveNoteDialog(status: String, onConfirm: (summary: String, reason: String) -> Unit, onDismiss: () -> Unit) {
    var text by remember(status) { mutableStateOf("") }
    val done = status == "done"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (done) R.string.board_done_title else R.string.board_blocked_title)) },
        text = {
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(if (done) R.string.board_done_summary else R.string.board_blocked_reason)) }, minLines = 2, maxLines = 6)
        },
        confirmButton = {
            TextButton(onClick = { if (done) onConfirm(text, "") else onConfirm("", text) }, enabled = !done || text.isNotBlank()) {
                Text(statusLabel(status))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** Moves that need a note before they are sent. */
internal fun needsNote(status: String) = status == "done" || status == "blocked"

/** One choice out of a few, shown as its current value; a tap lists the others. */
@Composable
internal fun ChoiceField(label: String, value: String, options: List<Pair<String, () -> Unit>>, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Column(modifier) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box {
            OutlinedButton(onClick = { open = true }) { Text(value, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                for ((text, pick) in options) {
                    DropdownMenuItem(text = { Text(text) }, onClick = {
                        open = false
                        pick()
                    })
                }
            }
        }
    }
}

/** A task's priority in words: 0 is normal, higher comes first. */
@Composable
internal fun priorityLabel(priority: Int): String = when {
    priority > 0 -> stringResource(R.string.board_priority_high, priority)
    priority < 0 -> stringResource(R.string.board_priority_low, priority)
    else -> stringResource(R.string.board_priority_normal)
}

/** The few steps the priority picker offers, with the task's own value kept when it is not one of them. */
internal fun priorityOptions(current: Int): List<Int> = (listOf(-1, 0, 1, 2, 3, 5) + current).distinct().sorted()

@Composable
internal fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.padding(top = Spacing.medium), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}
