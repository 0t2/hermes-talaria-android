package me.zerot2.talaria.ui.chats

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import me.zerot2.talaria.R
import me.zerot2.talaria.ui.components.AppBackButton
import me.zerot2.talaria.ui.components.AppListItem
import me.zerot2.talaria.ui.components.AppTopBar
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.ui.files.BadFileName
import me.zerot2.talaria.ui.files.FileNameTaken
import me.zerot2.talaria.ui.files.FilesViewModel
import me.zerot2.talaria.ui.files.NameDialog
import me.zerot2.talaria.ui.theme.Spacing

/**
 * @param defaultFolder the folder a chat started "with the Hermes default" works in, as the server
 * says it; null while that is not known
 */
@Composable
internal fun WorkspaceScreen(files: FilesViewModel, projects: ChatProjectsViewModel, settings: Boolean, defaultFolder: String? = null,
    onChoose: (path: String?, rememberChoice: Boolean) -> Unit, onBack: () -> Unit) {
    var rememberChoice by rememberSaveable { mutableStateOf(false) }
    var choosingProject by rememberSaveable { mutableStateOf(false) }
    var naming by rememberSaveable { mutableStateOf(false) }
    val back = {
        when {
            choosingProject -> choosingProject = false
            files.canGoBack -> files.goBack()
            else -> onBack()
        }
    }
    BackHandler(enabled = choosingProject || files.canGoBack, onBack = back)
    val usable = files.loaded && !files.creatingFolder && files.path.isNotBlank() && files.error == null && files.listError == null
    Scaffold(
        topBar = {
            AppTopBar(
                title = { Text(stringResource(if (choosingProject) R.string.project_choose else if (settings) R.string.workspace_preference else R.string.workspace_choose)) },
                navigationIcon = { AppBackButton(back) },
            )
        },
    ) { padding ->
        if (choosingProject) {
            ProjectTargets(projects, onChoose = { project ->
                project.workspace?.let(files::openFolder)
                choosingProject = false
            }, modifier = Modifier.padding(padding))
        } else Column(Modifier.fillMaxSize().padding(padding)) {
            AppListItem(
                modifier = Modifier.clickable { onChoose(null, settings) },
                headlineContent = { Text(stringResource(if (settings) R.string.workspace_ask else R.string.workspace_default)) },
                // Which folder that is, and why: it is whatever folder the dashboard happened to be started in,
                // which is easy to get wrong on the host and cannot be seen from the phone otherwise.
                supportingContent = if (settings) null else ({
                    Text(
                        if (defaultFolder != null) stringResource(R.string.workspace_default_hint_at, defaultFolder)
                        else stringResource(R.string.workspace_default_hint),
                    )
                }),
            )
            AppListItem(modifier = Modifier.clickable { choosingProject = true }, headlineContent = { Text(stringResource(R.string.project_choose)) })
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
            if (!settings) AppListItem(
                modifier = Modifier.toggleable(rememberChoice, role = Role.Checkbox, onValueChange = { rememberChoice = it }),
                headlineContent = { Text(stringResource(R.string.workspace_remember)) },
                leadingContent = { Checkbox(checked = rememberChoice, onCheckedChange = null) },
            )
            Button(onClick = { onChoose(files.path, settings || rememberChoice) }, enabled = usable, modifier = Modifier.fillMaxWidth().padding(Spacing.large)) {
                Text(stringResource(if (settings) R.string.workspace_set_fixed else R.string.workspace_start_here))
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
