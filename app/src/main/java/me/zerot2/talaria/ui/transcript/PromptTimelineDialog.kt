package me.zerot2.talaria.ui.transcript

import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Date
import me.zerot2.talaria.R
import me.zerot2.talaria.chat.PromptTimelineEntry
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.ui.theme.Spacing

internal data class PromptTimelineState(
    val chat: String,
    val entries: List<PromptTimelineEntry> = emptyList(),
    val next: Long? = 0,
    val visited: Set<Long> = emptySet(),
    val loading: Boolean = false,
    val limited: Boolean = false,
    val error: Throwable? = null,
)

@Composable
internal fun PromptTimelineDialog(
    state: PromptTimelineState,
    entries: List<PromptTimelineEntry>,
    onMore: () -> Unit,
    onOpen: (Long) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.parity_chat_timeline)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                if (state.limited) Text(stringResource(R.string.prompt_timeline_partial), style = MaterialTheme.typography.bodySmall)
                LazyColumn(Modifier.heightIn(max = 440.dp)) {
                    items(entries, key = { it.row }) { entry ->
                        ListItem(
                            modifier = Modifier.clickable { onOpen(entry.row) },
                            supportingContent = if (entry.timestamp > 0.0 && entry.timestamp.isFinite()) {
                                {
                                    val date = Date((entry.timestamp * 1_000).toLong())
                                    Text(DateFormat.getDateFormat(context).format(date) + " · " + DateFormat.getTimeFormat(context).format(date))
                                }
                            } else null,
                        ) {
                            Text(entry.preview.ifBlank { stringResource(R.string.prompt_timeline_empty_prompt) },
                                maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                        HorizontalDivider()
                    }
                    if (state.loading) item { Text(stringResource(R.string.chat_history_loading)) }
                    val error = state.error
                    when {
                        error != null -> item {
                            Text(errorText(error), color = MaterialTheme.colorScheme.error)
                            TextButton(onClick = onMore) { Text(stringResource(R.string.action_retry)) }
                        }
                        !state.loading && state.next != null -> item {
                            TextButton(onClick = onMore) { Text(stringResource(R.string.prompt_timeline_more)) }
                        }
                        !state.loading && entries.isEmpty() -> item { Text(stringResource(R.string.prompt_timeline_empty)) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.action_close)) } },
    )
}
