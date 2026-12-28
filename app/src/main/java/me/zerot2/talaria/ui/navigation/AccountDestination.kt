package me.zerot2.talaria.ui.navigation

import me.zerot2.talaria.ui.account.HostUploadSettings
import me.zerot2.talaria.ui.FilesRoute
import me.zerot2.talaria.chat.ChatApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import me.zerot2.talaria.ui.dashboards.DashboardSwitcher
import me.zerot2.talaria.ui.chats.DefaultProjectSetting
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import kotlinx.coroutines.launch
import me.zerot2.talaria.AppContainer
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.auth.DashboardsState
import me.zerot2.talaria.auth.SessionState
import me.zerot2.talaria.chat.SettingsApi
import me.zerot2.talaria.integration.ChatShortcuts
import me.zerot2.talaria.integration.RecentChats
import me.zerot2.talaria.integration.widget.ChatsWidget
import me.zerot2.talaria.ui.AccountRoute
import me.zerot2.talaria.ui.BotManageRoute
import me.zerot2.talaria.ui.DashboardsRoute
import me.zerot2.talaria.ui.EnvironmentSettingsRoute
import me.zerot2.talaria.ui.OpenSourceLicenceRoute
import me.zerot2.talaria.ui.OpenSourceLicencesRoute
import me.zerot2.talaria.ui.account.OpenSourceLicenceScreen
import me.zerot2.talaria.ui.account.NotifyTraceRows
import me.zerot2.talaria.ui.account.PushRows
import me.zerot2.talaria.ui.account.OpenSourceLicencesScreen
import me.zerot2.talaria.ui.account.EnvironmentSettings
import me.zerot2.talaria.ui.HelperModelsRoute
import me.zerot2.talaria.ui.ProfileInfoRoute
import me.zerot2.talaria.ui.ProvidersRoute
import me.zerot2.talaria.ui.SettingsPageRoute
import me.zerot2.talaria.ui.SignInRoute
import me.zerot2.talaria.ui.account.AccountViewModel
import me.zerot2.talaria.ui.account.SettingsPage
import me.zerot2.talaria.ui.account.SettingsPageActions
import me.zerot2.talaria.ui.account.SettingsPageScreen
import me.zerot2.talaria.ui.account.SettingsScreen

