package me.zerot2.talaria.ui

import me.zerot2.talaria.ui.navigation.chatListProjects
import me.zerot2.talaria.ui.navigation.BotsWorkspace
import androidx.activity.compose.BackHandler
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfo
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirective
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.navigation.toRoute
import me.zerot2.talaria.ui.notifications.InboxTab
import me.zerot2.talaria.ui.notifications.INBOX_TAB
import me.zerot2.talaria.ui.notifications.attentionViewModel
import me.zerot2.talaria.notify.NoteKind
import me.zerot2.talaria.ui.navigation.LocalGroupActivity
import me.zerot2.talaria.AppContainer
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import me.zerot2.talaria.MainActivity
import me.zerot2.talaria.TalariaApplication
import me.zerot2.talaria.auth.ConnectLink
import me.zerot2.talaria.auth.DashboardsState
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.SessionState
import me.zerot2.talaria.bots.parseRoster
import me.zerot2.talaria.gateway.GatewaySocket
import me.zerot2.talaria.gateway.RpcException
import me.zerot2.talaria.integration.Launch
import me.zerot2.talaria.integration.Shortcut
import me.zerot2.talaria.ui.account.NotificationSetup
import me.zerot2.talaria.ui.navigation.ChatWorkspace
import me.zerot2.talaria.ui.navigation.ChatDashboardContent
import me.zerot2.talaria.ui.navigation.HomeFrame
import me.zerot2.talaria.ui.navigation.LocalHomeMenu
import me.zerot2.talaria.ui.navigation.LocalMenuWriter
import me.zerot2.talaria.ui.navigation.LocalInboxUnread
import me.zerot2.talaria.ui.navigation.LocalMinimalMode
import me.zerot2.talaria.ui.navigation.LocalInterfacePending
import me.zerot2.talaria.ui.navigation.minimalDestination
import me.zerot2.talaria.ui.components.LocalTabBack
import me.zerot2.talaria.ui.navigation.HomeTab
import me.zerot2.talaria.ui.navigation.SignInDestination
import me.zerot2.talaria.ui.navigation.TalariaNavHost
import me.zerot2.talaria.ui.navigation.accountDestination
import me.zerot2.talaria.ui.navigation.workspaceDestinations
import me.zerot2.talaria.ui.navigation.botDestinations
import me.zerot2.talaria.ui.navigation.dashboardsDestination
import me.zerot2.talaria.ui.navigation.operationsDestinations
import me.zerot2.talaria.ui.navigation.profileDestinations
import me.zerot2.talaria.ui.navigation.transcriptDestination
import me.zerot2.talaria.ui.navigation.voiceDestination
import me.zerot2.talaria.ui.components.LocalOpenBotDetails
import me.zerot2.talaria.ui.signin.ConnectRequest
import me.zerot2.talaria.ui.signin.ConnectSheet
import me.zerot2.talaria.ui.signin.WelcomeScreen
import me.zerot2.talaria.ui.signin.connectOffer

/** Shown where there is no dashboard to ask: nobody is signed in to anything. */
private val NOBODY = MutableStateFlow<SessionState>(SessionState.SignedOut("", "", expired = false))

