package me.zerot2.talaria.ui.more

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import me.zerot2.talaria.R
import me.zerot2.talaria.ops.BoardEvents
import me.zerot2.talaria.ops.ChatRef
import me.zerot2.talaria.ops.KanbanTask
import me.zerot2.talaria.ops.creationLanes
import me.zerot2.talaria.ui.components.AppBackButton
import me.zerot2.talaria.ui.components.AppTopBar
import me.zerot2.talaria.ui.components.AppBarTitle
import me.zerot2.talaria.ui.components.LoadingList
import me.zerot2.talaria.ui.components.TabBar
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.ui.theme.Spacing

/** A board dialog that is open. */
private sealed interface BoardDialog {
    data class Note(val task: KanbanTask, val status: String) : BoardDialog
    data object NewBoard : BoardDialog
    data object Rename : BoardDialog
    data object Archive : BoardDialog
    data object Filter : BoardDialog
    data object AssignPicked : BoardDialog
}

/**
 * The Boards tab: the Recent page or one board, switched by the title.
 *
 * @param openTask opens a task's own page
 * @param openChat opens the chat a matter was ordered in, with a title to show until the chat has its own
 * @param newTask opens the new-task page, starting in the given column
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BoardScreen(viewModel: BoardViewModel, recent: RecentViewModel, events: BoardEvents, profileInUse: String,
    openChat: (ChatRef, title: String) -> Unit, ask: (text: String) -> Unit, openTask: (board: String, id: String) -> Unit = { _, _ -> },
    newTask: (board: String, lane: String) -> Unit = { _, _ -> }) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(events, viewModel.board, viewModel.recent, lifecycle) {
        val board = viewModel.board
        if (board.isNotEmpty() && !viewModel.recent) lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            events.observe(board) { viewModel.refreshBoard(board) }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { viewModel.refresh() }
    val filter = viewModel.filter
    val columns = viewModel.columns.let { all ->
        if (filter == null) all else all.map { column -> column.copy(tasks = column.tasks.filter { (it.assignee ?: "") == filter }) }
    }
    var selected by rememberSaveable(viewModel.board) { mutableStateOf<String?>(null) }
    val lane = columns.firstOrNull { it.name == selected }?.name ?: columns.firstOrNull { it.name in creationLanes }?.name ?: columns.firstOrNull()?.name
    var dialog by remember { mutableStateOf<BoardDialog?>(null) }
    val current = viewModel.boards.firstOrNull { it.slug == viewModel.board }
    val picked = viewModel.selection

    /** Moves a task, first asking for the note some moves need. */
    fun move(task: KanbanTask, status: String) {
        if (needsNote(status)) dialog = BoardDialog.Note(task, status) else viewModel.move(task, status)
    }

    if (viewModel.recent) {
        RecentPage(recent, profileInUse, openCard = openTask, openChat = openChat, ask = ask) {
            TabBar({ BoardSwitcher(viewModel) }) { RecentMenu(viewModel, newTask) { dialog = BoardDialog.NewBoard } }
        }
    } else Scaffold(
        topBar = {
            if (picked != null) {
                AppTopBar(
                    title = { AppBarTitle(pluralStringResource(R.plurals.board_picked, picked.size, picked.size)) },
                    navigationIcon = { IconButton(onClick = viewModel::stopSelecting) {
                        Icon(painterResource(R.drawable.ic_close), stringResource(R.string.action_cancel))
                    } },
                ) {
                    var menu by remember { mutableStateOf(false) }
                    TextButton(onClick = { menu = true }, enabled = picked.isNotEmpty()) { Text(stringResource(R.string.board_move)) }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        for (status in listOf("triage", "todo", "ready")) {
                            DropdownMenuItem(text = { Text(statusLabel(status)) }, onClick = {
                                menu = false
                                viewModel.moveSelected(status)
                            })
                        }
                    }
                    TextButton(onClick = { dialog = BoardDialog.AssignPicked }, enabled = picked.isNotEmpty()) { Text(stringResource(R.string.board_assign)) }
                    IconButton(onClick = viewModel::archiveSelected, enabled = picked.isNotEmpty()) {
                        Icon(painterResource(R.drawable.ic_archive), stringResource(R.string.board_archive_tasks))
                    }
                }
            } else {
                TabBar({ BoardSwitcher(viewModel) }) {
                    BoardMenu(viewModel, onDialog = { dialog = it })
                }
            }
        },
        floatingActionButton = {
            if (viewModel.available && viewModel.loaded && picked == null && viewModel.board.isNotEmpty()) {
                ExtendedFloatingActionButton(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                    onClick = { newTask(viewModel.board, lane?.takeIf { it in creationLanes } ?: "todo") },
                    icon = { Icon(painterResource(R.drawable.ic_add), contentDescription = null) },
                    text = { Text(stringResource(R.string.board_new_task)) },
                )
            }
        },
    ) { innerPadding ->
        if (viewModel.columns.isEmpty() || !viewModel.available) {
            LoadingList(viewModel, empty = true, emptyText = stringResource(if (viewModel.available) R.string.board_empty else R.string.board_unavailable),
                onRefresh = viewModel::refresh, modifier = Modifier.padding(innerPadding)) {}
        } else {
            Column(Modifier.padding(innerPadding).fillMaxSize()) {
                if (filter != null) {
                    InputChip(
                        selected = true,
                        onClick = { viewModel.filter = null },
                        label = { Text(filter.ifEmpty { stringResource(R.string.board_unassigned) }) },
                        leadingIcon = if (filter.isNotEmpty()) { { AssigneeAvatar(filter, 18.dp) } } else null,
                        trailingIcon = { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.board_filter_clear), Modifier.size(16.dp)) },
                        modifier = Modifier.padding(horizontal = Spacing.medium),
                    )
                }
                LaneBoard(
                    columns = columns,
                    selected = lane,
                    select = { selected = it },
                    open = { openTask(viewModel.board, it.id) },
                    refresh = viewModel::refresh,
                    modifier = Modifier.weight(1f),
                    workflow = viewModel.workflow,
                    picked = picked,
                    pick = viewModel::select,
                    drop = ::move,
                )
            }
        }
    }

    viewModel.actionError?.let { error ->
        AlertDialog(onDismissRequest = viewModel::dismissActionError, text = { Text(errorText(error)) },
            confirmButton = { TextButton(onClick = viewModel::dismissActionError) { Text(stringResource(R.string.action_ok)) } })
    }
    if (viewModel.refused.isNotEmpty()) {
        val titles = viewModel.columns.flatMap { it.tasks }.associate { it.id to it.title }
        AlertDialog(
            onDismissRequest = { viewModel.refused = emptyList() },
            title = { Text(pluralStringResource(R.plurals.board_refused, viewModel.refused.size, viewModel.refused.size)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    for (entry in viewModel.refused) Text("${titles[entry.id] ?: entry.id}: ${entry.error.orEmpty()}")
                }
            },
            confirmButton = { TextButton(onClick = { viewModel.refused = emptyList() }) { Text(stringResource(R.string.action_ok)) } },
        )
    }

    when (val open = dialog) {
        is BoardDialog.Note -> MoveNoteDialog(open.status, onConfirm = { summary, reason ->
            dialog = null
            viewModel.move(open.task, open.status, summary, reason)
        }, onDismiss = { dialog = null })
        BoardDialog.NewBoard -> BoardNameDialog(stringResource(R.string.board_create), "", withSlug = true, onDismiss = { dialog = null }) { slug, name, description ->
            dialog = null
            viewModel.createBoard(slug, name, description)
        }
        BoardDialog.Rename -> BoardNameDialog(stringResource(R.string.board_rename), current?.name.orEmpty(), withSlug = false, onDismiss = { dialog = null }) { _, name, _ ->
            dialog = null
            viewModel.renameBoard(name)
        }
        BoardDialog.Archive -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(stringResource(R.string.board_archive_title, current?.name?.ifBlank { null } ?: viewModel.board)) },
            // Hermes moves an archived board aside on the host, and no route brings it back: said before, not after.
            text = {
                // The board's own columns, which its event stream keeps current; archived tasks left out.
                val tasks = viewModel.columns.filter { it.name != "archived" }.sumOf { it.tasks.size }
                Text(if (tasks > 0) pluralStringResource(R.plurals.board_archive_body_tasks, tasks, tasks) else stringResource(R.string.board_archive_body))
            },
            confirmButton = { TextButton(onClick = {
                dialog = null
                viewModel.archiveBoard()
            }) { Text(stringResource(R.string.board_archive)) } },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
        BoardDialog.Filter -> FilterDialog(viewModel.filter, viewModel.choices, onPick = {
            dialog = null
            viewModel.filter = it
        }, onDismiss = { dialog = null })
        BoardDialog.AssignPicked -> AssigneeDialog(null, viewModel.choices, onPick = {
            dialog = null
            viewModel.assignSelected(it)
        }, onDismiss = { dialog = null })
        null -> {}
    }
}

