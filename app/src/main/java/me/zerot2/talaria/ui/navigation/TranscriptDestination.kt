package me.zerot2.talaria.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import java.util.UUID
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.gateway.RpcException
import me.zerot2.talaria.bots.BotAdmin
import me.zerot2.talaria.ui.transcript.LocalNewChatBots
import me.zerot2.talaria.ui.transcript.NewChatBots
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import me.zerot2.talaria.voice.Speech
import me.zerot2.talaria.AppContainer
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.chat.MediaApi
import me.zerot2.talaria.chat.SettingsApi
import me.zerot2.talaria.integration.ChatShortcuts
import me.zerot2.talaria.ops.FilesApi
import me.zerot2.talaria.ui.FilesRoute
import me.zerot2.talaria.ui.LocalMediaLoader
import me.zerot2.talaria.ui.MediaLoader
import me.zerot2.talaria.ui.ProvidersRoute
import me.zerot2.talaria.ui.TranscriptRoute
import me.zerot2.talaria.ui.VoiceRoute
import me.zerot2.talaria.ui.components.ChatChrome
import me.zerot2.talaria.ui.components.LocalChatChrome
import me.zerot2.talaria.ui.components.LocalOpenBotDetails
import me.zerot2.talaria.ui.files.FileAccess
import me.zerot2.talaria.ui.files.LocalFiles
import me.zerot2.talaria.ui.transcript.PinnedConversation
import me.zerot2.talaria.ui.transcript.TranscriptScreen
import me.zerot2.talaria.ui.transcript.TranscriptViewModel

internal fun NavGraphBuilder.transcriptDestination(
    navController: NavHostController,
    container: AppContainer,
    profileInUse: String,
    onOpenChat: (String, String) -> Unit,
) {
    combinedChatsDestination(navController, container)
    composable<TranscriptRoute> { entry ->
        val route = entry.toRoute<TranscriptRoute>()
        if (route.workspaceOwner != null && route.workspaceOwner != profileInUse) {
            LaunchedEffect(entry) { if (navController.currentBackStackEntry == entry) navController.popBackStack() }
            return@composable
        }
        val target = routedDashboard(container, route.dashboardId, route.dashboardAccount)
        if (route.dashboardId != null && target == null) {
            CombinedChatUnavailable { navController.popBackStack() }
            return@composable
        }
        val own = route.profile
        ChatDashboardContent(container, own ?: profileInUse, target = target) { dash ->
          // A new chat goes to the bot in use; until its first message it can be given to another.
          val bots by produceState<List<String>>(emptyList(), dash, route.sessionId) {
              if (route.sessionId == null && target == null) value = try {
                  dash.settings.profiles().map { it.name }.distinct()
              } catch (_: HermesException) {
                  emptyList()
              }
          }
          // The names the user gave the bots; until they arrive, or if they cannot, the profiles' own.
          val titles by produceState<Map<String, String>>(emptyMap(), dash, bots) {
              if (bots.size >= 2) value = try {
                  BotAdmin(dash.dashboard, dash.session, dash.socketHttp).titles()
              } catch (_: HermesException) {
                  emptyMap()
              } catch (_: RpcException) {
                  // A server that cannot list the bots just now, or an older one: the profiles' own names.
                  emptyMap()
              }
          }
          val home = profileInUse.ifEmpty { bots.firstOrNull { it == "default" } ?: bots.firstOrNull().orEmpty() }
          val newChatBots = if (route.sessionId != null || bots.size < 2) null else NewChatBots(
              current = own?.ifEmpty { null } ?: home, choices = bots, titles = titles,
          ) { name ->
              navController.navigate(route.copy(profile = name.takeIf { it != home }, fresh = UUID.randomUUID().toString(),
                  cwd = null, workspaceOwner = null)) { popUpTo<TranscriptRoute> { inclusive = true } }
          }
          CompositionLocalProvider(LocalNewChatBots provides newChatBots) {
            // By the chat, not by the place in the stack: a notification, a link or a share for another chat
            // takes this place, and must get that chat's own state, never this one's.
            val which = botChatKey(dash, route.sessionId, route.profile, route.fresh)
            val account = dash.session.accountScope
            val openPinned: (PinnedConversation, String?) -> Unit = { pin, reply ->
                navController.navigate(TranscriptRoute(pin.chat, pin.title, pin.profile, dashboardId = dash.id, dashboardAccount = account, pinnedReply = reply))
            }
            if (target != null) {
                CompositionLocalProvider(LocalOpenBotDetails provides null) {
                    PlainChat(
                        container, dash, route.sessionId, route.title, route.incoming, which, initialCwd = route.cwd,
                        fixedProfile = own.orEmpty(),
                        pinnedReply = route.pinnedReply,
                        findQuery = route.findQuery,
                        onBack = { navController.popBackStack() },
                        onOpenChat = { id, title -> navController.navigate(route.copy(sessionId = id, title = title, incoming = null, pinnedReply = null, findQuery = null)) },
                        onOpenFolder = { folder -> navController.navigate(FilesRoute(folder, own.orEmpty(), dash.id, account)) },
                        onAddKey = { navController.navigate(ProvidersRoute(own?.ifEmpty { null }, dash.id, account)) },
                        onOpenPinnedChat = openPinned,
                    )
                }
            } else if (own == null) {
                PlainChat(
                    container, dash, route.sessionId, route.title, route.incoming, which, initialCwd = route.cwd,
                    findQuery = route.findQuery,
                    onBack = { navController.popBackStack() },
                    onOpenChat = onOpenChat,
                    onOpenFolder = { folder -> navController.navigate(FilesRoute(folder)) },
                    onAddKey = { navController.navigate(ProvidersRoute(profileInUse.ifEmpty { null })) },
                    onOpenPinnedChat = openPinned,
                )
            } else {
                BotChat(
                    container, dash, own, route.sessionId, route.title, which,
                    findQuery = route.findQuery,
                    onBack = { navController.popBackStack() },
                    onAddKey = { navController.navigate(ProvidersRoute(own)) },
                    onOpenPinnedChat = openPinned,
                    chrome = ChatChrome(
                        onCall = { container.preferences.chooseVoiceBot(own); navController.navigate(VoiceRoute) },
                        onNewTopic = { navController.navigate(TranscriptRoute(null, "", own, fresh = UUID.randomUUID().toString())) },
                    ),
                )
            }
          }
        }
    }
}

