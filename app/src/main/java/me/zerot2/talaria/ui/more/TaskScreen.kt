package me.zerot2.talaria.ui.more

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.io.File
import java.io.IOException
import me.zerot2.talaria.R
import me.zerot2.talaria.ops.BoardEvents
import me.zerot2.talaria.ops.KanbanTask
import me.zerot2.talaria.ops.LinkedTask
import me.zerot2.talaria.ops.TaskAttachment
import me.zerot2.talaria.ops.TaskDetail
import me.zerot2.talaria.ops.cleanName
import me.zerot2.talaria.ui.REASONING_LEVELS
import me.zerot2.talaria.ui.chats.relativeTime
import me.zerot2.talaria.ui.components.AppBackButton
import me.zerot2.talaria.ui.components.AppBarTitle
import me.zerot2.talaria.ui.components.AppTopBar
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.ui.files.LocalFiles
import me.zerot2.talaria.ui.reasoningLabel
import me.zerot2.talaria.ui.theme.Spacing

/** A task dialog that is open. */
private sealed interface TaskDialog {
    data class Note(val status: String) : TaskDialog
    data object Assign : TaskDialog
    data object Delete : TaskDialog
    data class Link(val asParent: Boolean) : TaskDialog
}

/**
 * A task's own page: what it is, who has it and where it stands, what its worker did, and every
 * change the server allows.
 *
 * @param openTask opens another task of the same board, such as a subtask
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun TaskScreen(viewModel: TaskViewModel, events: BoardEvents, onBack: () -> Unit, openTask: (String) -> Unit) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(events, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { events.observe(viewModel.board) { viewModel.reload() } }
    }
    LaunchedEffect(viewModel.deleted) { if (viewModel.deleted) onBack() }
    val detail = viewModel.detail
    val task = detail?.task
    var editing by rememberSaveable { mutableStateOf(false) }
    var title by rememberSaveable { mutableStateOf("") }
    var body by rememberSaveable { mutableStateOf("") }
    var dialog by remember { mutableStateOf<TaskDialog?>(null) }
    var comment by rememberSaveable { mutableStateOf("") }

    fun move(status: String) {
        if (needsNote(status)) dialog = TaskDialog.Note(status) else viewModel.move(status)
    }

    Scaffold(
        topBar = {
            AppTopBar(
                // The page's own heading carries the title; the bar stays clear of a long one.
                title = { if (editing) AppBarTitle(stringResource(R.string.board_edit_task)) },
                navigationIcon = { AppBackButton(onClick = { if (editing) editing = false else onBack() }) },
            ) {
                if (editing) {
                    TextButton(onClick = {
                        editing = false
                        viewModel.edit(title, body)
                    }, enabled = title.isNotBlank()) { Text(stringResource(R.string.action_save)) }
                } else if (task != null) {
                    IconButton(onClick = {
                        title = task.title
                        body = task.body.orEmpty()
                        editing = true
                    }) { Icon(painterResource(R.drawable.ic_edit), stringResource(R.string.board_edit_task)) }
                    TaskMenu(task, onSpecify = viewModel::specify, onDecompose = viewModel::decompose,
                        onArchive = { viewModel.move("archived") }, onDelete = { dialog = TaskDialog.Delete })
                }
            }
        },
        bottomBar = {
            if (task != null && !editing) {
                Surface(tonalElevation = 2.dp) {
                    Row(Modifier.fillMaxWidth().navigationBarsPadding().imePadding().padding(horizontal = Spacing.medium, vertical = Spacing.small),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                        OutlinedTextField(comment, { comment = it }, Modifier.weight(1f), placeholder = { Text(stringResource(R.string.board_add_comment)) }, maxLines = 4)
                        IconButton(onClick = {
                            viewModel.comment(comment)
                            comment = ""
                        }, enabled = comment.isNotBlank()) { Icon(painterResource(R.drawable.ic_send), stringResource(R.string.board_post_comment)) }
                    }
                }
            }
        },
    ) { padding ->
        if (detail == null || task == null) {
            Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.Center) {
                val error = viewModel.error
                if (error != null && viewModel.loaded) Text(errorText(error), Modifier.padding(Spacing.large)) else CircularProgressIndicator()
            }
            return@Scaffold
        }
        if (viewModel.helping) LinearProgressIndicator(Modifier.padding(padding).fillMaxWidth())
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(Spacing.medium),
            verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
            item(key = "head") {
                if (editing) {
                    Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                        OutlinedTextField(title, { title = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.board_task_title)) }, singleLine = true)
                        OutlinedTextField(body, { body = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.board_task_body)) }, minLines = 6)
                    }
                } else TaskHeader(task, viewModel, onMove = ::move, onAssign = { dialog = TaskDialog.Assign })
            }
            if (editing) return@LazyColumn
            if (task.diagnostics.isNotEmpty()) item(key = "diagnostics") {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    for (problem in task.diagnostics) {
                        Surface(shape = CardShape, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                            Column(Modifier.fillMaxWidth().padding(Spacing.medium)) {
                                Text(problem.title.ifBlank { problem.kind }, style = MaterialTheme.typography.titleSmall, color = severityColor(problem.severity))
                                problem.detail?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                            }
                        }
                    }
                }
            }
            if (task.status == "running") item(key = "running") { RunningCard(task, onStop = viewModel::reclaim) }
            task.lastFailureError?.takeIf { it.isNotBlank() && task.status != "done" }?.let { failure ->
                item(key = "failure") {
                    Text(stringResource(R.string.board_last_failure, task.consecutiveFailures, failure), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error)
                }
            }
            task.body?.takeIf { it.isNotBlank() }?.let { text ->
                item(key = "body") {
                    SectionTitle(stringResource(R.string.board_task_body))
                    SelectionContainer { Text(text) }
                }
            }
            (task.result ?: task.latestSummary)?.takeIf { it.isNotBlank() }?.let { text ->
                item(key = "result") {
                    SectionTitle(stringResource(if (task.result.isNullOrBlank()) R.string.board_latest_summary else R.string.board_result))
                    SelectionContainer { Text(text) }
                }
            }
            item(key = "links") { LinksSection(detail, openTask, onUnlink = viewModel::unlink, onAdd = {
                viewModel.readBoardTasks()
                dialog = TaskDialog.Link(it)
            }) }
            item(key = "attachments") { AttachmentsSection(viewModel, detail.attachments) }
            if (viewModel.channels.isNotEmpty()) item(key = "channels") {
                SectionTitle(stringResource(R.string.board_notify))
                for (channel in viewModel.channels) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(channel.name?.takeIf { it.isNotBlank() } ?: channel.platform, Modifier.weight(1f))
                        Switch(channel.subscribed, { viewModel.subscribe(channel, it) })
                    }
                }
            }
            item(key = "worker") { WorkerSection(task, viewModel) }
            if (detail.runs.isNotEmpty()) item(key = "runs") {
                SectionTitle(stringResource(R.string.board_runs))
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    for (run in detail.runs.sortedByDescending { it.startedAt }) {
                        Column {
                            Text(listOfNotNull(run.profile, run.outcome ?: run.status, relativeTime(run.startedAt.toDouble())).joinToString(" · "),
                                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            (run.summary ?: run.error)?.takeIf { it.isNotBlank() }?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 6, overflow = TextOverflow.Ellipsis) }
                        }
                    }
                }
            }
            item(key = "log") { LogSection(viewModel) }
            if (detail.events.isNotEmpty()) item(key = "events") {
                var shown by rememberSaveable { mutableStateOf(false) }
                TextButton(onClick = { shown = !shown }) {
                    Text(pluralStringResource(if (shown) R.plurals.board_activity_hide else R.plurals.board_activity_show, detail.events.size, detail.events.size))
                }
                if (shown) for (event in detail.events.sortedByDescending { it.id }) {
                    Text("${relativeTime(event.createdAt.toDouble())} · ${event.kind.replace('_', ' ')}", style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item(key = "comments-title") { SectionTitle(stringResource(R.string.board_comments)) }
            if (detail.comments.isEmpty()) item(key = "no-comments") {
                Text(stringResource(R.string.board_no_comments), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            items(detail.comments, key = { "comment-${it.id}-${it.createdAt}" }) { entry ->
                Column(Modifier.padding(vertical = Spacing.extraSmall)) {
                    Text(listOfNotNull(entry.author, relativeTime(entry.createdAt.toDouble())).joinToString(" · "),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    SelectionContainer { Text(entry.body) }
                }
            }
        }
    }

    viewModel.actionError?.let { error ->
        AlertDialog(onDismissRequest = viewModel::dismissActionError, text = { Text(errorText(error)) },
            confirmButton = { TextButton(onClick = viewModel::dismissActionError) { Text(stringResource(R.string.action_ok)) } })
    }
    viewModel.helped?.let { outcome ->
        AlertDialog(
            onDismissRequest = { viewModel.helped = null },
            text = {
                Text(when {
                    !outcome.ok -> outcome.reason ?: stringResource(R.string.board_helper_failed)
                    outcome.childIds.isNotEmpty() -> pluralStringResource(R.plurals.board_decomposed, outcome.childIds.size, outcome.childIds.size)
                    else -> stringResource(R.string.board_specified, outcome.newTitle ?: task?.title.orEmpty())
                })
            },
            confirmButton = { TextButton(onClick = { viewModel.helped = null }) { Text(stringResource(R.string.action_ok)) } },
        )
    }
    viewModel.notice?.let {
        AlertDialog(onDismissRequest = { viewModel.notice = null },
            text = { Text(if (it == TaskViewModel.GATED) stringResource(R.string.board_link_gated) else it) },
            confirmButton = { TextButton(onClick = { viewModel.notice = null }) { Text(stringResource(R.string.action_ok)) } })
    }
    when (val open = dialog) {
        is TaskDialog.Note -> MoveNoteDialog(open.status, onConfirm = { summary, reason ->
            dialog = null
            viewModel.move(open.status, summary, reason)
        }, onDismiss = { dialog = null })
        TaskDialog.Assign -> AssigneeDialog(task?.assignee, viewModel.choices, onPick = {
            dialog = null
            viewModel.assign(it)
        }, onDismiss = { dialog = null })
        TaskDialog.Delete -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(stringResource(R.string.board_delete_title)) },
            text = { Text(stringResource(R.string.board_delete_body)) },
            confirmButton = { TextButton(onClick = {
                dialog = null
                viewModel.delete()
            }) { Text(stringResource(R.string.board_delete)) } },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
        is TaskDialog.Link -> TaskPickerDialog(
            title = stringResource(if (open.asParent) R.string.board_add_parent else R.string.board_add_child),
            tasks = viewModel.boardTasks.filter { it.id !in detail?.links?.parents.orEmpty() && it.id !in detail?.links?.children.orEmpty() },
            onPick = {
                dialog = null
                viewModel.link(it.id, open.asParent)
            },
            onDismiss = { dialog = null },
        )
        null -> {}
    }
}

@Composable
private fun TaskMenu(task: KanbanTask, onSpecify: () -> Unit, onDecompose: () -> Unit, onArchive: () -> Unit, onDelete: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(painterResource(R.drawable.ic_more), stringResource(R.string.board_options)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            @Composable
            fun entry(text: Int, action: () -> Unit) = DropdownMenuItem(text = { Text(stringResource(text)) }, onClick = {
                open = false
                action()
            })
            entry(R.string.board_specify, onSpecify)
            entry(R.string.board_decompose, onDecompose)
            HorizontalDivider()
            if (task.status != "archived") entry(R.string.board_archive_task, onArchive)
            entry(R.string.board_delete, onDelete)
        }
    }
}

/** Where the task stands, who has it and how urgent it is; each one a tap away from changing. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TaskHeader(task: KanbanTask, viewModel: TaskViewModel, onMove: (String) -> Unit, onAssign: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
        Text(task.title, style = MaterialTheme.typography.headlineSmall)
        Text(listOfNotNull(task.id, task.createdBy, task.createdAt?.let { relativeTime(it.toDouble()) }).joinToString(" · "),
            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
            var moving by remember { mutableStateOf(false) }
            Box {
                AssistChip(onClick = { moving = true }, label = { Text(statusLabel(task.status)) }, leadingIcon = { StatusDot(task.status) })
                DropdownMenu(expanded = moving, onDismissRequest = { moving = false }) {
                    Text(stringResource(R.string.board_move), Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.small),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    for (status in viewModel.workflow.targets(task.status)) {
                        DropdownMenuItem(text = { Text(statusLabel(status)) }, leadingIcon = { StatusDot(status) }, onClick = {
                            moving = false
                            onMove(status)
                        })
                    }
                }
            }
            val who = task.assignee?.takeIf { it.isNotBlank() }
            AssistChip(onClick = onAssign, label = { Text(who ?: stringResource(R.string.board_unassigned)) },
                leadingIcon = { if (who != null) AssigneeAvatar(who, 18.dp) else Icon(painterResource(R.drawable.ic_person), null, Modifier.size(18.dp)) })
            var priority by remember { mutableStateOf(false) }
            Box {
                AssistChip(onClick = { priority = true }, label = { Text(priorityLabel(task.priority)) })
                DropdownMenu(expanded = priority, onDismissRequest = { priority = false }) {
                    for (value in priorityOptions(task.priority).reversed()) {
                        DropdownMenuItem(text = { Text(priorityLabel(value)) }, onClick = {
                            priority = false
                            viewModel.setPriority(value)
                        })
                    }
                }
            }
        }
        // Ready with someone to do it means the server starts it; say so, so the move is a choice.
        val hint = when {
            task.status == "ready" && !task.assignee.isNullOrBlank() -> stringResource(R.string.board_ready_hint, task.assignee)
            task.status == "ready" -> stringResource(R.string.board_ready_unassigned)
            task.status == "triage" -> stringResource(R.string.board_triage_hint)
            task.status == "todo" -> stringResource(R.string.board_start_todo)
            else -> null
        }
        hint?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

@Composable
private fun RunningCard(task: KanbanTask, onStop: () -> Unit) {
    Surface(shape = CardShape, color = MaterialTheme.colorScheme.primaryContainer) {
        Row(Modifier.fillMaxWidth().padding(Spacing.medium), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.medium)) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.board_running_by, task.assignee.orEmpty()), style = MaterialTheme.typography.titleSmall)
                val since = task.currentRunStartedAt ?: task.startedAt
                Text(listOfNotNull(
                    since?.let { stringResource(R.string.board_started, relativeTime(it.toDouble())) },
                    task.lastHeartbeatAt?.let { stringResource(R.string.board_heartbeat, relativeTime(it.toDouble())) },
                ).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
            }
            OutlinedButton(onClick = onStop) { Text(stringResource(R.string.board_stop)) }
        }
    }
}

@Composable
private fun LinksSection(detail: TaskDetail, openTask: (String) -> Unit, onUnlink: (String, Boolean) -> Unit, onAdd: (asParent: Boolean) -> Unit) {
    val byId = detail.linkTasks.associateBy { it.id }
    val results = detail.childResults.associateBy { it.id }
    SectionTitle(stringResource(R.string.board_waits_for))
    for (id in detail.links.parents) LinkRow(byId[id] ?: LinkedTask(id), null, { openTask(id) }) { onUnlink(id, true) }
    TextButton(onClick = { onAdd(true) }) { Text(stringResource(R.string.board_add_parent)) }
    SectionTitle(stringResource(R.string.board_subtasks_title))
    for (id in detail.links.children) {
        val result = results[id]
        LinkRow(byId[id] ?: LinkedTask(id, result?.title.orEmpty(), result?.status.orEmpty()), result?.result ?: result?.latestSummary, { openTask(id) }) { onUnlink(id, false) }
    }
    TextButton(onClick = { onAdd(false) }) { Text(stringResource(R.string.board_add_child)) }
}

@Composable
private fun LinkRow(task: LinkedTask, note: String?, onOpen: () -> Unit, onRemove: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onOpen), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
        StatusDot(task.status)
        Column(Modifier.weight(1f)) {
            Text(task.title.ifBlank { task.id }, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(statusLabel(task.status).takeIf { task.status.isNotEmpty() }, note?.takeIf { it.isNotBlank() }).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = onRemove) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.board_unlink)) }
    }
}

@Composable
private fun AttachmentsSection(viewModel: TaskViewModel, attachments: List<TaskAttachment>) {
    val context = LocalContext.current
    val files = LocalFiles.current
    val failed = stringResource(R.string.viewer_failed)
    val noApp = stringResource(R.string.files_no_app)
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val resolver = context.contentResolver
        var name = "attachment"
        var length = -1L
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                cursor.getString(0)?.let { name = it }
                if (!cursor.isNull(1)) length = cursor.getLong(1)
            }
        }
        viewModel.attach(name, resolver.getType(uri) ?: "application/octet-stream", length) {
            resolver.openInputStream(uri) ?: throw IOException("Cannot read $uri")
        }
    }
    SectionTitle(stringResource(R.string.board_attachments))
    for (file in attachments) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable {
            val cache = files?.cache
            if (cache == null) {
                viewModel.notice = failed
                return@clickable
            }
            val target = File(context.cacheDir, "kanban-attachments").apply { mkdirs() }.let { File(it, "${file.id}-${cleanName(file.filename)}") }
            viewModel.download(file, target) { fetched ->
                try {
                    val copy = cache.share(file.filename) { fetched.copyTo(it, overwrite = true) }
                    val address = FileProvider.getUriForFile(context, "${context.packageName}.files", copy)
                    context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(address, file.contentType ?: "application/octet-stream")
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                } catch (_: IOException) {
                    viewModel.notice = failed
                } catch (_: ActivityNotFoundException) {
                    viewModel.notice = noApp
                } finally {
                    fetched.delete()
                }
            }
        }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
            Icon(painterResource(R.drawable.ic_file), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Column(Modifier.weight(1f)) {
                Text(file.filename, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(Formatter.formatShortFileSize(context, file.size), file.uploadedBy, relativeTime(file.createdAt.toDouble())).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            IconButton(onClick = { viewModel.deleteAttachment(file) }) { Icon(painterResource(R.drawable.ic_remove), stringResource(R.string.board_remove_attachment)) }
        }
    }
    if (viewModel.uploading) LinearProgressIndicator(Modifier.fillMaxWidth())
    TextButton(onClick = { pick.launch(arrayOf("*/*")) }, enabled = !viewModel.uploading) { Text(stringResource(R.string.board_attach)) }
}

