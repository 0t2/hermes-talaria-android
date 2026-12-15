package me.zerot2.talaria.ui.navigation

import androidx.compose.runtime.produceState
import me.zerot2.talaria.ui.chats.draftsIn
import me.zerot2.talaria.auth.HermesException
import android.widget.Toast
import me.zerot2.talaria.ui.components.LocalChatProfileTitles
import me.zerot2.talaria.ui.components.BotChoices
import me.zerot2.talaria.gateway.GatewaySocket
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirective
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.layout.MutableThreePaneScaffoldState
import androidx.compose.material3.adaptive.layout.PaneExpansionAnchor
import androidx.compose.material3.adaptive.layout.rememberPaneExpansionState
import androidx.compose.material3.adaptive.navigation.BackNavigationBehavior
import androidx.compose.material3.adaptive.navigation.NavigableListDetailPaneScaffold
import androidx.compose.material3.adaptive.navigation.rememberListDetailPaneScaffoldNavigator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import kotlinx.coroutines.launch
import java.util.UUID
import androidx.compose.runtime.collectAsState
import androidx.lifecycle.SavedStateHandle
import me.zerot2.talaria.ui.WorkspaceRoute
import me.zerot2.talaria.ui.transcript.LocalNewChatStart
import kotlinx.coroutines.flow.first
import me.zerot2.talaria.AppContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.res.painterResource
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.chat.activeChats
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.integration.ChatShortcuts
import me.zerot2.talaria.integration.widget.ChatsWidget
import me.zerot2.talaria.ui.ChatPane
import me.zerot2.talaria.ui.CombinedChatsRoute
import me.zerot2.talaria.ui.DashboardsRoute
import me.zerot2.talaria.ui.FilesRoute
import me.zerot2.talaria.ui.MoveChatRoute
import me.zerot2.talaria.ui.ProjectFolderRoute
import me.zerot2.talaria.ui.chats.ProjectAction
import me.zerot2.talaria.ui.chats.ProjectDialogs
import me.zerot2.talaria.ui.chats.ProjectFilter
import me.zerot2.talaria.ui.chats.ChatProject
import me.zerot2.talaria.ui.PaneStores
import me.zerot2.talaria.ui.ProvidersRoute
import me.zerot2.talaria.ui.chats.ChatListScreen
import me.zerot2.talaria.ui.chats.ChatListViewModel
import me.zerot2.talaria.ui.TranscriptRoute
import me.zerot2.talaria.ui.transcript.PinnedConversation
import me.zerot2.talaria.ui.transcript.PinnedRepliesDialog
import me.zerot2.talaria.ui.transcript.ReplyPins

