package me.zerot2.talaria.ui.navigation

import me.zerot2.talaria.management.ScheduledInbox
import me.zerot2.talaria.ui.notifications.InboxTab
import me.zerot2.talaria.ui.notifications.INBOX_TAB
import me.zerot2.talaria.ui.management.ScheduledInboxPanel
import me.zerot2.talaria.management.Documents
import me.zerot2.talaria.ui.management.DocumentTransfer
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import me.zerot2.talaria.integration.widget.RecentWidget
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.res.stringResource
import me.zerot2.talaria.R
import me.zerot2.talaria.display.BotDisplay
import me.zerot2.talaria.management.Archives
import me.zerot2.talaria.ui.management.ArchiveTransfer
import me.zerot2.talaria.ui.management.DisplayViewer
import me.zerot2.talaria.ui.ManagementRoute
import me.zerot2.talaria.management.Management
import me.zerot2.talaria.management.ManagementArea
import me.zerot2.talaria.management.DashboardTerminal
import me.zerot2.talaria.management.HostTerminal
import me.zerot2.talaria.ui.management.DashboardConsoleDialog
import me.zerot2.talaria.ui.management.DashboardTuiDialog
import me.zerot2.talaria.ui.management.HostTerminalDialog
import me.zerot2.talaria.ui.management.ManagementScreen
import me.zerot2.talaria.ui.management.ManagementIndex
import me.zerot2.talaria.ui.BlueprintRoute
import me.zerot2.talaria.ops.Blueprints
import me.zerot2.talaria.ops.OpsApi
import me.zerot2.talaria.ui.more.BlueprintScreen
import java.io.File
import me.zerot2.talaria.AppContainer
import me.zerot2.talaria.chat.SettingsApi
import me.zerot2.talaria.ui.BoardRoute
import me.zerot2.talaria.ui.BoardTaskRoute
import me.zerot2.talaria.ui.NewBoardTaskRoute
import me.zerot2.talaria.ui.more.NewTaskScreen
import me.zerot2.talaria.ui.more.NewTaskViewModel
import me.zerot2.talaria.ui.more.TaskScreen
import me.zerot2.talaria.ui.more.TaskViewModel
import me.zerot2.talaria.ui.CapabilitiesRoute
import me.zerot2.talaria.ui.CronRoute
import me.zerot2.talaria.ui.InboxRoute
import me.zerot2.talaria.ui.NotificationsRoute
import me.zerot2.talaria.ui.management.ScheduledInboxScreen
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.notify.ChatNotifications
import me.zerot2.talaria.notify.ReportAlarms
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import me.zerot2.talaria.ui.FilesRoute
import me.zerot2.talaria.ui.TranscriptRoute
import me.zerot2.talaria.ui.files.FilesScreen
import me.zerot2.talaria.ui.files.FilesViewModel
import me.zerot2.talaria.ui.files.LocalFiles
import me.zerot2.talaria.ui.more.BoardScreen
import me.zerot2.talaria.ui.more.BoardViewModel
import me.zerot2.talaria.ui.more.CronScreen
import me.zerot2.talaria.ui.more.RecentViewModel
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.ops.OpsRecentApi
import me.zerot2.talaria.ui.more.CronViewModel
import me.zerot2.talaria.ui.more.MoreFeature
import me.zerot2.talaria.ops.HostApi
import me.zerot2.talaria.ui.HostStatusRoute
import me.zerot2.talaria.ui.WorkspaceRoute
import me.zerot2.talaria.integration.Incoming
import me.zerot2.talaria.ui.UsageRoute
import me.zerot2.talaria.ui.host.HostStatusScreen
import me.zerot2.talaria.ui.host.HostStatusViewModel
import me.zerot2.talaria.ui.host.UsageScreen
import me.zerot2.talaria.ui.host.UsageViewModel

