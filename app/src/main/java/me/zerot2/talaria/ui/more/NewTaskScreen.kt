package me.zerot2.talaria.ui.more

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import me.zerot2.talaria.R
import me.zerot2.talaria.ops.NewTask
import me.zerot2.talaria.ops.creationLanes
import me.zerot2.talaria.ui.REASONING_LEVELS
import me.zerot2.talaria.ui.components.AppBarTitle
import me.zerot2.talaria.ui.components.AppTopBar
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.ui.reasoningLabel
import me.zerot2.talaria.ui.theme.Spacing

/** The columns a new task can start in, in the order they are offered. */
private val NEW_TASK_LANES = listOf("todo", "ready", "triage", "blocked", "done").filter { it in creationLanes }

/**
 * A page for a new task: what it is first, then who does it and where it starts, then the rest of
 * what the server lets a task set when it is made.
 *
 * @param lane the column it starts in, from the board's column in view
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun NewTaskScreen(viewModel: NewTaskViewModel, lane: String, onClose: () -> Unit) {
    val requestId = rememberSaveable { java.util.UUID.randomUUID().toString() }
    var title by rememberSaveable { mutableStateOf("") }
    var body by rememberSaveable { mutableStateOf("") }
    var target by rememberSaveable { mutableStateOf(lane.takeIf { it in NEW_TASK_LANES } ?: "todo") }
    var note by rememberSaveable { mutableStateOf("") }
    var assignee by rememberSaveable { mutableStateOf("") }
    var priority by rememberSaveable { mutableStateOf(0) }
    var parents by rememberSaveable { mutableStateOf(listOf<String>()) }
    var more by rememberSaveable { mutableStateOf(false) }
    var skills by rememberSaveable { mutableStateOf("") }
    var workspace by rememberSaveable { mutableStateOf("") }
    var path by rememberSaveable { mutableStateOf("") }
    var minutes by rememberSaveable { mutableStateOf("") }
    var goal by rememberSaveable { mutableStateOf(false) }
    var turns by rememberSaveable { mutableStateOf("") }
    var provider by rememberSaveable { mutableStateOf("") }
    var model by rememberSaveable { mutableStateOf("") }
    var effort by rememberSaveable { mutableStateOf("") }
    var project by rememberSaveable { mutableStateOf("") }
    var tenant by rememberSaveable { mutableStateOf("") }
    var assigning by rememberSaveable { mutableStateOf(false) }
    var linking by rememberSaveable { mutableStateOf(false) }
    val startsNow = assignee.isNotEmpty() && (target == "ready" || (target == "todo" && parents.isEmpty()))
    val needsNote = target == "done"
    val ready = title.isNotBlank() && (!needsNote || note.isNotBlank()) && !viewModel.saving

    fun save() = viewModel.create(NewTask(
        title = title, body = body, lane = target, assignee = assignee, priority = priority, parents = parents,
        skills = skills.split(',', '\n').map { it.trim() }.filter { it.isNotEmpty() },
        workspaceKind = workspace, workspacePath = path.takeIf { workspace == "dir" }.orEmpty(), tenant = tenant.trim(), projectId = project,
        maxRuntimeSeconds = minutes.toLongOrNull()?.takeIf { it > 0 }?.times(60),
        goalMode = goal, goalMaxTurns = turns.toIntOrNull()?.takeIf { goal && it > 0 },
        provider = provider, model = model, reasoningEffort = effort, summary = note,
    ), requestId)

    val created = viewModel.created
    LaunchedEffect(created) { if (created == "") onClose() }

    Scaffold(
        topBar = {
            AppTopBar(
                title = { AppBarTitle(stringResource(R.string.board_new_task)) },
                navigationIcon = {
                    androidx.compose.material3.IconButton(onClick = onClose) {
                        Icon(painterResource(R.drawable.ic_close), stringResource(R.string.action_cancel))
                    }
                },
            ) {
                TextButton(onClick = ::save, enabled = ready) { Text(stringResource(R.string.board_create_task)) }
            }
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().imePadding().verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.large, vertical = Spacing.medium),
            verticalArrangement = Arrangement.spacedBy(Spacing.medium),
        ) {
            val focus = androidx.compose.runtime.remember { FocusRequester() }
            LaunchedEffect(Unit) { focus.requestFocus() }
            OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth().focusRequester(focus), label = { Text(stringResource(R.string.board_task_title)) },
                singleLine = true, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences))
            OutlinedTextField(body, { body = it }, Modifier.fillMaxWidth().heightIn(min = 140.dp), label = { Text(stringResource(R.string.board_task_body)) },
                minLines = 5, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences))

            SectionTitle(stringResource(R.string.board_assignee))
            Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(role = Role.Button) { assigning = true },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                if (assignee.isNotEmpty()) AssigneeAvatar(assignee, 36.dp)
                else Icon(painterResource(R.drawable.ic_person), null, Modifier.size(36.dp).padding(Spacing.small), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Column(Modifier.weight(1f)) {
                    Text(assignee.ifEmpty { stringResource(R.string.board_unassigned) })
                    val profile = viewModel.choices.profile(assignee)
                    (profile?.description?.takeIf { it.isNotBlank() } ?: profile?.model)?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Text(stringResource(R.string.board_change), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelLarge)
            }

            SectionTitle(stringResource(R.string.board_start_in))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                for (status in NEW_TASK_LANES) FilterChip(selected = target == status, onClick = { target = status },
                    label = { Text(statusLabel(status)) }, leadingIcon = { StatusDot(status) })
            }
            Text(
                when {
                    target == "triage" -> stringResource(R.string.board_triage_hint)
                    target == "blocked" -> stringResource(R.string.board_start_blocked)
                    target == "done" -> stringResource(R.string.board_start_done)
                    assignee.isEmpty() -> stringResource(R.string.board_ready_unassigned)
                    target == "todo" && parents.isNotEmpty() -> stringResource(R.string.board_start_todo)
                    else -> stringResource(R.string.board_start_ready, assignee)
                },
                style = MaterialTheme.typography.bodySmall,
                // Said in the accent when saving starts a worker, so that it is a choice made knowingly.
                color = if (startsNow) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (target == "done" || target == "blocked") {
                OutlinedTextField(note, { note = it }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(if (target == "done") R.string.board_done_summary else R.string.board_blocked_reason)) }, minLines = 2)
            }

            SectionTitle(stringResource(R.string.board_priority))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                for (value in priorityOptions(priority)) FilterChip(selected = priority == value, onClick = { priority = value }, label = { Text(priorityLabel(value)) })
            }

            SectionTitle(stringResource(R.string.board_waits_for))
            val titles = viewModel.tasks.associate { it.id to it.title }
            if (parents.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                for (id in parents) InputChip(selected = false, onClick = { parents = parents - id }, label = { Text(titles[id] ?: id, maxLines = 1) },
                    trailingIcon = { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.board_unlink), Modifier.size(16.dp)) })
            }
            TextButton(onClick = { linking = true }, enabled = viewModel.tasks.isNotEmpty()) { Text(stringResource(R.string.board_add_parent)) }
            if (parents.isNotEmpty()) Text(stringResource(R.string.board_waits_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            TextButton(onClick = { more = !more }) { Text(stringResource(if (more) R.string.board_fewer_options else R.string.board_more_options)) }
            if (more) {
                val follows = stringResource(R.string.cron_model_profile)
                if (viewModel.models.isNotEmpty()) {
                    ChoiceField(stringResource(R.string.cron_model), if (model.isEmpty()) follows else "$provider · $model",
                        listOf(follows to { provider = ""; model = "" }) + viewModel.models.flatMap { p ->
                            p.models.map { m -> "${p.label.ifBlank { p.slug }} · $m" to { provider = p.slug; model = m } }
                        })
                }
                val own = stringResource(R.string.cron_level_default)
                ChoiceField(stringResource(R.string.cron_level), if (effort.isEmpty()) own else reasoningLabel(effort),
                    listOf(own to { effort = "" }) + REASONING_LEVELS.map { level -> reasoningLabel(level) to { effort = level } })
                OutlinedTextField(skills, { skills = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.board_skills)) },
                    supportingText = { Text(stringResource(R.string.board_skills_help)) }, singleLine = true)
                val serverDefault = stringResource(R.string.board_workspace_default)
                ChoiceField(stringResource(R.string.board_workspace), when (workspace) {
                    "scratch" -> stringResource(R.string.board_workspace_scratch)
                    "worktree" -> stringResource(R.string.board_workspace_worktree)
                    "dir" -> stringResource(R.string.board_workspace_dir)
                    else -> serverDefault
                }, listOf(
                    serverDefault to { workspace = "" },
                    stringResource(R.string.board_workspace_scratch) to { workspace = "scratch" },
                    stringResource(R.string.board_workspace_worktree) to { workspace = "worktree" },
                    stringResource(R.string.board_workspace_dir) to { workspace = "dir" },
                ))
                if (workspace == "dir") OutlinedTextField(path, { path = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.board_workspace_path)) }, singleLine = true)
                OutlinedTextField(minutes, { value -> minutes = value.filter(Char::isDigit) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.board_max_runtime)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.board_goal_mode))
                        Text(stringResource(R.string.board_goal_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(goal, { goal = it })
                }
                if (goal) OutlinedTextField(turns, { value -> turns = value.filter(Char::isDigit) }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.board_goal_turns)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), singleLine = true)
                if (viewModel.projects.isNotEmpty()) {
                    val board = stringResource(R.string.board_project_board)
                    ChoiceField(stringResource(R.string.board_project), viewModel.projects.firstOrNull { it.id == project }?.name?.ifBlank { null } ?: board,
                        listOf(board to { project = "" }) + viewModel.projects.map { p -> p.name.ifBlank { p.slug } to { project = p.id } })
                }
                OutlinedTextField(tenant, { tenant = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.board_tenant)) },
                    supportingText = viewModel.tenants.takeIf { it.isNotEmpty() }?.let { { Text(stringResource(R.string.board_tenant_used, it.joinToString(", "))) } }, singleLine = true)
            }
        }
    }

    if (assigning) AssigneeDialog(assignee, viewModel.choices, onPick = {
        assignee = it
        assigning = false
    }, onDismiss = { assigning = false })
    if (linking) TaskPickerDialog(
        title = stringResource(R.string.board_add_parent),
        tasks = viewModel.tasks,
        picked = parents.toSet(),
        onPick = { parents = if (it.id in parents) parents - it.id else parents + it.id },
        onDismiss = { linking = false },
    )
    viewModel.actionError?.let { error ->
        AlertDialog(onDismissRequest = viewModel::dismissActionError, text = { Text(errorText(error)) },
            confirmButton = { TextButton(onClick = viewModel::dismissActionError) { Text(stringResource(R.string.action_ok)) } })
    }
    created?.takeIf { it.isNotEmpty() }?.let { warning ->
        AlertDialog(onDismissRequest = onClose, title = { Text(stringResource(R.string.board_created)) }, text = { Text(warning) },
            confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.action_ok)) } })
    }
}