/** The tab's title, which opens the list of what the tab can show: the Recent page, then the boards. */
@Composable
private fun BoardSwitcher(viewModel: BoardViewModel) {
    var open by remember { mutableStateOf(false) }
    val recent = viewModel.recent
    val current = viewModel.boards.firstOrNull { it.slug == viewModel.board }
    val title = if (recent) stringResource(R.string.recent_title) else current?.name?.ifBlank { null } ?: stringResource(R.string.board_title)
    Box {
        Row(
            Modifier
                .clip(MaterialTheme.shapes.small)
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.board_switch)) { open = true }
                .heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        ) {
            Text(title, Modifier.weight(1f, fill = false).semantics { heading() }, style = MaterialTheme.typography.headlineSmall,
                maxLines = 2, overflow = TextOverflow.Ellipsis)
            Icon(painterResource(R.drawable.ic_expand), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.widthIn(min = 220.dp)) {
            SwitcherItem(stringResource(R.string.recent_title), R.drawable.ic_schedule, recent) {
                open = false
                if (!recent) viewModel.showRecent()
            }
            if (viewModel.boards.isNotEmpty()) HorizontalDivider()
            for (board in viewModel.boards) {
                val shown = !recent && board.slug == viewModel.board
                SwitcherItem("${board.name.ifBlank { board.slug }} · ${board.total}", R.drawable.ic_board, shown) {
                    open = false
                    if (!shown) viewModel.showBoard(board.slug)
                }
            }
        }
    }
}