@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
internal fun ChatWorkspace(
    navController: NavHostController,
    container: AppContainer,
    dash: Dashboard,
    profile: String,
    /** Where a screen opened from here leaves its answer: the folder picked for a new chat's "Start in". */
    results: SavedStateHandle,
    onBackToFeed: () -> Unit,
    dashboardName: String?,
    twoPanes: Boolean,
    searchAsked: Boolean,
    onSearchOpened: () -> Unit,
    paneAsked: ChatPane?,
    onPaneOpened: (ChatPane) -> Unit,
    onOpenChat: (String, String) -> Unit,
    /** Starts a new chat in a folder at once; in Hermes' default folder with null. */
    onNewChat: (String?) -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    val account = dash.session.accountScope
    val openPinned: (PinnedConversation, String?) -> Unit = { pin, reply ->
        navController.navigate(TranscriptRoute(pin.chat, pin.title, pin.profile, dashboardId = dash.id, dashboardAccount = account, pinnedReply = reply))
    }
    var showPins by remember(dash.id, account) { mutableStateOf(false) }
    if (showPins && account.isNotEmpty()) {
        val pins = remember(dash.id, account) { ReplyPins(context, dash.id, account) }
        DisposableEffect(pins) { onDispose(pins.watch()) }
        PinnedRepliesDialog(pins, onOpen = openPinned) { showPins = false }
    }
    val largeScreen = LocalConfiguration.current.smallestScreenWidthDp >= 600
    // The list shows one bot's chats; the portrait at the top right says which and switches to another.
    val botNames by produceState(emptyList<String>(), dash, profile) {
        value = try {
            dash.settings.profiles().map { it.name }.distinct()
        } catch (_: HermesException) {
            emptyList()
        }
    }
    val titles = LocalChatProfileTitles.current
    val switched = stringResource(R.string.bot_switched)
    val bots = if (botNames.size < 2) null else {
        val inUse = profile.ifEmpty { botNames.firstOrNull { it == "default" } ?: botNames.first() }
        BotChoices(inUse, botNames, titles) { name ->
            scope.launch {
                dash.session.setProfile(name)
                Toast.makeText(context, switched.format(titles[name]?.trim()?.ifEmpty { null } ?: name), Toast.LENGTH_SHORT).show()
            }
        }
    }
    // Hermes' projects for the profile in use: the chips over the list, and which one is chosen.
    val projects = chatListProjects(dash, profile.ifEmpty { null })
    // Read when the list opens and again for each bot switched to: resuming the screen does not happen on a switch.
    LaunchedEffect(projects) { projects.loadOnce() }
    var projectAsked by remember(projects) { mutableStateOf<Pair<ProjectAction, ChatProject>?>(null) }
    ProjectDialogs(projects, projectAsked, onDone = { projectAsked = null }) {
        navController.navigate(ProjectFolderRoute(profile.ifEmpty { null }))
    }
    // How many panes share a wide window: the list and a chat, and a third for a second chat when the
    // window is wide enough for three. The list can be hidden from the rail, or by dragging its edge
    // until it is narrow. Set from what is open, one frame behind.
    val window = calculatePaneScaffoldDirective(currentWindowAdaptiveInfoV2())
    var chatOpen by remember { mutableStateOf(false) }
    var secondOpen by remember { mutableStateOf(false) }
    var listHidden by rememberSaveable { mutableStateOf(false) }
    val roomForThree = LocalConfiguration.current.screenWidthDp >= THREE_PANES_WIDTH
    val panes = when {
        window.maxHorizontalPartitions < 2 -> window.maxHorizontalPartitions
        else -> (if (secondOpen && roomForThree) 3 else 2) - (if (listHidden) 1 else 0)
    }
    val navigator = rememberListDetailPaneScaffoldNavigator<ChatPane>(
        // Material's 24dp gap reads as a thick bar between panes; 8dp still leaves room for the grip.
        scaffoldDirective = window.copy(maxHorizontalPartitions = panes, horizontalPartitionSpacerSize = PANE_GAP),
    )
    // The scaffold moves to a new arrangement when it navigates, not when only the number of panes
    // changed (a second chat opened, the list hidden); that change is carried to it here.
    val arrangement = navigator.scaffoldValue
    LaunchedEffect(arrangement) {
        val state = navigator.scaffoldState as? MutableThreePaneScaffoldState ?: return@LaunchedEffect
        if (state.targetState != arrangement && !state.isPredictiveBackInProgress) state.animateTo(arrangement)
    }
    val stores = viewModel { PaneStores() }
    // The chat beside the list, if one is selected and it is one of this profile's. A second chat can
    // be opened beside the first: the two then share the window, and the list is a step back.
    val top = navigator.currentDestination
    var first by rememberSaveable { mutableStateOf<ChatPane?>(null) }
    val shown = when (top?.pane) {
        ListDetailPaneScaffoldRole.Detail -> top.contentKey
        ListDetailPaneScaffoldRole.Extra -> first
        else -> null
    }?.takeIf { it.owner == profile }
    val beside = top?.takeIf { it.pane == ListDetailPaneScaffoldRole.Extra }?.contentKey?.takeIf { it.owner == profile && shown != null }
    // A chat pane is on top, possibly with no chat in it: hiding the list with none open shows the
    // pane that asks for one, as wide as the window.
    val paneOnTop = top?.pane == ListDetailPaneScaffoldRole.Detail || top?.pane == ListDetailPaneScaffoldRole.Extra
    SideEffect {
        chatOpen = shown != null
        secondOpen = beside != null
    }
    // Back from that empty pane leaves nothing to hide the list beside.
    LaunchedEffect(listHidden, paneOnTop) { if (listHidden && !paneOnTop) listHidden = false }
    val setListHidden: (Boolean) -> Unit = { hide ->
        scope.launch {
            if (hide) {
                if (!paneOnTop) navigator.navigateTo(ListDetailPaneScaffoldRole.Detail)
                listHidden = true
            } else {
                // Two panes first, and only then the empty pane taken away: in one pane, taking it away
                // would show the list across the window for a moment before it shrank back.
                listHidden = false
                if (top?.pane == ListDetailPaneScaffoldRole.Detail && top?.contentKey == null) {
                    snapshotFlow { navigator.scaffoldDirective.maxHorizontalPartitions }.first { it >= 2 }
                    navigator.navigateBack(BackNavigationBehavior.PopLatest)
                }
            }
        }
    }
    // The rail keeps the control it was given; it must act on what is open now.
    val toggleList by rememberUpdatedState { setListHidden(!listHidden) }
    // The rail's control shows or hides the list, whenever there is room for it beside a chat.
    val railHeader = LocalRailHeader.current
    val canHideList = window.maxHorizontalPartitions >= 2
    DisposableEffect(railHeader, canHideList) {
        railHeader?.content = if (!canHideList) null else {
            {
                IconButton(onClick = { toggleList() }) {
                    Icon(painterResource(R.drawable.ic_sidebar), stringResource(if (listHidden) R.string.pane_list_show else R.string.pane_list_hide))
                }
            }
        }
        onDispose { railHeader?.content = null }
    }
    // The first chat is remembered while the second is on top of it.
    SideEffect { if (top?.pane != ListDetailPaneScaffoldRole.Extra) first = top?.takeIf { it.pane == ListDetailPaneScaffoldRole.Detail }?.contentKey }
    var besideAsked by remember { mutableStateOf<ChatPane?>(null) }
    LaunchedEffect(paneAsked) {
        val asked = paneAsked ?: return@LaunchedEffect
        // Opened the ordinary way: it takes the place of whatever chats are open, so that back
        // always leads from the second chat to the first, and from the first to the list.
        while (navigator.currentDestination?.pane in setOf(ListDetailPaneScaffoldRole.Detail, ListDetailPaneScaffoldRole.Extra)) {
            if (!navigator.navigateBack(BackNavigationBehavior.PopLatest)) break
        }
        navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, asked)
        onPaneOpened(asked)
    }
    LaunchedEffect(besideAsked) {
        val asked = besideAsked ?: return@LaunchedEffect
        // Another second chat takes the place of the one that is there.
        while (navigator.currentDestination?.pane == ListDetailPaneScaffoldRole.Extra) {
            if (!navigator.navigateBack(BackNavigationBehavior.PopLatest)) break
        }
        navigator.navigateTo(ListDetailPaneScaffoldRole.Extra, asked)
        if (besideAsked == asked) besideAsked = null
    }
    // With no chat chosen, the pane beside the list is a new chat, ready to be written in, where the
    // + button would start one. Opening a chat lets it go: the next time, it is a new one again.
    var draftId by rememberSaveable(dash.id, profile) { mutableStateOf(UUID.randomUUID().toString()) }
    // Where "Start in" moved the new chat, if it did; else it follows the chosen or default project.
    var draftMoved by rememberSaveable(dash.id, profile) { mutableStateOf(false) }
    var draftMovedTo by rememberSaveable(dash.id, profile) { mutableStateOf<String?>(null) }
    // Once its first message is on its way the new chat keeps its folder: a chip chosen or a default project
    // read afterwards must not swap the conversation for an empty one.
    var draftStarted by rememberSaveable(dash.id, profile) { mutableStateOf(false) }
    var draftStartedIn by rememberSaveable(dash.id, profile) { mutableStateOf<String?>(null) }
    val draftFolder = when {
        draftStarted -> draftStartedIn
        draftMoved -> draftMovedTo
        else -> projects.newChatFolder
    }
    val draft = ChatPane(null, "", profile, fresh = "draft:$draftId:${draftFolder.orEmpty()}", cwd = draftFolder)
    LaunchedEffect(shown?.key) {
        if (shown != null) {
            draftId = UUID.randomUUID().toString()
            draftMoved = false
            draftStarted = false
        }
    }
    // Choosing a chip is choosing where the next chat starts, over what "Start in" said before. Not saved: after
    // the process is restored, the chip is not, and a "Start in" restored with the draft must stay.
    var draftChip by remember(dash.id, profile) { mutableStateOf(projects.selectedId) }
    LaunchedEffect(projects.selectedId) {
        if (draftChip != projects.selectedId) {
            draftChip = projects.selectedId
            draftMoved = false
        }
    }
    /** Starts the new chat in [pane] over in [cwd], in the same place: the draft beside the list, or a pane of its own. */
    fun startPaneIn(pane: ChatPane, cwd: String?) {
        if (pane.key == draft.key) {
            draftMoved = true
            draftMovedTo = cwd
            draftId = UUID.randomUUID().toString()
            return
        }
        val moved = pane.copy(fresh = UUID.randomUUID().toString(), cwd = cwd)
        val second = beside
        scope.launch {
            if (pane.key == second?.key) {
                navigator.navigateBack(BackNavigationBehavior.PopLatest)
                navigator.navigateTo(ListDetailPaneScaffoldRole.Extra, moved)
            } else {
                while (navigator.currentDestination?.pane in setOf(ListDetailPaneScaffoldRole.Detail, ListDetailPaneScaffoldRole.Extra)) {
                    if (!navigator.navigateBack(BackNavigationBehavior.PopLatest)) break
                }
                navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, moved)
                // The chat beside it stays where it was.
                if (second != null) navigator.navigateTo(ListDetailPaneScaffoldRole.Extra, second)
            }
        }
    }
    // A folder picked on the screen "Other folder…" opens, for the new chat that asked.
    var pickingFor by rememberSaveable(dash.id, profile) { mutableStateOf<String?>(null) }
    val picked by results.getStateFlow<String?>(START_FOLDER, null).collectAsState()
    LaunchedEffect(picked) {
        val folder = picked ?: return@LaunchedEffect
        results[START_FOLDER] = null
        val asking = if (pickingFor == DRAFT && shown == null) draft else listOfNotNull(shown, beside).firstOrNull { it.key == pickingFor }
        pickingFor = null
        if (asking != null && folder != asking.cwd) startPaneIn(asking, folder)
    }
    // After the screen shows the chats now selected: one shown before has left, and its state can go.
    val keptDraft = draft.key.takeIf { shown == null }
    LaunchedEffect(shown?.key, beside?.key, keptDraft) { stores.keepOnly(setOfNotNull(shown?.key, beside?.key, keptDraft)) }
    var focusedPane by remember(shown?.key, beside?.key) { mutableStateOf((beside ?: shown)?.key) }
    /** A chat in a pane, with state of its own for as long as it stays there. */
    @Composable
    fun PaneChat(pane: ChatPane, canGoBack: Boolean = true) {
        key(pane.key) {
            val store = remember { stores.storeFor(pane.key) }
            val owner = remember(store) {
                object : ViewModelStoreOwner {
                    override val viewModelStore = store
                }
            }
            // A new chat of the bot in use: until its first message, where it starts can be changed.
            val start = if (pane.sessionId == null && pane.owner == profile) {
                newChatStart(dash, profile, projects, pane.cwd, pane.key, onStart = { if (it != pane.cwd) startPaneIn(pane, it) }) {
                    pickingFor = if (pane.key == draft.key) DRAFT else pane.key
                    navController.navigate(WorkspaceRoute(profile.ifEmpty { null }, pane.cwd, pick = true))
                }
            } else null
            CompositionLocalProvider(LocalViewModelStoreOwner provides owner, LocalNewChatStart provides start) {
                PlainChat(
                    container, dash, pane.sessionId, pane.title, pane.incoming, pane.key, initialCwd = pane.cwd,
                    // One step: closing the second chat leaves the first where it is.
                    onBack = if (!canGoBack) null else {
                        { scope.launch { navigator.navigateBack(BackNavigationBehavior.PopLatest) } }
                    },
                    onOpenChat = onOpenChat,
                    onOpenFolder = { folder -> navController.navigate(FilesRoute(folder)) },
                    onAddKey = { navController.navigate(ProvidersRoute(profile.ifEmpty { null })) },
                    onOpenPinnedChat = openPinned,
                    allowAutoRead = focusedPane == pane.key,
                    onPaneFocused = { focusedPane = pane.key },
                    onStarted = if (pane.key == draft.key) ({
                        draftStarted = true
                        draftStartedIn = pane.cwd
                    }) else null,
                )
            }
        }
    }
    val expansionAnchors = remember {
        listOf(0.28f, 0.38f, 0.5f, 0.62f, 0.72f).map { PaneExpansionAnchor.Proportion(it) }
    }
    val expansion = rememberPaneExpansionState(navigator.scaffoldValue, expansionAnchors)
    // The gap between panes shows what is behind them: paint the app's own background there, not the
    // window's, which follows the system's dark mode even when Talaria is drawn light.
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val directive = navigator.scaffoldDirective
        val resizable = directive.excludedBounds.isEmpty()
        val three = beside != null && directive.maxHorizontalPartitions >= 3 && resizable
        // The list beside one chat or two has an edge of its own: dragged far enough, it folds away.
        val listEdge = resizable && !listHidden && directive.maxHorizontalPartitions >= 2
        val gaps = if (three) 2 else 1
        val available = (maxWidth - directive.horizontalPartitionSpacerSize * gaps).coerceAtLeast(1.dp)
        val pixelWidth = with(LocalDensity.current) { available.toPx() }
        val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
        val minimum = (200.dp / available).coerceIn(0.12f, 0.30f)
        val firstEdge = rememberSaveable { mutableFloatStateOf(0.28f) }
        val secondEdge = rememberSaveable { mutableFloatStateOf(0.64f) }
        val left = firstEdge.floatValue.coerceIn(minimum, 1f - 2 * minimum)
        val right = if (three) secondEdge.floatValue.coerceIn(left + minimum, 1f - minimum) else 1f
        NavigableListDetailPaneScaffold(
            navigator = navigator,
            // Material's own handle is left for two chats side by side, with the list hidden.
            paneExpansionState = expansion.takeIf { resizable && !listEdge },
            paneExpansionDragHandle = if (listEdge || !resizable) null else { handle ->
                // The touch target stays 48dp wide; only a thin line is drawn in its middle.
                Box(
                    Modifier.paneExpansionDraggable(handle, 48.dp, remember { MutableInteractionSource() }),
                    contentAlignment = Alignment.Center,
                ) { PaneGrip() }
            },
            defaultBackBehavior = BackNavigationBehavior.PopLatest,
            listPane = {
                AnimatedPane(if (listEdge) Modifier.preferredWidth(available * left) else Modifier) {
                  Box(Modifier.fillMaxSize()) {
                    // Kept across tabs: coming back shows the list and its previews at once.
                    val chats = viewModel(keptOwner(dash), key = "chats:${dash.id}:$account:$profile") {
                        val whose = dash.session.dataScope(profile)
                        ChatListViewModel(ChatApi(dash.dashboard) { profile.ifEmpty { null } }, dash.cache, whose, dash.seen,
                            activeSessions = { socket, rows, start ->
                                val selected = profile.ifEmpty { null }
                                if (socket == null) activeChats(dash.session, dash.socketHttp, selected, rows, approvalStart = start)
                                else activeChats(socket, selected, rows, approvalStart = start)
                            },
                            onListed = { chats, changed ->
                                ChatShortcuts.publish(context, whose, chats)
                                if (changed) ChatsWidget.refresh(context)
                            },
                            openGateway = { dash.session.withTicket { server, ticket -> GatewaySocket.open(dash.socketHttp, server, ticket) } },
                            networkAvailable = dash.session.networkAvailable,
                        )
                    }
                    val onMove = { id: String -> navController.navigate(MoveChatRoute(profile.ifEmpty { null }, id)) }
                    val waiting = me.zerot2.talaria.ui.notifications.attentionViewModel(container, dash) { chats.changeSocket }
                    val waitingNow = waiting.state.attention
                    val openWaiting = { item: me.zerot2.talaria.notify.AttentionItem ->
                        waiting.opening(item)
                        if (item.kind != me.zerot2.talaria.notify.NoteKind.Report && item.profile == null) onOpenChat(item.target, item.title)
                        else navController.navigate(me.zerot2.talaria.ui.notifications.attentionRoute(item.kind, item.profile, item.target, item.title, false))
                    }
                    ChatListScreen(
                        onBackToFeed = onBackToFeed,
                        viewModel = chats,
                        draftIds = { rows -> dash.unsent.draftsIn(dash.session.dataScope(profile), rows) },
                        destinations = if (chats.state.query == null) emptyList() else chatDestinations(
                            navController, container.preferences, profile.ifEmpty { null }, botNames, titles,
                            newChat = { chats.setQuery(null); onNewChat(projects.newChatFolder) },
                            archive = { chats.setQuery(null); chats.showArchived(true) },
                        ),
                        attention = me.zerot2.talaria.ui.chats.HomeAttention(
                            hasRequests = waitingNow?.items?.any { it.kind == me.zerot2.talaria.notify.NoteKind.Request } == true,
                            count = waitingNow?.items?.size ?: 0,
                            items = waitingNow?.beyondChatList().orEmpty(),
                            onOpen = openWaiting,
                            onRead = { waiting.markRead(listOf(it)) },
                            onOpening = waiting::opening,
                            onAll = { navController.navigate(me.zerot2.talaria.ui.NotificationsRoute()) { launchSingleTop = true } },
                        ),
                        onOpenMatch = { id, title, query ->
                            navController.navigate(TranscriptRoute(id, title, findQuery = query))
                        },
                        onOpen = onOpenChat,
                        onMove = { onMove(it.id) },
                        onPinnedReplies = { showPins = true },
                        // In a project the new chat works in its folder; on every chat, in the default project's.
                        onNewChat = { onNewChat(projects.newChatFolder) },
                        projects = ProjectFilter(
                            chips = projects.chips,
                            defaultId = projects.activeId,
                            selected = projects.selected,
                            chats = projects.selectedChats,
                            onSelect = projects::select,
                            onNew = { projects.openSheet() },
                            onAction = { action, project ->
                                when (action) {
                                    ProjectAction.Edit -> projects.openSheet(project)
                                    ProjectAction.SetDefault -> projects.setDefault(project)
                                    ProjectAction.UnsetDefault -> projects.setDefault(project, makeDefault = false)
                                    else -> projectAsked = action to project
                                }
                            },
                            loaded = projects.loaded,
                        ),
                        onRefreshProjects = { projects.refresh() },
                        bots = bots,
                        onChatGone = projects::forget,
                        searchAsked = searchAsked,
                        onSearchOpened = onSearchOpened,
                        selectedId = shown?.sessionId,
                        // Another window of the app with that chat in it, which the system puts beside this one where it can.
                        onNewWindow = if (largeScreen) {
                            { id, title ->
                                context.startActivity(
                                    ChatWindowTarget(dash.id, dash.session.accountScope, profile, id, title).intent(context),
                                )
                            }
                        } else {
                            null
                        },
                        // Beside the open chat, or beside the new chat when none is: that one then
                        // becomes the first chat, so the two stand side by side as any two do.
                        onOpenBeside = if (twoPanes) {
                            { id, title ->
                                val second = ChatPane(id, title, profile)
                                if (shown != null) {
                                    besideAsked = second
                                } else {
                                    scope.launch {
                                        navigator.navigateTo(ListDetailPaneScaffoldRole.Detail, draft)
                                        besideAsked = second
                                    }
                                }
                            }
                        } else {
                            null
                        },
                        // With several dashboards saved, the list says whose chats these are.
                        dashboardName = dashboardName,
                        onDashboards = { navController.navigate(DashboardsRoute) },
                        onSearchEarlier = { words ->
                            navController.navigate(CombinedChatsRoute(dash.id, account, profile, words))
                        },
                        onCombinedChats = if (dashboardName == null) null else {
                            { navController.navigate(CombinedChatsRoute()) }
                        },
                    )
                    if (listEdge) PaneBoundary(Modifier.align(Alignment.CenterEnd), left, minimum..(right - minimum),
                        direction, pixelWidth, firstEdge, onCollapse = { setListHidden(true) })
                  }
                }
            },
            detailPane = {
                AnimatedPane(if (three) Modifier.preferredWidth(available * (right - left)) else Modifier) {
                  Box(Modifier.fillMaxSize()) {
                    if (shown == null) {
                        PaneChat(draft, canGoBack = false)
                    } else {
                        PaneChat(shown)
                    }
                    if (three) PaneBoundary(Modifier.align(Alignment.CenterEnd), right, (left + minimum)..(1f - minimum),
                        direction, pixelWidth, secondEdge)
                  }
                }
            },
            // The second chat, when one was opened beside the first.
            extraPane = {
                AnimatedPane(if (three) Modifier.preferredWidth(available * (1f - right)) else Modifier) {
                    if (beside != null) PaneChat(beside)
                }
            },
        )
    }
}

