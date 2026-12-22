package me.zerot2.talaria.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import me.zerot2.talaria.chat.ToolReceipt
import me.zerot2.talaria.ui.BoardRoute
import me.zerot2.talaria.ui.BoardTaskRoute
import me.zerot2.talaria.ui.CronRoute
import me.zerot2.talaria.ui.transcript.LocalOpenReceipt
import me.zerot2.talaria.ui.transcript.LocalJobReport
import me.zerot2.talaria.ui.transcript.JobReport
import me.zerot2.talaria.ops.OpsApi
import me.zerot2.talaria.ops.latestReportRun
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import me.zerot2.talaria.ui.chats.ProjectFolderScreen
import me.zerot2.talaria.ui.files.FilesViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import me.zerot2.talaria.ui.notifications.attentionViewModel
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import java.util.UUID
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.ui.transcript.LocalNewChatStart
import me.zerot2.talaria.ui.transcript.NewChatStart
import me.zerot2.talaria.ui.transcript.StartInSheet
import me.zerot2.talaria.ui.transcript.startPlace
import me.zerot2.talaria.ui.WorkspaceRoute
import me.zerot2.talaria.ui.chats.ChatProjectsViewModel
import me.zerot2.talaria.ui.components.LocalChatProfile
import me.zerot2.talaria.ui.components.LocalChatProfileTitles
import me.zerot2.talaria.R
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringResource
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
          // A new chat goes to the bot in use. Until its first message, where it starts can be changed.
          val fresh = route.sessionId == null && target == null && own == null
          val projects = if (fresh) chatListProjects(dash, profileInUse.ifEmpty { null }) else null
          fun startIn(cwd: String?) {
              navController.navigate(route.copy(fresh = UUID.randomUUID().toString(), cwd = cwd,
                  workspaceOwner = cwd?.let { profileInUse })) { popUpTo<TranscriptRoute> { inclusive = true } }
          }
          // A folder picked on the screen "Other folder…" opens.
          val picked by entry.savedStateHandle.getStateFlow<String?>(START_FOLDER, null).collectAsState()
          LaunchedEffect(picked) {
              picked?.let {
                  entry.savedStateHandle[START_FOLDER] = null
                  if (it != route.cwd) startIn(it)
              }
          }
          val newChatStart = projects?.let { model ->
              newChatStart(dash, profileInUse, model, route.cwd, route.fresh, onStart = { if (it != route.cwd) startIn(it) }) {
                  navController.navigate(WorkspaceRoute(profileInUse.ifEmpty { null }, route.cwd, pick = true))
              }
          }
          // Operations screens use the active dashboard. A combined chat can belong to another one.
          val scope = rememberCoroutineScope()
          val receiptAccount = dash.session.accountScope
          fun stillHere() = container.active === dash && dash.session.accountScope == receiptAccount &&
              navController.currentBackStackEntry == entry
          val openReceipt: ((ToolReceipt) -> Unit)? = if (container.active !== dash) null else { receipt ->
              if (stillHere()) when (receipt) {
                  is ToolReceipt.Job -> navController.navigate(CronRoute((own ?: profileInUse).ifEmpty { null }, receipt.id))
                  is ToolReceipt.Task -> scope.launch {
                      val board = receipt.board ?: try { dash.ops.boards()?.second } catch (_: HermesException) { null }
                      if (stillHere()) {
                          if (board == null) navController.navigate(BoardRoute)
                          else navController.navigate(BoardTaskRoute(board, receipt.id))
                      }
                  }
                  is ToolReceipt.Memory -> Unit
              }
          }
          val owner = (own ?: profileInUse).ifEmpty { "default" }
          val loadReport: suspend (String) -> JobReport? = remember(dash, owner, receiptAccount, entry) {
              val ops = OpsApi(dash.dashboard) { owner }
              val history = ChatApi(dash.dashboard) { owner }
              suspend fun load(id: String): JobReport? {
                  if (!stillHere()) return null
                  val job = ops.cronJobs().singleOrNull { it.id == id && it.profile == owner } ?: return null
                  if (!stillHere()) return null
                  val run = ops.cronRuns(id).latestReportRun(id, owner) ?: return null
                  if (!stillHere()) return null
                  val body = history.scheduledReport(run.id)
                  if (!stillHere() || body.isNullOrBlank()) return null
                  return JobReport(run.id, job.name.ifBlank { id }, run.endedAt ?: return null, body)
              }
              ::load
          }
          CompositionLocalProvider(LocalNewChatStart provides newChatStart, LocalOpenReceipt provides openReceipt,
              LocalJobReport provides loadReport.takeIf { openReceipt != null }) {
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
                    onOpenChat = { id, title -> navController.navigate(TranscriptRoute(id, title, own)) },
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
    onOpenChat: (String, String) -> Unit,
    findQuery: String? = null,
    onBack: () -> Unit,
    onAddKey: () -> Unit,
    onOpenPinnedChat: (PinnedConversation, String?) -> Unit,
    chrome: ChatChrome? = null,
) {
    val botProfile = own.ifEmpty { null }
    val media = remember(dash, own) { MediaLoader(dash, botProfile) }
    val botFiles = remember(dash, own) { FileAccess(FilesApi(dash.dashboard) { botProfile }, dash.fileCache, dash.session.dataScope(own)) }
    val model = viewModel(key = which) {
        TranscriptViewModel(
            ChatApi(dash.dashboard) { botProfile }, SettingsApi(dash.dashboard) { botProfile },
            dash.session, dash.socketHttp,
            sessionId, title, container.attachments, media,
            dash.cache, dash.session.dataScope(own), dash.seen,
            profile = botProfile, pinnedProfile = own, unsent = dash.unsent,
            preferences = container.preferences, metered = { container.metered() },
        )
    }
    val start = if (sessionId == null && model.storedId == null) {
        newTopicStart(dash, own, which, model)
    } else null
    CompositionLocalProvider(
        LocalMediaLoader provides media, LocalFiles provides botFiles,
        LocalChatChrome provides chrome, LocalNewChatStart provides start,
    ) {
        ReadVisibleChat(container, dash, model, sessionId, botProfile)
        TranscriptScreen(
            dashboard = dash.id,
            speech = remember(dash, own) { Speech(dash.dashboard, dash.session, dash.socketHttp, botProfile) },
            viewModel = model,
            onOpenChat = onOpenChat,
            findQuery = findQuery,
            onBack = onBack,
            onAddKey = onAddKey,
            onOpenPinnedChat = onOpenPinnedChat,
        )
    }
}

