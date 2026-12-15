package me.zerot2.talaria.ui.transcript

import me.zerot2.talaria.ui.theme.Spacing
import android.icu.text.DisplayContext
import android.icu.text.RelativeDateTimeFormatter
import android.icu.util.ULocale
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.ui.res.painterResource
import me.zerot2.talaria.ui.reasoningLabel
import me.zerot2.talaria.ui.speedLabel
import androidx.compose.ui.text.style.TextAlign
import me.zerot2.talaria.chat.RateWindow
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
    model: String,
    reasoning: String,
    speed: String,
    onModel: () -> Unit,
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
            ModelSummary(usage, model, reasoning, speed, canReadDetails, onModel)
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
            if (usage != null) UsageFacts(usage)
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

/** Session settings are separate from measured throughput and latency. */
@Composable
private fun ModelSummary(
    usage: UsageSnapshot?, model: String, reasoning: String, speed: String, enabled: Boolean, onModel: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Surface(
        onClick = onModel, enabled = enabled, modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium, color = colors.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(Spacing.medium), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    val name = usage?.model ?: model
                    val fallback = usage?.fallback == true
                    val label = stringResource(if (fallback) R.string.usage_model_fallback else R.string.usage_model)
                    val provider = usage?.provider?.takeIf { it.isNotBlank() }
                    Text(
                        if (provider == null) label else stringResource(R.string.usage_model_provider, label, provider),
                        style = type.labelMedium, color = if (fallback) colors.tertiary else colors.onSurfaceVariant,
                    )
                    Text(name.ifBlank { stringResource(R.string.model_title_chat) }, style = type.titleMedium)
                }
                if (enabled) Icon(painterResource(R.drawable.ic_chevron_end), stringResource(R.string.model_title_chat),
                    modifier = Modifier.size(20.dp), tint = colors.onSurfaceVariant)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.reasoning_title), style = type.labelMedium, color = colors.onSurfaceVariant)
                    Text(reasoningLabel(reasoning), style = type.titleSmall)
                }
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.speed_title), style = type.labelMedium, color = colors.onSurfaceVariant)
                    Text(speedLabel(speed), style = type.titleSmall)
                }
            }
        }
    }
}

@Composable
private fun UsageFacts(usage: UsageSnapshot) {
    val number = NumberFormat.getIntegerInstance()
    val percent = NumberFormat.getPercentInstance()
    // Tokens. Tokens in are the ones not read from the cache, as Hermes counts them; the cache follows under them.
    Fact(stringResource(R.string.usage_tokens_in), number.format(usage.input))
    usage.cacheRead?.takeIf { it > 0 }?.let { Fact(stringResource(R.string.usage_cache_read), number.format(it), indent = true) }
    usage.cacheWrite?.takeIf { it > 0 }?.let { Fact(stringResource(R.string.usage_cache_write), number.format(it), indent = true) }
    usage.cacheHitPercent?.let { Fact(stringResource(R.string.usage_cache_hit), percent.format(it / 100.0), indent = true) }
    usage.cacheWarmUntil?.let { CacheStatus(it) }
    Fact(stringResource(R.string.usage_tokens_out), number.format(usage.output))
    if (usage.reasoning > 0) Fact(stringResource(R.string.usage_tokens_thinking), number.format(usage.reasoning), indent = true)
    Fact(stringResource(R.string.usage_calls), number.format(usage.calls))
    if (usage.compressions > 0) Fact(stringResource(R.string.usage_compressions), number.format(usage.compressions))

    val latency = usage.averageLatencySeconds
    if (usage.averageTps != null || latency != null) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        usage.averageTps?.let { Fact(stringResource(R.string.usage_speed), stringResource(R.string.usage_speed_value, number.format(it.roundToInt()))) }
        latency?.let {
            val seconds = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }
            Fact(stringResource(R.string.usage_latency), stringResource(R.string.usage_seconds_value, seconds.format(it)))
        }
    }

    if (usage.rateLimits.isNotEmpty() || usage.plan != null) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        val now = System.currentTimeMillis()
        for (limit in usage.rateLimits) {
            val label = when (limit.window) {
                RateWindow.RequestsPerMinute -> R.string.usage_rate_requests_minute
                RateWindow.RequestsPerHour -> R.string.usage_rate_requests_hour
                RateWindow.TokensPerMinute -> R.string.usage_rate_tokens_minute
                RateWindow.TokensPerHour -> R.string.usage_rate_tokens_hour
            }
            // A minute's window resets too soon to be worth saying when.
            val hourly = limit.window == RateWindow.RequestsPerHour || limit.window == RateWindow.TokensPerHour
            val reset = limit.resetsAtMillis?.takeIf { hourly && it > now }
            Fact(
                label = stringResource(label),
                value = if (reset == null) stringResource(R.string.usage_rate_value, number.format(limit.remaining), number.format(limit.limit))
                else stringResource(R.string.usage_rate_value_reset, number.format(limit.remaining), number.format(limit.limit), relative(reset, now)),
            )
        }
        usage.plan?.let { plan ->
            val used = percent.format(plan.usedPercent / 100.0)
            val reset = plan.resetsAtMillis?.takeIf { it > now }
            Fact(
                label = stringResource(R.string.usage_plan),
                value = if (reset == null) stringResource(R.string.usage_plan_value, used)
                else stringResource(R.string.usage_plan_value_reset, used, relative(reset, now)),
            )
        }
    }
}