internal fun NavGraphBuilder.operationsDestinations(
    navController: NavHostController,
    container: AppContainer,
    profileInUse: String,
    /** Nothing in a chat's own window, which has no tabs and never shows the Board tab. */
    openTab: (HomeTab) -> Unit = {},
) {
    composable<ManagementRoute> { entry ->
        val route = entry.toRoute<ManagementRoute>()
        val target = routedDashboard(container, route.dashboardId, route.dashboardAccount)
        if (route.dashboardId != null && target == null) {
            CombinedChatUnavailable { navController.popBackStack() }
            return@composable
        }
        val area = ManagementArea.entries.find { it.name == route.area }
        if (area == null) {
            ManagementIndex(open = { navController.navigate(route.copy(area = it.name)) }, onBack = { navController.popBackStack() })
        } else ForProfile(container, route.profile, target) { dash, name, _ ->
            ManagementScreen(area, remember(dash, name) { Management(dash.dashboard, dash.session, dash.socketHttp, name) },
                folder = route.folder,
                extras = { result, update ->
                    if (area == ManagementArea.Gateway) {
                        val service = remember(dash, name) { DashboardTerminal(dash.session, dash.socketHttp, name) }
                        var console by remember(service) { mutableStateOf(false) }
                        var tui by remember(service) { mutableStateOf(false) }
                        TextButton(onClick = { console = true }) { Text(stringResource(R.string.dashboard_console)) }
                        TextButton(onClick = { tui = true }) { Text(stringResource(R.string.dashboard_tui)) }
                        if (console) DashboardConsoleDialog(service) { console = false }
                        if (tui) DashboardTuiDialog(service) { tui = false }
                        var terminal by remember(dash, name) { mutableStateOf(false) }
                        TextButton(onClick = { terminal = true }) { Text(stringResource(R.string.host_terminal_open)) }
                        if (terminal) HostTerminalDialog(remember(dash, name) { HostTerminal(dash.session, dash.socketHttp, name) }) {
                            terminal = false
                        }
                        val drops by dash.session.disconnects.state.collectAsState()
                        Text(stringResource(R.string.gateway_drops, drops.total))
                        for (entry in drops.recent) Text(stringResource(R.string.gateway_drop_detail,
                            java.text.DateFormat.getDateTimeInstance().format(java.util.Date(entry.atMillis)), entry.reason, entry.uptimeSeconds))
                    }
                    if (area == ManagementArea.Profiles)
                        me.zerot2.talaria.ui.management.QuestionTimeoutField(remember(dash, name) {
                            me.zerot2.talaria.management.QuestionTimeout(dash.dashboard, name)
                        })
                    if (area == ManagementArea.Library)
                        ReportInbox(dash, name, route.profile) { id, title -> navController.navigate(TranscriptRoute(id, title, name)) }
                    if (area == ManagementArea.Boards || area == ManagementArea.Library)
                        DocumentTransfer(remember(dash, name) { Documents(dash.dashboard, name) }, area == ManagementArea.Library, result, update)
                    if (area == ManagementArea.Recovery) ArchiveTransfer(remember(dash, name) { Archives(dash.dashboard, name) }, result, update)
                    if (area == ManagementArea.Display) {
                        var open by remember { mutableStateOf(false) }
                        TextButton(onClick = { open = true }) { Text(stringResource(R.string.display_watch)) }
                        if (open) DisplayViewer(remember(dash, name) { BotDisplay(dash.session, dash.socketHttp, name) }) { open = false }
                    }
                },
                onBack = { navController.popBackStack() },
                openChat = { id, title, owner -> navController.navigate(TranscriptRoute(id, title, owner ?: name)) },
            )
        }
    }
    composable<HostStatusRoute> {
        DashboardContent(container) { dash ->
            HostStatusScreen(
                viewModel = viewModel(key = "host:${dash.id}") {
                    HostStatusViewModel(HostApi(dash.dashboard), onGatewayBack = dash.session::gatewayRestarted, outliving = container.appScope)
                },
                onBack = { navController.popBackStack() },
            )
        }
    }
    composable<UsageRoute> { entry ->
        ForProfile(container, entry.toRoute<UsageRoute>().profile) { dash, name, _ ->
            UsageScreen(
                viewModel = viewModel(key = "usage:${dash.id}:$name") { UsageViewModel(HostApi(dash.dashboard), name) },
                onBack = { navController.popBackStack() },
            )
        }
    }
    composable<BlueprintRoute> { entry ->
        ForProfile(container, entry.toRoute<BlueprintRoute>().profile) { dash, name, _ ->
            BlueprintScreen(remember(dash, name) { Blueprints(dash.dashboard, name) }) { navController.popBackStack() }
        }
    }
    @Composable
    fun UnifiedInbox(entry: androidx.navigation.NavBackStackEntry, initial: InboxTab, startPrivate: Boolean = false, filter: String? = null) {
        ForProfile(container, profileInUse.ifEmpty { null }) { dash, name, own ->
            val roster = rosterViewModel(dash, includeRooms = false)
            LifecycleStartEffect(roster) {
                roster.setActive(true)
                onStopOrDispose { roster.setActive(false) }
            }
            val state = roster.state
            val bots = state.bots.filter { it.profile in state.rosterProfiles }.toMutableList()
            val current = name ?: own.ifBlank { "default" }
            if (bots.none { it.profile == current }) bots.add(0, me.zerot2.talaria.bots.Bot(current, current))
            val attention = me.zerot2.talaria.ui.notifications.attentionViewModel(container, dash)
            val notes by container.notificationLog.notes.collectAsState()
            val tab by entry.savedStateHandle.getStateFlow(INBOX_TAB, initial).collectAsState()
            val owner = dash.session.accountScope
            var privateOpen by rememberSaveable(owner) { mutableStateOf(startPrivate) }
            if (privateOpen && owner.isNotEmpty()) {
                val push by container.push.state.collectAsState()
                val registration = push?.dashboards?.get(dash.id)?.takeIf { it.enabled && it.pairings.isNotEmpty() }
                val inbox = remember(dash, owner) {
                    me.zerot2.talaria.privateinbox.Inbox(dash.dashboard, {
                        container.active === dash && dash.session.accountScope == owner
                    })
                }
                var choosing by remember(dash, owner) { mutableStateOf(false) }
                me.zerot2.talaria.privateinbox.InboxDialog(owner, inbox, registration?.device,
                    onSetup = { choosing = true }) {
                    privateOpen = false
                    if (startPrivate && !choosing && navController.currentBackStackEntry == entry) navController.popBackStack()
                }
                if (choosing) InboxSetupBots(dash, onCancel = { choosing = false }) { profile, text ->
                    if (container.active === dash && dash.session.accountScope == owner) {
                        privateOpen = false
                        navController.navigate(inboxSetupRoute(container.inbox, dash.id, owner, profile, text))
                    }
                }
            }
            me.zerot2.talaria.ui.notifications.NotificationsScreen(
                onPrivate = { privateOpen = true },
                viewModel = attention,
                dashboard = dash.id,
                notes = notes,
                tab = tab,
                onTab = { entry.savedStateHandle[INBOX_TAB] = it },
                own = own,
                profiles = bots.map { it.profile }.distinct(),
                initialFilter = filter,
                reports = { reportFilter, onFilter, revision ->
                    me.zerot2.talaria.ui.management.ReportHome(
                        dash, bots, roster.avatars, own.takeIf { profileInUse.isEmpty() }, reportFilter, onFilter, revision,
                        onReport = { profile, report -> navController.navigate(InboxRoute(profile, report.sessionId)) },
                    )
                },
                onOpen = { kind, profile, target, title, room ->
                    me.zerot2.talaria.ui.notifications.attentionRoute(kind, profile, target, title, room)?.let { navController.navigate(it) }
                },
                onBack = { navController.popBackStack() },
            )
        }
    }
    composable<InboxRoute> { entry ->
        val route = entry.toRoute<InboxRoute>()
        if (route.report == null) {
            UnifiedInbox(entry, InboxTab.Reports, filter = route.profile)
            return@composable
        }
        ForProfile(container, route.profile) { dash, name, own ->
            val unread by dash.reports.unread.collectAsState()
            val focused = route.report
            val profiles = unread.orEmpty()
            val others = profiles.filter { (it.profile ?: own) != (name ?: own) && it.count > 0 }
            ScheduledInboxScreen(
                owner = profiles.firstOrNull { (it.profile ?: own) == (name ?: own) }?.title?.ifBlank { null } ?: name,
                onAll = { navController.navigate(InboxRoute(name)) },
                others = others.map { (it.title.ifBlank { it.profile } ?: stringResource(R.string.profile_title)) to it.count },
                onOther = { navController.navigate(InboxRoute(others[it].profile)) },
                onBack = { navController.popBackStack() },
            ) {
                key(route) {
                    ReportInbox(dash, name, route.profile, open = focused, screen = true,
                        openJob = { jobId -> navController.navigate(CronRoute(name, jobId)) },
                    ) { id, title ->
                        navController.navigate(TranscriptRoute(id, title, name))
                    }
                }
            }
        }
    }
    composable<me.zerot2.talaria.ui.InboxHomeRoute> { entry ->
        HomeFrame(HomeTab.Inbox, openTab) { UnifiedInbox(entry, InboxTab.Overview) }
    }
    composable<NotificationsRoute> { entry ->
        val route = entry.toRoute<NotificationsRoute>()
        UnifiedInbox(entry, route.tab, route.privateInbox)
    }
    @Composable
    fun RoutinesContent(route: CronRoute, home: Boolean = false) {
        DashboardContent(container) { dash ->
            val owner = route.profile
            val unread by dash.reports.unread.collectAsState()
            val application = LocalContext.current.applicationContext
            val schedules = viewModel {
                // A task made or changed here is waited for from now on, not from the next periodic check.
                CronViewModel(OpsApi(dash.dashboard) { owner }, onJobs = { ReportAlarms.noted(application, dash, it) }) { profile ->
                    SettingsApi(dash.dashboard) { profile ?: owner }.modelOptions()
                }
            }
            CronScreen(
                initialJobId = route.jobId, initialCreate = route.create,
                initialOwner = owner,
                unreadReports = if (home) null else unread?.sumOf { it.count },
                onInbox = { navController.navigate(InboxRoute(owner)) },
                changes = remember(dash, owner, schedules) {
                    Management(dash.dashboard, dash.session, dash.socketHttp, owner)
                        .changes(setOf("cron.changed"), schedules::onChangesConnected)
                },
                onOptions = { navController.navigate(ManagementRoute(owner, ManagementArea.Schedules.name)) },
                onBlueprints = { navController.navigate(BlueprintRoute(owner)) },
                viewModel = schedules,
                onOpenChat = { id, title, profile -> navController.navigate(TranscriptRoute(id, title, profile ?: owner)) },
                onBack = { navController.popBackStack() },
            )
        }
    }
    composable<CronRoute> { entry -> RoutinesContent(entry.toRoute<CronRoute>()) }
    composable<me.zerot2.talaria.ui.RoutinesHomeRoute> {
        HomeFrame(HomeTab.Routines, openTab) { RoutinesContent(CronRoute(profileInUse.ifEmpty { null }), home = true) }
    }
    composable<BoardRoute> {
        HomeFrame(HomeTab.Board, openTab) { DashboardContent(container) { dash ->
            val app = LocalContext.current.applicationContext
            val boards = viewModel(key = "board:${dash.id}") {
                BoardViewModel(dash.ops, container.preferences.shownBoard(dash.id)) { container.preferences.chooseShownBoard(dash.id, it) }
            }
            val recent = viewModel(key = "recent:${dash.id}") {
                val scope = dash.session.accountScope
                RecentViewModel(OpsRecentApi(dash.ops), stored = container.preferences.recentSeen(dash.id),
                    keep = { container.preferences.keepRecentSeen(dash.id, it) },
                    told = { RecentWidget.keep(app, dash, scope, it) }) { profile, id -> ChatApi(dash.dashboard) { profile }.row(id) != null }
            }
            // The widget on the home screen, or a link.
            LaunchedEffect(container.recentAsked, dash.id) {
                val asked = container.recentAsked ?: return@LaunchedEffect
                container.recentAsked = null
                boards.showRecent(keep = false)
                if (asked.key == null) recent.close() else recent.openByKey(asked.key, profileInUse.ifEmpty { "default" })
            }
            BoardScreen(
                viewModel = boards,
                recent = recent,
                events = remember(dash) { me.zerot2.talaria.ops.BoardEvents(dash.session, dash.socketHttp) },
                profileInUse = profileInUse.ifEmpty { "default" },
                // The profile in use has its chat in the ordinary way, not as another bot's.
                openChat = { chat, title ->
                    navController.navigate(TranscriptRoute(chat.id, title, chat.profile.takeIf { it != profileInUse.ifEmpty { "default" } }))
                },
                // As any new chat: with the profile in use, in the default project's folder.
                ask = { text -> navController.navigate(WorkspaceRoute(profileInUse.ifEmpty { null }, incoming = container.inbox.put(Incoming(text)))) },
                openTask = { board, id -> navController.navigate(BoardTaskRoute(board, id)) },
                newTask = { board, lane -> navController.navigate(NewBoardTaskRoute(board, lane)) })
        } }
    }
    composable<BoardTaskRoute> { entry ->
        val route = entry.toRoute<BoardTaskRoute>()
        DashboardContent(container) { dash ->
            TaskScreen(
                viewModel = viewModel(key = "task:${dash.id}:${route.board}:${route.id}") { TaskViewModel(dash.ops, route.board, route.id) },
                events = remember(dash) { me.zerot2.talaria.ops.BoardEvents(dash.session, dash.socketHttp) },
                onBack = { navController.popBackStack() },
                openTask = { id -> navController.navigate(BoardTaskRoute(route.board, id)) },
            )
        }
    }
    composable<NewBoardTaskRoute> { entry ->
        val route = entry.toRoute<NewBoardTaskRoute>()
        DashboardContent(container) { dash ->
            NewTaskScreen(
                viewModel = viewModel(key = "new-task:${dash.id}:${route.board}") { NewTaskViewModel(dash.ops, route.board) },
                lane = route.lane,
                onClose = { navController.popBackStack() },
            )
        }
    }
    @Composable
    fun FilesContent(route: FilesRoute) {
        val context = LocalContext.current.applicationContext
        val target = routedDashboard(container, route.dashboardId, route.dashboardAccount)
        if (route.dashboardId != null && target == null) {
            CombinedChatUnavailable { navController.popBackStack() }
            return
        }
        val owner = rememberSaveable { route.profile ?: profileInUse }
        DashboardContent(container, fixedProfile = owner, target = target) {
            val files = checkNotNull(LocalFiles.current)
            FilesScreen(
                onGit = { folder ->
                    navController.navigate(ManagementRoute(owner.ifEmpty { null }, ManagementArea.Git.name, folder, route.dashboardId, route.dashboardAccount))
                },
                viewModel = viewModel { FilesViewModel(files.api, route.start, File(context.cacheDir, "carrying")) },
                onBack = { navController.popBackStack() },
            )
        }
    }
    composable<FilesRoute> { entry -> FilesContent(entry.toRoute<FilesRoute>()) }
    composable<me.zerot2.talaria.ui.FilesHomeRoute> {
        HomeFrame(HomeTab.Files, openTab) { FilesContent(FilesRoute()) }
    }
}

