package me.zerot2.talaria.ui.more

import android.icu.text.DateFormat
import androidx.compose.ui.platform.LocalConfiguration
import java.util.Date
import androidx.compose.foundation.background
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.platform.LocalContext
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import me.zerot2.talaria.ui.components.AppBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import me.zerot2.talaria.R
import me.zerot2.talaria.ops.CronJob
import me.zerot2.talaria.ops.CronPins
import me.zerot2.talaria.ops.deliverRows
import me.zerot2.talaria.ops.isoToEpochSeconds
import me.zerot2.talaria.ops.pinsOf
import me.zerot2.talaria.ops.toggleDeliver
import me.zerot2.talaria.ui.REASONING_LEVELS
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.ui.chats.relativeTime
import me.zerot2.talaria.ui.components.AppListItem
import me.zerot2.talaria.ui.components.BackBar
import me.zerot2.talaria.ui.components.LoadingList
import me.zerot2.talaria.ui.reasoningLabel
import me.zerot2.talaria.ui.theme.Spacing

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
/**
 * @param unreadReports how many reports wait unread in the inbox; null when that is not known yet, or the server has no inbox: the way to it is then left out
 */
fun CronScreen(viewModel: CronViewModel, initialJobId: String? = null, initialCreate: Boolean = false, initialOwner: String? = null, changes: kotlinx.coroutines.flow.Flow<Unit>? = null, unreadReports: Int? = null, onInbox: () -> Unit = {}, onBlueprints: () -> Unit, onOptions: () -> Unit, onOpenChat: (id: String, title: String, profile: String?) -> Unit, onBack: () -> Unit) {
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    LifecycleStartEffect(viewModel) {
        viewModel.setShown(true)
        onStopOrDispose { viewModel.setShown(false) }
    }
    LaunchedEffect(viewModel, changes, lifecycle) {
        lifecycle.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) {
            launch { viewModel.watchWithoutChanges() }
            changes?.retryWhen { cause, attempt ->
                if (cause is kotlinx.coroutines.CancellationException) throw cause
                kotlinx.coroutines.delay((attempt + 1).coerceAtMost(5) * 2000)
                true
            }?.conflate()?.collect { viewModel.refresh() }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    var selected by remember { mutableStateOf<CronJob?>(null) }
    var requested by androidx.compose.runtime.saveable.rememberSaveable(initialJobId) { mutableStateOf(initialJobId) }
    LaunchedEffect(requested, viewModel.jobs) {
        val id = requested ?: return@LaunchedEffect
        if (viewModel.jobs.isEmpty()) return@LaunchedEffect
        requested = null
        // A deleted or ambiguous job leaves the user in this profile's schedule list.
        viewModel.jobs.singleOrNull { it.id == id && (it.profile ?: initialOwner ?: "default") == (initialOwner ?: "default") }?.let {
            selected = it
            viewModel.loadRuns(it)
        }
    }
    // The job being edited, and whether a new one is being written.
    var editing by remember { mutableStateOf<CronJob?>(null) }
    var creating by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(initialCreate) }
    var deleting by remember { mutableStateOf<CronJob?>(null) }
    var menuOpen by remember { mutableStateOf(false) }

    Scaffold(
        topBar = { BackBar(stringResource(R.string.cron_title), onBack) {
            // Only where there is an inbox to open: a server without one has its runs under each task.
            if (unreadReports != null) {
                val inbox = if (unreadReports > 0) stringResource(R.string.reports_inbox_count, unreadReports) else stringResource(R.string.reports_inbox)
                IconButton(onClick = onInbox, modifier = Modifier.semantics { contentDescription = inbox }) {
                    BadgedBox(badge = { if (unreadReports > 0) Badge { Text(unreadReports.toString()) } }) {
                        Icon(painterResource(R.drawable.ic_bell_outline), contentDescription = null)
                    }
                }
            }
            Box {
                IconButton(onClick = { menuOpen = true }) {
                    Icon(painterResource(R.drawable.ic_more), stringResource(R.string.action_more))
                }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.review_schedules_options)) }, onClick = {
                        menuOpen = false
                        onOptions()
                    })
                    DropdownMenuItem(text = { Text(stringResource(R.string.cron_templates)) }, onClick = {
                        menuOpen = false
                        onBlueprints()
                    })
                }
            }
        } },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
                onClick = { creating = true },
                icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                text = { Text(stringResource(R.string.cron_new)) },
            )
        },
    ) { innerPadding ->
        LoadingList(viewModel, viewModel.jobs.isEmpty(), stringResource(R.string.cron_empty), viewModel::refresh, Modifier.padding(innerPadding), emptyIcon = R.drawable.ic_schedule) {
            items(viewModel.jobs, key = { "${it.profile?.length}:${it.profile}:${it.id}" }) { job ->
                val busy = job.running || job.id in viewModel.running
                CronJobRow(job, busy) {
                    selected = job
                    viewModel.loadRuns(job)
                }
            }
        }
    }

    selected?.let { chosen ->
        // The list may have been refreshed since the sheet opened.
        val job = viewModel.jobs.firstOrNull { it.id == chosen.id && it.profile == chosen.profile } ?: chosen
        val busy = job.running || job.id in viewModel.running
        AppBottomSheet(onDismissRequest = { selected = null }) {
            Column(
                modifier = Modifier
                    .padding(horizontal = Spacing.extraLarge)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Spacing.medium),
            ) {
                Text(job.name, style = MaterialTheme.typography.titleLarge)
                CronJobSummary(job, busy)
                if (job.prompt.isNotBlank()) Text(job.prompt, style = MaterialTheme.typography.bodyMedium)
                job.lastError?.takeIf { it.isNotBlank() }?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    if (busy) OutlinedButton(onClick = { viewModel.cancelRun(job) }) {
                        Text(stringResource(R.string.parity_cancel_run))
                    }
                    Button(onClick = { viewModel.runNow(job) }, enabled = !busy) { Text(stringResource(R.string.cron_run_now)) }
                    OutlinedButton(onClick = { viewModel.setEnabled(job, !job.enabled) }) {
                        Text(stringResource(if (job.enabled) R.string.cron_pause else R.string.cron_resume))
                    }
                    OutlinedButton(onClick = {
                        selected = null
                        editing = job
                    }) { Text(stringResource(R.string.action_edit)) }
                    TextButton(onClick = {
                        selected = null
                        deleting = job
                    }) { Text(stringResource(R.string.chat_delete), color = MaterialTheme.colorScheme.error) }
                }
                Text(stringResource(R.string.cron_runs), style = MaterialTheme.typography.labelLarge)
                when {
                    viewModel.runsLoading -> CircularProgressIndicator(Modifier.size(24.dp))
                    viewModel.runsError != null -> {
                        viewModel.runsError?.let { Text(errorText(it), color = MaterialTheme.colorScheme.error) }
                        TextButton(onClick = { viewModel.loadRuns(job) }) { Text(stringResource(R.string.action_retry)) }
                    }
                    viewModel.runs.isEmpty() -> Text(stringResource(R.string.cron_runs_empty))
                }
                for (run in viewModel.runs) {
                    val isChat = run.source == "cron"
                    val title = if (isChat) run.title?.takeIf { it.isNotBlank() } ?: job.name
                        else stringResource(R.string.cron_output_preview)
                    val output = run.preview?.takeIf { it.isNotBlank() }
                    var expanded by androidx.compose.runtime.key(job.profile, job.id, run.id) { remember { mutableStateOf(false) } }
                    AppListItem(
                        modifier = Modifier.clickable(enabled = isChat || output != null) {
                            if (isChat) {
                                selected = null
                                onOpenChat(run.id, title, job.profile)
                            } else expanded = !expanded
                        },
                        headlineContent = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        supportingContent = output?.let {
                            { Text(if (expanded) it else it.lineSequence().joinToString(" "), maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis) }
                        },
                        trailingContent = { Text(relativeTime(run.startedAt)) },
                    )
                }
            }
        }
    }

    if (creating || editing != null) {
        val job = editing
        var name by remember(job?.id) { mutableStateOf(job?.name.orEmpty()) }
        var prompt by remember(job?.id) { mutableStateOf(job?.prompt.orEmpty()) }
        var schedule by remember(job?.id) { mutableStateOf(job?.scheduleDisplay.orEmpty()) }
        var pins by remember(job?.id) { mutableStateOf(pinsOf(job)) }
        LaunchedEffect(job?.id) { viewModel.openEditor(job) }
        val close = {
            creating = false
            editing = null
        }
        AlertDialog(
            onDismissRequest = close,
            title = { Text(stringResource(if (job == null) R.string.cron_new else R.string.action_edit)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                    OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.cron_name)) }, singleLine = true)
                    OutlinedTextField(prompt, { prompt = it }, label = { Text(stringResource(R.string.cron_prompt)) }, minLines = 3, maxLines = 8)
                    OutlinedTextField(
                        value = schedule,
                        onValueChange = { schedule = it },
                        label = { Text(stringResource(R.string.cron_schedule)) },
                        supportingText = { Text(stringResource(R.string.cron_schedule_help)) },
                        singleLine = true,
                    )
                    viewModel.choices?.let { choices -> CronPinFields(pins, choices) { pins = it } }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        close()
                        viewModel.save(job, name, prompt, schedule, pins)
                    },
                    enabled = prompt.isNotBlank() && schedule.isNotBlank(),
                ) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.action_cancel)) } },
        )
    }

    deleting?.let { job ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.cron_delete_title)) },
            text = { Text(stringResource(R.string.cron_delete_body, job.name)) },
            confirmButton = {
                TextButton(onClick = {
                    deleting = null
                    viewModel.delete(job)
                }) { Text(stringResource(R.string.chat_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

/** The same status and next occurrence appear in the list and its detail sheet. */
@Composable
internal fun CronJobRow(job: CronJob, busy: Boolean, onOpen: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow)
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(horizontal = Spacing.large, vertical = Spacing.medium),
        verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
    ) {
        Text(job.name, style = MaterialTheme.typography.titleMedium)
        CronJobSummary(job, busy)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

internal fun lastRunLabel(status: String?): Int? = when (status) {
    "ok", "success" -> R.string.work_success
    "cancelled" -> R.string.work_cancelled
    "delivery_queued" -> R.string.work_queued
    "blocked_config" -> R.string.status_blocked
    "error", "failed", "model_unreachable" -> R.string.cron_last_failed
    "delivery_failed" -> R.string.cron_delivery_failed
    else -> null
}

@Composable
private fun CronJobSummary(job: CronJob, busy: Boolean) {
    val failed = job.state == "error"
    val completed = job.state == "completed"
    val paused = !job.enabled || job.state == "paused"
    val state = when {
        busy -> stringResource(R.string.cron_state_running)
        failed -> stringResource(R.string.cron_schedule_error)
        completed -> stringResource(R.string.cron_state_completed)
        paused -> stringResource(R.string.cron_state_paused)
        job.state.isBlank() || job.state == "scheduled" -> stringResource(R.string.cron_state_scheduled)
        else -> job.state
    }
    val status = job.lastStatus?.takeIf(String::isNotBlank) ?: "error".takeIf { !job.lastError.isNullOrBlank() }
    val last = lastRunLabel(status)
    val previous = isoToEpochSeconds(job.lastRunAt)?.let { cronLocalTime(it) }
    val failedLast = last == R.string.cron_last_failed || last == R.string.cron_delivery_failed
    val next = if (paused || completed) null else isoToEpochSeconds(job.nextRunAt)
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
        Text(
            if (next == null) stringResource(R.string.cron_no_next) else stringResource(R.string.cron_next, cronLocalTime(next)),
            style = MaterialTheme.typography.bodyMedium,
        )
        if (job.scheduleDisplay.isNotBlank()) Text(job.scheduleDisplay, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        val stateColor = if (failed && !busy) colors.error else colors.onSurfaceVariant
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
            if (busy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
            else Icon(painterResource(when {
                failed -> R.drawable.ic_error_outline
                completed -> R.drawable.ic_check
                paused -> R.drawable.ic_pause
                else -> R.drawable.ic_schedule
            }), null, Modifier.size(16.dp), tint = stateColor)
            Text(state, style = MaterialTheme.typography.labelMedium, color = stateColor)
        }
        if (previous != null || status != null) {
            val outcome = last?.let { stringResource(it) } ?: status
            Text(
                listOfNotNull(if (failedLast) null else stringResource(R.string.work_last), previous, outcome).joinToString(" · "),
                style = MaterialTheme.typography.labelMedium,
                color = if (failedLast) colors.error else colors.onSurfaceVariant,
            )
        }
        if (!job.profile.isNullOrBlank()) {
            Text(job.profile, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
        }
    }
}

/** Use the app language for the date and the device preference for the clock. */
@Composable
internal fun cronLocalTime(seconds: Double): String {
    val locale = LocalConfiguration.current.locales[0]
    val use24Hours = android.text.format.DateFormat.is24HourFormat(LocalContext.current)
    val zone = android.icu.util.TimeZone.getDefault()
    return remember(seconds, locale, use24Hours, zone) {
        val format = DateFormat.getInstanceForSkeleton(if (use24Hours) "MMMdHm" else "MMMdhm", locale)
        format.timeZone = zone
        format.format(Date((seconds * 1000).toLong()))
    }
}

/** One choice out of a few, shown as its current value; a tap lists the others. */
@Composable
private fun Choice(label: String, value: String, options: List<Pair<String, () -> Unit>>) {
    var open by remember { mutableStateOf(false) }
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Box {
            OutlinedButton(onClick = { open = true }) { Text(value, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                for ((text, pick) in options) {
                    DropdownMenuItem(
                        text = { Text(text) },
                        onClick = {
                            open = false
                            pick()
                        },
                    )
                }
            }
        }
    }
}

/**
 * What a task pins instead of following its profile: a model, a thinking level, and where its
 * result goes. A destination the server does not list (the chat the task was made in, a channel
 * set on the host) stays as a row of its own, so that saving does not drop it.
 */
@Composable
private fun CronPinFields(pins: CronPins, choices: CronChoices, onChange: (CronPins) -> Unit) {
    val follows = stringResource(R.string.cron_model_profile)
    val providers = choices.models?.providers.orEmpty()
    if (providers.isNotEmpty() || pins.model.isNotEmpty()) {
        Choice(
            label = stringResource(R.string.cron_model),
            value = if (pins.model.isEmpty()) follows else "${pins.provider} · ${pins.model}",
            options = listOf(follows to { onChange(pins.copy(provider = "", model = "")) }) +
                providers.flatMap { provider -> provider.models.map { model -> "${provider.name.ifBlank { provider.slug }} · $model" to { onChange(pins.copy(provider = provider.slug, model = model)) } } },
        )
    }
    // A model that cannot think has no level to set. One the list says nothing about keeps the choice.
    val thinks = providers.firstOrNull { it.slug == pins.provider }?.capabilities?.get(pins.model)?.reasoning ?: true
    if (thinks || pins.level.isNotEmpty()) {
        val own = stringResource(R.string.cron_level_default)
        Choice(
            label = stringResource(R.string.cron_level),
            value = if (pins.level.isEmpty()) own else reasoningLabel(pins.level),
            options = listOf(own to { onChange(pins.copy(level = "")) }) + REASONING_LEVELS.map { level -> reasoningLabel(level) to { onChange(pins.copy(level = level)) } },
        )
    }
    Column {
        Text(stringResource(R.string.cron_deliver), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        for (row in deliverRows(choices.targets, pins.deliver)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    // Tall enough to hit with a finger.
                    .heightIn(min = 44.dp)
                    .toggleable(value = row.checked, enabled = row.enabled, role = Role.Checkbox) { onChange(pins.copy(deliver = toggleDeliver(pins.deliver, row.id))) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Checkbox(checked = row.checked, onCheckedChange = null, enabled = row.enabled)
                Column(Modifier.padding(start = Spacing.small)) {
                    // The two kinds every Hermes has are named in the app's own words; a messaging platform keeps the server's name.
                    Text(
                        when {
                            row.id == CronPins.LOCAL -> stringResource(R.string.cron_deliver_local)
                            row.id.startsWith("bot-chat:") -> stringResource(R.string.cron_deliver_bot, row.id.removePrefix("bot-chat:"))
                            else -> row.name
                        },
                    )
                    row.hint?.let { Text(stringResource(R.string.cron_deliver_needs, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }
    }
}