@Composable
private fun SwitcherItem(text: String, @DrawableRes icon: Int, shown: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = { Text(text) },
        leadingIcon = { Icon(painterResource(icon), null) },
        trailingIcon = if (shown) { { Icon(painterResource(R.drawable.ic_check), null) } } else null,
        onClick = onClick,
        modifier = Modifier.semantics { selected = shown },
    )
}

/** The Recent page's overflow menu: what can be made from there. */
@Composable
private fun RecentMenu(viewModel: BoardViewModel, newTask: (board: String, lane: String) -> Unit, newBoard: () -> Unit) {
    if (!viewModel.available || viewModel.board.isEmpty()) return
    var menu by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { menu = true }) { Icon(painterResource(R.drawable.ic_more), stringResource(R.string.board_options)) }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            val close = { menu = false }
            MenuItem(stringResource(R.string.board_new_task), close) { newTask(viewModel.board, "todo") }
            MenuItem(stringResource(R.string.board_create), close, newBoard)
        }
    }
}

/** The board's overflow menu: make or tidy boards, and the ways of looking at one. */
@Composable
private fun BoardMenu(viewModel: BoardViewModel, onDialog: (BoardDialog) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { menu = true }) { Icon(painterResource(R.drawable.ic_more), stringResource(R.string.board_options)) }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            val close = { menu = false }
            MenuItem(stringResource(R.string.board_select_tasks), close) { viewModel.startSelecting() }
            MenuItem(stringResource(R.string.board_filter), close) { onDialog(BoardDialog.Filter) }
            MenuItem(stringResource(if (viewModel.showArchived) R.string.board_hide_archived else R.string.board_show_archived), close, viewModel::toggleArchived)
            MenuItem(stringResource(R.string.board_dispatch), close, viewModel::dispatch)
            HorizontalDivider()
            MenuItem(stringResource(R.string.board_create), close) { onDialog(BoardDialog.NewBoard) }
            MenuItem(stringResource(R.string.board_rename), close) { onDialog(BoardDialog.Rename) }
            if (viewModel.board != "default") MenuItem(stringResource(R.string.board_archive), close) { onDialog(BoardDialog.Archive) }
        }
    }
}

@Composable
private fun MenuItem(text: String, close: () -> Unit, action: () -> Unit) {
    DropdownMenuItem(text = { Text(text) }, onClick = {
        close()
        action()
    })
}

@Composable
private fun FilterDialog(current: String?, choices: AssigneeChoices, onPick: (String?) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.board_filter)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for ((value, label) in listOf<Pair<String?, String>>(null to stringResource(R.string.board_filter_all), "" to stringResource(R.string.board_unassigned)) +
                    choices.names.map { it to it }) {
                    DropdownMenuItem(
                        text = { Text(label) },
                        leadingIcon = if (value.isNullOrEmpty()) null else { { AssigneeAvatar(value) } },
                        trailingIcon = if (value == current) { { Icon(painterResource(R.drawable.ic_check), null) } } else null,
                        onClick = { onPick(value) },
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** Names a new board, or renames one. A new board also needs a slug: its fixed short name. */
@Composable
private fun BoardNameDialog(title: String, initial: String, withSlug: Boolean, onDismiss: () -> Unit, onSave: (slug: String, name: String, description: String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(initial) }
    var slug by rememberSaveable { mutableStateOf("") }
    var description by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                OutlinedTextField(name, {
                    if (withSlug && slug == slugOf(name)) slug = slugOf(it)
                    name = it
                }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.board_name)) }, singleLine = true)
                if (withSlug) {
                    OutlinedTextField(slug, { slug = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.board_slug)) },
                        supportingText = { Text(stringResource(R.string.board_slug_help)) }, singleLine = true)
                    OutlinedTextField(description, { description = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.board_description)) }, maxLines = 3)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(slug, name, description) }, enabled = name.isNotBlank() && (!withSlug || slug.isNotBlank())) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** A slug the server accepts, made from a board's name: lower-case letters, digits and dashes. */
internal fun slugOf(name: String): String =
    name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').take(48)