/**
 * "in 3 hours", in the reader's language, written to stand in the middle of a sentence. (The
 * platform's relative times are capitalized to begin one: "resets In 3 hours".)
 */
internal fun relative(at: Long, now: Long, locale: Locale = Locale.getDefault()): String {
    val (amount, unit) = resetSpan(at - now)
    val formatter = RelativeDateTimeFormatter.getInstance(ULocale.forLocale(locale), null,
        RelativeDateTimeFormatter.Style.LONG, DisplayContext.CAPITALIZATION_FOR_MIDDLE_OF_SENTENCE)
    val relativeUnit = when (unit) {
        SpanUnit.Minutes -> RelativeDateTimeFormatter.RelativeUnit.MINUTES
        SpanUnit.Hours -> RelativeDateTimeFormatter.RelativeUnit.HOURS
        SpanUnit.Days -> RelativeDateTimeFormatter.RelativeUnit.DAYS
    }
    return formatter.format(amount.toDouble(), RelativeDateTimeFormatter.Direction.NEXT, relativeUnit)
}

internal enum class SpanUnit { Minutes, Hours, Days }

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE
private const val DAY = 24 * HOUR

/** A time ahead in whole minutes under an hour, whole hours under a day, else whole days; never less than a minute. */
internal fun resetSpan(millis: Long): Pair<Long, SpanUnit> = when {
    millis < HOUR -> (millis / MINUTE).coerceAtLeast(1) to SpanUnit.Minutes
    millis < DAY -> millis / HOUR to SpanUnit.Hours
    else -> millis / DAY to SpanUnit.Days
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
        else stringResource(R.string.parity_cache_cold), indent = true)
}

/**
 * One figure: its label on the left, the value on the right. A long value (a model's name) takes
 * up to most of the width and wraps there, still aligned right; the label has the rest.
 *
 * @param indent a part of the figure above it
 */
@Composable
private fun Fact(label: String, value: String, indent: Boolean = false) {
    val style = if (indent) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodyLarge
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val widest = maxWidth * 0.6f
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Text(
                text = label,
                modifier = Modifier.weight(1f).padding(start = if (indent) Spacing.large else 0.dp),
                style = style,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = value,
                modifier = Modifier.padding(start = Spacing.large).widthIn(max = widest),
                style = style,
                textAlign = TextAlign.End,
            )
        }
    }
}
