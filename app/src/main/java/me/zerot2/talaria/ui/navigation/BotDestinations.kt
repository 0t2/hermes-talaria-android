package me.zerot2.talaria.ui.navigation

import androidx.compose.ui.platform.LocalContext
import me.zerot2.talaria.ui.chats.SearchDestination
import me.zerot2.talaria.ui.CronRoute
import me.zerot2.talaria.ui.EnvironmentSettingsRoute
import me.zerot2.talaria.ui.chats.chatTitle
import me.zerot2.talaria.ui.CombinedChatsRoute
import me.zerot2.talaria.ui.bots.FeedActions
import me.zerot2.talaria.R
import androidx.compose.ui.res.stringResource
import androidx.compose.material3.Text
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.adaptive.layout.calculatePaneScaffoldDirective
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import java.util.UUID
import androidx.lifecycle.viewmodel.compose.viewModel
import me.zerot2.talaria.ui.VoiceRoute
import me.zerot2.talaria.ui.PaneStores
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.ViewModelStoreOwner
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import me.zerot2.talaria.AppContainer
import me.zerot2.talaria.bots.BotAdmin
import me.zerot2.talaria.bots.BotChats
import me.zerot2.talaria.bots.decodeAvatar
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.chat.SettingsApi
import me.zerot2.talaria.ui.AccountRoute
import me.zerot2.talaria.ui.BotManageRoute
import me.zerot2.talaria.ui.BotsRoute
import me.zerot2.talaria.ui.CapabilitiesRoute
import me.zerot2.talaria.ui.GroupRoute
import me.zerot2.talaria.ui.HelperModelsRoute
import me.zerot2.talaria.ui.NewGroupRoute
import me.zerot2.talaria.ui.ProfileInfoRoute
import me.zerot2.talaria.ui.ProvidersRoute
import me.zerot2.talaria.ui.TranscriptRoute
import me.zerot2.talaria.ui.bots.BotManageScreen
import me.zerot2.talaria.ui.bots.BotManageViewModel
import me.zerot2.talaria.ui.bots.BotPage
import me.zerot2.talaria.ui.bots.BotsScreen
import me.zerot2.talaria.ui.bots.BotsViewModel
import me.zerot2.talaria.ui.groups.GroupScreen
import me.zerot2.talaria.ui.groups.GroupViewModel
import me.zerot2.talaria.ui.groups.NewGroupScreen
import me.zerot2.talaria.ui.groups.NewGroupViewModel
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import me.zerot2.talaria.ui.components.ChatChrome
import me.zerot2.talaria.ui.components.LocalChatChrome
import me.zerot2.talaria.auth.Dashboard

@Composable
internal fun rosterViewModel(dash: Dashboard, includeRooms: Boolean = true): BotsViewModel =
    // Kept across tabs: coming back shows the roster, its pictures and previews at once.
    viewModel(keptOwner(dash), key = "bots:${dash.id}:${dash.session.dataScope}:$includeRooms") {
        BotsViewModel(
            dash.session, dash.socketHttp,
            BotChats(dash.session, dash.socketHttp) { profile -> ChatApi(dash.dashboard) { profile } },
            dash.cache, dash.session.dataScope, dash.session.accountScope,
            decodeAvatar = ::decodeAvatar, includeRooms = includeRooms,
        )
    }

