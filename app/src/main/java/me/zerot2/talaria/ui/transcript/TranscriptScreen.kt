package me.zerot2.talaria.ui.transcript

import me.zerot2.talaria.chat.QueuedPrompt
import me.zerot2.talaria.ui.components.launchSafely
import me.zerot2.talaria.ui.theme.look
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.material3.Surface
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.foundation.layout.heightIn
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.LinearProgressIndicator
import me.zerot2.talaria.ui.files.isMetered
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import me.zerot2.talaria.ui.components.ChatScaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.snapshotFlow
import me.zerot2.talaria.TalariaApplication
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.zerot2.talaria.R
import me.zerot2.talaria.ui.components.LocalOpenBotDetails
import me.zerot2.talaria.ui.components.LocalChatProfile
import me.zerot2.talaria.ui.theme.LocalAppearance
import me.zerot2.talaria.chat.ApprovalRequest
import me.zerot2.talaria.chat.AssistantItem
import me.zerot2.talaria.chat.ClarifyRequest
import me.zerot2.talaria.ops.HostApi
import me.zerot2.talaria.ui.host.GatewayRestart
import me.zerot2.talaria.ui.host.HostStatusViewModel
import me.zerot2.talaria.ui.host.RestartConfirmation
import me.zerot2.talaria.chat.SlashCommand
import me.zerot2.talaria.chat.CommandCatalog
import me.zerot2.talaria.chat.ReplyCommand
import me.zerot2.talaria.chat.replyCommand
import me.zerot2.talaria.chat.typedCommand
import me.zerot2.talaria.chat.ContextUsage
import me.zerot2.talaria.chat.ExportWords
import me.zerot2.talaria.chat.Link
import me.zerot2.talaria.chat.NoticeItem
import me.zerot2.talaria.chat.SecretRequest
import me.zerot2.talaria.chat.SendMode
import me.zerot2.talaria.chat.ToolItem
import me.zerot2.talaria.chat.TranscriptItem
import me.zerot2.talaria.chat.UserItem
import me.zerot2.talaria.chat.chatAsMarkdown
import me.zerot2.talaria.chat.exportFileName
import me.zerot2.talaria.chat.findInChat
import me.zerot2.talaria.integration.Shortcut
import me.zerot2.talaria.notify.ReplyWatchService
import me.zerot2.talaria.ui.ModelSheet
import me.zerot2.talaria.ui.reasoningLabel
import me.zerot2.talaria.ui.speedLabel
import me.zerot2.talaria.ui.PickedFile
import me.zerot2.talaria.ui.PickedImage
import me.zerot2.talaria.ui.chatShortcuts
import me.zerot2.talaria.ui.components.AppBackButton
import me.zerot2.talaria.ui.components.AppTopBar
import me.zerot2.talaria.ui.components.LocalChatChrome
import me.zerot2.talaria.ui.components.MenuButton
import me.zerot2.talaria.ui.components.EmptyState
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.ui.files.FileViewer
import me.zerot2.talaria.ui.management.DashboardTuiDialog
import me.zerot2.talaria.ui.files.LocalFiles
import me.zerot2.talaria.chat.isWebPage
import me.zerot2.talaria.chat.GatewayPreview
import me.zerot2.talaria.ui.files.LocalOpenPath
import me.zerot2.talaria.ui.LocalMediaLoader
import me.zerot2.talaria.ui.rememberSessionMedia
import me.zerot2.talaria.ui.theme.Spacing
import me.zerot2.talaria.ui.theme.TalariaTheme