/** Keep the folder, picker and draft with the topic, including when two agents are open side by side. */
@Composable
private fun newTopicStart(dash: Dashboard, own: String, which: String, model: TranscriptViewModel): NewChatStart {
    val profile = own.ifEmpty { null }
    val projects = chatListProjects(dash, profile)
    var chosen by rememberSaveable(which) { mutableStateOf(false) }
    var folder by rememberSaveable(which) { mutableStateOf<String?>(null) }
    var browsing by rememberSaveable(which) { mutableStateOf(false) }
    // An explicit "Default folder" (null) wins even if the default project loads later.
    val cwd = if (chosen) folder else projects.defaultProject?.workspace
    SideEffect { model.setStartFolder(cwd) }
    fun choose(path: String?) {
        chosen = true
        folder = path
        browsing = false
    }
    if (browsing) {
        val files = viewModel(key = "start:$which:$cwd") {
            FilesViewModel(FilesApi(dash.dashboard) { profile }, cwd)
        }
        Dialog(
            onDismissRequest = { browsing = false },
            properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false),
        ) {
            ProjectFolderScreen(files, onPick = ::choose, onBack = { browsing = false })
        }
    }
    return newChatStart(dash, own, projects, cwd, which, onStart = ::choose) { browsing = true }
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
    /** Null for a chat with nowhere to go back to, as the new chat beside the list. */
    onBack: (() -> Unit)?,
    onOpenChat: (id: String, title: String) -> Unit,
    onOpenFolder: ((path: String) -> Unit)?,
    onAddKey: (() -> Unit)?,
    onOpenPinnedChat: ((PinnedConversation, String?) -> Unit)? = null,
    pinnedReply: String? = null,
    findQuery: String? = null,
    allowAutoRead: Boolean = true,
    onPaneFocused: () -> Unit = {},
    /** Told once, when a new chat has its first message or reply. */
    onStarted: (() -> Unit)? = null,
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
    ReadVisibleChat(container, dash, model, sessionId, owner)
    // What was shared to this chat, or came with a link: taken once, into the message field.
    LaunchedEffect(incoming) { incoming?.let(container.inbox::take)?.let(model::accept) }
    LaunchedEffect(sessionId) { sessionId?.let { ChatShortcuts.used(context, scope, it) } }
    val started by rememberUpdatedState(onStarted)
    LaunchedEffect(model) {
        snapshotFlow { model.state.items.isNotEmpty() || model.state.running }.first { it }
        started?.invoke()
    }
    TranscriptScreen(dashboard = dash.id, speech = remember(dash, which, owner) { Speech(dash.dashboard, dash.session, dash.socketHttp, owner) }, viewModel = model, onBack = onBack, onOpenChat = onOpenChat, onOpenFolder = onOpenFolder, onAddKey = onAddKey, onOpenPinnedChat = onOpenPinnedChat, pinnedReply = pinnedReply, findQuery = findQuery,
        allowAutoRead = allowAutoRead, onPaneFocused = onPaneFocused)
}