internal fun NavGraphBuilder.botDestinations(
    navController: NavHostController,
    container: AppContainer,
) {
    composable<BotsRoute> {
        DashboardContent(container) { dash ->
            val manage = { bot: me.zerot2.talaria.bots.Bot? ->
                navController.navigate(BotManageRoute(bot?.profile, bot?.title.orEmpty()))
            }
            BotsScreen(
                viewModel = rosterViewModel(dash, includeRooms = false),
                onBack = { navController.popBackStack() },
                onOpen = { bot, _ -> manage(bot) }, onOpenRoom = {}, onManage = manage,
            )
        }
    }
    botManagementDestination(navController, container)
    composable<GroupRoute> { entry ->
        val route = entry.toRoute<GroupRoute>()
        DashboardContent(container) { dash ->
            RoomChat(container, dash, route.roomId, route.name, onBack = { navController.popBackStack() })
        }
    }
    composable<NewGroupRoute> {
        DashboardContent(container) { dash ->
            NewGroupScreen(
                viewModel = viewModel { NewGroupViewModel(dash.session, dash.socketHttp) },
                onCreated = { room ->
                    // The new room takes this screen's place: back leads to the bots.
                    navController.navigate(GroupRoute(room.id, room.name)) { popUpTo<NewGroupRoute> { inclusive = true } }
                },
                onBack = { navController.popBackStack() },
            )
        }
    }
}

internal fun NavGraphBuilder.botManagementDestination(navController: NavHostController, container: AppContainer) {
    composable<BotManageRoute> { entry ->
        val route = entry.toRoute<BotManageRoute>()
        DashboardContent(container, fixedProfile = route.profile) { dash ->
            BotManageScreen(
                viewModel = viewModel(key = "bot:${dash.id}:${route.profile}") {
                    BotManageViewModel(
                        BotAdmin(dash.dashboard, dash.session, dash.socketHttp),
                        route.profile?.let { profile -> SettingsApi(dash.dashboard) { profile } },
                        route.profile, route.title,
                        loadAvatar = { name -> dash.avatars.refresh(dash.session.accountScope, name) },
                    )
                },
                // The same pages as for the profile in use, opened for the bot's own profile.
                onProfilePage = { page ->
                    val whose = route.profile
                    navController.navigate(
                        when (page) {
                            BotPage.Display -> me.zerot2.talaria.ui.ManagementRoute(whose, me.zerot2.talaria.management.ManagementArea.Display.name)
                            BotPage.Capabilities -> CapabilitiesRoute(whose)
                            BotPage.Providers -> ProvidersRoute(whose)
                            BotPage.HelperModels -> HelperModelsRoute(whose)
                            BotPage.About -> ProfileInfoRoute(whose)
                        },
                    )
                },
                onGone = { navController.popBackStack() },
                onBack = { navController.popBackStack() },
            )
        }
    }
}

/**
 * A group chat. Its state is kept by the room, wherever it is shown.
 *
 * @param chrome what the bar offers beyond the room's own
 */
@Composable
internal fun RoomChat(container: AppContainer, dash: Dashboard, roomId: String, name: String, onBack: () -> Unit, chrome: ChatChrome? = null) {
    CompositionLocalProvider(LocalChatChrome provides chrome) {
        val group = viewModel(key = "room:${dash.id}:$roomId") {
            GroupViewModel(
                dash.session, dash.socketHttp, roomId, name, dash.groupSends,
                dash.cache, dash.session.accountScope, dash.session.dataScope, dash.roomsSeen,
            )
        }
        val notes by container.notificationLog.notes.collectAsState()
        val newActivity = notes.any { it.dashboard == dash.id && it.room && it.target == roomId && !it.roomSeen }
        if (newActivity && group.room.room != null) {
            androidx.lifecycle.compose.LifecycleResumeEffect(dash, roomId) {
                container.notificationLog.sawRoom(dash.id, roomId)
                onPauseOrDispose {}
            }
        }
        GroupScreen(
            dashboard = dash.id,
            viewModel = group,
            autoRead = container.preferences.autoReadReplies,
            speech = remember(dash) {
                { profile -> me.zerot2.talaria.voice.Speech(dash.dashboard, dash.session, dash.socketHttp, profile) }
            },
            onBack = onBack,
        )
    }
}

