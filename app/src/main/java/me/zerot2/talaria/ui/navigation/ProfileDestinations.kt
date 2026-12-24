package me.zerot2.talaria.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import me.zerot2.talaria.AppContainer
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.capabilities.CapabilitiesApi
import me.zerot2.talaria.capabilities.Connectors
import me.zerot2.talaria.capabilities.PluginSettingsApi
import me.zerot2.talaria.chat.SettingsApi
import me.zerot2.talaria.providers.ProvidersApi
import me.zerot2.talaria.ui.CapabilitiesRoute
import me.zerot2.talaria.ui.HelperModelsRoute
import me.zerot2.talaria.ui.ProfileInfoRoute
import me.zerot2.talaria.ui.ProvidersRoute
import me.zerot2.talaria.ui.SkillHubRoute
import me.zerot2.talaria.ui.capabilities.CapabilitiesScreen
import me.zerot2.talaria.ui.capabilities.CapabilitiesViewModel
import me.zerot2.talaria.ui.capabilities.HubViewModel
import me.zerot2.talaria.ui.capabilities.SkillHubScreen
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.ui.providers.HelperModelsScreen
import me.zerot2.talaria.ui.providers.HelperModelsViewModel
import me.zerot2.talaria.ui.providers.ProfileInfoScreen
import me.zerot2.talaria.ui.providers.ProfileInfoViewModel
import me.zerot2.talaria.ui.providers.ProvidersScreen
import me.zerot2.talaria.ui.providers.ProvidersViewModel
import androidx.compose.runtime.remember
import androidx.compose.runtime.CompositionLocalProvider
import me.zerot2.talaria.ops.FilesApi
import me.zerot2.talaria.ui.MediaLoader
import me.zerot2.talaria.ui.LocalMediaLoader
import me.zerot2.talaria.ui.files.FileAccess
import me.zerot2.talaria.ui.files.LocalFiles
import me.zerot2.talaria.ui.theme.Spacing

/**
 * A management screen for one profile. The name is settled once, before anything is
 * asked: a request can then never reach another profile because the user switched
 * while it was on its way.
 *
 * @param content gets the profile's name (null on a dashboard without named profiles) and the dashboard's own profile
 */
@Composable
internal fun ForProfile(
    container: AppContainer,
    asked: String?,
    target: Dashboard? = null,
    content: @Composable (dash: Dashboard, name: String?, own: String) -> Unit,
) {
    DashboardContent(container, target = target) { dash ->
        var attempt by androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(0) }
        val settled by produceState<Result<String>?>(null, dash, attempt) {
            value = try {
                Result.success(dash.settings.ownProfile())
            } catch (e: HermesException) {
                Result.failure(e)
            }
        }
        val result = settled
        if (result == null) {
            Surface(Modifier.fillMaxSize()) {
                Box(contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }
            return@DashboardContent
        }
        result.fold(
            onSuccess = { own ->
                val name = asked ?: own.takeIf { it.isNotBlank() && it != "custom" }
                ProfileResources(dash, name) { content(dash, name, own) }
            },
            onFailure = { error ->
                Surface(Modifier.fillMaxSize()) {
                    Box(Modifier.padding(Spacing.roomy), contentAlignment = Alignment.Center) {
                        androidx.compose.material3.TextButton(onClick = { attempt++ }) {
                            Text(errorText(error) + " · " + androidx.compose.ui.res.stringResource(me.zerot2.talaria.R.string.action_retry))
                        }
                    }
                }
            },
        )
    }
}

internal fun NavGraphBuilder.profileDestinations(
    navController: NavHostController,
    container: AppContainer,
) {
    composable<CapabilitiesRoute> { entry ->
        val asked = entry.toRoute<CapabilitiesRoute>().profile
        ForProfile(container, asked) { dash, name, own ->
            CapabilitiesScreen(
                viewModel = viewModel(key = "caps:${dash.id}:$name") {
                    CapabilitiesViewModel(
                        CapabilitiesApi(dash.dashboard, name),
                        own,
                        connectors = Connectors(dash.session, dash.socketHttp)::read,
                        settingsApi = PluginSettingsApi(dash.session, dash.socketHttp, name),
                    )
                },
                startOnTools = entry.toRoute<CapabilitiesRoute>().tools,
                onHub = { navController.navigate(SkillHubRoute(asked)) },
                onBack = { navController.popBackStack() },
            )
        }
    }
    composable<SkillHubRoute> { entry ->
        ForProfile(container, entry.toRoute<SkillHubRoute>().profile) { dash, name, _ ->
            SkillHubScreen(
                viewModel = viewModel(key = "hub:${dash.id}:$name") { HubViewModel(CapabilitiesApi(dash.dashboard, name)) },
                onBack = { navController.popBackStack() },
            )
        }
    }
    composable<ProvidersRoute> { entry ->
        val route = entry.toRoute<ProvidersRoute>()
        val target = routedDashboard(container, route.dashboardId, route.dashboardAccount)
        if (route.dashboardId != null && target == null) {
            CombinedChatUnavailable { navController.popBackStack() }
            return@composable
        }
        ForProfile(container, route.profile?.ifEmpty { null }, target) { dash, name, _ ->
            ProvidersScreen(
                dashboard = dash,
                viewModel = viewModel(key = "providers:${dash.id}:${dash.session.accountScope}:$name") {
                    ProvidersViewModel(ProvidersApi(dash.dashboard, name), SettingsApi(dash.dashboard) { name })
                },
                onBack = { navController.popBackStack() },
            )
        }
    }
    composable<HelperModelsRoute> { entry ->
        ForProfile(container, entry.toRoute<HelperModelsRoute>().profile) { dash, name, _ ->
            HelperModelsScreen(
                viewModel = viewModel(key = "aux:${dash.id}:$name") {
                    HelperModelsViewModel(SettingsApi(dash.dashboard) { name })
                },
                profile = name,
                onBack = { navController.popBackStack() },
            )
        }
    }
    composable<ProfileInfoRoute> { entry ->
        ForProfile(container, entry.toRoute<ProfileInfoRoute>().profile) { dash, name, _ ->
            ProfileInfoScreen(
                viewModel = viewModel(key = "about:${dash.id}:$name") {
                    ProfileInfoViewModel(SettingsApi(dash.dashboard) { name }, name)
                },
                profile = name,
                onBack = { navController.popBackStack() },
            )
        }
    }
}

/** Embedded reports resolve their files and media on the dashboard that owns the run. */
@Composable
internal fun ProfileResources(dash: Dashboard, name: String?, content: @Composable () -> Unit) {
    val files = remember(dash, name) {
        FileAccess(FilesApi(dash.dashboard) { name }, dash.fileCache, dash.session.dataScope(name.orEmpty()))
    }
    val media = remember(dash, name) { MediaLoader(dash, name) }
    CompositionLocalProvider(LocalFiles provides files, LocalMediaLoader provides media) { content() }
}
