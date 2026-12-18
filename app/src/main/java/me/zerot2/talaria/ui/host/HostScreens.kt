package me.zerot2.talaria.ui.host

import android.icu.text.CompactDecimalFormat
import android.text.format.Formatter
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import java.time.LocalDate
import java.util.Locale
import kotlin.math.roundToInt
import me.zerot2.talaria.R
import me.zerot2.talaria.ops.HostStatus
import me.zerot2.talaria.ops.ModelUsage
import me.zerot2.talaria.ops.USAGE_PERIODS
import me.zerot2.talaria.ops.UsageDay
import me.zerot2.talaria.ops.fillDays
import me.zerot2.talaria.ui.components.AppListItem
import me.zerot2.talaria.ui.components.BackBar
import me.zerot2.talaria.ui.components.LoadingList
import me.zerot2.talaria.ui.components.SettingsCard
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.ui.theme.AppStyle
import me.zerot2.talaria.ui.theme.Spacing

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        Modifier.padding(start = Spacing.extraLarge, top = Spacing.large, end = Spacing.large, bottom = Spacing.small),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}

/** A size the server gives in megabytes, in the phone's own words for sizes. */
@Composable
private fun megabytes(mb: Double): String = Formatter.formatShortFileSize(LocalContext.current, (mb * 1024 * 1024).toLong())

@Composable
private fun pressureLine(pressure: String): String? = when (pressure) {
    "elevated" -> stringResource(R.string.host_pressure_elevated)
    "critical" -> stringResource(R.string.host_pressure_critical)
    else -> null
}

/** The name shown for a part Hermes checks; one the app does not know keeps the server's name. */
@Composable
private fun partName(part: String): String = when (part) {
    "gateway" -> stringResource(R.string.host_gateway)
    "dashboard" -> stringResource(R.string.host_part_dashboard)
    "storage" -> stringResource(R.string.host_part_storage)
    "platforms" -> stringResource(R.string.host_platforms)
    else -> part
}

/**
 * The machine Hermes runs on: its version, the gateway and its messaging platforms, disk and
 * memory, read again every ten seconds while shown, as on the web client. The gateway can be
 * restarted from here, after a confirmation. Replies the gateway is writing are cut off; chats
 * that run on the gateway drop meanwhile and reconnect by themselves.
 */