internal fun NavGraphBuilder.accountDestination(
    navController: NavHostController,
    container: AppContainer,
    ready: DashboardsState.Ready,
    openTab: (HomeTab) -> Unit,
    /** Shows saved dashboard [id] in place of the one in use, and the Settings tab again once it is signed in. */
    switchDashboard: (id: String) -> Unit,
) {
    composable<AccountRoute> {
        var switching by rememberSaveable { mutableStateOf(false) }
        if (switching) {
            DashboardSwitcher(
                dashboards = container.dashboards,
                onSwitch = { id ->
                    switching = false
                    switchDashboard(id)
                },
                onAdd = {
                    switching = false
                    navController.navigate(SignInRoute())
                },
                onManage = {
                    switching = false
                    navController.navigate(DashboardsRoute)
                },
                onDismiss = { switching = false },
            )
        }
        HomeFrame(HomeTab.Settings, openTab) { DashboardContent(container) { dash ->
            // Null for the instant between signing out and this screen being replaced.
            val account = dash.session.state.collectAsStateWithLifecycle().value as? SessionState.SignedIn ?: return@DashboardContent
            SettingsScreen(
                account = account,
                viewModel = accountModel(container, dash, checkNotNull(LocalViewModelStoreOwner.current)),
                preferences = container.preferences,
                dashboardName = ready.records[dash.id]?.name.orEmpty(),
                onPage = { navController.navigate(SettingsPageRoute(it.name)) },
                onFeature = { navController.openFeature(it, account.profile) },
                onSearchResult = { page, target -> navController.navigate(SettingsPageRoute(page.name, target)) },
                onEnvironment = { navController.navigate(EnvironmentSettingsRoute(dash.id, account.profile)) },
                onLicences = { navController.navigate(OpenSourceLicencesRoute) },
                onSwitchDashboard = if (ready.list.size > 1) ({ switching = true }) else null,
                onDashboards = { navController.navigate(DashboardsRoute) },
                onAddDashboard = { navController.navigate(SignInRoute()) },
            )
        } }
    }
    // About the app itself: no dashboard is needed to read them.
    composable<OpenSourceLicencesRoute> {
        OpenSourceLicencesScreen(
            onComponent = { navController.navigate(OpenSourceLicenceRoute(it)) },
            onBack = { navController.popBackStack() },
        )
    }
    composable<OpenSourceLicenceRoute> { entry ->
        OpenSourceLicenceScreen(entry.toRoute<OpenSourceLicenceRoute>().key, onBack = { navController.popBackStack() })
    }
    composable<EnvironmentSettingsRoute> { entry ->
        val route = entry.toRoute<EnvironmentSettingsRoute>()
        DashboardContent(container) { dash ->
            val owner = dash.session.state.collectAsStateWithLifecycle().value as? SessionState.SignedIn
            if (owner == null || dash.id != route.dashboardId || owner.profile != route.profile) {
                LaunchedEffect(Unit) { navController.popBackStack() }
                return@DashboardContent
            }
            val back = { navController.popBackStack(); Unit }
            val dashboardName = ready.records[dash.id]?.name.orEmpty()
            key(dash, owner.username, route.profile) {
                if (!owner.server.isHttps) {
                    EnvironmentSettings(dash, owner, route.profile.ifEmpty { null }, dashboardName, back)
                } else {
                    ForProfile(container, route.profile.ifEmpty { null }) { fixed, name, _ ->
                        if (fixed === dash) EnvironmentSettings(dash, owner, name, dashboardName, back)
                    }
                }
            }
        }
    }
    composable<SettingsPageRoute> { entry ->
        val route = entry.toRoute<SettingsPageRoute>()
        val page = SettingsPage.entries.find { it.name == route.page } ?: return@composable
        // A page is only ever opened from the Settings tab, and shares what the tab has read.
        // Null while both are leaving the screen together, as when the dashboard changes.
        val tab = remember(entry) {
            try {
                navController.getBackStackEntry<AccountRoute>()
            } catch (_: IllegalArgumentException) {
                null
            }
        } ?: return@composable
        val context = LocalContext.current.applicationContext
        DashboardContent(container) { dash ->
            val account = dash.session.state.collectAsStateWithLifecycle().value as? SessionState.SignedIn ?: return@DashboardContent
            // The profile pages are opened for the profile selected now, whatever is selected later.
            val whose = remember(entry, dash) { account.profile.ifEmpty { null } }
            val modelSettings = remember(dash, whose) { SettingsApi(dash.dashboard) { whose } }
            val hostUploads = remember(dash, whose) {
                HostUploadSettings(ChatApi(dash.dashboard) { whose }.hostUploads(), dash.session.accountScope) { folder ->
                    navController.navigate(FilesRoute(folder, whose, dashboardId = dash.id, dashboardAccount = dash.session.accountScope))
                }
            }
            SettingsPageScreen(
                page = page,
                target = route.target,
                account = account,
                viewModel = accountModel(container, dash, tab),
                preferences = container.preferences,
                modelSettings = modelSettings,
                hostUploads = hostUploads,
                pushSetup = container.push.state.collectAsStateWithLifecycle().value?.dashboards?.get(dash.id),
                push = { PushRows(container.push, dash) },
                trace = { NotifyTraceRows(container.notifyTrace) },
                defaultProject = { DefaultProjectSetting(chatListProjects(dash, whose)) },
                actions = SettingsPageActions(
                    onProviders = { navController.navigate(ProvidersRoute(whose)) },
                    onHelperModels = { navController.navigate(HelperModelsRoute(whose)) },
                    onProfileInfo = { navController.navigate(ProfileInfoRoute(whose)) },
                    onNewBot = { navController.navigate(BotManageRoute(null, "")) },
                    onPage = { navController.navigate(SettingsPageRoute(it.name)) },
                    onLockChanged = { container.appLock.settingChanged() },
                    onTitlesOutside = { showTitles ->
                        if (showTitles) {
                            container.appScope.launch {
                                val whoseChats = dash.session.dataScope
                                val chats = RecentChats.read(dash.cache, whoseChats).orEmpty()
                                if (container.active === dash && dash.session.dataScope == whoseChats) {
                                    ChatShortcuts.publish(context, whoseChats, chats)
                                }
                            }
                        } else {
                            ChatShortcuts.clear(context)
                        }
                        ChatsWidget.refresh(context)
                    },
                    onBack = { navController.popBackStack() },
                ),
            )
        }
    }
}

/** The Settings tab's view model, kept by [owner]: the tab itself, also for the pages opened from it. */
@Composable
private fun accountModel(container: AppContainer, dash: Dashboard, owner: ViewModelStoreOwner): AccountViewModel =
    viewModel(owner) {
        AccountViewModel(dash.session, dash.api, dash.probe, dash.settings, container.appScope, signOutOf = { container.dashboards.signOut(dash.id) })
    }