/** What is open beside the Bots list: a room, or a bot's chat. Saved with the screen, so plain values only. */
private data class BotsPane(
    /** "room" or "bot". */
    val kind: String,
    /** The room's id, or the bot's chat; null for a new topic. */
    val id: String?,
    val title: String,
    val profile: String = "",
    /** Tells one new topic from the next. */
    val fresh: String? = null,
) : java.io.Serializable

/**
 * On a window wide enough for two panes, an agent, topic or group opens beside the
 * list. On a narrower one, each is a
 * screen of its own. A long press opens a second chat, a bot's or a room's, beside the first: the list
 * stays where there is room for three panes, and steps aside where there is not.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
internal fun BotsWorkspace(navController: NavHostController, container: AppContainer, dash: Dashboard, history: (Boolean) -> Unit) {
    val model = rosterViewModel(dash)
    val groups = model.state.groups
    val window = calculatePaneScaffoldDirective(currentWindowAdaptiveInfoV2())
    val wide = window.maxHorizontalPartitions >= 2 && window.excludedBounds.isEmpty()
    var first by rememberSaveable(dash.id) { mutableStateOf<BotsPane?>(null) }
    var second by rememberSaveable(dash.id) { mutableStateOf<BotsPane?>(null) }
    // A new room form of its own each time one is made, so the next starts empty.
    var formId by rememberSaveable(dash.id) { mutableStateOf(UUID.randomUUID().toString()) }
    var creatingRoom by rememberSaveable(dash.id) { mutableStateOf(false) }
    fun BotsPane.key() = if (kind == "bot") botChatKey(dash, id, profile, fresh) else "room:$id"
    fun show(pane: BotsPane?) {
        creatingRoom = false
        first = pane
        if (pane != null && pane.key() == second?.key()) second = null
    }
    fun showBeside(pane: BotsPane) {
        // The same chat twice would be two copies of one conversation: it stays where it is.
        if (pane.key() == first?.key()) return
        second = pane
    }
    val context = LocalContext.current
    val fixedLabel = stringResource(R.string.feed_fixed)
    val list = @Composable {
        val waiting = me.zerot2.talaria.ui.notifications.attentionViewModel(container, dash)
        fun startTopic() {
            val profile = dash.session.profile ?: "default"
            val title = model.state.bots.find { it.profile == profile }?.title ?: profile
            val fresh = UUID.randomUUID().toString()
            if (wide) show(BotsPane("bot", null, title, profile, fresh))
            else navController.navigate(TranscriptRoute(null, title, profile, fresh = fresh))
        }
        BotsScreen(
            feed = FeedActions(
                dash, container.preferences.botsHome, container.preferences::chooseBotsHome,
                hasRequests = waiting.state.attention?.items?.any { it.kind == me.zerot2.talaria.notify.NoteKind.Request } == true,
                notificationCount = waiting.state.attention?.items?.size ?: 0,
                notifications = { navController.navigate(me.zerot2.talaria.ui.NotificationsRoute()) { launchSingleTop = true } },
                commands = {
                    val roster = model.state.bots
                    val profile = dash.session.profile
                    val go = stringResource(R.string.work_go)
                    val add = stringResource(R.string.files_add)
                    val resources = androidx.compose.ui.platform.LocalResources.current
                    var jobs by remember(dash, profile) { mutableStateOf(emptyList<me.zerot2.talaria.ops.CronJob>()) }
                    LaunchedEffect(dash, profile) {
                        jobs = combinedRead { dash.ops.cronJobs() }.orEmpty()
                    }
                    val common = chatDestinations(navController, container.preferences, profile, roster.map { it.profile },
                        roster.associate { it.profile to it.title }, newChat = ::startTopic)
                    buildList {
                        fun addAction(label: Int, aliases: String = "", action: () -> Unit) {
                            add(SearchDestination(resources.getString(label), go, aliases, action))
                        }
                        addAction(R.string.feed_history, "projects history folder " + resources.getString(R.string.project_folder)) { history(false) }
                        addAction(R.string.project_new, add) { history(true) }
                        addAction(R.string.bot_new, "new bot agent") { navController.navigate(BotManageRoute(null, "")) }
                        if (groups.supported && groups.canCreate) addAction(R.string.group_new, add) {
                            if (wide) { show(null); creatingRoom = true } else navController.navigate(NewGroupRoute)
                        }
                        addAction(R.string.cron_new, add) { navController.navigate(CronRoute(profile, create = true)) }
                        addAction(R.string.environment_add, resources.getString(R.string.environment_settings) + " .env api key") {
                            navController.navigate(EnvironmentSettingsRoute(dash.id, profile.orEmpty()))
                        }
                        addAction(R.string.feed_all_hosts) { navController.navigate(CombinedChatsRoute()) }
                        addAll(common)
                        jobs.forEach { job ->
                            add(SearchDestination(job.name, resources.getString(R.string.cron_title), job.id) {
                                navController.navigate(CronRoute(job.profile ?: profile, job.id))
                            })
                        }
                    }
                },
                selected = { profile, id -> wide && listOfNotNull(first, second).any { it.profile == profile && it.id == id } },
                searchHistory = { words -> navController.navigate(CombinedChatsRoute(dash.id, dash.session.accountScope, words = words)) },
                allHosts = { navController.navigate(CombinedChatsRoute()) },
                more = { bot -> navController.navigate(CombinedChatsRoute(dash.id, dash.session.accountScope, bot.profile)) },
                move = { profile, id -> navController.navigate(me.zerot2.talaria.ui.MoveChatRoute(profile, id)) },
                changed = { waiting.refresh(restart = true) },
                deleted = { profile, id ->
                    if (first?.profile == profile && first?.id == id) first = null
                    if (second?.profile == profile && second?.id == id) second = null
                },
                open = { bot, row ->
                    val fresh = if (row == null) UUID.randomUUID().toString() else null
                    val title = row?.let { chatTitle(it, bot.title) } ?: bot.title
                    if (wide) show(BotsPane("bot", row?.id, title, bot.profile, fresh))
                    else navController.navigate(TranscriptRoute(row?.id, title, bot.profile, fresh = fresh))
                },
            ),
            viewModel = model,
            onOpen = { bot, sessionId ->
                context.getSharedPreferences("chat-layout", 0).edit().putBoolean("hint-dismissed", true).apply()
                val title = bot.title + " · " + fixedLabel
                if (wide) show(BotsPane("bot", sessionId, title, bot.profile))
                else navController.navigate(TranscriptRoute(sessionId, title, bot.profile))
            },
            onOpenRoom = { room -> if (wide) show(BotsPane("room", room.id, room.name)) else navController.navigate(GroupRoute(room.id, room.name)) },
            onManage = { bot -> navController.navigate(BotManageRoute(bot?.profile, bot?.title.orEmpty())) },
            selectedRooms = if (wide) listOfNotNull(first, second).filter { it.kind == "room" }.mapNotNull { it.id }.toSet() else emptySet(),
            selectedBots = if (wide) model.state.bots.filter { bot -> bot.chat != null && listOfNotNull(first, second).any { it.profile == bot.profile && it.id == bot.chat.id } }.map { it.profile }.toSet() else emptySet(),
            onOpenBeside = if (wide) ({ bot, sessionId ->
                showBeside(BotsPane("bot", sessionId, bot.title, bot.profile))
            }) else null,
            onOpenRoomBeside = if (wide) ({ room -> showBeside(BotsPane("room", room.id, room.name)) }) else null,
        )
    }
    if (!wide) {
        list()
        return
    }
    // Show a group form only on request. Returning to the feed never starts a group.
    BackHandler(enabled = second != null || first != null || creatingRoom) {
        if (second != null) second = null else show(null)
    }
    val stores = viewModel { PaneStores() }
    val account = dash.session.accountScope
    val chatKeys = listOfNotNull(first, second).filter { it.kind == "bot" }.map { it.key() }.toSet()
    LaunchedEffect(chatKeys) { stores.keepOnly(chatKeys) }

    /** A room or a bot's chat in a pane; [onClose] closes it, [onReplace] puts another in its place. */
    @Composable
    fun OpenPane(pane: BotsPane, onClose: () -> Unit, onReplace: (BotsPane) -> Unit) {
        val id = pane.id
        if (pane.kind == "room" && id != null) {
            key(id) { RoomChat(container, dash, id, pane.title, onBack = onClose) }
            return
        }
        val chatKey = pane.key()
        key(chatKey) {
            // The chat's state lives as long as it stays open here, as a chat beside the chat list does.
            val store = remember { stores.storeFor(chatKey) }
            val owner = remember(store) { object : ViewModelStoreOwner { override val viewModelStore = store } }
            val profile = pane.profile
            CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
                BotChat(
                    container, dash, profile, id, pane.title, chatKey,
                    onOpenChat = { child, _ -> onReplace(pane.copy(id = child, fresh = null)) },
                    onBack = onClose,
                    onAddKey = { navController.navigate(ProvidersRoute(profile)) },
                    onOpenPinnedChat = { pin, reply ->
                        navController.navigate(TranscriptRoute(pin.chat, pin.title, pin.profile, dashboardId = dash.id, dashboardAccount = account, pinnedReply = reply))
                    },
                    chrome = ChatChrome(
                        onCall = { container.preferences.chooseVoiceBot(profile); navController.navigate(VoiceRoute) },
                        onNewTopic = { onReplace(pane.copy(id = null, fresh = UUID.randomUUID().toString())) },
                    ),
                )
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val beside = second
        // With a second chat, the list keeps its place only where three panes fit; otherwise the two chats share the window.
        val listShown = beside == null || maxWidth >= THREE_PANES
        val gaps = (if (listShown) 1 else 0) + (if (beside != null) 1 else 0)
        val available = (maxWidth - PANE_GAP * gaps).coerceAtLeast(1.dp)
        val pixelWidth = with(LocalDensity.current) { available.toPx() }
        val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
        val minimum = (280.dp / available).coerceIn(0.15f, 0.40f)
        val edge = rememberSaveable { mutableFloatStateOf(0.34f) }
        // Beside two chats the list is at most a third of the window, and its edge drags only that far.
        val widest = if (beside != null) maxOf(minimum, 0.34f) else 1f - minimum
        val left = edge.floatValue.coerceIn(minimum, widest)
        Row(Modifier.fillMaxSize()) {
            if (listShown) {
                Box(Modifier.width(available * left).fillMaxHeight()) {
                    list()
                    PaneBoundary(Modifier.align(Alignment.CenterEnd), left, minimum..widest, direction, pixelWidth, edge)
                }
                Spacer(Modifier.width(PANE_GAP))
            }
            Box(Modifier.weight(1f).fillMaxHeight()) {
                val open = first
                when {
                    open != null -> OpenPane(open, onClose = { show(null) }, onReplace = { show(it) })
                    creatingRoom && groups.supported && groups.canCreate -> key(formId) {
                        NewGroupScreen(
                            viewModel = viewModel(key = "new-room:${dash.id}:$formId") { NewGroupViewModel(dash.session, dash.socketHttp) },
                            onCreated = { room ->
                                formId = UUID.randomUUID().toString()
                                show(BotsPane("room", room.id, room.name))
                            },
                            onBack = { show(null) },
                        )
                    }
                    else -> Text(
                        stringResource(R.string.feed_hint),
                        modifier = Modifier.align(Alignment.Center),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (beside != null) {
                Spacer(Modifier.width(PANE_GAP))
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    OpenPane(beside, onClose = { second = null }, onReplace = { second = it })
                }
            }
        }
    }
}

/** How wide a window must be to keep the Bots list beside two chats. */
private val THREE_PANES = 1100.dp
