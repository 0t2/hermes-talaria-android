package me.zerot2.talaria.ui.chats

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import me.zerot2.talaria.R
import me.zerot2.talaria.chat.SessionRow
import me.zerot2.talaria.ui.components.AppBackButton
import me.zerot2.talaria.ui.components.AppListItem
import me.zerot2.talaria.ui.components.AppTopBar
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.ui.theme.Spacing

@Composable
private fun ProjectRow(project: ChatProject, onClick: () -> Unit) {
    AppListItem(
        modifier = Modifier.clickable(onClick = onClick),
        leadingContent = { Icon(painterResource(R.drawable.ic_folder), null) },
        headlineContent = { Text(if (project.isNoProject) stringResource(R.string.project_unassigned) else project.label) },
        supportingContent = project.workspace?.let { path -> { Text(path) } },
        trailingContent = { Text(project.sessionCount.toString()) },
    )
}

@Composable
internal fun ProjectsListScreen(
    model: ChatProjectsViewModel,
    onBack: () -> Unit,
    onOpen: (SessionRow) -> Unit,
    onMove: (String) -> Unit,
    onNewChat: (String?) -> Unit,
    selectedId: String?,
    detailOpen: Boolean,
) {
    var projectId by rememberSaveable { mutableStateOf<String?>(null) }
    val back = { if (projectId == null) onBack() else projectId = null }
    BackHandler(enabled = !detailOpen, onBack = back)
    key(projectId, detailOpen) { LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { model.load(projectId) } }
    val project = model.opened?.takeIf { it.id == projectId }
    val chats = remember(project) { project?.chats.orEmpty() }
    Scaffold(
        topBar = {
            AppTopBar(
                title = { Text(if (project?.isNoProject == true) stringResource(R.string.project_unassigned)
                    else project?.label ?: stringResource(R.string.chat_projects)) },
                navigationIcon = { AppBackButton(back) },
                actions = {
                    TextButton(onClick = { model.load(projectId) }) { Text(stringResource(R.string.action_refresh)) }
                    IconButton(onClick = { onNewChat(project?.workspace) }, enabled = projectId == null || project != null) {
                        Icon(painterResource(R.drawable.ic_add), stringResource(R.string.chat_new))
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(Modifier.fillMaxSize().padding(padding)) {
            if (model.loading) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            model.error?.let { item { Text(errorText(it), Modifier.padding(Spacing.large), color = MaterialTheme.colorScheme.error) } }
            if (projectId == null) {
                items(model.projects, key = { it.id }) { row -> ProjectRow(row) { projectId = row.id } }
            } else {
                items(chats, key = { it.id }) { row ->
                    ChatRow(row, selected = row.id == selectedId, onClick = { onOpen(row) }, onLongClick = { onMove(row.id) })
                }
            }
            if (!model.loading && model.error == null && (if (projectId == null) model.projects.isEmpty() else chats.isEmpty())) {
                item { Text(stringResource(if (projectId == null) R.string.projects_empty else R.string.project_chats_empty), Modifier.padding(Spacing.large)) }
            }
        }
    }
}

/** Destination selection for moving a chat or opening a folder in the new-chat picker. */
@Composable
internal fun ProjectTargets(model: ChatProjectsViewModel, onChoose: (ChatProject) -> Unit, modifier: Modifier = Modifier) {
    LaunchedEffect(model) { model.load() }
    val targets = model.projects.filter { it.workspace != null }
    LazyColumn(modifier) {
        if (model.loading || model.moving) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        model.error?.let { failure -> item {
            Text(errorText(failure), Modifier.padding(Spacing.large), color = MaterialTheme.colorScheme.error)
            TextButton(onClick = { model.load() }) { Text(stringResource(R.string.action_retry)) }
        } }
        items(targets, key = { it.id }) { row -> ProjectRow(row) { if (!model.moving) onChoose(row) } }
        if (!model.loading && model.error == null && targets.isEmpty()) {
            item { Text(stringResource(R.string.projects_empty), Modifier.padding(Spacing.large)) }
        }
    }
}