/**
 * Root of the UI. Which dashboard is shown, and whether somebody is signed in to it, decides
 * which side of the app is on screen. A change of either replaces the whole back stack, which
 * also discards every screen's view model: nothing of one dashboard stays under another.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun TalariaApp(
    launch: Launch? = null, cold: Boolean = false, windowContent: (@Composable () -> Unit)? = null,
    onChooseRunning: (Launch.Chat) -> Unit = {}, onLaunched: () -> Unit = {},
) {
    val context = LocalContext.current.applicationContext
    val container = (context as TalariaApplication).container
    val all by container.dashboards.state.collectAsStateWithLifecycle()
    val ready = all as? DashboardsState.Ready
    val kept = me.zerot2.talaria.ui.navigation.keptScreens()
    LaunchedEffect(kept, ready?.list) { ready?.list?.let(kept::keepOnly) }
    if (ready == null) {
        Surface(Modifier.fillMaxSize()) {}
        return
    }
    // Only a notification visit may suspend a stack. Ordinary dashboard switches still discard it.
    val stacks = rememberSaveableStateHolder()
    var visits by rememberSaveable { mutableStateOf(listOf<DashboardVisit>()) }
    var activating by rememberSaveable { mutableStateOf<String?>(null) }
    val depth = visits.size
    fun switch(id: String) {
        // Detach the current graph before activation. Never restore a stack under a different host.
        activating = id
    }
    val next = activating
    if (next != null) {
        LaunchedEffect(next, ready.activeId) {
            if (ready.activeId == next) {
                activating = null
                return@LaunchedEffect
            }
            container.dashboards.activate(next)
            if (container.dashboards.byId(next) == null) activating = null
        }
        return
    }
    val visit = visits.lastOrNull()
    if (visit != null && ready.activeId != visit.target) {
        // A manual switch or removal ends the excursion.
        LaunchedEffect(depth) {
            for (index in 0..depth) stacks.removeState(index)
            visits = emptyList()
        }
        return
    }
    fun returnToOrigin() {
        if (visit == null || activating != null) return
        val previous = container.dashboards.byId(visit.source)
        stacks.removeState(depth)
        if (previous == null || previous.session.dataScope != visit.scope ||
            previous.session.state.value !is SessionState.SignedIn) stacks.removeState(depth - 1)
        visits = visits.dropLast(1)
        if (previous != null) switch(previous.id)
    }
    stacks.SaveableStateProvider(depth) {
        DashboardScreens(container, ready, launch, cold, windowContent, onChooseRunning, onLaunched,
            visit = { id ->
                val source = ready.active
                if (source != null && activating == null) {
                    visits = visits + DashboardVisit(source.id, source.session.dataScope, id)
                    switch(id)
                }
            },
            returning = visit != null,
            returnToOrigin = ::returnToOrigin,
        )
    }
}

private class DashboardVisit(val source: String, val scope: String, val target: String) : java.io.Serializable

@kotlinx.serialization.Serializable
private data object ReturnToDashboard

@kotlinx.serialization.Serializable
private data object RunningReplies

@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
private fun DashboardScreens(
    container: AppContainer, ready: DashboardsState.Ready, launch: Launch?, cold: Boolean,
    windowContent: (@Composable () -> Unit)?, onChooseRunning: (Launch.Chat) -> Unit, onLaunched: () -> Unit,
    visit: (String) -> Unit, returning: Boolean, returnToOrigin: () -> Unit,
) {
    val context = LocalContext.current
    val active = ready.active
    val state by key(active) {
        (active?.session?.state ?: NOBODY).collectAsStateWithLifecycle()
    }
    val signedIn = active != null && state is SessionState.SignedIn

    val navController = rememberNavController()
    val destination by navController.currentBackStackEntryAsState()
    // The interface and the tab it opens on, as chosen in Settings, are put in place once the user is
    // back at a top-level screen other than Settings: choosing them must not pull the settings, or a
    // page opened from them, away from under the user.
    val backAtTop = destination?.destination?.let { at ->
        at.hasRoute(MinimalRoute::class) || HomeTab.entries.any { it != HomeTab.Settings && at.hasRoute(it.route::class) }
    } == true
    val chosen = container.preferences.minimal to container.preferences.botsHome
    var applied by remember { mutableStateOf(chosen) }
    LaunchedEffect(chosen, backAtTop) { if (backAtTop) applied = chosen }
    val minimal = applied.first

    // Where the app stands: in a dashboard, at its sign-in form, or at the list to pick from.
    fun homeWhen(): Any = when {
        signedIn -> when {
            minimal -> MinimalRoute
            else -> ChatsRoute
        }
        active == null && ready.list.isNotEmpty() -> DashboardsRoute
        else -> SignInRoute(active?.id)
    }
    val home = homeWhen()
    val scope = rememberCoroutineScope()
    val start: Any = remember { home }
    var stands by remember { mutableStateOf(home to active) }
    var waitingForReturn by rememberSaveable { mutableStateOf(returning) }
    // Resuming the source chat can remove it from the watch service before the chooser appears.
    var running by remember { mutableStateOf<Launch.Running?>(null) }
    // The tab a switch of dashboard was asked from, to be shown again once the other one is on screen.
    var backTo by remember { mutableStateOf<HomeTab?>(null) }

    // On a wide window the chat list keeps its place and a chat opens beside it.
    val twoPanes = calculatePaneScaffoldDirective(currentWindowAdaptiveInfo()).maxHorizontalPartitions > 1
    val profileInUse = (state as? SessionState.SignedIn)?.profile.orEmpty()
    var paneAsked by remember(active?.id, profileInUse) { mutableStateOf<ChatPane?>(null) }

    fun onATab() = navController.currentDestination?.hasRoute(MinimalRoute::class) == true ||
        HomeTab.entries.any { navController.currentDestination?.hasRoute(it.route::class) == true }

    /**
     * Shows [tab] in place of the tab on screen. The tab the app opens on stays underneath, so back
     * leads to it. A tab's state is not kept when it is left: nothing saved for one dashboard can
     * come back under another. Only the chat and bot lists stay, per dashboard (`KeptScreens`),
     * with where they were scrolled to.
     *
     * @param onTop asked for from a screen that is not a tab (a chat, say): the tab is put on top
     * of it, so that back returns there
     */
    fun openTab(tab: HomeTab, onTop: Boolean = false) {
        // Already on screen: asking again must not rebuild it, which would lose what it holds and what was just asked of it.
        if (navController.currentDestination?.hasRoute(tab.route::class) == true) return
        // Underneath what is on screen: back to it as it stands.
        if (navController.popBackStack(tab.route, inclusive = false)) return
        navController.navigate(tab.route) {
            // Signed in, [home] is the tab at the root: choosing another home resets the stack to it.
            if (!onTop || onATab()) popUpTo(home)
            launchSingleTop = true
        }
    }

    fun showChats() = openTab(HomeTab.Chats)

    /**
     * Opens a chat of the profile in use ([id] null: a new one). A chat of a bot's own profile,
     * a group chat and a task's run never come this way: they are screens of their own.
     *
     * @param inPlace takes the place of a chat already on top, as a request from outside does
     */

    fun openChat(id: String?, title: String, incoming: String? = null, fresh: String? = null,
        inPlace: Boolean = false, cwd: String? = null) {
        if (twoPanes) {
            showChats()
            paneAsked = ChatPane(id, title, profileInUse, incoming, fresh, cwd)
        } else {
            navController.navigate(TranscriptRoute(id, title, incoming = incoming, fresh = fresh, cwd = cwd,
                workspaceOwner = cwd?.let { profileInUse })) { launchSingleTop = inPlace }
        }
    }

    /** Starts a new chat in the default project's folder, else in Hermes' default folder; the chat can change it until its first message. */
    fun newChat(incoming: String? = null, inPlace: Boolean = false) {
        navController.navigate(WorkspaceRoute(profileInUse.ifEmpty { null }, incoming = incoming, inPlace = inPlace)) { launchSingleTop = true }
    }

    /** Starts a new chat in [folder] at once, once it is known to be there still; in Hermes' default folder when null. */
    fun startChat(folder: String?) {
        if (folder == null) openChat(null, "", fresh = UUID.randomUUID().toString())
        else navController.navigate(WorkspaceRoute(profileInUse.ifEmpty { null }, folder, useFixed = true)) { launchSingleTop = true }
    }

    // A connect link or a scanned code, until the user has answered it; then what it says, until the form has taken it.
    // In memory only: neither is kept when the screen is saved.
    var connect by remember { mutableStateOf<ConnectRequest?>(null) }
    var filling by remember { mutableStateOf<ConnectLink?>(null) }

    // Locked: nothing of any dashboard is drawn, and nothing is asked of the screens underneath. What was asked
    // for from outside (a notification, a link) waits until the lock is open.
    val locked by container.appLock.locked.collectAsStateWithLifecycle()
    if (locked) {
        LockScreen(
            onUnlocked = container.appLock::unlocked,
            onRemoveAll = {
                container.appScope.launch {
                    for (saved in ready.list) container.dashboards.remove(saved.id)
                    container.preferences.useAppLock(false)
                    container.appLock.settingChanged()
                }
            },
        )
        return
    }

    // Ctrl+F from anywhere: the chat list, with its search open. Set until the list has opened it.
    var searchAsked by remember { mutableStateOf(false) }
    val chatKeys = remember { ChatKeys() }
    val activity = LocalActivity.current
    val onShortcut: (Shortcut) -> Boolean = { shortcut ->
        when {
            shortcut == Shortcut.Help -> {
                activity?.requestShowKeyboardShortcuts()
                true
            }
            windowContent != null -> shortcut.inChat && chatKeys.handle(shortcut)
            !signedIn -> false
            shortcut.inChat -> chatKeys.handle(shortcut)
            else -> {
                when (shortcut) {
                    Shortcut.NewChat -> newChat()
                    Shortcut.Search -> {
                        showChats()
                        searchAsked = true
                    }
                    else -> openTab(HomeTab.Settings, onTop = true)
                }
                true
            }
        }
    }
    // The activity hears the keys first; what they mean here is decided here.
    val heard by rememberUpdatedState(onShortcut)
    DisposableEffect(activity) {
        val main = activity as? MainActivity
        main?.onShortcut = { heard(it) }
        onDispose { main?.onShortcut = null }
    }

    if (windowContent != null) {
        CompositionLocalProvider(LocalChatKeys provides chatKeys) { windowContent() }
        return
    }

    val hasSavedDashboards = ready.list.isNotEmpty()
    LaunchedEffect(hasSavedDashboards) {
        if (hasSavedDashboards) container.preferences.finishWelcome()
    }
    // Keep the welcome out of the way even after an external request has been consumed.
    var openedFromRequest by rememberSaveable { mutableStateOf(false) }
    if (!container.preferences.welcomeFinished && !hasSavedDashboards && launch == null && !openedFromRequest) {
        WelcomeScreen(container.preferences, onFinish = container.preferences::finishWelcome)
        return
    }

    connect?.let { request ->
        ConnectSheet(
            request = request,
            offer = remember(request, ready.records) { connectOffer(request.link, ready.records.values) },
            onContinue = {
                connect = null
                filling = request.link
                navController.navigate(SignInRoute()) { launchSingleTop = true }
            },
            onSwitch = { id ->
                connect = null
                scope.launch { container.dashboards.activate(id) }
            },
            onDismiss = { connect = null },
        )
    }

    val notes by container.notificationLog.notes.collectAsStateWithLifecycle()
    val waiting = if (active != null && signedIn)
        attentionViewModel(container, active, watch = false).state.attention else null
    val reports = active?.reports?.unread?.collectAsStateWithLifecycle()?.value
    val count = waiting?.items.orEmpty().count { it.kind != NoteKind.Report } +
        (reports?.sumOf { it.count } ?: waiting?.items.orEmpty().count { it.kind == NoteKind.Report })
    CompositionLocalProvider(
        LocalChatKeys provides chatKeys,
        LocalInboxUnread provides count,
        LocalGroupActivity provides notes.any {
            it.dashboard == active?.id && it.room && !it.roomSeen
        },
        LocalHomeMenu provides container.preferences.homeMenu,
        LocalMenuWriter provides container.preferences::chooseHomeMenu,
        LocalMinimalMode provides minimal,
        LocalInterfacePending provides (chosen != applied),
        // In the minimal interface the top-level screens are opened over the conversation: back returns to it.
        LocalTabBack provides if (minimal && signedIn) ({ navController.popBackStack() }) else null,
        LocalOpenBotDetails provides { profile, title -> navController.navigate(BotManageRoute(profile, title)) { launchSingleTop = true } },
    ) {
        LaunchedEffect(destination) {
            if (destination?.destination?.hasRoute<ReturnToDashboard>() == true && returning) returnToOrigin()
        }
        TalariaNavHost(navController, startDestination = start) {
            composable<ReturnToDashboard> { Surface(Modifier.fillMaxSize()) {} }
            composable<RunningReplies> { entry ->
                val replies = (running?.replies ?: me.zerot2.talaria.notify.ReplyWatchService.currentReplies)
                    .filter { it.chat.dashboard in ready.records }
                if (replies.isEmpty()) LaunchedEffect(entry) {
                    if (navController.currentBackStackEntry == entry) navController.popBackStack()
                }
                else RunningRepliesDialog(replies,
                    dashboardName = { id -> ready.records[id]?.name?.takeIf { ready.list.size > 1 } },
                    choose = { running = null; onChooseRunning(it.copy(progress = true)) },
                    dismiss = { running = null; navController.popBackStack() })
            }
            composable<SignInRoute> { entry ->
                SignInDestination(
                    navController, container, ready, entry,
                    expired = (state as? SessionState.SignedOut)?.expired == true,
                    filling = filling,
                    onFilled = { filling = null },
                    onConnect = { connect = it },
                )
            }
            dashboardsDestination(navController, container, ready)
            composable<ChatsRoute> { entry ->
                HomeFrame(HomeTab.Chats, ::openTab) { ChatDashboardContent(container, profileInUse) { dash ->
                    var history by rememberSaveable(dash.id, dash.session.accountScope) { mutableStateOf(false) }
                    LaunchedEffect(searchAsked, paneAsked) { if (searchAsked || paneAsked != null) history = true }
                    if (!history && !searchAsked && paneAsked == null) {
                        val projects = chatListProjects(dash, profileInUse.ifEmpty { null })
                        BotsWorkspace(navController, container, dash) { create ->
                            if (create) projects.openSheet()
                            history = true
                        }
                    } else {
                        BackHandler { history = false }
                        ChatWorkspace(
                            navController, container, dash, profileInUse,
                            results = entry.savedStateHandle,
                            onBackToFeed = { history = false },
                            dashboardName = ready.records[dash.id]?.name?.takeIf { ready.list.size > 1 },
                            twoPanes = twoPanes,
                            searchAsked = searchAsked,
                            onSearchOpened = { searchAsked = false },
                            paneAsked = paneAsked,
                            onPaneOpened = { opened -> if (paneAsked == opened) paneAsked = null },
                            onOpenChat = { id, title -> openChat(id, title) },
                            onNewChat = { folder -> startChat(folder) },
                        )
                    }
                } }
            }
            transcriptDestination(navController, container, profileInUse) { id, title -> openChat(id, title) }
            workspaceDestinations(navController, container) { cwd, route ->
                navController.popBackStack()
                openChat(null, "", route.incoming, UUID.randomUUID().toString(), inPlace = route.inPlace, cwd = cwd)
            }
            botDestinations(navController, container)
            voiceDestination(navController, container)
            minimalDestination(navController, container, profileInUse, ::openTab)
            profileDestinations(navController, container)
            operationsDestinations(navController, container, profileInUse, ::openTab)
            accountDestination(navController, container, ready, ::openTab) { id ->
                if (id != ready.activeId) {
                    backTo = HomeTab.Settings
                    scope.launch { container.dashboards.activate(id) }
                }
            }
        }
    }

    val onHome = destination?.destination?.hasRoute(MinimalRoute::class) == true ||
        HomeTab.entries.any { destination?.destination?.hasRoute(it.route::class) == true }
    NotificationSetup(container.preferences, show = signedIn && onHome && launch == null && connect == null)

    // Another dashboard, or signed in or out of this one: everything on screen belonged to what was shown before.
    LaunchedEffect(home, active) {
        val now = home to active
        if (now != stands) {
            stands = now
            navController.navigate(home) { popUpTo(navController.graph.id) { inclusive = true } }
            // Over the new dashboard's home, so that back still leads there. A dashboard that needs signing in shows its form instead.
            backTo?.let { tab ->
                backTo = null
                if (signedIn) openTab(tab)
            }
        }
    }

    if (returning && !signedIn) androidx.activity.compose.BackHandler { returnToOrigin(); onLaunched() }

    // A notification, a shortcut, a link or a share: done once signed in.
    LaunchedEffect(launch, signedIn, active?.id) {
        if (launch == null) return@LaunchedEffect
        openedFromRequest = true
        if (launch is Launch.Connect) {
            connect = ConnectRequest(launch.link, launch.passwordDropped)
            onLaunched()
            return@LaunchedEffect
        }
        // A notification says which dashboard it is about. That one is shown first; one that is gone is not asked for anything.
        val wanted = (launch as? Launch.Chat)?.dashboard ?: (launch as? Launch.Report)?.dashboard
            ?: (launch as? Launch.PrivateInbox)?.dashboard ?: (launch as? Launch.Summary)?.dashboard
        if (wanted != null && wanted != active?.id) {
            if (container.dashboards.byId(wanted) == null) {
                android.widget.Toast.makeText(context, me.zerot2.talaria.R.string.combined_chat_unavailable, android.widget.Toast.LENGTH_LONG).show()
                onLaunched()
            } else if (signedIn && !cold) visit(wanted)
            else container.dashboards.activate(wanted)
            return@LaunchedEffect
        }
        val dash = active?.takeIf { signedIn } ?: return@LaunchedEffect
        if (launch is Launch.Chat && launch.shortcut != null &&
            me.zerot2.talaria.integration.chatOfShortcut(launch.shortcut, dash.session.dataScope) != launch.id
        ) {
            onLaunched()
            return@LaunchedEffect
        }
        val route: Any? = when (launch) {
            is Launch.Chat -> when {
                launch.room -> GroupRoute(launch.id, launch.title)
                launch.profile != null || wanted != null -> TranscriptRoute(launch.id, launch.title, launch.profile, launch.incoming)
                else -> {
                    openChat(launch.id, launch.title, launch.incoming, inPlace = true)
                    null
                }
            }
            is Launch.NewChat -> {
                newChat(incoming = launch.incoming, inPlace = true)
                null
            }
            is Launch.Connect -> null
            // The report is opened where it was filed: in the inbox of its profile, which marks it read.
            is Launch.Report -> InboxRoute(launch.profile, launch.id)
            is Launch.Running -> {
                running = launch
                RunningReplies
            }
            is Launch.Summary -> NotificationsRoute()
            Launch.Notifications -> NotificationsRoute()
            is Launch.PrivateInbox -> NotificationsRoute(privateInbox = true)
            is Launch.Recent -> {
                container.recentAsked = launch
                openTab(HomeTab.Board)
                null
            }
            // A bot's chat is looked up, never made, for a request from outside; without one, the bots are shown.
            is Launch.Bot -> try {
                val socket = dash.session.withTicket { server, ticket -> GatewaySocket.open(dash.socketHttp, server, ticket) }
                val bot = try {
                    parseRoster(socket.call("profiles.list")).firstOrNull { it.profile == launch.profile }
                } finally {
                    socket.close()
                }
                bot?.chat?.let { TranscriptRoute(it.id, bot.title, bot.profile) } ?: BotsRoute
            } catch (_: HermesException) {
                BotsRoute
            } catch (_: RpcException) {
                BotsRoute
            }
        }
        onLaunched()
        when (route) {
            null -> {}
            BotsRoute -> openTab(HomeTab.Chats)
            else -> {
                val top = navController.currentBackStackEntry
                if (launch is Launch.Summary && top != null && (
                        top.destination.hasRoute<InboxHomeRoute>() ||
                        top.destination.hasRoute<NotificationsRoute>() && !top.toRoute<NotificationsRoute>().privateInbox ||
                        top.destination.hasRoute<InboxRoute>() && top.toRoute<InboxRoute>().report == null
                    )) {
                    top.savedStateHandle[INBOX_TAB] = InboxTab.Overview
                    return@LaunchedEffect
                }
                val same = when {
                    top == null -> false
                    route is TranscriptRoute && top.destination.hasRoute<TranscriptRoute>() ->
                        sameNotificationChat(top.toRoute<TranscriptRoute>(), route, profileInUse, dash.id)
                    route is GroupRoute && top.destination.hasRoute<GroupRoute>() -> top.toRoute<GroupRoute>().roomId == route.roomId
                    route is InboxRoute && top.destination.hasRoute<InboxRoute>() -> top.toRoute<InboxRoute>() == route
                    route is NotificationsRoute && top.destination.hasRoute<NotificationsRoute>() -> top.toRoute<NotificationsRoute>() == route
                    route == RunningReplies && top.destination.hasRoute<RunningReplies>() -> true
                    else -> false
                }
                if (same && (wanted != null || route == RunningReplies)) return@LaunchedEffect
                if (waitingForReturn) {
                    waitingForReturn = false
                    navController.navigate(ReturnToDashboard)
                }
                if (cold) notificationParent(launch)?.let { navController.navigate(it) }
                navController.navigate(route) { launchSingleTop = wanted == null }
            }
        }
    }
}

internal fun notificationParent(launch: Launch): NotificationsRoute? = when (launch) {
    is Launch.Report -> NotificationsRoute(tab = InboxTab.Reports)
    is Launch.Chat -> if (launch.progress || launch.dashboard == null) null
        else NotificationsRoute(tab = if (launch.room) InboxTab.Recent else InboxTab.Overview)
    else -> null
}

internal fun sameNotificationChat(current: TranscriptRoute, next: TranscriptRoute, profile: String, dashboard: String): Boolean =
    current.sessionId == next.sessionId && (current.profile ?: profile) == (next.profile ?: profile) &&
        (current.dashboardId ?: dashboard) == dashboard && next.incoming == null