/**
 * The inbox of scheduled reports of one profile, kept in step with what the rest of the app knows
 * of it: how many are unread, which were seen, and which notifications are answered by reading here.
 *
 * @param name the profile requests name, as [ForProfile] settled it
 * @param asked the profile as the route names it, which is how the checks name it too: null for the dashboard's own
 * @param screen the inbox has the screen to itself: it loads at once, and a report that arrives is shown, not announced
 */
@Composable
private fun ReportInbox(dash: Dashboard, name: String?, asked: String?, open: String? = null, screen: Boolean = false, openJob: ((String) -> Unit)? = null, openChat: (String, String) -> Unit) {
    val context = LocalContext.current.applicationContext
    val scope = dash.session.dataScope(asked.orEmpty())
    // A single report should not suppress notifications for other runs in this inbox.
    val showingInbox = screen && open == null
    if (showingInbox) LifecycleStartEffect(dash, scope) {
        dash.reports.showing(scope, true)
        onStopOrDispose { dash.reports.showing(scope, false) }
    }
    ScheduledInboxPanel(
        profile = name,
        service = remember(dash, name) { ScheduledInbox(dash.session, dash.socketHttp, name) },
        dashboardHistory = remember(dash, name) { ChatApi(dash.dashboard) { name } }::scheduledReport,
        open = open,
        loadAtOnce = screen,
        fill = screen,
        refreshes = if (showingInbox) remember(dash, scope) { dash.reports.arrivals.filter { it == scope }.map { } } else null,
        onListed = { page ->
            dash.reports.sawInbox(scope, asked, "", page, open)
            ChatNotifications.cancelReports(context, dash.id, asked, page.items.filterNot { it.unread }.mapTo(HashSet()) { it.sessionId })
        },
        onRead = { id -> ChatNotifications.cancelReports(context, dash.id, asked, setOf(id)) },
        openJob = openJob,
        openChat = openChat,
    )
}

/** Opens a feature row's screen. Management screens are bound to [profileInUse], the profile selected now. */
internal fun NavHostController.openFeature(feature: MoreFeature, profileInUse: String) {
    val whose = profileInUse.ifEmpty { null }
    navigate(
        when (feature) {
            MoreFeature.NewBot -> me.zerot2.talaria.ui.BotManageRoute(null, "")
            MoreFeature.Agents -> me.zerot2.talaria.ui.BotsRoute
            MoreFeature.Management -> ManagementRoute(whose)
            MoreFeature.Schedules -> CronRoute(whose)
            MoreFeature.Files -> FilesRoute()
            MoreFeature.Capabilities -> CapabilitiesRoute(whose)
            MoreFeature.HostStatus -> HostStatusRoute
            MoreFeature.Usage -> UsageRoute(whose)
        },
    )
}
