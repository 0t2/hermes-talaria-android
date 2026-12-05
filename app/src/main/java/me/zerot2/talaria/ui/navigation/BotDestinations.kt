package me.zerot2.talaria.ui.navigation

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
    openTab: (HomeTab) -> Unit,
) {
    composable<BotsRoute> {
        HomeFrame(HomeTab.Bots, openTab) { DashboardContent(container) { dash ->
            BotsWorkspace(navController, container, dash)
        } }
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
        GroupScreen(
            dashboard = dash.id,
            viewModel = viewModel(key = "room:${dash.id}:$roomId") {
                GroupViewModel(
                    dash.session, dash.socketHttp, roomId, name, dash.groupSends,
                    dash.cache, dash.session.accountScope, dash.session.dataScope, dash.roomsSeen,
                )
            },
            autoRead = container.preferences.autoReadReplies,
            speech = remember(dash) {
                { profile -> me.zerot2.talaria.voice.Speech(dash.dashboard, dash.session, dash.socketHttp, profile) }
            },
            onBack = onBack,
        )
    }
}

/**
 * The Bots tab. On a window wide enough for two panes, a bot's chat or a group chat opens beside the
 * list, and with none open the pane beside it starts a new group chat; on a narrower one, each is a
 * screen of its own.
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
private fun BotsWorkspace(navController: NavHostController, container: AppContainer, dash: Dashboard) {
    val model = rosterViewModel(dash)
    val groups = model.state.groups
    val window = calculatePaneScaffoldDirective(currentWindowAdaptiveInfoV2())
    val wide = window.maxHorizontalPartitions >= 2 && window.excludedBounds.isEmpty()
    // What is open beside the list: a room ("room", its id and name) or a bot's chat ("bot", the
    // chat's id, the bot's title and profile, and what tells a new topic from the next).
    var kind by rememberSaveable(dash.id) { mutableStateOf<String?>(null) }
    var openId by rememberSaveable(dash.id) { mutableStateOf<String?>(null) }
    var openTitle by rememberSaveable(dash.id) { mutableStateOf("") }
    var openProfile by rememberSaveable(dash.id) { mutableStateOf("") }
    var openFresh by rememberSaveable(dash.id) { mutableStateOf<String?>(null) }
    // A new room form of its own each time one is made, so the next starts empty.
    var formId by rememberSaveable(dash.id) { mutableStateOf(UUID.randomUUID().toString()) }
    fun show(what: String?, id: String? = null, title: String = "", profile: String = "", fresh: String? = null) {
        kind = what
        openId = id
        openTitle = title
        openProfile = profile
        openFresh = fresh
    }
    val list = @Composable {
        BotsScreen(
            viewModel = model,
            onOpen = { bot, sessionId ->
                if (wide) show("bot", sessionId, bot.title, bot.profile)
                else navController.navigate(TranscriptRoute(sessionId, bot.title, bot.profile))
            },
            onOpenRoom = { room -> if (wide) show("room", room.id, room.name) else navController.navigate(GroupRoute(room.id, room.name)) },
            onNewRoom = { if (wide) show(null) else navController.navigate(NewGroupRoute) },
            onManage = { bot -> navController.navigate(BotManageRoute(bot?.profile, bot?.title.orEmpty())) },
            selectedRoom = openId.takeIf { wide && kind == "room" },
            selectedBot = openProfile.takeIf { wide && kind == "bot" },
        )
    }
    if (!wide) {
        list()
        return
    }
    // Back from what is open shows the pane's starting point again.
    BackHandler(enabled = kind != null) { show(null) }
    val stores = viewModel { PaneStores() }
    val account = dash.session.accountScope
    val chatKey = if (kind == "bot") botChatKey(dash, openId, openProfile, openFresh) else null
    LaunchedEffect(chatKey) { stores.keepOnly(chatKey) }
    BoxWithConstraints(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
        val available = (maxWidth - PANE_GAP).coerceAtLeast(1.dp)
        val pixelWidth = with(LocalDensity.current) { available.toPx() }
        val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1f else 1f
        val minimum = (280.dp / available).coerceIn(0.15f, 0.40f)
        val edge = rememberSaveable { mutableFloatStateOf(0.34f) }
        val left = edge.floatValue.coerceIn(minimum, 1f - minimum)
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.width(available * left).fillMaxHeight()) {
                list()
                PaneBoundary(Modifier.align(Alignment.CenterEnd), left, minimum..(1f - minimum), direction, pixelWidth, edge)
            }
            Spacer(Modifier.width(PANE_GAP))
            Box(Modifier.weight(1f).fillMaxHeight()) {
                val id = openId
                when {
                    kind == "room" && id != null -> key(id) { RoomChat(container, dash, id, openTitle, onBack = { show(null) }) }
                    kind == "bot" && chatKey != null -> key(chatKey) {
                        // The chat's state lives as long as it stays open here, as a chat beside the chat list does.
                        val store = remember { stores.storeFor(chatKey) }
                        val owner = remember(store) { object : ViewModelStoreOwner { override val viewModelStore = store } }
                        val profile = openProfile
                        CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
                            BotChat(
                                container, dash, profile, id, openTitle, chatKey,
                                onBack = { show(null) },
                                onAddKey = { navController.navigate(ProvidersRoute(profile)) },
                                onOpenPinnedChat = { pin, reply ->
                                    navController.navigate(TranscriptRoute(pin.chat, pin.title, pin.profile, dashboardId = dash.id, dashboardAccount = account, pinnedReply = reply))
                                },
                                chrome = ChatChrome(
                                    onCall = { container.preferences.chooseVoiceBot(profile); navController.navigate(VoiceRoute) },
                                    onNewTopic = { show("bot", null, openTitle, profile, UUID.randomUUID().toString()) },
                                ),
                            )
                        }
                    }
                    groups.supported && groups.canCreate -> key(formId) {
                        NewGroupScreen(
                            viewModel = viewModel(key = "new-room:${dash.id}:$formId") { NewGroupViewModel(dash.session, dash.socketHttp) },
                            onCreated = { room ->
                                formId = UUID.randomUUID().toString()
                                show("room", room.id, room.name)
                            },
                            onBack = null,
                        )
                    }
                    // Not known yet whether a room can be made: nothing, rather than a guess that the form then replaces.
                    groups.capabilities == null -> Unit
                    // No room can be made: the most recent chat, a room's or a bot's, rather than an empty pane.
                    else -> {
                        val room = groups.rooms.firstOrNull()
                        val bot = model.state.bots.firstOrNull { it.chat != null }
                        LaunchedEffect(room?.id, bot?.profile) {
                            when {
                                room != null -> show("room", room.id, room.name)
                                bot != null -> model.open(bot) { chat -> show("bot", chat, bot.title, bot.profile) }
                            }
                        }
                    }
                }
            }
        }
    }
}
