package me.zerot2.talaria.ui.chats

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.zerot2.talaria.R
import me.zerot2.talaria.chat.SessionRow
import me.zerot2.talaria.ui.components.AppBackButton
import me.zerot2.talaria.ui.components.AppBottomSheet
import me.zerot2.talaria.ui.components.AppListItem
import me.zerot2.talaria.ui.components.AppTopBar
import me.zerot2.talaria.ui.components.SettingsRow
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.ui.files.BadFileName
import me.zerot2.talaria.ui.files.FileNameTaken
import me.zerot2.talaria.ui.files.FilesViewModel
import me.zerot2.talaria.ui.files.NameDialog
import me.zerot2.talaria.ui.theme.Spacing

/** What the project menu can do with a project. */
internal enum class ProjectAction { Edit, SetDefault, UnsetDefault, Archive, Delete }

/**
 * The projects over the chat list: the chips, the chosen one, and its chats.
 *
 * @param chats the chosen project's chats as Hermes groups them; null while they are read
 */
internal class ProjectFilter(
    val chips: List<ChatProject>,
    /** The ID of the default project, where a new chat starts when no project is chosen. */
    val defaultId: String? = null,
    val selected: ChatProject?,
    val chats: List<SessionRow>?,
    val onSelect: (String?) -> Unit,
    val onNew: () -> Unit,
    val onAction: (ProjectAction, ChatProject) -> Unit,
    /** The projects have been read; until then the chips are placeholders. */
    val loaded: Boolean = true,
)

@Composable
internal fun projectName(project: ChatProject): String =
    if (project.isNoProject) stringResource(R.string.project_unassigned) else project.label

/**
 * The project menu's own entries; none for the chats in no project.
 *
 * @param divider set off from the menu's other entries below them
 */
@Composable
internal fun ProjectMenuItems(project: ChatProject, isDefault: Boolean, onAction: (ProjectAction, ChatProject) -> Unit, divider: Boolean, dismiss: () -> Unit) {
    if (project.isNoProject) return
    @Composable
    fun entry(label: Int, action: ProjectAction) = DropdownMenuItem(
        text = { Text(stringResource(label)) },
        onClick = {
            dismiss()
            onAction(action, project)
        },
    )
    if (project.editable) entry(R.string.project_edit, ProjectAction.Edit)
    if (isDefault) entry(R.string.project_default_unset, ProjectAction.UnsetDefault)
    else if (project.workspace != null) entry(R.string.project_default_set, ProjectAction.SetDefault)
    if (project.editable) entry(R.string.project_archive_action, ProjectAction.Archive)
    if (divider) HorizontalDivider()
}

/** All chats, each project, the chats in none, and a way to add a project; [trailing] keeps search and the menu at the end. */
@Composable
internal fun ProjectChips(filter: ProjectFilter, trailing: (@Composable () -> Unit)?) {
    Row(Modifier.fillMaxWidth().padding(top = Spacing.small), verticalAlignment = Alignment.CenterVertically) {
        val scroll = rememberScrollState()
        Row(
            Modifier.weight(1f).fadingEdges(scroll).horizontalScroll(scroll).padding(start = Spacing.large, end = Spacing.small),
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ProjectChip(stringResource(R.string.project_all), selected = filter.selected == null, onClick = { filter.onSelect(null) })
            if (!filter.loaded) {
                // Where the projects will stand, so nothing moves when they come; a light sweeps across them meanwhile.
                val wait = stringResource(R.string.projects_loading)
                val sweep by rememberInfiniteTransition(label = "chips").animateFloat(
                    initialValue = -1f, targetValue = 2f,
                    animationSpec = infiniteRepeatable(tween(1200, easing = LinearEasing)),
                    label = "sweep",
                )
                val base = MaterialTheme.colorScheme.surfaceContainerHighest
                val light = MaterialTheme.colorScheme.surfaceContainerLow
                val widths = listOf(88.dp, 64.dp, 76.dp)
                val density = LocalDensity.current
                val row = with(density) { (widths.fold(0.dp) { sum, w -> sum + w } + Spacing.small * 2).toPx() }
                val band = with(density) { 120.dp.toPx() }
                var before = 0.dp
                widths.forEachIndexed { index, width ->
                    // Each placeholder draws its part of one band that crosses the whole row.
                    val start = with(density) { before.toPx() }
                    val x = sweep * row - start
                    Box(
                        Modifier.size(width, 32.dp)
                            .background(
                                Brush.linearGradient(listOf(base, light, base), start = Offset(x - band / 2, 0f), end = Offset(x + band / 2, 0f)),
                                RoundedCornerShape(8.dp),
                            )
                            .then(if (index == 0) Modifier.semantics { contentDescription = wait } else Modifier),
                    )
                    before += width + Spacing.small
                }
            }
            for (project in filter.chips) key(project.id) {
                var menu by remember { mutableStateOf(false) }
                val isDefault = project.id == filter.defaultId
                Box {
                    ProjectChip(
                        projectName(project),
                        selected = filter.selected?.id == project.id,
                        icon = if (project.isNoProject) null else if (isDefault) R.drawable.ic_home else R.drawable.ic_folder,
                        iconLabel = if (isDefault) stringResource(R.string.project_default) else null,
                        onClick = { filter.onSelect(project.id) },
                        onLongClick = if (project.isNoProject) null else ({ menu = true }),
                    )
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        ProjectMenuItems(project, isDefault, filter.onAction, divider = false) { menu = false }
                    }
                }
            }
            IconButton(onClick = filter.onNew, modifier = Modifier.size(32.dp)) {
                Icon(painterResource(R.drawable.ic_add), stringResource(R.string.project_new), Modifier.size(18.dp))
            }
        }
        trailing?.invoke()
    }
}

