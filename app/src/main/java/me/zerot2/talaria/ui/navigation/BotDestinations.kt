package me.zerot2.talaria.ui.navigation

import androidx.lifecycle.viewmodel.compose.viewModel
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
            BotsScreen(
                viewModel = rosterViewModel(dash),
                onOpen = { bot, sessionId -> navController.navigate(TranscriptRoute(sessionId, bot.title, bot.profile)) },
                onOpenRoom = { room -> navController.navigate(GroupRoute(room.id, room.name)) },
                onNewRoom = { navController.navigate(NewGroupRoute) },
                onManage = { bot -> navController.navigate(BotManageRoute(bot?.profile, bot?.title.orEmpty())) },
            )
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
