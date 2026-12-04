package me.zerot2.talaria.ui.navigation

import kotlinx.coroutines.flow.first
import androidx.compose.runtime.snapshotFlow
import me.zerot2.talaria.auth.HermesException
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import me.zerot2.talaria.AppContainer
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.management.Management
import me.zerot2.talaria.ops.FilesApi
import me.zerot2.talaria.ui.MoveChatRoute
import me.zerot2.talaria.ui.ProjectFolderRoute
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.ui.WorkspaceRoute
import me.zerot2.talaria.ui.chats.*
import me.zerot2.talaria.ui.components.AppBackButton
import me.zerot2.talaria.ui.components.AppTopBar
import me.zerot2.talaria.ui.files.FilesViewModel

@Composable
internal fun chatProjectsViewModel(dash: Dashboard, profile: String?): ChatProjectsViewModel =
    viewModel(key = "projects:${dash.id}:$profile") {
        ChatProjectsViewModel(Management(dash.dashboard, dash.session, dash.socketHttp, profile), dash.cache,
            if (profile == null) dash.session.dataScope else dash.session.dataScope(profile))
    }

/** The chat list's projects, kept with the list across tabs and shared with the screen that adds a project. */
@Composable
internal fun chatListProjects(dash: Dashboard, profile: String?): ChatProjectsViewModel =
    viewModel(keptOwner(dash), key = "list-projects:${dash.id}:${dash.session.accountScope}:$profile") {
        ChatProjectsViewModel(Management(dash.dashboard, dash.session, dash.socketHttp, profile), dash.cache,
            if (profile == null) dash.session.dataScope else dash.session.dataScope(profile))
    }

internal fun NavGraphBuilder.workspaceDestinations(nav: NavHostController, container: AppContainer, onStart: (String?, WorkspaceRoute) -> Unit) {
    composable<WorkspaceRoute> { entry ->
        val route = entry.toRoute<WorkspaceRoute>()
        DashboardContent(container) { dash ->
            fun finish(cwd: String?) {
                if (nav.currentBackStackEntry != entry) return
                if (container.active !== dash || dash.session.profile != route.profile) nav.popBackStack()
                else onStart(cwd, route)
            }
            val files = viewModel(key = "workspace:${dash.id}:${route.profile}:${route.start}") {
                FilesViewModel(FilesApi(dash.dashboard) { route.profile }, route.start)
            }
            var automatic by rememberSaveable(route) { mutableStateOf(!route.pick) }
            when {
                route.pick || !automatic -> ProjectFolderScreen(files, onPick = { path ->
                    if (route.pick) {
                        // Back to the new chat that asked, which starts over in this folder.
                        nav.previousBackStackEntry?.savedStateHandle?.set(START_FOLDER, path)
                        if (nav.currentBackStackEntry == entry) nav.popBackStack()
                    } else finish(path)
                }, onBack = { if (nav.currentBackStackEntry == entry) nav.popBackStack() })
                route.useFixed -> {
                    // A deleted or inaccessible folder leaves the choice to the user, with the server's error.
                    LaunchedEffect(files.loaded) {
                        if (files.loaded) {
                            if (files.error == null && files.listError == null && files.path.isNotBlank()) finish(files.path)
                            else automatic = false
                        }
                    }
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                }
                else -> {
                    // From outside the app (a share, a shortcut): the default project's folder, else Hermes' default folder.
                    val projects = chatListProjects(dash, route.profile)
                    LaunchedEffect(projects) {
                        projects.load()
                        snapshotFlow { projects.loading }.first { !it }
                        val folder = projects.defaultProject?.workspace
                        if (folder == null) finish(null)
                        else if (nav.currentBackStackEntry == entry) nav.navigate(route.copy(start = folder, useFixed = true)) {
                            popUpTo<WorkspaceRoute> { inclusive = true }
                        }
                    }
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                }
            }
        }
    }
    composable<ProjectFolderRoute> { entry ->
        val route = entry.toRoute<ProjectFolderRoute>()
        DashboardContent(container) { dash ->
            val projects = chatListProjects(dash, route.profile)
            // Opens where the sheet's folder is, or else where the chosen project works.
            val files = viewModel(key = "project-folder:${dash.id}:${route.profile}") {
                FilesViewModel(FilesApi(dash.dashboard) { route.profile }, projects.draft?.folder?.takeIf(String::isNotBlank) ?: projects.selected?.workspace)
            }
            val leave = { if (nav.currentBackStackEntry == entry) nav.popBackStack() }
            ProjectFolderScreen(files, onPick = { path ->
                projects.pickFolder(path)
                leave()
            }, onBack = { leave() })
        }
    }
    composable<MoveChatRoute> { entry ->
        val route = entry.toRoute<MoveChatRoute>()
        ForProfile(container, route.profile) { dash, profile, _ ->
            val model = chatProjectsViewModel(dash, profile)
            var target by remember { mutableStateOf<ChatProject?>(null) }
            Scaffold(topBar = { AppTopBar(
                title = { Text(stringResource(R.string.chat_move_project)) },
                navigationIcon = { AppBackButton { nav.popBackStack() } },
            ) }) { padding ->
                ProjectTargets(model, onChoose = { target = it }, modifier = Modifier.fillMaxSize().padding(padding))
            }
            target?.let { project ->
                AlertDialog(
                    onDismissRequest = { target = null },
                    title = { Text(project.label) },
                    text = { Text(stringResource(R.string.workspace_move_detail, project.workspace.orEmpty())) },
                    confirmButton = { TextButton(onClick = {
                        target = null
                        model.move(route.chatId, project) { if (nav.currentBackStackEntry == entry) nav.popBackStack() }
                    }) { Text(stringResource(R.string.chat_move_project)) } },
                    dismissButton = { TextButton(onClick = { target = null }) { Text(stringResource(R.string.action_cancel)) } },
                )
            }
        }
    }
}
