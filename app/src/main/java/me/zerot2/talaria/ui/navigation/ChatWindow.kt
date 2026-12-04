package me.zerot2.talaria.ui.navigation

import android.content.Context
import android.content.Intent
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import me.zerot2.talaria.ui.BotManageRoute
import me.zerot2.talaria.ui.ChatsRoute
import me.zerot2.talaria.ui.ProvidersRoute
import me.zerot2.talaria.ui.TranscriptRoute
import me.zerot2.talaria.ui.components.LocalOpenBotDetails
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import me.zerot2.talaria.TalariaApplication
import me.zerot2.talaria.WindowActivity
import me.zerot2.talaria.auth.SessionState
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.chat.MediaApi
import me.zerot2.talaria.chat.SettingsApi
import me.zerot2.talaria.ops.FilesApi
import me.zerot2.talaria.ui.LocalMediaLoader
import me.zerot2.talaria.ui.MediaLoader
import me.zerot2.talaria.ui.files.FileAccess
import me.zerot2.talaria.ui.files.LocalFiles
import me.zerot2.talaria.ui.transcript.TranscriptScreen
import me.zerot2.talaria.ui.transcript.TranscriptViewModel
import me.zerot2.talaria.voice.Speech

/** Only the non-exported secondary activity accepts this target. Android retains it with the task. */
internal data class ChatWindowTarget(val dashboard: String, val account: String, val profile: String, val chat: String, val title: String) {
    fun intent(context: Context) = Intent(context, WindowActivity::class.java)
        .putExtra("dashboard", dashboard).putExtra("account", account).putExtra("profile", profile)
        .putExtra("chat", chat).putExtra("title", title)
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_LAUNCH_ADJACENT)

    companion object {
        fun read(intent: Intent): ChatWindowTarget? {
            fun required(key: String) = intent.getStringExtra(key)?.takeIf { it.isNotBlank() }
            return ChatWindowTarget(required("dashboard") ?: return null, required("account") ?: return null,
                intent.getStringExtra("profile") ?: return null, required("chat") ?: return null, intent.getStringExtra("title").orEmpty())
        }
    }
}

@Composable
internal fun ChatWindow(activity: WindowActivity, intent: Intent) {
    val container = (activity.application as TalariaApplication).container
    val target = remember(intent) { ChatWindowTarget.read(intent) }
    val all by container.dashboards.state.collectAsStateWithLifecycle()
    val ready = all as? me.zerot2.talaria.auth.DashboardsState.Ready ?: return
    val dash = ready.list.firstOrNull { it.id == target?.dashboard }
    if (target == null || dash == null) {
        LaunchedEffect(Unit) { activity.finish() }
        return
    }
    val state by dash.session.state.collectAsStateWithLifecycle()
    if (state !is SessionState.SignedIn || dash.session.accountScope != target.account) {
        LaunchedEffect(target) { activity.finish() }
        return
    }
    val name = target.profile.ifEmpty { null }
    val media = remember(dash, name) { MediaLoader(MediaApi(dash.dashboard) { name }) }
    val scope = dash.session.dataScope(target.profile)
    val files = remember(dash, scope) { FileAccess(FilesApi(dash.dashboard) { name }, dash.fileCache, scope) }
    val settings = remember(dash, name) { SettingsApi(dash.dashboard) { name } }
    var chat by rememberSaveable(target) { mutableStateOf(target.chat) }
    var title by rememberSaveable(target) { mutableStateOf(target.title) }
    val nav = rememberNavController()
    CompositionLocalProvider(
        LocalWindowDashboard provides dash,
        LocalOpenBotDetails provides { profile, label -> nav.navigate(BotManageRoute(profile, label)) { launchSingleTop = true } },
    ) {
        TalariaNavHost(nav, startDestination = ChatsRoute) {
            composable<ChatsRoute> {
                ChatDashboardContent(container, target.profile) {
                    CompositionLocalProvider(LocalMediaLoader provides media, LocalFiles provides files) {
                        TranscriptScreen(
                            dashboard = dash.id, speech = remember(dash, name) { Speech(dash.dashboard, dash.session, dash.socketHttp, name) },
                            viewModel = viewModel(key = chat) {
                                TranscriptViewModel(ChatApi(dash.dashboard) { name }, settings, dash.session, dash.socketHttp,
                                    chat, title, container.attachments, media, dash.cache, scope, dash.seen,
                                    unsent = dash.unsent, pinnedProfile = target.profile,
                                    preferences = container.preferences, metered = { container.metered() })
                            },
                            onBack = activity::finish,
                            onOpenChat = { id, label -> chat = id; title = label },
                            onAddKey = { nav.navigate(ProvidersRoute(name)) },
                            onOpenPinnedChat = { pin, reply ->
                                nav.navigate(TranscriptRoute(pin.chat, pin.title, pin.profile, dashboardId = dash.id,
                                    dashboardAccount = target.account, pinnedReply = reply))
                            },
                        )
                    }
                }
            }
            transcriptDestination(nav, container, target.profile) { id, label ->
                chat = id
                title = label
                nav.popBackStack(ChatsRoute, inclusive = false)
            }
            botManagementDestination(nav, container)
            profileDestinations(nav, container)
            operationsDestinations(nav, container, target.profile)
        }
    }
}