@Composable
internal fun PaneBoundary(
    modifier: Modifier,
    position: Float,
    bounds: ClosedFloatingPointRange<Float>,
    direction: Float,
    pixelWidth: Float,
    edge: MutableFloatState,
    onCollapse: (() -> Unit)? = null,
) {
    val label = stringResource(R.string.pane_resize)
    // Where the finger would put the edge, past the narrowest the pane can be.
    val pulled = remember { mutableFloatStateOf(0f) }
    val before = remember { mutableFloatStateOf(0f) }
    val drag = rememberDraggableState { change ->
        pulled.floatValue += change * direction / pixelWidth
        edge.floatValue = pulled.floatValue.coerceIn(bounds)
    }
    Box(
        modifier.fillMaxHeight().width(24.dp)
            .draggable(
                drag,
                Orientation.Horizontal,
                onDragStarted = {
                    pulled.floatValue = edge.floatValue.coerceIn(bounds)
                    before.floatValue = pulled.floatValue
                },
                // Let go well past the narrowest width, the pane folds away, to come back as wide as it was.
                onDragStopped = {
                    if (onCollapse != null && pulled.floatValue < bounds.start * COLLAPSE_AT) {
                        edge.floatValue = before.floatValue
                        onCollapse()
                    }
                },
            )
            .semantics {
                contentDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(position, bounds)
                setProgress {
                    edge.floatValue = it.coerceIn(bounds)
                    true
                }
            },
        contentAlignment = Alignment.CenterEnd,
    ) {
        PaneGrip()
    }
}

/** The mark that shows where panes can be resized: a short, thin line. */
@Composable
internal fun PaneGrip() {
    Box(Modifier.size(width = 4.dp, height = 28.dp).background(MaterialTheme.colorScheme.outline, CircleShape))
}

/** The window width, in dp, from which a second chat opens beside the list and the first. */
private const val THREE_PANES_WIDTH = 1000

internal val PANE_GAP = 8.dp

/** How far past its narrowest width, as a share of it, the list is dragged before it folds away. */
private const val COLLAPSE_AT = 0.6f

/** Marks the new chat beside the list as the one that asked for a folder: its key changes with its folder. */
private const val DRAFT = "draft"