/** Where the folder picker leaves the folder it was asked for, on the new chat that asked. */
internal const val START_FOLDER = "start_folder"

/**
 * "Start in" for a new chat of the bot in use, and its sheet while it is open: the profile's projects, Hermes'
 * default folder, and [onOther] for a folder picked on a screen of its own. [onStart] receives the explicit choice,
 * including null for the default folder.
 *
 * @param key tells one new chat from the next, so the sheet of one is not left open on the next
 */
@Composable
internal fun newChatStart(
    dash: Dashboard,
    profile: String,
    projects: ChatProjectsViewModel,
    cwd: String?,
    key: Any?,
    onStart: (String?) -> Unit,
    onOther: () -> Unit,
): NewChatStart {
    var choosing by rememberSaveable(key) { mutableStateOf(false) }
    LaunchedEffect(projects) { projects.loadOnce() }
    if (choosing) {
        val defaultFolder by produceState<String?>(null, dash, profile) {
            value = try {
                FilesApi(dash.dashboard) { profile.ifEmpty { null } }.defaultFolder()
            } catch (_: HermesException) {
                null
            }
        }
        StartInSheet(projects, cwd, defaultFolder, onChoose = { chosen ->
            choosing = false
            onStart(chosen)
        }, onOther = {
            choosing = false
            onOther()
        }, onDismiss = { choosing = false })
    }
    val titles = LocalChatProfileTitles.current
    val resolved = LocalChatProfile.current
    val name = profile.takeUnless { it.isBlank() || it.equals("current", ignoreCase = true) }
        ?: resolved.ifBlank { dash.session.profile.orEmpty() }
    return NewChatStart(
        bot = titles[name]?.trim()?.ifEmpty { null } ?: name.ifEmpty { stringResource(R.string.app_name) },
        profile = name,
        place = startPlace(projects, cwd),
    ) { choosing = true }
}

/** Covers the bell, bot list, direct links and Android notification taps alike. */
@Composable
private fun ReadVisibleChat(container: AppContainer, dash: Dashboard, model: TranscriptViewModel, id: String?, profile: String?) {
    if (id == null) return
    val attention = attentionViewModel(container, dash)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, model, attention, id, profile) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            val read = model.awaitHistoryRead()
            if (model.state.pending.isEmpty() && !model.state.readFailed && model.state.items.isNotEmpty()) {
                attention.opened(id, profile, alreadyRead = read)
            }
        }
    }
}