/** How the worker runs: the model and thinking level it may be pinned to, and what was set when the task was made. */
@Composable
private fun WorkerSection(task: KanbanTask, viewModel: TaskViewModel) {
    SectionTitle(stringResource(R.string.board_worker))
    val follows = stringResource(R.string.cron_model_profile)
    val model = task.modelOverride.orEmpty()
    val provider = task.providerOverride.orEmpty()
    val effort = task.reasoningEffort.orEmpty()
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.medium)) {
        if (viewModel.models.isNotEmpty() || model.isNotEmpty()) {
            ChoiceField(stringResource(R.string.cron_model), if (model.isEmpty()) follows else listOf(provider, model).filter { it.isNotEmpty() }.joinToString(" · "),
                listOf(follows to { viewModel.setModel("", "", effort) }) + viewModel.models.flatMap { p ->
                    p.models.map { m -> "${p.label.ifBlank { p.slug }} · $m" to { viewModel.setModel(p.slug, m, effort) } }
                }, Modifier.weight(1f, fill = false))
        }
        val own = stringResource(R.string.cron_level_default)
        ChoiceField(stringResource(R.string.cron_level), if (effort.isEmpty()) own else reasoningLabel(effort),
            listOf(own to { viewModel.setModel(provider, model, "") }) + REASONING_LEVELS.map { level -> reasoningLabel(level) to { viewModel.setModel(provider, model, level) } })
    }
    val facts = listOfNotNull(
        task.workspaceKind?.let { kind -> stringResource(R.string.board_workspace_value, kind, task.workspacePath.orEmpty()).trimEnd(' ', '·') },
        task.branchName?.let { stringResource(R.string.board_branch_value, it) },
        task.skills?.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.board_skills_value, it.joinToString(", ")) },
        task.maxRuntimeSeconds?.let { stringResource(R.string.board_runtime_value, (it / 60).coerceAtLeast(1)) },
        task.goalMode.takeIf { it }?.let { stringResource(R.string.board_goal_value, task.goalMaxTurns?.toString() ?: "—") },
        task.tenant?.let { stringResource(R.string.board_tenant_value, it) },
    )
    for (fact in facts) Text(fact, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun LogSection(viewModel: TaskViewModel) {
    val log = viewModel.log
    if (log == null) {
        TextButton(onClick = viewModel::readLog) { Text(stringResource(R.string.board_show_log)) }
        return
    }
    SectionTitle(stringResource(R.string.board_log))
    if (!log.exists || log.content.isBlank()) {
        Text(stringResource(R.string.board_no_log), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    } else {
        Surface(shape = CardShape, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
            SelectionContainer {
                Text(log.content.takeLast(32_000), Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState(Int.MAX_VALUE))
                    .horizontalScroll(rememberScrollState()).padding(Spacing.medium),
                    fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall, softWrap = false)
            }
        }
    }
    TextButton(onClick = viewModel::readLog) { Text(stringResource(R.string.board_refresh_log)) }
}

@Composable
internal fun TaskPickerDialog(title: String, tasks: List<KanbanTask>, onPick: (KanbanTask) -> Unit, onDismiss: () -> Unit, picked: Set<String>? = null) {
    var query by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), placeholder = { Text(stringResource(R.string.board_find_task)) }, singleLine = true)
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(tasks.filter { query.isBlank() || it.title.contains(query, ignoreCase = true) || it.id.contains(query, ignoreCase = true) }, key = { it.id }) { task ->
                        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable { onPick(task) }, verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                            if (picked != null) androidx.compose.material3.Checkbox(task.id in picked, null) else StatusDot(task.status)
                            Column(Modifier.weight(1f)) {
                                Text(task.title, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(statusLabel(task.status), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { if (picked != null) TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_ok)) } },
        dismissButton = { if (picked == null) TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