@Composable
fun HostStatusScreen(viewModel: HostStatusViewModel, onBack: () -> Unit) {
    var confirming by rememberSaveable { mutableStateOf(false) }
    LifecycleResumeEffect(viewModel) {
        viewModel.watch(true)
        onPauseOrDispose { viewModel.watch(false) }
    }
    Scaffold(topBar = { BackBar(stringResource(R.string.host_status_title), onBack) }) { innerPadding ->
        LoadingList(viewModel, viewModel.status == null, stringResource(R.string.caps_empty), viewModel::refresh, Modifier.padding(innerPadding)) {
            val status = viewModel.status ?: return@LoadingList
            viewModel.error?.let { error ->
                item {
                    Text(
                        stringResource(R.string.host_status_stale) + "\n" + errorText(error),
                        Modifier.padding(horizontal = Spacing.extraLarge, vertical = Spacing.small),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            item { HermesCard(status) }
            item { SectionTitle(stringResource(R.string.host_gateway)) }
            item { GatewayCard(status, viewModel.restart, onRestart = { confirming = true }, onDismiss = viewModel::dismissRestart) }
            val platforms = status.platforms
            if (platforms.isNotEmpty()) {
                item { SectionTitle(stringResource(R.string.host_platforms)) }
                item {
                    SettingsCard {
                        for (platform in platforms) {
                            AppListItem(
                                headlineContent = { Text(platform.name) },
                                supportingContent = {
                                    Text(
                                        listOfNotNull(platform.state.ifBlank { null }, platform.error).joinToString("\n").ifBlank { stringResource(R.string.host_unknown) },
                                        color = if (platform.healthy) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                                    )
                                },
                            )
                        }
                    }
                }
            }
            if (status.disk != null || status.memory != null) {
                item { SectionTitle(stringResource(R.string.settings_host)) }
                item { ResourcesCard(status) }
            }
        }
    }
    if (confirming) RestartConfirmation(
        busy = viewModel.status?.activeAgents ?: 0,
        dismiss = { confirming = false },
        confirm = { confirming = false; viewModel.restartGateway() },
    )
}

@Composable
internal fun RestartConfirmation(busy: Int, dismiss: () -> Unit, confirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.host_restart_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                Text(stringResource(R.string.host_restart_body))
                if (busy > 0) Text(pluralStringResource(R.plurals.host_restart_busy, busy, busy), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(onClick = confirm) { Text(stringResource(R.string.host_restart_confirm), color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun HermesCard(status: HostStatus) {
    SettingsCard(Modifier.padding(top = Spacing.small)) {
        AppListItem(
            overlineContent = { Text(stringResource(R.string.host_hermes)) },
            headlineContent = { Text(if (status.version.isBlank()) stringResource(R.string.host_unknown) else stringResource(R.string.host_version, status.version)) },
            supportingContent = status.releaseDate.takeIf { it.isNotBlank() }?.let { { Text(stringResource(R.string.host_released, it)) } },
        )
        val parts = status.degradedParts
        if (status.overall.isNotBlank()) {
            AppListItem(
                headlineContent = {
                    if (parts.isEmpty() && status.overall == "ok") {
                        Text(stringResource(R.string.host_all_working), color = MaterialTheme.colorScheme.primary)
                    } else {
                        Text(stringResource(R.string.host_needs_attention, parts.map { partName(it) }.joinToString(", ")), color = MaterialTheme.colorScheme.error)
                    }
                },
            )
        }
    }
}

@Composable
private fun GatewayCard(status: HostStatus, restart: GatewayRestart?, onRestart: () -> Unit, onDismiss: () -> Unit) {
    SettingsCard {
        AppListItem(
            headlineContent = {
                Text(
                    stringResource(if (status.gatewayRunning) R.string.host_gateway_running else R.string.host_gateway_stopped),
                    color = if (status.gatewayRunning) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
            },
            supportingContent = {
                Text(
                    listOfNotNull(
                        listOf(status.gatewayState, status.gatewayMode).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { null },
                        pluralStringResource(R.plurals.host_active_chats, status.activeSessions, status.activeSessions),
                        status.activeAgents.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.host_replies_writing, it, it) },
                        status.exitReason.takeIf { it.isNotBlank() && !status.gatewayRunning }?.let { stringResource(R.string.host_gateway_exit, it) },
                    ).joinToString("\n"),
                )
            },
        )
        Column(Modifier.padding(horizontal = Spacing.large, vertical = Spacing.small), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
            if (restart != null) RestartProgress(restart, onDismiss)
            OutlinedButton(onClick = onRestart, enabled = restart?.busy != true) { Text(stringResource(R.string.host_restart)) }
        }
    }
}

/** How the restart goes, with the last lines of its log on the host. */
@Composable
private fun RestartProgress(restart: GatewayRestart, onDismiss: () -> Unit) {
    val line = when (restart.stage) {
        GatewayRestart.Stage.Asking -> stringResource(R.string.host_restart_asking)
        GatewayRestart.Stage.Restarting -> stringResource(R.string.host_restart_running)
        GatewayRestart.Stage.Waiting -> stringResource(R.string.host_restart_waiting)
        GatewayRestart.Stage.Back -> stringResource(R.string.host_restart_back)
        GatewayRestart.Stage.Late -> stringResource(R.string.host_restart_late)
        GatewayRestart.Stage.Failed -> restart.error?.let { stringResource(R.string.host_restart_not_started) + "\n" + errorText(it) }
            ?: stringResource(R.string.host_restart_failed, restart.exitCode ?: -1)
    }
    val failed = restart.stage == GatewayRestart.Stage.Failed || restart.stage == GatewayRestart.Stage.Late
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.medium)) {
        if (restart.busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        Text(
            line,
            Modifier.weight(1f),
            color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
        )
        if (!restart.busy) TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_ok)) }
    }
    if (restart.lines.isNotEmpty()) {
        Text(
            restart.lines.takeLast(12).joinToString("\n"),
            Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()),
            style = MaterialTheme.typography.bodySmall,
            fontFamily = AppStyle.codeFont,
        )
    }
}

@Composable
private fun ResourcesCard(status: HostStatus) {
    SettingsCard {
        status.disk?.let { disk ->
            AppListItem(
                overlineContent = { Text(stringResource(R.string.host_disk)) },
                headlineContent = {
                    val used = disk.usedPercent
                    val free = disk.freeMb
                    Text(if (used != null && free != null) stringResource(R.string.host_disk_line, used.roundToInt(), megabytes(free)) else stringResource(R.string.host_unknown))
                },
                supportingContent = {
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                        disk.usedPercent?.let { used ->
                            LinearProgressIndicator(
                                progress = { (used / 100).toFloat().coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth().padding(top = Spacing.extraSmall),
                                color = if (pressureLine(disk.pressure) != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                            )
                        }
                        pressureLine(disk.pressure)?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    }
                },
            )
        }
        status.memory?.let { memory ->
            AppListItem(
                overlineContent = { Text(stringResource(R.string.host_memory)) },
                headlineContent = {
                    val used = memory.gatewayMb
                    val free = memory.availableMb
                    Text(if (used != null && free != null) stringResource(R.string.host_memory_line, megabytes(used), megabytes(free)) else stringResource(R.string.host_unknown))
                },
                supportingContent = pressureLine(memory.pressure)?.let { { Text(it, color = MaterialTheme.colorScheme.error) } },
            )
        }
    }
}

/** A count of tokens, short: 1.2M, 34K. */
@Composable
private fun shortCount(n: Long): String {
    val locale = LocalConfiguration.current.locales[0]
    val format = remember(locale) { CompactDecimalFormat.getInstance(locale, CompactDecimalFormat.CompactStyle.SHORT) }
    return format.format(n)
}

/** An amount in US dollars, as Hermes counts cost: three decimals under one dollar. */
private fun dollars(amount: Double): String = String.format(Locale.US, if (amount < 1) "US$ %.3f" else "US$ %.2f", amount)

/**
 * How much one profile's chats used, over the last 7, 30 or 90 days, as on the web client: totals,
 * the tokens of each day, and each model's share.
 */
@Composable
fun UsageScreen(viewModel: UsageViewModel, onBack: () -> Unit) {
    Scaffold(topBar = { BackBar(listOfNotNull(stringResource(R.string.host_usage_title), viewModel.profile).joinToString(" · "), onBack) }) { innerPadding ->
        Column(Modifier.fillMaxSize().padding(innerPadding)) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(horizontal = Spacing.large, vertical = Spacing.small)) {
                USAGE_PERIODS.forEachIndexed { index, days ->
                    SegmentedButton(
                        selected = viewModel.days == days,
                        onClick = { viewModel.choose(days) },
                        shape = SegmentedButtonDefaults.itemShape(index, USAGE_PERIODS.size),
                    ) { Text(pluralStringResource(R.plurals.host_usage_days, days, days), maxLines = 1) }
                }
            }
            LoadingList(viewModel, viewModel.usage == null, stringResource(R.string.caps_empty), viewModel::refresh, Modifier.weight(1f)) {
                val usage = viewModel.usage ?: return@LoadingList
                val totals = usage.totals
                item {
                    SettingsCard(Modifier.padding(top = Spacing.small)) {
                        Fact(stringResource(R.string.usage_tokens_in), shortCount(totals.input))
                        Fact(stringResource(R.string.usage_tokens_out), shortCount(totals.output))
                        Fact(stringResource(R.string.host_usage_cache), shortCount(totals.cacheRead))
                        Fact(stringResource(R.string.host_usage_chats), totals.sessions.toString())
                        Fact(stringResource(R.string.usage_calls), totals.apiCalls.toString())
                        Fact(
                            stringResource(if (totals.estimated) R.string.host_usage_cost_estimated else R.string.host_usage_cost),
                            if (totals.cost > 0) dollars(totals.cost) else "–",
                        )
                    }
                }
                val days = fillDays(usage.daily, viewModel.days, LocalDate.now())
                if (days.isEmpty()) {
                    item {
                        Text(
                            stringResource(R.string.host_usage_none),
                            Modifier.padding(Spacing.extraLarge),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    item { SectionTitle(stringResource(R.string.host_usage_by_day)) }
                    item { DayBars(days) }
                }
                if (usage.byModel.isNotEmpty()) {
                    item { SectionTitle(stringResource(R.string.host_usage_by_model)) }
                    item {
                        SettingsCard {
                            for (row in usage.byModel) ModelRow(row)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Fact(label: String, value: String) {
    AppListItem(
        headlineContent = { Text(label) },
        trailingContent = { Text(value, style = MaterialTheme.typography.titleMedium) },
    )
}

@Composable
private fun ModelRow(row: ModelUsage) {
    AppListItem(
        headlineContent = { Text(row.model.ifBlank { stringResource(R.string.host_usage_unnamed) }) },
        supportingContent = {
            Text(
                stringResource(R.string.host_usage_model_line, shortCount(row.input), shortCount(row.output)) + " · " +
                    pluralStringResource(R.plurals.host_usage_model_chats, row.sessions, row.sessions),
            )
        },
        trailingContent = if (row.estimatedCost > 0) ({ Text(dollars(row.estimatedCost)) }) else null,
    )
}

/** One bar for each day, as tall as its tokens in and out against the busiest day. */
@Composable
private fun DayBars(days: List<UsageDay>) {
    val peak = days.maxOf { it.tokens }.coerceAtLeast(1)
    val bar = MaterialTheme.colorScheme.primary
    val base = MaterialTheme.colorScheme.outlineVariant
    val description = stringResource(R.string.host_usage_chart, days.first().day, days.last().day, shortCount(peak))
    SettingsCard {
        Column(Modifier.padding(Spacing.large), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
            Canvas(
                Modifier
                    .fillMaxWidth()
                    .height(120.dp)
                    .semantics { contentDescription = description },
            ) {
                val gap = (if (days.size > 45) 1.dp else 3.dp).toPx()
                val width = ((size.width - gap * (days.size - 1)) / days.size).coerceAtLeast(1f)
                val line = 1.dp.toPx()
                days.forEachIndexed { index, day ->
                    val x = index * (width + gap)
                    drawRect(base, Offset(x, size.height - line), Size(width, line))
                    if (day.tokens > 0) {
                        val height = (size.height * day.tokens / peak).coerceAtLeast(2.dp.toPx())
                        drawRect(bar, Offset(x, size.height - height), Size(width, height))
                    }
                }
            }
            Row {
                Text(days.first().day, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.weight(1f))
                Text(days.last().day, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