/**
 * A chat of a bot's own profile ([own]): everything it reads and writes names that profile.
 *
 * @param which what tells this chat's state from any other's
 * @param chrome what the bar offers beyond the chat's own
 */
@Composable
internal fun BotChat(
    container: AppContainer,
    dash: Dashboard,
    own: String,
    sessionId: String?,
    title: String,
    which: String,
    findQuery: String? = null,
    onBack: () -> Unit,
    onAddKey: () -> Unit,
    onOpenPinnedChat: (PinnedConversation, String?) -> Unit,
    chrome: ChatChrome? = null,
) {
    val botProfile = own.ifEmpty { null }
    val media = remember(dash, own) { MediaLoader(MediaApi(dash.dashboard) { botProfile }) }
    val botFiles = remember(dash, own) { FileAccess(FilesApi(dash.dashboard) { botProfile }, dash.fileCache, dash.session.dataScope(own)) }
    CompositionLocalProvider(LocalMediaLoader provides media, LocalFiles provides botFiles, LocalChatChrome provides chrome) {
        TranscriptScreen(
            dashboard = dash.id,
            speech = remember(dash, own) { Speech(dash.dashboard, dash.session, dash.socketHttp, botProfile) },
            viewModel = viewModel(key = which) {
                TranscriptViewModel(
                    ChatApi(dash.dashboard) { botProfile }, SettingsApi(dash.dashboard) { botProfile },
                    dash.session, dash.socketHttp,
                    sessionId, title, container.attachments, media,
                    dash.cache, dash.session.dataScope(own), dash.seen,
                    profile = botProfile, pinnedProfile = own, unsent = dash.unsent,
                    preferences = container.preferences, metered = { container.metered() },
                )
            },
            findQuery = findQuery,
            onBack = onBack,
            onAddKey = onAddKey,
            onOpenPinnedChat = onOpenPinnedChat,
        )
    }
}

/** What tells a bot's chat's state from any other's; the same wherever the chat is shown. */
internal fun botChatKey(dash: Dashboard, sessionId: String?, profile: String?, fresh: String?) =
    "chat:${dash.id}:${dash.session.accountScope}:$sessionId:$profile:$fresh"

/**
 * A chat of the profile in use, on a screen of its own or beside the chat list. Its state comes
 * from whatever holds view models where it is put.
 *
 * @param which what tells this chat's state from any other's
 */
@Composable
internal fun PlainChat(
    container: AppContainer,
    dash: Dashboard,
    sessionId: String?,
    title: String,
    incoming: String?,
    which: String,
    initialCwd: String? = null,
    fixedProfile: String? = null,
    onBack: () -> Unit,
    onOpenChat: (id: String, title: String) -> Unit,
    onOpenFolder: ((path: String) -> Unit)?,
    onAddKey: (() -> Unit)?,
    onOpenPinnedChat: ((PinnedConversation, String?) -> Unit)? = null,
    pinnedReply: String? = null,
    findQuery: String? = null,
    allowAutoRead: Boolean = true,
    onPaneFocused: () -> Unit = {},
) {
    val context = LocalContext.current.applicationContext
    val media = LocalMediaLoader.current
    val owner = if (fixedProfile == null) dash.session.profile else fixedProfile.ifEmpty { null }
    val scope = dash.session.dataScope(owner.orEmpty())
    val model = viewModel(key = "$which:$scope") {
        TranscriptViewModel(
            ChatApi(dash.dashboard) { owner }, SettingsApi(dash.dashboard) { owner }, dash.session, dash.socketHttp,
            sessionId, title, container.attachments, media,
            dash.cache, scope, dash.seen, unsent = dash.unsent, initialCwd = initialCwd, pinnedProfile = fixedProfile,
            preferences = container.preferences, metered = { container.metered() },
        )
    }
    // What was shared to this chat, or came with a link: taken once, into the message field.
    LaunchedEffect(incoming) { incoming?.let(container.inbox::take)?.let(model::accept) }
    LaunchedEffect(sessionId) { sessionId?.let { ChatShortcuts.used(context, scope, it) } }
    TranscriptScreen(dashboard = dash.id, speech = remember(dash, which, owner) { Speech(dash.dashboard, dash.session, dash.socketHttp, owner) }, viewModel = model, onBack = onBack, onOpenChat = onOpenChat, onOpenFolder = onOpenFolder, onAddKey = onAddKey, onOpenPinnedChat = onOpenPinnedChat, pinnedReply = pinnedReply, findQuery = findQuery,
        allowAutoRead = allowAutoRead, onPaneFocused = onPaneFocused)
}
