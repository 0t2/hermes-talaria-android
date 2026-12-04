package me.zerot2.talaria.ui.transcript

import me.zerot2.talaria.ui.theme.Spacing
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import me.zerot2.talaria.ui.components.AppBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.text.NumberFormat
import java.util.Locale
import java.util.Date
import kotlinx.coroutines.delay
import kotlin.math.roundToInt
import me.zerot2.talaria.R
import me.zerot2.talaria.chat.CompressOutcome
import me.zerot2.talaria.chat.ContextUsage
import me.zerot2.talaria.chat.UsageSnapshot
import me.zerot2.talaria.ui.errorText

/**
 * What a chat has used, and the way to compress it.
 *
 * Two sources are shown apart and never added up: the live session's counters, which start again
 * when the server rebuilds the chat's agent, and the chat's stored record, which is where cost is kept.
 *
 * @param canCompress the chat exists, is connected, and nothing is running in it
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun UsageSheet(
    state: UsageSheetState,
    usage: UsageSnapshot?,
    lastContextUsage: ContextUsage?,
    canReadDetails: Boolean,
    canCompress: Boolean,
    onBreakdown: () -> Unit,
    onCompress: (focus: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var focus by rememberSaveable { mutableStateOf("") }
    val number = NumberFormat.getIntegerInstance()
    AppBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.sheetInset)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(stringResource(R.string.usage_title), style = MaterialTheme.typography.titleLarge)
            val currentContext = usage?.context
            val context = currentContext ?: lastContextUsage
            if (context != null) {
                // How full the model's memory of this chat is.
                Text(
                    text = stringResource(
                        if (context.estimated) R.string.usage_context_estimated else R.string.usage_context,
                        number.format(context.used), number.format(context.max), context.percent,
                    ),
                    style = MaterialTheme.typography.bodyLarge,
                )
                LinearProgressIndicator(progress = { (context.used.toFloat() / context.max).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                if (currentContext == null) {
                    Text(stringResource(R.string.usage_context_last_reported), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else if (!state.loading) {
                Text(stringResource(R.string.usage_context_unknown), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = onBreakdown, enabled = canReadDetails) { Text(stringResource(R.string.chat_context_details)) }
            usage?.cacheWarmUntil?.let { CacheStatus(it) }
            if (usage != null) {
                Fact(stringResource(R.string.usage_tokens_in), number.format(usage.input))
                Fact(stringResource(R.string.usage_tokens_out), number.format(usage.output))
                if (usage.reasoning > 0) Fact(stringResource(R.string.usage_tokens_thinking), number.format(usage.reasoning))
                Fact(stringResource(R.string.usage_calls), number.format(usage.calls))
                if (usage.compressions > 0) Fact(stringResource(R.string.usage_compressions), number.format(usage.compressions))
                EventFieldList(usage.details)
                usage.averageTps?.let { Fact(stringResource(R.string.usage_speed), stringResource(R.string.usage_speed_value, it.roundToInt().toString())) }
            }
            state.stored?.let { row ->
                val cost = row.actualCostUsd ?: row.estimatedCostUsd
                if (cost != null && cost > 0) {
                    Fact(
                        label = stringResource(if (row.actualCostUsd != null) R.string.usage_cost else R.string.usage_cost_estimated),
                        value = String.format(Locale.US, "US$ %.4f", cost),
                    )
                }
            }
            if (state.loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            state.error?.let { Text(errorText(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error) }

            Text(stringResource(R.string.usage_compress_title), Modifier.padding(top = Spacing.small), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.usage_compress_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(
                value = focus,
                onValueChange = { focus = it },
                modifier = Modifier.fillMaxWidth(),
                enabled = !state.compressing,
                label = { Text(stringResource(R.string.usage_compress_focus)) },
                singleLine = true,
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                Button(onClick = { onCompress(focus) }, enabled = canCompress && !state.compressing) {
                    Text(stringResource(R.string.usage_compress))
                }
                if (state.compressing) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.usage_compressing), style = MaterialTheme.typography.bodySmall)
                }
            }
            when (val outcome = state.outcome) {
                is CompressOutcome.Compressed -> Text(
                    // The server's own summary of what it did.
                    text = listOf(outcome.headline, outcome.detail).filter { it.isNotBlank() }.joinToString("\n").ifBlank { stringResource(R.string.usage_compress_done) },
                    style = MaterialTheme.typography.bodyMedium,
                )
                CompressOutcome.NothingToDo -> Text(stringResource(R.string.usage_compress_nothing), style = MaterialTheme.typography.bodyMedium)
                CompressOutcome.Aborted -> Text(stringResource(R.string.usage_compress_aborted), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                is CompressOutcome.Busy -> Text(
                    text = stringResource(R.string.usage_compress_busy),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
                null -> Unit
            }
        }
    }
}

@Composable
private fun CacheStatus(deadlineSeconds: Double) {
    val expires = (deadlineSeconds * 1000).toLong()
    val warm by produceState(System.currentTimeMillis() < expires, expires) {
        while (true) {
            val left = expires - System.currentTimeMillis()
            value = left > 0
            if (left <= 0) break
            delay(left.coerceAtMost(60_000L))
        }
    }
    val time = android.text.format.DateFormat.getTimeFormat(LocalContext.current)
    Fact(stringResource(R.string.parity_prompt_cache), if (warm) stringResource(R.string.parity_cache_until, time.format(Date(expires)))
        else stringResource(R.string.parity_cache_cold))
}

@Composable
private fun Fact(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value)
    }
}