/** Fades the row out at an edge it can still be scrolled past, so a chip cut there reads as more to come. */
private fun Modifier.fadingEdges(scroll: ScrollState): Modifier = graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val fade = 24.dp.toPx()
        if (scroll.canScrollBackward) drawRect(
            Brush.horizontalGradient(listOf(Color.Transparent, Color.Black), startX = 0f, endX = fade),
            size = size.copy(width = fade), blendMode = BlendMode.DstIn,
        )
        if (scroll.canScrollForward) drawRect(
            Brush.horizontalGradient(listOf(Color.Black, Color.Transparent), startX = size.width - fade, endX = size.width),
            topLeft = Offset(size.width - fade, 0f), size = size.copy(width = fade), blendMode = BlendMode.DstIn,
        )
    }

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ProjectChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    icon: Int? = null,
    /** What the icon says about the project, read with its name. */
    iconLabel: String? = null,
    onLongClick: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(8.dp),
        color = if (selected) colors.secondaryContainer else Color.Transparent,
        contentColor = if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant,
        border = if (selected) null else BorderStroke(1.dp, colors.outlineVariant),
        modifier = Modifier
            .heightIn(min = 32.dp)
            .semantics {
                this.selected = selected
                role = Role.Tab
            },
    ) {
        Row(
            Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            icon?.let { Icon(painterResource(it), iconLabel, Modifier.size(16.dp)) }
            Text(label, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * What the project menu opens: the project sheet, and the confirmations to archive or delete.
 *
 * @param onPickFolder opens the folder picker for the sheet
 */
@Composable
internal fun ProjectDialogs(
    model: ChatProjectsViewModel,
    asked: Pair<ProjectAction, ChatProject>?,
    onDone: () -> Unit,
    onPickFolder: () -> Unit,
) {
    model.draft?.let { draft -> ProjectSheet(model, draft, onPickFolder) }
    val (action, project) = asked ?: (null to null)
    if (project != null && (action == ProjectAction.Archive || action == ProjectAction.Delete)) {
        val deleting = action == ProjectAction.Delete
        AlertDialog(
            onDismissRequest = onDone,
            title = { Text(stringResource(if (deleting) R.string.project_delete_title else R.string.project_archive_title, project.label)) },
            text = { Text(stringResource(if (deleting) R.string.project_delete_body else R.string.project_archive_body)) },
            confirmButton = {
                TextButton(onClick = {
                    if (deleting) {
                        model.delete(project.id)
                        model.closeSheet()
                    } else model.archive(project.id)
                    onDone()
                }) {
                    Text(
                        stringResource(if (deleting) R.string.project_delete_action else R.string.project_archive_action),
                        color = if (deleting) MaterialTheme.colorScheme.error else Color.Unspecified,
                    )
                }
            },
            dismissButton = { TextButton(onClick = onDone) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    model.actionError?.let { failure ->
        AlertDialog(
            onDismissRequest = model::dismissActionError,
            text = { Text(errorText(failure)) },
            confirmButton = { TextButton(onClick = model::dismissActionError) { Text(stringResource(R.string.action_ok)) } },
        )
    }
}

/** One sheet to make a project or edit one: its name, its folder, and whether new chats start there. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProjectSheet(model: ChatProjectsViewModel, draft: ProjectDraft, onPickFolder: () -> Unit) {
    val editing = draft.project
    var deleting by remember { mutableStateOf(false) }
    // Opened all the way: half open on a short screen, the sheet would hide its buttons below the fold.
    AppBottomSheet(onDismissRequest = model::closeSheet, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Text(
            stringResource(if (editing == null) R.string.project_new else R.string.project_edit),
            Modifier.padding(horizontal = Spacing.extraLarge, vertical = Spacing.small),
            style = MaterialTheme.typography.titleMedium,
        )
        OutlinedTextField(
            value = draft.name,
            onValueChange = { model.editSheet(draft.copy(name = it.take(100))) },
            singleLine = true,
            label = { Text(stringResource(R.string.project_name)) },
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.extraLarge, vertical = Spacing.small),
        )
        AppListItem(
            modifier = Modifier.clickable(enabled = !model.busy, onClick = onPickFolder),
            leadingContent = { Icon(painterResource(R.drawable.ic_folder), null) },
            overlineContent = { Text(stringResource(R.string.project_folder)) },
            headlineContent = {
                Text(
                    draft.folder.ifBlank { stringResource(R.string.project_folder_choose) },
                    color = if (draft.folder.isBlank()) MaterialTheme.colorScheme.primary else Color.Unspecified,
                )
            },
            trailingContent = { Icon(painterResource(R.drawable.ic_chevron_end), null) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
        AppListItem(
            modifier = Modifier.toggleable(draft.makeDefault, enabled = !model.busy, role = Role.Checkbox) {
                model.editSheet(draft.copy(makeDefault = it))
            },
            leadingContent = { Checkbox(draft.makeDefault, onCheckedChange = null) },
            headlineContent = { Text(stringResource(R.string.project_default_set)) },
            supportingContent = { Text(stringResource(R.string.project_default_hint)) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        )
        if (model.busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(horizontal = Spacing.extraLarge))
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.large, vertical = Spacing.small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (editing?.editable == true) TextButton(onClick = { deleting = true }, enabled = !model.busy) {
                Text(stringResource(R.string.project_delete_action), color = MaterialTheme.colorScheme.error)
            }
            Spacer(Modifier.weight(1f))
            TextButton(onClick = model::closeSheet) { Text(stringResource(R.string.action_cancel)) }
            Button(
                onClick = model::submitSheet,
                enabled = !model.busy && draft.name.isNotBlank() && draft.folder.isNotBlank(),
            ) { Text(stringResource(if (editing == null) R.string.project_create else R.string.action_save)) }
        }
        Spacer(Modifier.height(Spacing.large))
    }
    if (deleting && editing != null) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text(stringResource(R.string.project_delete_title, editing.label)) },
        text = { Text(stringResource(R.string.project_delete_body)) },
        confirmButton = {
            TextButton(onClick = {
                deleting = false
                model.closeSheet()
                model.delete(editing.id)
            }) { Text(stringResource(R.string.project_delete_action), color = MaterialTheme.colorScheme.error) }
        },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** The setting for the default project, where a new chat starts when no project is chosen: none, or one of the projects. */
@Composable
internal fun DefaultProjectSetting(model: ChatProjectsViewModel) {
    LaunchedEffect(model) { model.load() }
    var menu by remember { mutableStateOf(false) }
    val none = stringResource(R.string.project_default_none)
    val current = model.defaultProject
    Box {
        SettingsRow(
            title = stringResource(R.string.project_default),
            summary = current?.let { projectName(it) } ?: if (model.loaded) none else stringResource(R.string.projects_loading),
            enabled = model.loaded && !model.busy,
            onClick = { menu = true },
        )
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            @Composable
            fun option(label: String, chosen: Boolean, onClick: () -> Unit) = DropdownMenuItem(
                text = { Text(label) },
                trailingIcon = if (chosen) ({ Icon(painterResource(R.drawable.ic_check), null) }) else null,
                modifier = Modifier.semantics { selected = chosen },
                onClick = {
                    menu = false
                    if (!chosen) onClick()
                },
            )
            option(none, current == null) { model.setDefault(null, makeDefault = false) }
            model.chips.filter { !it.isNoProject && it.workspace != null }.forEach { project ->
                option(project.label, project.id == current?.id) { model.setDefault(project) }
            }
        }
    }
    model.actionError?.let { failure ->
        AlertDialog(
            onDismissRequest = model::dismissActionError,
            text = { Text(errorText(failure)) },
            confirmButton = { TextButton(onClick = model::dismissActionError) { Text(stringResource(R.string.action_ok)) } },
        )
    }
}

/** Picks a folder on the host for the project sheet. A new folder can be made here where the dashboard allows it. */
@Composable
internal fun ProjectFolderScreen(
    files: FilesViewModel,
    onPick: (path: String) -> Unit,
    onBack: () -> Unit,
) {
    var naming by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = files.canGoBack, onBack = files::goBack)
    val usable = files.loaded && !files.creatingFolder && files.path.isNotBlank() && files.error == null && files.listError == null
    Scaffold(
        topBar = {
            AppTopBar(
                title = { Text(stringResource(R.string.project_folder_choose)) },
                navigationIcon = { AppBackButton(onBack) },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Text(
                stringResource(R.string.project_folder_hint),
                Modifier.padding(horizontal = Spacing.large, vertical = Spacing.small),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider()
            if (files.path.isNotEmpty()) {
                AppListItem(
                    headlineContent = { Text(files.path) },
                    leadingContent = {
                        IconButton(onClick = files::goUp, enabled = files.canGoUp) {
                            Icon(painterResource(R.drawable.ic_up), stringResource(R.string.files_up))
                        }
                    },
                    trailingContent = {
                        if (files.manageable) IconButton(onClick = { naming = true }, enabled = usable) {
                            Icon(painterResource(R.drawable.ic_add), stringResource(R.string.files_new_folder))
                        }
                    },
                )
            }
            LazyColumn(Modifier.weight(1f)) {
                if (!files.loaded || files.creatingFolder) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                if (files.error != null || files.listError != null) item {
                    Text(files.error?.let { errorText(it) } ?: stringResource(R.string.files_unreadable), Modifier.padding(Spacing.large))
                    TextButton(onClick = files::refresh) { Text(stringResource(R.string.action_retry)) }
                }
                items(files.rows.filter { it.isDirectory }, key = { it.name }) { row ->
                    AppListItem(
                        modifier = Modifier.clickable { files.openFolder(row.path) },
                        leadingContent = { Icon(painterResource(R.drawable.ic_folder), null) },
                        headlineContent = { Text(row.name) },
                    )
                }
            }
            Button(
                onClick = { onPick(files.path) },
                enabled = usable,
                modifier = Modifier.fillMaxWidth().padding(Spacing.large),
            ) {
                Text(stringResource(R.string.project_folder_use))
            }
        }
    }
    if (naming) NameDialog(stringResource(R.string.files_new_folder), onDone = {
        naming = false
        files.newFolder(it, openAfterCreate = true)
    }, onDismiss = { naming = false })
    files.actionError?.let { failure ->
        AlertDialog(
            onDismissRequest = files::dismissError,
            text = { Text(when (failure) {
                is FileNameTaken -> stringResource(R.string.files_name_taken, failure.name)
                is BadFileName -> stringResource(R.string.files_bad_name)
                else -> errorText(failure)
            }) },
            confirmButton = { TextButton(onClick = files::dismissError) { Text(stringResource(R.string.action_ok)) } },
        )
    }
}

@Composable
private fun ProjectRow(project: ChatProject, isDefault: Boolean, onClick: () -> Unit) {
    AppListItem(
        modifier = Modifier.clickable(onClick = onClick),
        leadingContent = {
            Icon(
                painterResource(if (isDefault) R.drawable.ic_home else R.drawable.ic_folder),
                if (isDefault) stringResource(R.string.project_default) else null,
            )
        },
        headlineContent = { Text(projectName(project)) },
        supportingContent = project.workspace?.let { path -> { Text(path) } },
        trailingContent = { Text(project.sessionCount.toString()) },
    )
}

/** Destination selection for moving a chat or opening a folder in the new-chat picker. */
@Composable
internal fun ProjectTargets(model: ChatProjectsViewModel, onChoose: (ChatProject) -> Unit, modifier: Modifier = Modifier) {
    LaunchedEffect(model) { model.load() }
    val targets = model.projects.filter { it.workspace != null }.sortedByDescending { it.id == model.activeId }
    LazyColumn(modifier) {
        if (model.loading || model.moving) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        model.error?.let { failure -> item {
            Text(errorText(failure), Modifier.padding(Spacing.large), color = MaterialTheme.colorScheme.error)
            TextButton(onClick = { model.load() }) { Text(stringResource(R.string.action_retry)) }
        } }
        items(targets, key = { it.id }) { row -> ProjectRow(row, row.id == model.activeId) { if (!model.moving) onChoose(row) } }
        if (!model.loading && model.error == null && targets.isEmpty()) {
            item { Text(stringResource(R.string.projects_empty), Modifier.padding(Spacing.large)) }
        }
    }
}
