package me.zerot2.talaria.ui.navigation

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
import me.zerot2.talaria.ui.WorkspaceRoute
import me.zerot2.talaria.ui.chats.*
import me.zerot2.talaria.ui.components.AppBackButton
import me.zerot2.talaria.ui.components.AppTopBar
import me.zerot2.talaria.ui.files.FilesViewModel

@Composable
internal fun chatProjectsViewModel(dash: Dashboard, profile: String?): ChatProjectsViewModel =
    viewModel(key = "projects:${dash.id}:$profile") {
        ChatProjectsViewModel(Management(dash.dashboard, dash.session, dash.socketHttp, profile))
    }

internal fun NavGraphBuilder.workspaceDestinations(nav: NavHostController, container: AppContainer, onStart: (String?, WorkspaceRoute) -> Unit) {
    composable<WorkspaceRoute> { entry ->
        val route = entry.toRoute<WorkspaceRoute>()
        DashboardContent(container) { dash ->
            val files = viewModel(key = "workspace:${dash.id}:${route.profile}:${route.start}") {
                FilesViewModel(FilesApi(dash.dashboard) { route.profile }, route.start)
            }
            // Asked once for the screen: where "the Hermes default" is. Without an answer the screen says what it is in general.
            val defaultFolder by produceState<String?>(null, dash, route.profile) {
                value = try {
                    FilesApi(dash.dashboard) { route.profile }.defaultFolder()
                } catch (_: HermesException) {
                    null
                }
            }
            val scope = rememberCoroutineScope()
            fun finish(cwd: String?) {
                if (nav.currentBackStackEntry != entry) return
                if (container.active !== dash || dash.session.profile != route.profile || route.settings) nav.popBackStack()
                else onStart(cwd, route)
            }
            var automatic by rememberSaveable(route) { mutableStateOf(route.useFixed) }
            if (automatic) {
                // A deleted or inaccessible workspace goes back to the picker with the server's error.
                LaunchedEffect(files.loaded) {
                    if (files.loaded) {
                        if (files.error == null && files.listError == null && files.path.isNotBlank()) finish(files.path)
                        else automatic = false
                    }
                }
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            } else WorkspaceScreen(files, chatProjectsViewModel(dash, route.profile), route.settings, defaultFolder = defaultFolder, onChoose = { cwd, save ->
                scope.launch {
                    if (save) container.dashboards.setChatWorkspace(dash, route.profile.orEmpty(), cwd)
                    finish(cwd)
                }
            }, onBack = { nav.popBackStack() })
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