@Composable
internal fun TranscriptScreen(
    /** The id of the saved dashboard the chat is on. */
    dashboard: String,
    speech: me.zerot2.talaria.voice.Speech,
    viewModel: TranscriptViewModel,
    onBack: (() -> Unit)?,
    onOpenChat: ((id: String, title: String) -> Unit)? = null,
    /** Opens the file browser at a folder; null where there is none to go to. */
    onOpenFolder: ((path: String) -> Unit)? = null,
    /** Opens the providers of this chat's profile, to add the key a model was refused for. */
    onAddKey: (() -> Unit)? = null,
    onOpenPinnedChat: ((PinnedConversation, String?) -> Unit)? = null,
    pinnedReply: String? = null,
    findQuery: String? = null,
    allowAutoRead: Boolean = true,
    onPaneFocused: () -> Unit = {},
) {
    val context = LocalContext.current.applicationContext
    LaunchedEffect(viewModel, findQuery) {
        if (findQuery != null) {
            snapshotFlow { viewModel.state }.first { it.loaded || it.error != null }
            viewModel.openFind(findQuery)
        }
    }
    var voice by remember(speech) { mutableStateOf(false) }
    val reader = rememberReplyReader(viewModel)
    val preferences = remember(context) { (context as TalariaApplication).container.preferences }
    val autoRead = allowAutoRead && preferences.autoReadReplies
    LaunchedEffect(allowAutoRead) { if (!allowAutoRead) reader.stop() }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(reader, speech, lifecycle, autoRead, voice) {
        if (!autoRead || voice) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var observedRunning = false
            var lastSpoken: String? = null
            snapshotFlow { viewModel.state }.collect { state ->
                if (state.link != Link.Ready) {
                    observedRunning = false
                } else if (state.running) {
                    observedRunning = true
                } else if (observedRunning) {
                    observedRunning = false
                    val turn = state.items.indexOfLast { it is UserItem }
                    val reply = state.items.subList(turn + 1, state.items.size).filterIsInstance<AssistantItem>()
                        .lastOrNull { it.text.isNotBlank() && !it.failed }
                    if (turn >= 0 && reply != null && reply.key != lastSpoken) {
                        lastSpoken = reply.key
                        reader.read(speech, reply.text)
                    }
                }
            }
        }
    }
    var diagnostics by remember(viewModel) { mutableStateOf<DiagnosticPage?>(null) }
    diagnostics?.let { SessionDiagnosticsDialog(it, viewModel) { diagnostics = null } }
    if (voice) VoiceDialog(speech, viewModel.state.items.filterIsInstance<AssistantItem>().lastOrNull { it.text.isNotBlank() }?.text.orEmpty(),
        ask = viewModel::voiceTurn,
        append = { words -> viewModel.onDraftChange(listOf(viewModel.draft, words).filter(String::isNotBlank).joinToString(" ")) },
        dismiss = { voice = false })
    // A branch was made: it opens on top of this chat, which stays as it is underneath.
    val branched = viewModel.state.branched
    LaunchedEffect(branched) {
        if (branched != null) {
            viewModel.branchOpened()
            onOpenChat?.invoke(branched, viewModel.state.title)
        }
    }
    // The live connection exists only while the chat is on screen. A reply still running when the
    // user leaves is handed to the watcher, which notifies when it ends or needs an answer.
    LaunchedEffect(viewModel, viewModel.state.readId) {
        viewModel.state.readId?.let { me.zerot2.talaria.notify.ChatNotifications.cancel(context, dashboard, it, viewModel.watchProfile) }
    }
    val watchProfile = viewModel.watchProfile.ifBlank { LocalChatProfile.current.ifBlank { "default" } }
    val watchBot by rememberUpdatedState(
        me.zerot2.talaria.ui.components.LocalChatProfileTitles.current[watchProfile] ?: watchProfile
    )
    LifecycleStartEffect(viewModel) {
        viewModel.storedId?.let { ReplyWatchService.stopWatching(context, dashboard, it, viewModel.watchProfile) }
        viewModel.setActive(true)
        onStopOrDispose {
            val id = viewModel.storedId
            if (id != null && viewModel.state.running) ReplyWatchService.watch(context, dashboard, id, viewModel.state.title, viewModel.watchProfile, watchBot)
            viewModel.setActive(false)
        }
    }
    val pickImages = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia()) { uris ->
        viewModel.addFiles(uris.map { it.toString() })
    }
    val pickFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        viewModel.addFiles(uris.map { it.toString() })
    }
    var cameraOpen by remember(viewModel) { mutableStateOf(false) }
    if (cameraOpen) CaptureDialog(viewModel) { cameraOpen = false }
    val hasCamera = remember { context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY) }
    // A file path tapped in the chat. Read with the chat's id, so that a relative path means the chat's own folder.
    var opened by remember(viewModel) { mutableStateOf<String?>(null) }
    var gatewayFile by remember(viewModel) { mutableStateOf<GatewayPreview?>(null) }
    var tui by remember(viewModel) { mutableStateOf(false) }
    var paneOffer by remember(viewModel) { mutableStateOf<String?>(null) }
    val surfaces = remember(viewModel) { ChatSurfaces() }
    val window = LocalView.current
    val reveal by rememberUpdatedState<(String) -> Unit> { pane ->
        if (window.hasWindowFocus() && pane in setOf("files", "terminal", "sessions")) paneOffer = pane
    }
    DisposableEffect(viewModel, surfaces) {
        viewModel.bindSurfaces(surfaces) { reveal(it) }
        onDispose { viewModel.bindSurfaces(null) }
    }
    val gatewayPreview = viewModel.state.gatewayPreview
    if (tui) DashboardTuiDialog(viewModel.dashboardTerminal, surfaces) { tui = false }
    viewModel.hostUploadAsk?.let { asked ->
        var dontAsk by remember(asked) { mutableStateOf(false) }
        val size = asked.total.takeIf { it >= 0 }?.let { android.text.format.Formatter.formatShortFileSize(context, it) }
            ?: stringResource(R.string.host_upload_size_unknown)
        AlertDialog(
            onDismissRequest = { viewModel.answerHostUpload(send = false) },
            title = { Text(stringResource(R.string.host_upload_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    if (asked.batch) {
                        Text(stringResource(R.string.host_upload_batch, asked.files.size, size, asked.folder))
                        Text(asked.files.joinToString("\n") { it.name }, style = MaterialTheme.typography.bodySmall)
                    } else {
                        val limit = android.text.format.Formatter.formatShortFileSize(context, requireNotNull(asked.limit).toLong())
                        Text(stringResource(R.string.host_upload_body, asked.files.single().name, size, limit, asked.folder))
                        Text(stringResource(R.string.host_upload_kept), style = MaterialTheme.typography.bodySmall)
                    }
                    if (context.isMetered()) {
                        Text(stringResource(R.string.host_upload_metered), style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error)
                    }
                    if (!asked.batch) Row(
                        Modifier.fillMaxWidth().toggleable(dontAsk, role = Role.Checkbox) { dontAsk = it },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(dontAsk, onCheckedChange = null)
                        Spacer(Modifier.width(Spacing.small))
                        Text(stringResource(R.string.host_upload_dont_ask), style = MaterialTheme.typography.bodyMedium)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { viewModel.answerHostUpload(send = true, dontAskAgain = dontAsk) }) { Text(stringResource(R.string.host_upload_confirm)) }
            },
            dismissButton = { TextButton(onClick = { viewModel.answerHostUpload(send = false) }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    viewModel.state.confirmSend?.let { words ->
        // A link asked for this to be sent. Anybody can make such a link, so the words are shown whole, and the user sends them.
        AlertDialog(
            onDismissRequest = { viewModel.answerConfirmSend(send = false) },
            title = { Text(stringResource(R.string.link_send_title)) },
            text = { Text(words, Modifier.verticalScroll(rememberScrollState())) },
            confirmButton = {
                TextButton(onClick = { viewModel.answerConfirmSend(send = true) }, enabled = viewModel.state.link == Link.Ready) { Text(stringResource(R.string.action_send)) }
            },
            dismissButton = { TextButton(onClick = { viewModel.answerConfirmSend(send = false) }) { Text(stringResource(R.string.action_edit)) } },
        )
    }
    viewModel.state.artifacts?.let { sheet ->
        ArtifactsSheet(
            state = sheet,
            sessionId = viewModel.storedId,
            holds = viewModel::holds,
            onOpen = { path -> viewModel.closeArtifacts(); opened = path },
            onReveal = viewModel::reveal,
            onFolder = onOpenFolder?.let { open -> { folder -> viewModel.closeArtifacts(); open(folder) } },
            onDismiss = viewModel::closeArtifacts,
        )
    }
    // The whole chat was read: made into a document, and handed to whichever app the user picks.
    val shareCache = LocalFiles.current?.cache
    val export = viewModel.state.export
    val activity = LocalContext.current
    val words = ExportWords(
        you = stringResource(R.string.export_you),
        assistant = stringResource(R.string.export_assistant),
        untitled = stringResource(R.string.chat_new),
        attachment = stringResource(R.string.export_attachment),
        tool = stringResource(R.string.export_tool),
        partial = stringResource(R.string.export_partial),
    )
    LaunchedEffect(export) {
        val chat = export ?: return@LaunchedEffect
        val document = withContext(Dispatchers.IO) {
            try {
                shareCache?.share(exportFileName(chat.title, words.untitled)) {
                    it.writeText(chatAsMarkdown(chat.title, chat.items, words, chat.partial))
                }
            } catch (_: IOException) {
                null
            }
        }
        viewModel.exported()
        if (document != null) {
            // A grant to read this one file, for the app that is picked.
            val address = FileProvider.getUriForFile(context, "${context.packageName}.files", document)
            val send = Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_STREAM, address)
                .putExtra(Intent.EXTRA_SUBJECT, chat.title.ifBlank { words.untitled })
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            try {
                activity.startActivity(Intent.createChooser(send, null))
            } catch (_: ActivityNotFoundException) {
                // Nothing on the device takes a text file.
            }
        }
    }
    val focused = chatShortcuts { shortcut ->
        val state = viewModel.state
        when (shortcut) {
            Shortcut.Send -> if (state.link == Link.Ready && (viewModel.draft.isNotBlank() || viewModel.picked.isNotEmpty() || viewModel.pickedFiles.isNotEmpty() || viewModel.hostFiles.isNotEmpty())) {
                // With a reply running, the keyboard cannot ask what the message is for: it waits its turn.
                viewModel.send(if (state.running) SendMode.Queue else SendMode.Auto)
            }
            Shortcut.Stop -> if (state.running && !state.compressing) viewModel.stop()
            Shortcut.TextLarger -> preferences.stepTranscriptScale(1)
            Shortcut.TextSmaller -> preferences.stepTranscriptScale(-1)
            Shortcut.TextReset -> preferences.stepTranscriptScale(0)
            else -> return@chatShortcuts false
        }
        true
    }
    val chatId = viewModel.storedId
    val pinProfile = LocalChatProfile.current.ifEmpty { viewModel.watchProfile }
    val pins = remember(dashboard, viewModel.pinAccount, pinProfile, chatId) {
        if (chatId == null || viewModel.pinAccount.isEmpty()) null
        else ReplyPins(context, dashboard, viewModel.pinAccount, pinProfile, chatId)
    }
    DisposableEffect(pins) {
        onDispose(pins?.watch() ?: {})
    }
    var historyAction by remember(viewModel, chatId) { mutableStateOf<MessageHistoryAction?>(null) }
    historyAction?.let { action ->
        AlertDialog(
            onDismissRequest = { historyAction = null },
            title = { Text(stringResource(if (action.retry) R.string.history_retry else R.string.history_edit)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    Text(stringResource(if (action.retry) R.string.history_retry_confirm else R.string.history_edit_confirm))
                }
            },
            confirmButton = {
                TextButton(onClick = { historyAction = null; viewModel.applyHistoryAction(action) }) {
                    Text(stringResource(if (action.retry) R.string.history_retry else R.string.action_edit))
                }
            },
            dismissButton = { TextButton(onClick = { historyAction = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    viewModel.historyAttachmentReview?.let { HistoryAttachmentsDialog(it) }
    var showPins by remember(pins) { mutableStateOf(false) }
    var pinReview by remember(viewModel) { mutableStateOf<Pair<ReplyPins, ReplyPin>?>(null) }
    if (showPins && pins != null) PinnedRepliesDialog(
        pins, currentChat = pinProfile to checkNotNull(chatId), onOpen = onOpenPinnedChat, onJumpInChat = viewModel::revealPinnedReply,
        onReviewInChat = { pinReview = pins to it },
    ) { showPins = false }
    var openedPin by rememberSaveable(pinnedReply) { mutableStateOf(false) }
    LaunchedEffect(viewModel, pinnedReply) {
        if (openedPin || pinnedReply == null) return@LaunchedEffect
        openedPin = true
        if (pinnedReplyRow(pinnedReply) != null) {
            viewModel.revealPinnedReply(pinnedReply)
        } else if (pinnedReply.startsWith("pin:") && viewModel.pinAccount.isNotEmpty()) {
            val origin = viewModel.pinOrigin ?: return@LaunchedEffect
            val store = ReplyPins(context, dashboard, viewModel.pinAccount, viewModel.watchProfile, origin)
            store.entries.firstOrNull { it.destination() == pinnedReply }?.let { pinReview = store to it }
        }
    }
    pinReview?.let { (store, pin) ->
        ReplyPinReviewDialog(
            pin, viewModel.state.items, viewModel::readReplyHistory, close = { pinReview = null },
        ) { match ->
            if (store.associate(pin, match)) viewModel.revealPinnedReply(match)
            pinReview = null
        }
    }
    var quoteReview by remember(viewModel, chatId) { mutableStateOf<UserItem?>(null) }
    quoteReview?.let { quoted ->
        QuoteReviewDialog(quoted, viewModel.state.items, viewModel::readReplyHistory, close = { quoteReview = null }) { key ->
            quoteReview = null
            viewModel.revealQuotedReply(key)
        }
    }
    viewModel.timeline?.let { timeline ->
        PromptTimelineDialog(timeline, viewModel.timelineEntries(timeline), viewModel::loadPromptTimeline,
            viewModel::revealTimelinePrompt, viewModel::closePromptTimeline)
    }
    val media = rememberSessionMedia(chatId, viewModel.media ?: LocalMediaLoader.current)
    LaunchedEffect(viewModel, viewModel.state.link) { viewModel.loadCommands() }
    ChatRestart(dashboard, viewModel)
    val replyCommands = remember(viewModel, viewModel.commands, context) {
        ReplyCommands(viewModel.commands) { name ->
            val hint = when (replyCommand(name, viewModel.commands)) {
                ReplyCommand.Restart -> { viewModel.askRestart(); null }
                ReplyCommand.Unavailable -> R.string.command_unavailable
                ReplyCommand.Draft -> if (viewModel.draft.isNotBlank() || viewModel.picked.isNotEmpty() ||
                    viewModel.pickedFiles.isNotEmpty() || viewModel.hostFiles.isNotEmpty()) R.string.command_draft
                else {
                    viewModel.onDraftChange("$name ")
                    null
                }
                null -> null
            }
            if (hint != null) android.widget.Toast.makeText(context, hint, android.widget.Toast.LENGTH_LONG).show()
        }
    }
    CompositionLocalProvider(LocalMediaLoader provides media, LocalReportSession provides chatId, LocalChatSurfaces provides surfaces,
        LocalReplyCommands provides replyCommands,
        LocalPreviewPrompt provides viewModel::sendPreviewPrompt, LocalOpenPath provides { path: String ->
            gatewayFile = null
            opened = path
        }) {
    ChatFileLayout(
        sessionId = chatId, path = opened, offer = gatewayPreview, requested = gatewayFile,
        onDismiss = { opened = null; gatewayFile = null },
        onRequest = { gatewayFile = it },
        onFolder = onOpenFolder?.let { open -> { folder -> opened = null; open(folder) } },
        onSend = viewModel::sendPreviewPrompt,
    ) { pane ->
    // With two chats side by side, the one being typed in is the one the keyboard shortcuts mean.
    Box(pane.onFocusChanged { if (it.hasFocus) { focused(); onPaneFocused() } }) {
    val openBot = LocalOpenBotDetails.current
    viewModel.environmentName?.let { initial ->
        me.zerot2.talaria.ui.account.ChatEnvironment(initial, viewModel.watchProfile) { viewModel.environmentName = null }
    }
    val botProfile = viewModel.profile ?: LocalChatProfile.current
    TranscriptContent(
        onRetryRead = viewModel::retryRead,
        serverQueue = viewModel.serverQueue,
        onBotDetails = if (openBot == null || botProfile.isBlank()) null else {
            { openBot(botProfile, if (viewModel.profile != null) viewModel.state.title.ifBlank { botProfile } else botProfile) }
        },
        textScale = preferences.transcriptScale,
        threadId = viewModel.storedId,
        readingKey = chatId?.let { ReadingKey(dashboard, viewModel.pinAccount, pinProfile, it) },
        onVoice = { reader.stop(); voice = true },
        onReadAloud = { item -> reader.read(speech, item.text) },
        readAloudControls = { ReadAloudControls(reader) },
        onProcesses = { diagnostics = DiagnosticPage.Processes },
        onTerminal = { tui = true },
        state = viewModel.state,
        draft = viewModel.draft,
        onDraftChange = viewModel::onDraftChange,
        picked = viewModel.picked,
        files = viewModel.pickedFiles,
        onPickImages = { pickImages.launchSafely(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo), context) },
        onPickFiles = { pickFiles.launchSafely(arrayOf("*/*"), context) },
        onCamera = if (hasCamera && (viewModel.canTakePhoto || viewModel.canRecordVideo)) {
            { cameraOpen = true }
        } else null,
        preparingVideo = viewModel.preparingVideo,
        importingFiles = viewModel.importingFiles,
        hostUpload = viewModel.hostUpload,
        onCancelHostUpload = viewModel::cancelHostUpload,
        hostFiles = viewModel.hostFiles,
        onRemoveHostFile = viewModel::removeHostFile,
        onDropFiles = viewModel::addFiles,
        onEditPaste = viewModel::editPaste,
        onPutBackPaste = viewModel::putBackPaste,
        onRemoveImage = viewModel::removeImage,
        onRemoveFile = viewModel::removeFile,
        onSend = viewModel::send,
        onEnvironment = { viewModel.environmentName = "" },
        onStop = { viewModel.stop() },
        onConfirmStop = { viewModel.stop(it) },
        onApproval = viewModel::answer,
        onApprovalVisible = viewModel::approvalVisible,
        onUserInput = viewModel::noteInput,
        onClarify = viewModel::answer,
        onLockAnswer = viewModel::lockAnswer,
        gatewayNotices = {
            GatewayNoticePanel(viewModel)
            ConnectorRequestCard(viewModel)
            gatewayPreview?.takeUnless { it == gatewayFile }?.let { preview ->
                GatewayPreviewLink(preview) { path ->
                    if (isWebPage(path)) {
                        opened = null
                        gatewayFile = preview
                    } else {
                        gatewayFile = null
                        opened = path
                    }
                }
            }
            paneOffer?.let { pane ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = {
                        paneOffer = null
                        when (pane) {
                            "files" -> viewModel.openArtifacts()
                            "terminal" -> tui = true
                            "sessions" -> onBack?.invoke()
                        }
                    }) { Text(stringResource(when (pane) {
                        "files" -> R.string.artifacts_title
                        "terminal" -> R.string.dashboard_tui
                        else -> R.string.chat_pane_sessions
                    })) }
                    IconButton(onClick = { paneOffer = null }) {
                        Icon(painterResource(R.drawable.ic_close), stringResource(R.string.action_close))
                    }
                }
            }
        },
        onCredentials = onAddKey,
        requestDashboard = (context.applicationContext as? TalariaApplication)?.container?.dashboards?.byId(dashboard),
        requestProfile = viewModel.watchProfile.ifEmpty { botProfile },
        onSecret = viewModel::answer,
        onSetup = viewModel::answerSetup,
        onLoadOlder = viewModel::loadOlder,
        onModel = { viewModel.openModelPicker() },
        onUsage = viewModel::openUsage,
        onQuote = viewModel::quote,
        onHistoryAction = { action ->
            if (action.attachments.isEmpty()) historyAction = action
            else viewModel.applyHistoryAction(action, reviewAttachments = true)
        },
        onFindQuote = { quoteReview = it },
        onPinReply = pins?.let { store -> { item, pin -> viewModel.pinReply(store, item, pin); showPins = true } },
        onPinnedReplies = pins?.let { { showPins = true } },
        onTimeline = viewModel::openPromptTimeline.takeIf { chatId != null },
        onReact = viewModel::react,
        onChangeQueued = viewModel::changeQueued,
        onSteerQueued = viewModel::steerQueued,
        onSteerWaiting = viewModel::steerWaiting,
        onEditWaiting = viewModel::editWaiting,
        onRemoveWaiting = viewModel::removeWaiting,
        onSendWaiting = viewModel::sendWaitingNow,
        onResumeQueue = viewModel::resumeQueue,
        onDiscardLost = viewModel::discardLost,
        onRetry = viewModel::retryNow,
        // A bot has one chat; a branch of it would be a chat with no place in the app.
        onAgent = viewModel::controlAgent,
        onBranch = if (onOpenChat != null) viewModel::branchFrom else null,
        onCancelBranch = viewModel::cancelBranch,
        commands = viewModel.commands,
        onSlash = viewModel::loadCommands,
        onFiles = viewModel::openArtifacts,
        onRevealed = viewModel::revealed,
        onFind = { viewModel.openFind() },
        onFindQuery = viewModel::find,
        onShowFound = viewModel::showFound,
        onCloseFind = viewModel::closeFind,
        onShare = viewModel::exportChat,
        onBack = onBack,
    )
    if (viewModel.state.picker == null) {
        ChatModelNotice(viewModel.modelNotice, Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 64.dp).padding(horizontal = Spacing.medium))
    }
    }
    }
    viewModel.state.usageSheet?.let { sheet ->
        UsageSheet(
            state = sheet,
            usage = viewModel.state.usage,
            model = viewModel.state.model,
            reasoning = viewModel.state.reasoningEffort,
            speed = viewModel.state.speed,
            onModel = {
                viewModel.closeUsage()
                viewModel.openModelPicker()
            },
            lastContextUsage = viewModel.state.lastContextUsage,
            canReadDetails = viewModel.canReadUsage,
            onBreakdown = { diagnostics = DiagnosticPage.Context },
            canCompress = viewModel.canReadUsage && !viewModel.state.running,
            onCompress = viewModel::compress,
            onDismiss = viewModel::closeUsage,
        )
    }
    viewModel.state.picker?.let { picker ->
        ModelSheet(
            title = stringResource(R.string.model_title_chat),
            state = picker,
            onApply = viewModel::pickModel,
            onCancelConfirm = viewModel::cancelModelConfirm,
            onRetry = { viewModel.openModelPicker(refresh = true) },
            onDismiss = viewModel::closeModelPicker,
            reasoning = viewModel.state.reasoningEffort,
            onReasoning = viewModel::pickReasoning,
            speed = viewModel.state.speed,
            onSpeed = viewModel::pickSpeed,
            notice = { ChatModelNotice(viewModel.modelNotice, Modifier.padding(horizontal = Spacing.medium)) },
            onAddKey = onAddKey?.let { open ->
                {
                    viewModel.closeModelPicker()
                    open()
                }
            },
        )
    }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TranscriptContent(
    onRetryRead: () -> Unit = {},
    serverQueue: Boolean = false,
    /** How large the messages' text is drawn, as a factor on the system's text size. */
    textScale: Float = 1f,
    threadId: String? = null,
    readingKey: ReadingKey? = null,
    onBotDetails: (() -> Unit)? = null,
    state: TranscriptState,
    draft: String,
    onDraftChange: (String) -> Unit,
    picked: List<PickedImage>,
    files: List<PickedFile>,
    onPickImages: () -> Unit,
    onPickFiles: () -> Unit,
    /** Null on a device without a camera. */
    onCamera: (() -> Unit)?,
    preparingVideo: Boolean = false,
    importingFiles: Boolean = false,
    hostUpload: TranscriptViewModel.HostUploadProgress? = null,
    onCancelHostUpload: () -> Unit = {},
    /** Files already on the host that go with the message as their paths. */
    hostFiles: List<me.zerot2.talaria.ops.HostUploads.Uploaded> = emptyList(),
    onRemoveHostFile: (me.zerot2.talaria.ops.HostUploads.Uploaded) -> Unit = {},
    onDropFiles: ((List<String>) -> kotlinx.coroutines.Job?)? = null,
    onEditPaste: (PickedFile, String) -> Unit,
    onPutBackPaste: (PickedFile) -> Unit,
    onRemoveImage: (PickedImage) -> Unit,
    onRemoveFile: (PickedFile) -> Unit,
    onSend: (SendMode) -> Unit,
    onEnvironment: () -> Unit = {},
    onStop: () -> Unit,
    onConfirmStop: (String) -> Unit = {},
    onApproval: (ApprovalRequest, String) -> Unit,
    onUserInput: () -> Unit = {},
    onApprovalVisible: suspend (ApprovalRequest) -> Unit = {},
    onClarify: (ClarifyRequest, Map<String, String?>, Boolean) -> Unit,
    onLockAnswer: ((ClarifyRequest, String, String?) -> Unit)? = null,
    gatewayNotices: @Composable () -> Unit = {},
    onCredentials: (() -> Unit)? = null,
    requestDashboard: me.zerot2.talaria.auth.Dashboard? = null,
    requestProfile: String = "",
    onSecret: (SecretRequest, String) -> Unit,
    onSetup: (me.zerot2.talaria.chat.SetupRequest, kotlinx.serialization.json.JsonObject) -> Unit = { _, _ -> },
    onLoadOlder: () -> Unit,
    onModel: () -> Unit,
    onUsage: () -> Unit,
    onFiles: () -> Unit,
    onRevealed: () -> Unit,
    onQuote: (String) -> Unit,
    onPinReply: ((AssistantItem, ReplyPin) -> Unit)? = null,
    onHistoryAction: ((MessageHistoryAction) -> Unit)? = null,
    onFindQuote: ((UserItem) -> Unit)? = null,
    onPinnedReplies: (() -> Unit)? = null,
    onTimeline: (() -> Unit)? = null,
    onReact: (itemKey: String, emoji: String) -> Unit,
    onAgent: AgentControl? = null,
    onBranch: ((itemKey: String) -> Unit)?,
    onCancelBranch: () -> Unit = {},
    onChangeQueued: (QueuedPrompt, String?) -> Unit = { _, _ -> },
    onSteerQueued: (QueuedPrompt) -> Unit = {},
    onSteerWaiting: (String) -> Unit = {},
    onEditWaiting: (key: String) -> Unit,
    onRemoveWaiting: (key: String) -> Unit,
    onSendWaiting: () -> Unit,
    onResumeQueue: () -> Unit = {},
    onDiscardLost: () -> Unit = {},
    onRetry: (() -> Unit)? = null,
    commands: CommandCatalog? = null,
    onSlash: () -> Unit = {},
    onFind: () -> Unit = {},
    onFindQuery: (String) -> Unit = {},
    onShowFound: (key: String) -> Unit = {},
    onCloseFind: () -> Unit = {},
    onShare: () -> Unit = {},
    onVoice: (() -> Unit)? = null,
    onReadAloud: ((AssistantItem) -> Unit)? = null,
    readAloudControls: @Composable () -> Unit = {},

    onProcesses: (() -> Unit)? = null,
    onTerminal: (() -> Unit)? = null,
    onBack: (() -> Unit)?,
) {
    // Typing a slash first means a command: fetch what there is to offer.
    val prompt = state.pending.firstOrNull()
    var confirmStop by remember(threadId, prompt?.id) { mutableStateOf(false) }
    if (confirmStop && prompt != null && state.canStop(prompt.id)) {
        AlertDialog(
            onDismissRequest = { confirmStop = false },
            title = { Text(stringResource(R.string.prompt_stop_confirm)) },
            confirmButton = {
                TextButton(onClick = { confirmStop = false; onConfirmStop(prompt.id) }) {
                    Text(stringResource(R.string.action_stop), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmStop = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
    val typingCommand = !state.composerPaused && draft.startsWith("/") && !draft.any { it.isWhitespace() }
    LaunchedEffect(typingCommand) { if (typingCommand) onSlash() }
    // Find in chat: the matches follow what is shown, so they grow as older messages are read.
    val find = state.find
    val matches = remember(state.items, find?.query) { if (find == null) emptyList() else findInChat(state.items, find.query) }
    // The newest match unless another was asked for: that is where the reader already is.
    val foundAt = if (find == null) -1 else matches.indexOf(find.current).takeIf { it >= 0 } ?: matches.lastIndex
    val found = matches.getOrNull(foundAt)
    BackHandler(enabled = find != null, onBack = onCloseFind)
    val empty = state.items.isEmpty() && !state.running && state.commandOutputs.isEmpty()
    val start = if (threadId == null && state.loaded && empty) LocalNewChatStart.current else null
    ChatScaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
        modifier = Modifier.pointerInput(onUserInput) {
            awaitPointerEventScope {
                while (true) if (awaitPointerEvent().type == PointerEventType.Press) onUserInput()
            }
        },
        topBar = {
            if (find != null) {
                FindBar(
                    find = find,
                    position = foundAt,
                    count = matches.size,
                    onQuery = onFindQuery,
                    onOlder = { matches.getOrNull(foundAt - 1)?.let(onShowFound) },
                    onNewer = { matches.getOrNull(foundAt + 1)?.let(onShowFound) },
                    onClose = onCloseFind,
                )
            } else BoxWithConstraints {
                val chrome = LocalChatChrome.current
                // Keep the title readable in a narrow chat pane and at larger font sizes.
                val inlineShortcuts = maxWidth >= 480.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
                AppTopBar(
                    title = chrome?.title ?: {
                        val title = state.title.ifBlank { stringResource(R.string.chat_new) }
                        val profileLink = if (onBotDetails == null) Modifier else Modifier.clickable(
                            role = Role.Button, onClickLabel = stringResource(R.string.bot_details), onClick = onBotDetails,
                        )
                        var singleLine by remember(title) { mutableStateOf(false) }
                        Column(profileLink) {
                            Text(
                                text = title, style = MaterialTheme.typography.titleMedium, maxLines = 3,
                                overflow = TextOverflow.Ellipsis, onTextLayout = { singleLine = it.lineCount == 1 },
                            )
                            if (singleLine && !inlineShortcuts && state.model.isNotBlank()) Text(
                                text = listOfNotNull(
                                    state.model,
                                    if (state.reasoningEffort.isNotBlank()) stringResource(R.string.settings_reasoning_summary, reasoningLabel(state.reasoningEffort)) else null,
                                    if (state.speed.isNotBlank()) speedLabel(state.speed) else null,
                                ).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    },
                    navigationIcon = {
                        if (chrome?.home == true) chrome.onMenu?.let { MenuButton(it) } else onBack?.let { AppBackButton(it) }
                    },
                    actions = {
                        UsageButton(state.usage?.context ?: state.lastContextUsage, inlineShortcuts, onUsage)
                        // The chat's model, and the way to change it. Needs the live connection.
                        if (inlineShortcuts) BarChip(onClick = onModel, enabled = state.link == Link.Ready) {
                            Text(
                                text = state.model.ifEmpty { stringResource(R.string.model_action) },
                                // Narrow, so that the chat's title keeps room beside it.
                                modifier = Modifier.widthIn(max = 96.dp),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        // What is done with the chat as a whole.
                        Box {
                            var more by remember { mutableStateOf(false) }
                            IconButton(onClick = { more = true }) { Icon(painterResource(R.drawable.ic_more), stringResource(R.string.action_more)) }
                            DropdownMenu(expanded = more, onDismissRequest = { more = false }) {
                                if (prompt != null && state.canStop(prompt.id)) DropdownMenuItem(
                                    text = { Text(stringResource(R.string.action_stop), color = MaterialTheme.colorScheme.error) },
                                    onClick = { more = false; confirmStop = true },
                                    leadingIcon = { Icon(painterResource(R.drawable.ic_stop), null) },
                                )
                                chrome?.onCall?.let { call ->
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.minimal_call)) },
                                        onClick = { more = false; call() },
                                        leadingIcon = { Icon(painterResource(R.drawable.ic_voice_call), null) },
                                    )
                                }
                                chrome?.onNewTopic?.let { newTopic ->
                                    DropdownMenuItem(
                                        text = { Text(stringResource(R.string.minimal_new_topic)) },
                                        onClick = { more = false; newTopic() },
                                        leadingIcon = { Icon(painterResource(R.drawable.ic_add), null) },
                                    )
                                }
                                if (onBotDetails != null) DropdownMenuItem(
                                    text = { Text(stringResource(R.string.bot_details)) },
                                    onClick = { more = false; onBotDetails() },
                                )
                                if (onCredentials != null) DropdownMenuItem(
                                    text = { Text(stringResource(R.string.credentials_title)) },
                                    onClick = { more = false; onCredentials() },
                                )
                                if (!inlineShortcuts) {
                                    DropdownMenuItem(text = { Text(state.model.ifEmpty { stringResource(R.string.model_action) }) },
                                        enabled = state.link == Link.Ready, onClick = { more = false; onModel() })
                                }
                                if (onProcesses != null) DropdownMenuItem(text = { Text(stringResource(R.string.chat_processes)) },
                                    enabled = state.link == Link.Ready, onClick = { more = false; onProcesses() })
                                if (onTerminal != null) DropdownMenuItem(text = { Text(stringResource(R.string.dashboard_tui)) },
                                    onClick = { more = false; onTerminal() })
                                if (onVoice != null) DropdownMenuItem(text = { Text(stringResource(R.string.voice_title)) }, onClick = { more = false; onVoice() })
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.find_action)) },
                                    onClick = { more = false; onFind() },
                                    enabled = state.items.isNotEmpty(),
                                    leadingIcon = { Icon(painterResource(R.drawable.ic_search), null) },
                                )
                                if (onTimeline != null) DropdownMenuItem(
                                    text = { Text(stringResource(R.string.parity_chat_timeline)) },
                                    onClick = { more = false; onTimeline() },
                                )
                                if (onPinnedReplies != null) DropdownMenuItem(
                                    text = { Text(stringResource(R.string.reply_pins_title)) },
                                    onClick = { more = false; onPinnedReplies() },
                                    leadingIcon = { Icon(painterResource(R.drawable.ic_pin), null) },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.artifacts_title)) },
                                    onClick = { more = false; onFiles() },
                                    leadingIcon = { Icon(painterResource(R.drawable.ic_folder), null) },
                                )
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.export_action)) },
                                    onClick = { more = false; onShare() },
                                    enabled = state.items.isNotEmpty() && !state.exporting,
                                    leadingIcon = { Icon(painterResource(R.drawable.ic_share), null) },
                                )
                            }
                        }
                    },
                )
            }
        },
        bottomBar = {
            Column(
                modifier = Modifier
                    // Above the keyboard when it is open, above the navigation bar otherwise.
                    .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
                    .padding(horizontal = Spacing.medium, vertical = Spacing.small),
                verticalArrangement = Arrangement.spacedBy(Spacing.small),
            ) {
                LinkNotice(state.link, onRetry)
                if (state.pendingBranch != null) QueueNotice(
                    stringResource(R.string.branch_waiting), stringResource(R.string.action_cancel),
                    enabled = true, onClick = onCancelBranch,
                )
                if (state.readFailed) QueueNotice(stringResource(R.string.read_failed), stringResource(R.string.action_retry),
                    enabled = true, onClick = onRetryRead)
                if (state.running && state.pending.isEmpty()) {
                    val queued = state.items.any { it is UserItem && it.tag == me.zerot2.talaria.chat.UserTag.Queued }
                    if (queued || state.waiting.isNotEmpty()) {
                        Text(stringResource(when {
                            !queued || serverQueue -> R.string.stop_next
                            else -> R.string.stop_discards
                        }),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                // The server is holding the chat back, and only the user can let it go on.
                if (state.lostTurns > 0) {
                    QueueNotice(stringResource(R.string.lost_turn_notice), stringResource(R.string.lost_turn_discard),
                        enabled = state.link == Link.Ready, onClick = onDiscardLost)
                } else if (state.queueHeld) {
                    QueueNotice(stringResource(R.string.queue_held_notice), stringResource(R.string.action_send_now),
                        enabled = state.link == Link.Ready && !state.running, onClick = onResumeQueue)
                }
                gatewayNotices()
                readAloudControls()
                // One request at a time, oldest first: the agent is blocked on it.
                when (val request = state.pending.firstOrNull()) {
                    is ApprovalRequest -> {
                        LaunchedEffect(request) { onApprovalVisible(request) }
                        ApprovalCard(request, onAnswer = { onApproval(request, it) })
                    }
                    is ClarifyRequest -> ClarifyCard(request, onAnswer = { onClarify(request, it, false) },
                        onSkip = { onClarify(request, emptyMap(), true) },
                        onLock = onLockAnswer?.let { lock -> { q, a -> lock(request, q, a) } })
                    is me.zerot2.talaria.chat.SetupRequest -> OnboardingCard(request) { onSetup(request, it) }
                    is SecretRequest -> SecretCard(request, onAnswer = { onSecret(request, it) },
                        dashboard = requestDashboard, profile = requestProfile)
                    null -> Unit
                }
                if (hostUpload != null) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                        val sent = android.text.format.Formatter.formatShortFileSize(LocalContext.current, hostUpload.sent)
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.host_upload_progress, hostUpload.name, sent), style = MaterialTheme.typography.labelMedium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (hostUpload.size > 0) {
                                LinearProgressIndicator(progress = { (hostUpload.sent.toFloat() / hostUpload.size).coerceIn(0f, 1f) }, Modifier.fillMaxWidth())
                            } else {
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                            }
                        }
                        TextButton(onClick = onCancelHostUpload) { Text(stringResource(R.string.action_cancel)) }
                    }
                } else if (preparingVideo || importingFiles) {
                    Text(stringResource(if (preparingVideo) R.string.attach_video_preparing else R.string.attach_files_preparing),
                        style = MaterialTheme.typography.labelMedium)
                }
                if (state.readingTarget) Text(stringResource(R.string.chat_history_loading), style = MaterialTheme.typography.bodySmall)
                state.actionError?.let {
                    Text(errorText(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                if (picked.isNotEmpty() || files.isNotEmpty() || hostFiles.isNotEmpty()) {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        var editing by remember { mutableStateOf<PickedFile?>(null) }
                        var preview by remember(picked) { mutableStateOf<Int?>(null) }
                        preview?.let { start ->
                            me.zerot2.talaria.ui.DraftGallery(picked, start) { preview = null }
                        }
                        for ((index, image) in picked.withIndex()) {
                            Box {
                                Image(
                                    bitmap = image.preview,
                                    contentDescription = stringResource(R.string.photo_stack_open, index + 1, picked.size, image.outgoing.name),
                                    modifier = Modifier
                                        .size(72.dp)
                                        .clip(MaterialTheme.shapes.medium)
                                        .clickable(role = Role.Button) { preview = index },
                                    contentScale = ContentScale.Crop,
                                )
                                FilledTonalIconButton(
                                    onClick = { onRemoveImage(image) },
                                    modifier = Modifier
                                        .align(Alignment.TopEnd)
                                        .size(24.dp),
                                ) {
                                    Icon(
                                        painterResource(R.drawable.ic_close),
                                        stringResource(R.string.action_remove_image),
                                        Modifier.size(14.dp),
                                    )
                                }
                            }
                        }
                        for (file in files) {
                            val pasted = file.pastedText
                            InputChip(
                                selected = false,
                                // A paste opens, to be read again or changed; any other file is taken off.
                                onClick = { if (pasted != null) editing = file else onRemoveFile(file) },
                                label = {
                                    Text(
                                        text = if (pasted != null) stringResource(R.string.paste_chip, Formatter.formatShortFileSize(LocalContext.current, file.outgoing.bytes.size.toLong())) else file.name,
                                        modifier = Modifier.widthIn(max = 180.dp),
                                        maxLines = 1,
                                        overflow = TextOverflow.MiddleEllipsis,
                                    )
                                },
                                leadingIcon = { Icon(painterResource(R.drawable.ic_file), null, Modifier.size(18.dp)) },
                                trailingIcon = {
                                    Icon(
                                        painterResource(R.drawable.ic_close),
                                        stringResource(R.string.action_remove_file),
                                        Modifier.size(16.dp).clickable { onRemoveFile(file) },
                                    )
                                },
                            )
                        }
                        for (file in hostFiles) {
                            // On the host already: taken off, it is also deleted there.
                            InputChip(
                                selected = false,
                                onClick = { onRemoveHostFile(file) },
                                label = {
                                    Text(file.name, Modifier.widthIn(max = 180.dp), maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                                },
                                leadingIcon = {
                                    Icon(painterResource(R.drawable.ic_server), stringResource(R.string.host_upload_chip), Modifier.size(18.dp))
                                },
                                trailingIcon = {
                                    Icon(
                                        painterResource(R.drawable.ic_close),
                                        stringResource(R.string.action_remove_file),
                                        Modifier.size(16.dp).clickable { onRemoveHostFile(file) },
                                    )
                                },
                            )
                        }
                        editing?.takeIf { it in files }?.let { file ->
                            PasteSheet(
                                text = file.pastedText.orEmpty(),
                                onSave = { onEditPaste(file, it) },
                                onPutBack = { onPutBackPaste(file) },
                                onRemove = { onRemoveFile(file) },
                                onDismiss = { editing = null },
                            )
                        }
                    }
                }
                if (state.notice.isNotBlank()) {
                    Text(state.notice, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (state.exporting) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.export_reading), style = MaterialTheme.typography.labelMedium)
                    }
                }
                if (find?.partial == true) {
                    Text(stringResource(R.string.find_partial), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (state.commandRunning && !state.composerPaused) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.command_running), style = MaterialTheme.typography.labelMedium)
                    }
                }
                val hasAttachments = picked.isNotEmpty() || files.isNotEmpty() || hostFiles.isNotEmpty()
                val command = if (state.composerPaused || hasAttachments) null else typedCommand(draft, commands)
                if (command != null) {
                    val description = when (command) {
                        "/restart" -> stringResource(R.string.host_restart)
                        "/env" -> stringResource(R.string.environment_quick)
                        else -> commands?.commands?.find { it.name.equals(command, true) }?.description.orEmpty()
                    }
                    Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                        Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.primaryContainer) {
                            Text(command, Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Text(description, style = MaterialTheme.typography.bodySmall, maxLines = 1,
                            overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else if (typingCommand && !hasAttachments) {
                    val local = listOf(
                        SlashCommand("/env", stringResource(R.string.environment_quick), "Talaria", false),
                        SlashCommand("/restart", stringResource(R.string.host_restart), "Talaria", false),
                    ).filter { it.name.startsWith(draft, ignoreCase = true) }
                    val matches = commands?.matching(draft).orEmpty().filterNot {
                        it.name.equals("/env", true) || it.name.equals("/restart", true)
                    }
                    SlashMenu(local + matches, onPick = { onDraftChange(it.name + " ") })
                }
                state.todos?.let { TaskStrip(it) }
                start?.let { StartInButton(it) }
                Composer(
                    draft = draft,
                    onDraftChange = onDraftChange,
                    hasAttachments = hasAttachments,
                    command = command != null,
                    onPickImages = onPickImages,
                    onPickFiles = onPickFiles,
                    onCamera = onCamera,
                    blockSend = preparingVideo || importingFiles,
                    onDropFiles = onDropFiles,
                    ready = state.link == Link.Ready,
                    // A compression holds the chat busy, but there is nothing in it to stop.
                    running = state.running && !state.compressing,
                    paused = state.composerPaused,
                    onSend = onSend,
                    onEnvironment = onEnvironment,
                    onStop = onStop,
                )
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.Center,
        ) {
            when {
                !state.loaded && state.error == null -> CircularProgressIndicator()
                !state.loaded -> Column(
                    modifier = Modifier.padding(Spacing.roomy),
                    verticalArrangement = Arrangement.spacedBy(Spacing.large),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text(
                        text = errorText(state.error!!),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    Button(onClick = onLoadOlder) { Text(stringResource(R.string.action_retry)) }
                }
                empty -> start?.let { NewChatStartPanel(it) } ?: EmptyState(stringResource(R.string.transcript_empty))
                else -> WithPictureViewer(state.items, threadId) {
                    val density = LocalDensity.current
                    // On top of the system's text size, never in place of it.
                    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale * textScale)) {
                        Messages(state, onLoadOlder, onQuote, onReact, onBranch, onEditWaiting, onRemoveWaiting, onSendWaiting, onRevealed, found, onAgent, onPinReply = onPinReply, onHistoryAction = onHistoryAction, onFindQuote = onFindQuote, onReadAloud = onReadAloud, onChangeQueued = onChangeQueued,
                            onSteerQueued = onSteerQueued, onSteerWaiting = onSteerWaiting, readingKey = readingKey)
                    }
                }
            }
        }
    }
}

@Composable
internal fun ChatModelNotice(notice: TranscriptViewModel.ModelNotice?, modifier: Modifier = Modifier) {
    if (notice == null) return
    val message = when (notice) {
        TranscriptViewModel.ModelNotice.NextReply -> stringResource(R.string.chat_model_next)
        TranscriptViewModel.ModelNotice.Model -> stringResource(R.string.chat_setting_scope, stringResource(R.string.model_action))
        TranscriptViewModel.ModelNotice.Reasoning -> stringResource(R.string.chat_setting_scope, stringResource(R.string.reasoning_title))
        TranscriptViewModel.ModelNotice.Speed -> stringResource(R.string.chat_setting_scope, stringResource(R.string.speed_title))
    }
    Snackbar(modifier) { Text(message) }
}

/** Use the space available to this chat, not the total tablet or multi-window width. */
@Composable
internal fun ChatFileLayout(
    sessionId: String?, path: String?, offer: GatewayPreview?, requested: GatewayPreview?,
    onDismiss: () -> Unit, onRequest: (GatewayPreview?) -> Unit, onFolder: ((String) -> Unit)?,
    onSend: suspend (String) -> Boolean, chat: @Composable (Modifier) -> Unit,
) {
    val window = LocalView.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 760.dp
        val offeredPath = remember(offer) { offer?.file?.takeIf(::isWebPage) }
        // A replay or a background conversation may offer a link, never take over the screen.
        LaunchedEffect(offer) {
            if (requested != offer) onRequest(null)
            if (wide && offer != null && !offer.replayed && offeredPath != null && path == null &&
                window.hasWindowFocus() && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                onRequest(offer)
            }
        }
        val gateway = requested?.takeIf { it == offer && path == null }
        // Rotating a docked page must not activate a gateway bridge without a tap.
        val openedInPane = remember(gateway) { wide }
        val file = path ?: offeredPath?.takeIf { gateway != null }
        var expanded by remember(file, gateway) { mutableStateOf(false) }
        val dock = wide && file != null && isWebPage(file) && !expanded
        Row(Modifier.fillMaxSize()) {
            chat(Modifier.weight(1f))
            if (file != null) {
                if (dock) androidx.compose.material3.VerticalDivider()
                Box(if (dock) Modifier.weight(1f) else Modifier) {
                    if (!dock && gateway != null && (expanded || !openedInPane)) {
                        GatewayHtmlPreview(file, gateway.label.ifBlank { file.substringAfterLast('/') }, onSend, onDismiss)
                    } else key(gateway) {
                        FileViewer(file, sessionId, onDismiss, onFolder,
                            onExpand = if (dock) { { expanded = true } } else null)
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun TranscriptPreview() {
    val items: List<TranscriptItem> = listOf(
        UserItem("1", "Free up space in /tmp and tell me what you removed.", listOf("disk.png")),
        AssistantItem("2", "", "The user wants old temp files gone. Check what is there first.", failed = false),
        ToolItem("3", "terminal", "", "du -sh /tmp/* | sort -h | tail", "{\n  \"command\": \"du -sh /tmp/*\"\n}", "{\n  \"exit_code\": 0\n}"),
        NoticeItem("4", "model_switch", ""),
        AssistantItem("5", "Removed **three** folders:\n\n- `build-cache`\n- `old-logs`\n- `scratch`", "", failed = false),
    )
    TalariaTheme {
        TranscriptContent(
            state = TranscriptState(
                items = items,
                loaded = true,
                title = "Clean up /tmp",
                link = Link.Ready,
                running = true,
                pending = listOf(
                    ApprovalRequest("srq-1", "q1", "command", "rm -rf /tmp/build-cache", "recursive delete", listOf("once", "session", "always", "deny")),
                ),
            ),
            draft = "",
            onDraftChange = {},
            picked = emptyList(),
            files = emptyList(),
            onPickImages = {},
            onPickFiles = {},
            onCamera = {},
            onEditPaste = { _, _ -> },
            onPutBackPaste = {},
            onRemoveImage = {},
            onRemoveFile = {},
            onSend = {},
            onStop = {},
            onApproval = { _, _ -> },
            onClarify = { _, _, _ -> },
            onSecret = { _, _ -> },
            onLoadOlder = {},
            onModel = {},
            onUsage = {},
            onFiles = {},
            onRevealed = {},
            onQuote = {},
            onReact = { _, _ -> },
            onBranch = {},
            onEditWaiting = {},
            onRemoveWaiting = {},
            onSendWaiting = {},
            onBack = {},
        )
    }
}

/** Every chat has one Usage button, even before the first context reading. */
@Composable
internal fun UsageButton(context: ContextUsage?, inline: Boolean, onClick: () -> Unit) {
    val percent = context?.let { (if (it.estimated) "~" else "") + "${it.percent}%" }
    val label = stringResource(R.string.usage_action)
    val icon = painterResource(R.drawable.ic_chart_bar)
    if (inline && percent != null) {
        BarChip(onClick = onClick, enabled = true) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                Icon(icon, label, Modifier.size(20.dp))
                Text(percent, maxLines = 1)
            }
        }
    } else {
        IconButton(onClick = onClick, modifier = Modifier.semantics { if (percent != null) stateDescription = percent }) {
            Icon(icon, label)
        }
    }
}

/** One of the chat's settings in its top bar: what it is now, and a tap changes it. */
@Composable
private fun BarChip(onClick: () -> Unit, enabled: Boolean, content: @Composable () -> Unit) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.padding(horizontal = 2.dp).semantics { role = Role.Button },
        // A pill, but for the looks whose corners are their own.
        shape = LocalAppearance.current.look?.shapes?.small ?: CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
    ) {
        Box(Modifier.heightIn(min = 32.dp).padding(horizontal = Spacing.medium), contentAlignment = Alignment.Center) {
            ProvideTextStyle(MaterialTheme.typography.labelLarge, content)
        }
    }
}

// Use the dashboard owning this chat, even when a combined list opened a different account.
@Composable
private fun ChatRestart(dashboard: String, chat: TranscriptViewModel) {
    val app = LocalContext.current.applicationContext as TalariaApplication
    val container = app.container
    val dash = remember(chat) { container.dashboards.byId(dashboard) } ?: return
    val account = remember(chat) { dash.session.accountScope }
    val host = androidx.lifecycle.viewmodel.compose.viewModel<HostStatusViewModel>(key = "restart:$dashboard:$account") {
        HostStatusViewModel(HostApi(dash.dashboard), dash.session::gatewayRestarted, container.appScope)
    }
    val stage = host.restart?.stage
    LaunchedEffect(stage) {
        val message = when (stage) {
            GatewayRestart.Stage.Asking -> R.string.host_restart_asking
            GatewayRestart.Stage.Back -> R.string.host_restart_back
            GatewayRestart.Stage.Failed -> R.string.host_restart_not_started
            GatewayRestart.Stage.Late -> R.string.host_restart_late
            else -> return@LaunchedEffect
        }
        android.widget.Toast.makeText(app, message, android.widget.Toast.LENGTH_LONG).show()
    }
    if (chat.restartFromDraft != null) {
        fun ready() = chat.state.link == Link.Ready && dash.session.accountScope == account &&
            container.dashboards.byId(dashboard) === dash && host.restart?.busy != true
        if (!ready()) {
            LaunchedEffect(chat) {
                chat.finishRestart(false)
                val message = if (host.restart?.busy == true) R.string.host_restart_running else R.string.command_unavailable
                android.widget.Toast.makeText(app, message, android.widget.Toast.LENGTH_LONG).show()
            }
            return
        }
        LaunchedEffect(host) { host.refresh() }
        RestartConfirmation(
            busy = host.status?.activeAgents ?: 0,
            dismiss = { chat.finishRestart(false) },
            confirm = {
                val confirmed = chat.restartFromDraft != null && ready()
                chat.finishRestart(confirmed)
                if (confirmed) host.restartGateway()
            },
        )
    }
}
