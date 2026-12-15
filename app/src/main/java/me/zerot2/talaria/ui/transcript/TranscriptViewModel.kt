package me.zerot2.talaria.ui.transcript

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.first
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.zerot2.talaria.chat.pendingConnection
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.cache.DiskCache
import me.zerot2.talaria.notify.SeenStore
import me.zerot2.talaria.chat.ApprovalRequest
import me.zerot2.talaria.chat.AssistantItem
import me.zerot2.talaria.chat.Reaction
import me.zerot2.talaria.chat.branchSeeds
import me.zerot2.talaria.chat.picked
import me.zerot2.talaria.chat.storedRowId
import me.zerot2.talaria.chat.HistoryChanged
import me.zerot2.talaria.chat.PromptTimelineEntry
import me.zerot2.talaria.chat.RewindInput
import me.zerot2.talaria.chat.rewindInput
import me.zerot2.talaria.chat.originalImageUrls
import me.zerot2.talaria.ui.restoredPicture
import me.zerot2.talaria.chat.string
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.chat.UnsentHostFile
import me.zerot2.talaria.chat.INLINE_ATTACHMENT_BYTES
import me.zerot2.talaria.chat.ChatConnection
import me.zerot2.talaria.chat.ClarifyRequest
import me.zerot2.talaria.chat.CommandCatalog
import me.zerot2.talaria.chat.CommandResult
import me.zerot2.talaria.chat.CompressOutcome
import me.zerot2.talaria.chat.ContextUsage
import me.zerot2.talaria.chat.carrying
import me.zerot2.talaria.chat.withModel
import me.zerot2.talaria.chat.Link
import me.zerot2.talaria.chat.LiveSnapshot
import me.zerot2.talaria.chat.MessageRow
import me.zerot2.talaria.integration.Incoming
import me.zerot2.talaria.chat.artifactsOf
import me.zerot2.talaria.chat.OutgoingFile
import me.zerot2.talaria.chat.pastedFileName
import me.zerot2.talaria.chat.pastedRun
import kotlin.random.Random
import me.zerot2.talaria.chat.PendingRequest
import me.zerot2.talaria.chat.SendMode
import me.zerot2.talaria.chat.splitAttachments
import me.zerot2.talaria.chat.SecretRequest
import me.zerot2.talaria.chat.UserItem
import me.zerot2.talaria.chat.SessionRow
import me.zerot2.talaria.chat.SettingsApi
import me.zerot2.talaria.chat.TodoList
import me.zerot2.talaria.chat.ToolItem
import me.zerot2.talaria.chat.TranscriptItem
import me.zerot2.talaria.chat.Unsent
import me.zerot2.talaria.chat.UnsentMessage
import me.zerot2.talaria.chat.UnsentPaste
import me.zerot2.talaria.chat.UnsentStore
import me.zerot2.talaria.chat.NEW_CHAT
import me.zerot2.talaria.chat.UnsentUnconfirmed
import me.zerot2.talaria.chat.UnconfirmedSend
import me.zerot2.talaria.chat.stopsInsideATurn
import me.zerot2.talaria.chat.UsageSnapshot
import me.zerot2.talaria.chat.buildTranscript
import me.zerot2.talaria.gateway.RpcException
import me.zerot2.talaria.ui.AttachmentPreparer
import me.zerot2.talaria.ui.FileTooLarge
import me.zerot2.talaria.ui.HostUploadNeedsVolume
import me.zerot2.talaria.ui.LargeFile
import me.zerot2.talaria.ops.HostUploads
import me.zerot2.talaria.ui.files.UploadTooLarge
import me.zerot2.talaria.ui.Picked
import me.zerot2.talaria.ui.PickedFile
import me.zerot2.talaria.ui.MediaLoader
import me.zerot2.talaria.ui.ModelPickerState
import me.zerot2.talaria.ui.PickedImage
import me.zerot2.talaria.ui.PendingModelPick
import okhttp3.OkHttpClient

internal class PromptUnavailable : Exception()
internal class QuotedReplyUnavailable : Exception()

data class TranscriptState(
    /** Stored messages followed by what the live connection has seen since. Oldest first. */
    val items: List<TranscriptItem> = emptyList(),
    /** False until the stored transcript has been read (at once for a new chat). */
    val loaded: Boolean = false,
    val loadingOlder: Boolean = false,
    /** Reading stored messages failed. [items] still holds what was read before. */
    val error: Throwable? = null,
    /** The chat's title, or empty while it has none. */
    val title: String = "",
    val link: Link = Link.Connecting,
    /** A reply is in progress. */
    val running: Boolean = false,
    /** A transient line from the agent, such as "waiting for model response…". */
    val status: String = "",
    val gatewayPreview: me.zerot2.talaria.chat.GatewayPreview? = null,
    /** What the agent is waiting for the user to answer, oldest first. */
    val pending: List<PendingRequest> = emptyList(),
    val answerSettling: Boolean = false,
    /** The last send, stop or answer failed. */
    val actionError: Throwable? = null,
    /** The model this chat uses; empty until the server has said. */
    val model: String = "",
    /** The thinking level: empty = the provider's default, `none` = off. */
    val reasoningEffort: String = "",
    /** The reply speed as a [me.zerot2.talaria.chat.REPLY_SPEEDS] word; empty until the server says. */
    val speed: String = "",
    /** The model picker, while it is open. */
    val picker: ModelPickerState? = null,
    /** What the chat has used, as the live session counts it; null until the server has said. */
    val usage: UsageSnapshot? = null,
    /** The last complete context reading, kept when the agent has no current reading. */
    val lastContextUsage: ContextUsage? = null,
    /** The agent's task list, when it keeps one. */
    val todos: TodoList? = null,
    /** The chat is being compressed: busy, but there is nothing to stop. */
    val compressing: Boolean = false,
    /** The usage sheet, while it is open. */
    val usageSheet: UsageSheetState? = null,
    /** What slash commands printed, oldest first. Not part of the conversation; gone when the chat is left. */
    val commandOutputs: List<CommandOutput> = emptyList(),
    /** A slash command is being run, or a branch is being made. */
    val commandRunning: Boolean = false,
    /** One line a command wanted shown in passing. */
    val notice: String = "",
    /** The stored id of a branch that was just made and is to be opened; null otherwise. */
    val branched: String? = null,
    /** "Files in this chat", while its sheet is open. */
    val artifacts: ArtifactsState? = null,
    /** The stored row to scroll to, once: asked for from the list of the chat's files. */
    val reveal: Long? = null,
    /** The exact message targeted from history, once it has been loaded. */
    val historyTarget: String? = null,
    val readingTarget: Boolean = false,
    /** Words a link asked to have sent: shown to the user, who sends them, changes them, or does neither. */
    val confirmSend: String? = null,
    /** Messages held in the app until the running reply ends, oldest first. Nothing of them was sent. */
    val waiting: List<WaitingMessage> = emptyList(),
    /**
     * The waiting messages do not go out by themselves: they came back from an earlier run of the
     * app, or the oldest could not be sent. They stay until sent by hand.
     */
    val waitingHeld: Boolean = false,
    val readFailed: Boolean = false,
    val readId: String? = null,
    /**
     * The same for messages the server holds in its own queue: it keeps them until told to go on.
     * This app never asks for the hold; another client's stop can.
     */
    val queueHeld: Boolean = false,
    /** Replies the server lost to a restart; while there are any, it starts nothing that is sent. */
    val lostTurns: Int = 0,
    /** Find in chat, while it is open. */
    val find: FindState? = null,
    /** The whole chat is being read, to be shared. */
    val exporting: Boolean = false,
    /** The whole chat, read and ready to be made into a document; null otherwise. */
    val export: WholeChat? = null,
) {
    val composerPaused get() = pending.isNotEmpty() || answerSettling

    // A confirmation is valid only for the same question in the same chat.
    fun canStop(confirming: String? = null): Boolean =
        running && !compressing && link == Link.Ready && !answerSettling && pending.firstOrNull()?.id == confirming

    /**
     * Whether the user can put a reaction on [item] now. A stored message can always take one;
     * of the messages seen live only the newest reply can, once it is complete, because the
     * server can be told "the newest reply" but not "this unsaved message".
     */
    fun canReact(item: TranscriptItem): Boolean {
        if (link != Link.Ready || item !is AssistantItem) return false
        if (storedRowId(item.key) != null) return true
        return !running && item.key == items.lastOrNull { it is AssistantItem }?.key
    }
}

/**
 * A message written while a reply was running, kept in the app until that reply ends. Until
 * then it can be changed or dropped; the server knows nothing of it. Its text is written down
 * and outlives the app's process; its pictures and files do not. It is handed to the server's
 * own queue when the chat is left while the reply runs.
 */
class WaitingMessage(
    val key: String,
    val text: String,
    val images: List<PickedImage> = emptyList(),
    val files: List<PickedFile> = emptyList(),
    /** What the chat shows for it when [text] is not what the user typed (a command that stands for a message). */
    val shownAs: String? = null,
    /** Pictures and files it carried before the app was ended, which were not kept. */
    val lostAttachments: Int = 0,
)

/**
 * Find in chat. Which messages match is worked out from what is shown ([me.zerot2.talaria.chat.findInChat]),
 * so it follows the chat as older messages are read and new ones arrive.
 */
data class FindState(
    val query: String = "",
    /** The key of the match being shown; null for the newest one. */
    val current: String? = null,
    /** Older messages are still being read, so there may be more matches to come. */
    val reading: Boolean = false,
    /** The chat could not be read to its beginning: the matches are those of the part that was. */
    val partial: Boolean = false,
    val focusField: Boolean = true,
)

/** A chat read from its beginning, as far as that was possible. */
class WholeChat(
    val title: String,
    val items: List<TranscriptItem>,
    /** The beginning is missing: reading it failed, or the chat is longer than is read in one go. */
    val partial: Boolean,
)

/** The chat has no message at the chosen place that a branch could start from. */
class NothingToBranch : Exception()

/** What a slash command printed. */
data class CommandOutput(
    val key: String,
    /** The command as typed. */
    val command: String,
    val text: String,
    val warning: String = "",
    /** The command is one this app does not run; [text] is empty and the screen says why. */
    val notHere: Boolean = false,
)

/** The usage sheet: what the chat used, and the way to compress it. */
data class UsageSheetState(
    /** The chat's durable record, the only place cost is kept. */
    val stored: SessionRow? = null,
    val loading: Boolean = true,
    val error: Throwable? = null,
    val compressing: Boolean = false,
    val outcome: CompressOutcome? = null,
)

/**
 * One chat: its stored messages, read newest page first and extended backwards on demand, with
 * the live connection laid over them.
 *
 * @param sessionId the chat's stored id, or null for a chat that does not exist yet
 */
/** How long a reply being written is left alone between two showings of it: some thirty showings a second. */
private const val STREAM_PAUSE_MILLIS = 33L

class TranscriptViewModel(
    private val api: ChatApi,
    private val settings: SettingsApi,
    session: Session,
    socketHttp: OkHttpClient,
    sessionId: String?,
    title: String,
    private val attachments: AttachmentPreparer? = null,
    internal val media: MediaLoader? = null,
    private val cache: DiskCache? = null,
    private val scope: String = "",
    private val seen: SeenStore? = null,
    /**
     * The Hermes profile the chat belongs to whatever profile is in use, or null for a chat of
     * the profile in use. Set for a bot's own chat, which is also always shown under the bot's
     * name ([title]) rather than the title its session carries.
     */
    val profile: String? = null,
    /** Where the message being written and the waiting ones are kept between visits; null keeps nothing. */
    private val unsent: UnsentStore? = null,
    initialCwd: String? = null,
    private val pinnedProfile: String? = null,
    /** Where large files go on the host and whether to ask first; null asks every time and uses the default folder. */
    private val preferences: me.zerot2.talaria.Preferences? = null,
    /** Whether the connection is paid for by the megabyte: a large upload then always asks. */
    private val metered: () -> Boolean = { false },
) : ViewModel() {
    private var shown by mutableStateOf(TranscriptState(title = title, loaded = sessionId == null))
    var state: TranscriptState
        get() = shown
        private set(value) {
            val waitingChanged = value.waiting !== shown.waiting
            shown = value
            if (waitingChanged) keepUnsent()
        }

    var environmentName by mutableStateOf<String?>(null)

    private var typed by mutableStateOf("")

    /** Backs [hostFiles]; declared early, as what is written down reads it from the start. */
    private var onHost by mutableStateOf<List<HostUploads.Uploaded>>(emptyList())

    /** What the user is typing. */
    var draft: String
        get() = typed
        set(value) {
            typed = value
            keepUnsent()
        }

    /** The slash commands this chat offers; null until read, which happens when a `/` is first typed. */
    var commands by mutableStateOf<CommandCatalog?>(null)
        private set
    private var commandsAsked = false
    private var outputs = 0

    /** Reads the slash commands once. Called when the message being written starts with `/`. */
    fun loadCommands() {
        if (commandsAsked || state.link != Link.Ready) return
        commandsAsked = true
        viewModelScope.launch {
            try {
                commands = connection.catalog()
            } catch (_: HermesException) {
                commandsAsked = false
            } catch (_: RpcException) {
                // Without the list a command can still be typed and run.
            }
        }
    }

    /** Pictures picked for the next message. */
    var picked by mutableStateOf<List<PickedImage>>(emptyList())
        private set

    private var chosenFiles by mutableStateOf<List<PickedFile>>(emptyList())

    /** Other files picked for the next message. */
    var pickedFiles: List<PickedFile>
        get() = chosenFiles
        private set(value) {
            chosenFiles = value
            keepUnsent()
        }

    /** Replaced by the id the server resolves it to (the newest segment of a compressed chat). */
    private var sessionId = sessionId

    /** The id the chat was opened with: what the cache entry is filed under. */
    private val initialId = sessionId
    private val rows = HashMap<Long, MessageRow>()
    private var hasOlder = sessionId != null
    private var stored: List<TranscriptItem> = emptyList()
    private var live = LiveSnapshot()

    /**
     * One [rebuild] at a time: an older page and a re-read of the newest can come in together, and
     * the one whose rows were taken first must not be the one that finishes last and is shown.
     */
    private val rebuilding = Mutex()
    private var answerGuard: Job? = null
    private var loading: Job? = null
    private var openingHistoryTarget: Job? = null
    private var readingTimeline: Job? = null
    internal var timeline by mutableStateOf<PromptTimelineState?>(null)
        private set
    private val visiblePinTargets = mutableMapOf<String, String>()
    private val waitingReplyPins = mutableListOf<WaitingReplyPin>()
    private var refreshingUsage: Job? = null
    private var contextCacheId: String? = null

    internal val pinAccount = session.accountScope
    internal val pinOrigin get() = initialId
    internal val watchProfile: String = pinnedProfile ?: profile ?: session.profile.orEmpty()

    private val connection =
        ChatConnection(
            session, socketHttp, sessionId,
            initialCwd = initialCwd, reload = ::reloadForConnection, profile = { watchProfile.ifEmpty { null } }, reacted = ::reactedElsewhere,
            storeChanged = ::onStoreChanged,
            newestRow = { rows.keys.maxOrNull() ?: 0 },
            // A send the server never answered is settled by whether the transcript, read again, has it.
            sentSince = ::sentSince,
            cutShort = { stopsInsideATurn(rows.values) },
            awaiting = { sent ->
                unconfirmed = sent?.let { UnsentUnconfirmed(leaving(it), it.prompt, it.submission, it.after, it.chat) }
                keepUnsent()
            },
        )

    internal fun setStartFolder(folder: String?) {
        if (storedId == null) connection.startFolder = folder
    }

    private fun sentSince(row: Long, text: String): Boolean =
        stored.any { it is UserItem && it.text.trim() == text && (storedRowId(it.key) ?: 0) > row }

    internal val dashboardTerminal = me.zerot2.talaria.management.DashboardTerminal(session, socketHttp, watchProfile.ifEmpty { null })
    internal fun bindSurfaces(surfaces: ChatSurfaces?, onReveal: ((String) -> Unit)? = null) {
        connection.windowRequest = surfaces?.let { it::request }
        connection.revealPane = onReveal
    }

    /** Reactions that are newer than the stored rows held, by item key. Laid over the items. */
    private val reactions = HashMap<String, List<Reaction>>()

    /** The stored row behind a live item, where reacting to it has told. */
    private val liveRows = HashMap<String, Long>()
    private var connecting: Job? = null
    private var storeChangeRead: Job? = null
    private var storeChangePending = false
    private var active = false
    private var reportingActivity: Job? = null
    private var lastInput = System.nanoTime()

    internal fun noteInput() { lastInput = System.nanoTime() }
    private var waitingKeys = 0

    /** A waiting message is on its way to the server. */
    private var draining = false

    /** What was written here before has been read: only then is anything written down again. */
    private var restored = unsent == null

    /** The message on its way to the server, as it would be kept: its pastes are not in what the connection is given. */
    private var outgoing: UnsentMessage? = null

    /** A message that left and was not answered, until the connection has settled it. */
    private var unconfirmed: UnsentUnconfirmed? = null

    /** The same from the last time the chat was open, until the transcript read again has settled it. */
    private var leftover: UnsentUnconfirmed? = null

    /** The transcript was read from the server, at least once. */
    private val firstRead = CompletableDeferred<Unit>()

    private fun leaving(sent: UnconfirmedSend): UnsentMessage =
        outgoing?.takeIf { it.text == sent.text } ?: UnsentMessage(sent.text, sent.shownAs)

    private val draftKey = initialCwd?.let { "$NEW_CHAT:$it" } ?: NEW_CHAT

    /** Reads what was written in this chat and not sent, last time. */
    private val restoring: Job = viewModelScope.launch {
        val store = unsent ?: return@launch
        val kept = store.read(scope, initialId ?: draftKey)
        restored = true
        kept?.unconfirmed?.let {
            leftover = it
            viewModelScope.launch { settleLeftover(it) }
        }
        if (kept == null) {
            // Something was typed in the moment the read took.
            keepUnsent()
            return@launch
        }
        // Waiting messages come back held: the reply they waited for is long over, and sending
        // them by themselves, some time later, is not what the user saw happen.
        val back = kept.waiting.filterNot { it.isEmpty }.map { message ->
            WaitingMessage(
                nextWaitingKey(), message.text,
                files = message.pastes.map { pastedFile(it.name, it.text) },
                shownAs = message.shownAs, lostAttachments = message.lost,
            )
        }
        if (back.isNotEmpty()) shown = shown.copy(waiting = back + shown.waiting, waitingHeld = true)
        chosenFiles = (kept.pastes.map { pastedFile(it.name, it.text) } + chosenFiles).take(MAX_FILES)
        typed = if (typed.isBlank()) kept.draft else "${kept.draft.trimEnd()}\n$typed"
        val keptOnHost = kept.hostFiles.map { HostUploads.Uploaded(it.name, it.hostPath, it.agentPath) }
        onHost = keptOnHost + onHost.filterNot { it in keptOnHost }
        keepUnsent()
    }

    /**
     * Writes down the message being written and the waiting ones, under every id the chat may be
     * opened with. Called whenever either changes; the store does the work elsewhere.
     */
    private fun keepUnsent() {
        val store = unsent ?: return
        if (!restored) return
        val now = Unsent(
            draft = if (environmentCommand(typed) == null) typed else "",
            pastes = chosenFiles.mapNotNull(::pasteOf),
            waiting = shown.waiting.map { message ->
                UnsentMessage(
                    text = message.text,
                    shownAs = message.shownAs,
                    pastes = message.files.mapNotNull(::pasteOf),
                    lost = message.lostAttachments + message.images.size + message.files.count { it.pastedText == null },
                )
            },
            hostFiles = onHost.map { UnsentHostFile(it.name, it.hostPath, it.agentPath) },
            // One found under "a new chat" belongs to another chat than the one begun here.
            unconfirmed = unconfirmed ?: leftover.takeIf { initialId != null },
        )
        val ids = setOfNotNull(initialId, connection.storedId).ifEmpty { setOf(draftKey) }
        // A chat that did not exist when it was opened has one now: what was kept for "a new chat" was this.
        // All but a message that may never have reached the server: if it was the chat's first, the
        // chat is not there to be opened, and a new chat is where its words can come back.
        val unsettled = Unsent(unconfirmed = unconfirmed ?: leftover)
        if (initialId == null && draftKey !in ids) store.keep(scope, draftKey, unsettled)
        for (id in ids) store.keep(scope, id, if (id == draftKey) now.copy(unconfirmed = unsettled.unconfirmed) else now)
    }

    /**
     * Settles a message that left the last time the chat was open and was never answered, the way
     * the connection would have: Hermes has it if the transcript has a message of the user's with
     * its words after the newest row held back then. If not, the words come back to be sent again.
     */
    private suspend fun settleLeftover(sent: UnsentUnconfirmed) {
        val words = splitAttachments(sent.prompt).text.trim()
        val taken = if (initialId == null) {
            // Kept for "a new chat" because its own chat may not exist. Where that chat does exist,
            // the copy kept under its id is settled when it is opened, against its transcript.
            try {
                api.messages(sent.chat, offset = 0)
                true
            } catch (e: HermesException) {
                // Not known either way: asked again the next time.
                if ((e as? HermesException.Server)?.status != 404) return
                // The chat was never stored, so its first message never arrived, and nobody will open it.
                unsent?.keep(scope, sent.chat, Unsent())
                false
            }
        } else {
            firstRead.await()
            // A long turn can have written more than the page that was read.
            var pages = 0
            while (!sentSince(sent.after, words) && hasOlder && (rows.keys.minOrNull() ?: 0) > sent.after && pages++ < MAX_SETTLING_PAGES) {
                val before = rows.size
                loadOlder()
                loading?.join()
                if (state.error != null || rows.size <= before) break
            }
            sentSince(sent.after, words)
        }
        if (leftover !== sent) return
        leftover = null
        if (!taken) {
            chosenFiles = (sent.message.pastes.map { pastedFile(it.name, it.text) } + chosenFiles).take(MAX_FILES)
            typed = if (typed.isBlank()) sent.message.text else "${sent.message.text.trimEnd()}\n$typed"
            connection.sendAgainAs(sent.prompt, sent.submission)
        }
        keepUnsent()
    }

    private fun pasteOf(file: PickedFile): UnsentPaste? = file.pastedText?.let { UnsentPaste(file.name, it) }

    init {
        viewModelScope.launch {
            connection.state.collect { update ->
                val replyEnded = live.running && !update.live.running && update.link == Link.Ready
                if (replyEnded && state.link == Link.Ready) storeChangePending = true
                val usageChanged = live.usage != update.live.usage
                // Hold the stop target through the RPC and a second tap after the final card
                // disappears. Reconnecting or receiving another prompt restarts the grace period.
                val released = state.pending.isNotEmpty() && update.live.pending.isEmpty()
                val settling = update.live.pending.isEmpty() && (released || state.answerSettling)
                if (released || update.live.pending.isNotEmpty() || update.link != Link.Ready) {
                    answerGuard?.cancel()
                    answerGuard = null
                }
                if (settling && update.link == Link.Ready && answerGuard == null) {
                    answerGuard = launch {
                        delay(500)
                        state = state.copy(answerSettling = false)
                        answerGuard = null
                    }
                }
                live = update.live
                if (usageChanged) updateUsage(live.usage)
                state = state.copy(
                    items = merged(),
                    link = update.link,
                    running = update.live.running,
                    status = update.live.status,
                    gatewayPreview = update.live.preview,
                    pending = update.live.pending,
                    answerSettling = settling,
                    queueHeld = update.live.queueHeld,
                    lostTurns = update.live.lost.size,
                    title = if (profile != null) state.title else update.live.title ?: state.title,
                    model = update.live.model,
                    reasoningEffort = update.live.reasoningEffort,
                    speed = update.live.speed,
                    todos = update.live.todos,
                    compressing = update.live.compressing,
                    picker = state.picker?.let {
                        it.copy(
                            provider = update.live.provider.ifEmpty { it.provider },
                            model = update.live.model.ifEmpty { it.model },
                        )
                    },
                )
                settleReplyPins()
                if (replyEnded) markSeen()
                readPendingStoreChange()
                // A reply arrives in far more pieces than the eye can follow, and each one lays the
                // conversation out again. While one is being written, the pieces that come within
                // this pause are taken together with the next: the flow keeps only the latest.
                if (update.live.running) delay(STREAM_PAUSE_MILLIS)
                sendWaiting()
            }
        }
        if (initialId != null) {
            viewModelScope.launch {
                val context = cache?.read(scope, "context:$initialId", ContextUsage.serializer())
                if (context != null && state.lastContextUsage == null) {
                    state = state.copy(lastContextUsage = context)
                }
            }
            viewModelScope.launch {
                // What this chat looked like last time, until the server answers.
                val remembered = cache?.read(scope, "chat:$sessionId", ListSerializer(MessageRow.serializer()))
                if (remembered != null && rows.isEmpty()) {
                    val items = withContext(Dispatchers.Default) { buildTranscript(remembered) }
                    if (rows.isEmpty()) {
                        stored = items
                        state = state.copy(items = merged(), loaded = true)
                    }
                }
            }
        }
        loadOlder()
    }

    private fun updateUsage(usage: UsageSnapshot?) {
        val context = usage?.context
        val id = storedId
        if (context != null && (context != state.lastContextUsage || id != contextCacheId)) {
            for (key in setOfNotNull(initialId, id)) {
                cache?.keep(scope, "context:$key", ContextUsage.serializer(), context)
            }
            contextCacheId = id
        }
        state = state.copy(usage = usage, lastContextUsage = context ?: state.lastContextUsage)
    }

    /** The chat's stored id once it has one: what a notification about it must name. */
    val storedId: String? get() = connection.storedId ?: sessionId

    internal fun retryNow() = connection.retryNow()

    /** The screen is visible ([visible]) or not: the live connection is kept only while it is. */
    fun setActive(visible: Boolean) {
        active = visible
        if (!visible) {
            storeChangeRead?.cancel()
            storeChangePending = false
        }
        reportingActivity?.cancel()
        if (visible) noteInput()
        reportingActivity = viewModelScope.launch {
            if (visible) {
                while (active) {
                    connection.reportActivity((System.nanoTime() - lastInput).coerceAtLeast(0L) / 1_000_000_000.0, true)
                    kotlinx.coroutines.delay(20_000)
                }
            } else connection.reportActivity(0.0, false)
        }
        if (!visible) {
            // What waits for a running reply would wait for the user to come back: the server's
            // own queue takes it over, where it can no longer be changed.
            val handOver = if (state.running && !state.waitingHeld && state.link == Link.Ready) state.waiting else emptyList()
            if (handOver.isEmpty()) {
                connecting?.cancel()
                connecting = null
            } else {
                viewModelScope.launch {
                    try {
                        for (message in handOver) {
                            connection.send(message.text, message.images.map { it.outgoing }, message.files.map { it.outgoing }, SendMode.Queue, message.shownAs)
                            state = state.copy(waiting = state.waiting.filterNot { it.key == message.key })
                        }
                    } catch (_: HermesException) {
                        // Still waiting here, for when the chat is opened again.
                    } catch (_: RpcException) {
                    } finally {
                        if (!active) {
                            connecting?.cancel()
                            connecting = null
                        }
                    }
                }
            }
        } else {
            markSeen()
            connectWhenLoaded()
        }
    }

    /** The chat is on screen: the background check need not announce what it holds so far. */
    private var markingRead: Job? = null
    private var lastRead: Pair<String, Long>? = null
    internal val serverQueue get() = connection.hasServerQueue

    internal fun retryRead() = markSeen(force = true)

    private fun markSeen(force: Boolean = false) {
        val id = storedId ?: return
        val store = seen ?: return
        if (!active || !firstRead.isCompleted || state.items.isEmpty()) return
        val cursor = id to (rows.keys.maxOrNull() ?: return)
        if (markingRead?.isActive == true || !force && (cursor == lastRead || state.readFailed)) return
        markingRead = viewModelScope.launch {
            try {
                val row = api.row(id) ?: return@launch
                if (!active || storedId != id) return@launch
                if (row.unread || row.lastReadAt == null) api.markRead(id)
                store.sawChat(scope, id)
                lastRead = cursor
                state = state.copy(readFailed = false, readId = id)
            } catch (_: HermesException) {
                state = state.copy(readFailed = true)
            }
        }
        markingRead?.invokeOnCompletion { error ->
            if (error == null && cursor == lastRead && cursor.second != rows.keys.maxOrNull()) markSeen()
        }
    }

    /** Reads the next older page: the newest one on first call. Also the retry after a failure. */
    fun loadOlder() = loadOlder(whileWanted = null)

    private fun loadOlder(whileWanted: (() -> Boolean)?) {
        if (sessionId == null) return
        if (loading?.isActive == true || !hasOlder) return
        state = state.copy(loadingOlder = state.loaded, error = null)
        loading = viewModelScope.launch {
            val initialPage = rows.isEmpty()
            var pages = 0
            var error: HermesException? = null
            try {
                do {
                    val id = sessionId ?: break
                    // The rows held are always the newest ones, so their count is where older ones start.
                    val previous = rows.size
                    val page = api.messages(id, offset = previous)
                    if (page.sessionId.isNotEmpty()) sessionId = page.sessionId
                    // Pages can overlap when messages arrive between reads; the row id settles it.
                    page.messages.forEach { rows[it.id] = it }
                    hasOlder = page.messages.size >= ChatApi.MESSAGE_PAGE_SIZE
                    pages++
                    if (rows.size <= previous) break
                } while (hasOlder && pages < MAX_WHOLE_PAGES && whileWanted?.invoke() == true)
            } catch (e: HermesException) {
                error = e
            }
            if (pages > 0) {
                rebuild(rememberPage = initialPage)
                firstRead.complete(Unit)
                state = state.copy(items = merged(), loaded = true)
                markSeen()
            }
            state = state.copy(error = error, loadingOlder = false)
            connectWhenLoaded()
        }
    }

    /** Adds pictures the user picked (content URIs) to the next message. Unreadable ones are left out. */
    fun addImages(uris: List<String>) {
        val preparer = attachments ?: return
        viewModelScope.launch {
            val prepared = uris.mapNotNull { preparer.prepare(it) }
            picked = (picked + prepared).take(MAX_IMAGES)
        }
    }

    fun removeImage(image: PickedImage) {
        picked = picked - image
    }

    /**
     * Adds files of any kind the user picked (content URIs) to the next message. Pictures among
     * them join the pictures; unreadable ones are left out; one that is too large is reported.
     */
    fun addFiles(uris: List<String>): Job? {
        val preparer = attachments ?: return null
        if (uris.isEmpty()) return null
        fileImports++
        val job = viewModelScope.launch {
            val limit = attachmentLimit()
            val large = mutableListOf<LargeFile>()
            for (uri in uris.take(MAX_FILES + MAX_IMAGES)) {
                when (val result = preparer.prepareDocument(uri, limit)) {
                    is Picked.Picture -> if (picked.size < MAX_IMAGES) picked = picked + result.image
                        else state = state.copy(actionError = AttachmentSlotsFull())
                    is Picked.Document -> if (pickedFiles.size < MAX_FILES) pickedFiles = pickedFiles + result.file
                        else state = state.copy(actionError = AttachmentSlotsFull())
                    is Picked.TooLarge -> result.source?.let { large += it }
                        ?: run { state = state.copy(actionError = FileTooLarge(result.name, limit)) }
                    Picked.Unreadable -> state = state.copy(actionError = AttachmentUnreadable())
                }
            }
            if (large.isNotEmpty()) offerHostUpload(large, limit)
        }
        job.invokeOnCompletion { viewModelScope.launch { fileImports-- } }
        return job
    }

    private var fileImports by mutableIntStateOf(0)
    internal val importingFiles: Boolean get() = fileImports > 0 || hostUpload != null

    /** Asked before a file too large for a message is sent to the host: where it goes and how large it is. */
    internal class HostUploadAsk(val file: LargeFile, val limit: Int, val plan: HostUploads.Plan.Ready) {
        /** The folder as the user knows it, on the host. */
        val folder: String get() = plan.hostFolder
    }

    /** A file being sent to the host. [size] is -1 when unknown. */
    internal class HostUploadProgress(val name: String, val sent: Long, val size: Long)

    internal var hostUploadAsk by mutableStateOf<HostUploadAsk?>(null)
        private set
    internal var hostUpload by mutableStateOf<HostUploadProgress?>(null)
        private set

    /** Files already on the host that go with the next message: it names each, for the agent to read there. */
    internal var hostFiles: List<HostUploads.Uploaded>
        get() = onHost
        private set(value) {
            onHost = value
            keepUnsent()
        }
    private val hostUploadQueue = ArrayDeque<HostUploadAsk>()
    private var hostUploadJob: Job? = null
    private val hostUploads by lazy { api.hostUploads() }
    private val uploadAccount = session.accountScope

    /** Files too large for a message: each goes to the host, after the user agrees unless they chose not to be asked. */
    private suspend fun offerHostUpload(large: List<LargeFile>, limit: Int) {
        val preparer = attachments ?: return
        val plan = try {
            hostUploads.plan(preferences?.hostUploadFolder(uploadAccount))
        } catch (_: HermesException) {
            HostUploads.Plan.Unsupported
        }
        val folder = when (plan) {
            is HostUploads.Plan.Ready -> plan
            // In Docker the agent sees only what is mounted: say what would make it work.
            HostUploads.Plan.NeedsVolume -> {
                state = state.copy(actionError = HostUploadNeedsVolume(large.first().name, limit))
                return
            }
            // The agent could not read it there: what is left is to say the file is too large.
            HostUploads.Plan.Unsupported -> {
                state = state.copy(actionError = FileTooLarge(large.first().name, limit))
                return
            }
        }
        for (file in large) {
            if (file.size > me.zerot2.talaria.ops.MAX_UPLOAD_BYTES) {
                state = state.copy(actionError = UploadTooLarge(file.name))
                continue
            }
            preparer.hold(file.uri)
            hostUploadQueue.addLast(HostUploadAsk(file, limit, folder))
        }
        nextHostUpload()
    }

    /** Whether the next file waits for a yes: when the user asked to be asked, and always on a metered connection. */
    private fun asksBeforeUpload(): Boolean = preferences?.askBeforeHostUpload != false || metered()

    private fun nextHostUpload() {
        if (hostUploadAsk != null || hostUploadJob?.isActive == true) return
        val next = hostUploadQueue.removeFirstOrNull() ?: return
        if (asksBeforeUpload()) hostUploadAsk = next else startHostUpload(next)
    }

    /**
     * The user's answer to "send this file to the host?".
     *
     * @param dontAskAgain the next files go without asking, except on a metered connection
     */
    internal fun answerHostUpload(send: Boolean, dontAskAgain: Boolean = false) {
        val asked = hostUploadAsk ?: return
        hostUploadAsk = null
        if (send && dontAskAgain) preferences?.chooseAskBeforeHostUpload(false)
        if (send) {
            startHostUpload(asked)
        } else {
            attachments?.release(asked.file.uri)
            nextHostUpload()
        }
    }

    private fun startHostUpload(asked: HostUploadAsk) {
        val preparer = attachments ?: return
        val file = asked.file
        state = state.copy(actionError = null)
        hostUpload = HostUploadProgress(file.name, 0, file.size)
        hostUploadJob = viewModelScope.launch {
            try {
                val sent = hostUploads.upload(asked.plan, file.name, file.mime, file.size, open = { preparer.open(file.uri) }) { bytes ->
                    hostUpload = HostUploadProgress(file.name, bytes, file.size)
                }
                hostFiles = hostFiles + sent
            } catch (_: me.zerot2.talaria.net.TransferSizeExceeded) {
                state = state.copy(actionError = UploadTooLarge(file.name))
            } catch (e: HermesException.Server) {
                state = state.copy(actionError = if (e.status == 413) UploadTooLarge(file.name) else e)
            } catch (e: HermesException) {
                state = state.copy(actionError = e)
            } finally {
                preparer.release(file.uri)
                hostUpload = null
                hostUploadJob = null
                nextHostUpload()
            }
        }
    }

    /** Leaves [file] out of the message, and takes it off the host: nothing was said of it yet. */
    internal fun removeHostFile(file: HostUploads.Uploaded) {
        hostFiles = hostFiles - file
        viewModelScope.launch {
            try {
                hostUploads.discard(file)
            } catch (_: HermesException) {
                // Still there: Settings opens the folder, to clean it up by hand.
            }
        }
    }

    /** Stops the file being sent to the host, and drops those still waiting. The host keeps nothing of it. */
    internal fun cancelHostUpload() {
        val preparer = attachments
        for (waiting in hostUploadQueue) preparer?.release(waiting.file.uri)
        hostUploadQueue.clear()
        hostUploadJob?.cancel()
    }

    private var knownAttachmentLimit: Int? = null
    private suspend fun attachmentLimit(): Int = knownAttachmentLimit ?: try {
        kotlinx.coroutines.withTimeoutOrNull(3000) {
            api.attachmentLimit(watchProfile.ifEmpty { null }).also { knownAttachmentLimit = it }
        } ?: INLINE_ATTACHMENT_BYTES
    } catch (_: HermesException) {
        INLINE_ATTACHMENT_BYTES
    }

    internal var preparingVideo by mutableStateOf(false)
        private set

    internal val canRecordVideo: Boolean get() = !preparingVideo && pickedFiles.size < MAX_FILES

    internal fun addRecording(context: android.content.Context, source: android.net.Uri?, capture: java.io.File) {
        val preparer = attachments
        if (source == null || preparer == null || !canRecordVideo) {
            capture.delete()
            if (source != null && !canRecordVideo) state = state.copy(actionError = RecordingSlotsFull())
            return
        }
        preparingVideo = true
        state = state.copy(actionError = null)
        viewModelScope.launch {
            try {
                val limit = attachmentLimit()
                when (val result = prepareRecording(context, preparer, source, capture, limit)) {
                    is Picked.Document -> {
                        if (pickedFiles.size < MAX_FILES) pickedFiles = pickedFiles + result.file
                        else state = state.copy(actionError = RecordingSlotsFull())
                    }
                    is Picked.TooLarge -> state = state.copy(actionError = FileTooLarge(result.name, limit))
                    else -> state = state.copy(actionError = RecordingUnreadable())
                }
            } finally {
                capture.delete()
                preparingVideo = false
            }
        }
    }

    internal fun recordingUnavailable() {
        state = state.copy(actionError = RecordingUnreadable())
    }

    fun removeFile(file: PickedFile) {
        pickedFiles = pickedFiles - file
    }

    /**
     * Takes what arrived from outside (a share, a link) into the message being written. Nothing
     * is sent: at most the user is asked whether to.
     */
    fun accept(incoming: Incoming) {
        viewModelScope.launch {
            // After what was left unsent here is back in the field, so that it is added to and not replaced.
            restoring.join()
            if (incoming.text.isNotEmpty()) draft = if (draft.isBlank()) incoming.text else "${draft.trimEnd()}\n${incoming.text}"
            picked = (picked + incoming.images).take(MAX_IMAGES)
            pickedFiles = (pickedFiles + incoming.files).take(MAX_FILES)
            if (incoming.confirmSend && incoming.text.isNotBlank() && draft == incoming.text) state = state.copy(confirmSend = incoming.text)
        }
    }

    /** The user's answer to "send these words?": [send] them as they are, or leave them in the field. */
    fun answerConfirmSend(send: Boolean) {
        state = state.copy(confirmSend = null)
        if (send) send()
    }

    /**
     * The message field changed. A long text pasted in one go is taken out of the message and
     * attached as a file instead, as other Hermes clients do it.
     */
    fun onDraftChange(text: String) {
        noteInput()
        val pasted = if (environmentCommand(text) != null) null else pastedRun(draft, text)
        if (pasted == null || pickedFiles.size >= MAX_FILES) {
            draft = text
            return
        }
        draft = pasted.rest
        pickedFiles = pickedFiles + pastedFile(pastedFileName(System.currentTimeMillis(), Random.nextInt()), pasted.text)
    }

    private fun pastedFile(name: String, text: String) = PickedFile(OutgoingFile(name, "text/plain", text.toByteArray()), pastedText = text)

    /** Changes the text of a paste that is waiting to be sent as a file. */
    fun editPaste(file: PickedFile, text: String) {
        pickedFiles = if (text.isBlank()) pickedFiles - file else pickedFiles.map { if (it === file) pastedFile(file.name, text) else it }
    }

    /** Turns a paste back into ordinary text of the message. */
    fun putBackPaste(file: PickedFile) {
        val text = file.pastedText ?: return
        pickedFiles = pickedFiles - file
        draft = if (draft.isBlank()) text else "${draft.trimEnd()}\n$text"
    }

    /** @param mode what to do with it when a reply is running; ignored otherwise */
    fun send(mode: SendMode = SendMode.Auto) {
        if (state.composerPaused || preparingVideo || importingFiles || state.commandRunning) return
        val typed = draft.trim()
        environmentCommand(typed)?.let {
            draft = ""
            environmentName = it
            return
        }
        val sending = picked
        val sendingFiles = pickedFiles
        val onHost = hostFiles
        if ((typed.isEmpty() && sending.isEmpty() && sendingFiles.isEmpty() && onHost.isEmpty()) || state.link != Link.Ready) return
        // A message that starts with a slash and carries nothing else is a command.
        if (typed.startsWith("/") && typed.length > 1 && !typed.startsWith("//") && sending.isEmpty() && sendingFiles.isEmpty() && onHost.isEmpty()) {
            draft = ""
            runCommand(typed)
            return
        }
        // Files on the host go as their paths, under what was typed: the agent reads them there.
        val text = (listOf(typed) + onHost.map { HostUploads.mention(it.agentPath) }).filter { it.isNotEmpty() }.joinToString("\n")
        draft = ""
        picked = emptyList()
        pickedFiles = emptyList()
        hostFiles = emptyList()
        if (mode == SendMode.Queue && state.running) {
            hold(WaitingMessage(nextWaitingKey(), text, sending, sendingFiles))
            return
        }
        act(
            onFailure = {
                if (draft.isEmpty()) draft = typed
                if (picked.isEmpty()) picked = sending
                if (pickedFiles.isEmpty()) pickedFiles = sendingFiles
                if (hostFiles.isEmpty()) hostFiles = onHost
            },
        ) {
            outgoing = UnsentMessage(
                text, pastes = sendingFiles.mapNotNull(::pasteOf),
                lost = sending.size + sendingFiles.count { it.pastedText == null },
            )
            connection.send(text, sending.map { it.outgoing }, sendingFiles.map { it.outgoing }, mode) { outgoing, path ->
                // The message will show the picture from its server path: no need to read it back.
                sending.firstOrNull { it.outgoing === outgoing }?.let { media?.remember(path, it.bitmap, storedId) }
            }
        }
    }

    /**
     * Runs a slash command. A few are this app's own business; a few only make sense in a
     * terminal; the rest go to the server, which answers with text to show, a message to send
     * in the command's place, or text to put back into the field.
     */
    private fun runCommand(line: String) {
        commands?.retirementNotice(line.substringBefore(' '))?.let { notice ->
            addOutput(CommandOutput(nextOutputKey(), line, notice))
            return
        }
        val name = (commands?.canonical(line.substringBefore(' ')) ?: line.substringBefore(' ').lowercase())
        val argument = line.substringAfter(' ', "").trim()
        when {
            name == "/stop" -> stop()
            name == "/model" && argument.isEmpty() -> openModelPicker()
            name == "/compress" || name == "/compact" -> {
                openUsage()
                compress(argument)
            }
            (name == "/queue" || name == "/q") && argument.isNotEmpty() ->
                if (state.running) hold(WaitingMessage(nextWaitingKey(), argument)) else sendText(argument, SendMode.Auto)
            name == "/steer" && argument.isNotEmpty() -> sendText(argument, SendMode.Steer)
            name in TERMINAL_ONLY -> addOutput(CommandOutput(nextOutputKey(), line, "", notHere = true))
            else -> {
                state = state.copy(commandRunning = true, notice = "")
                act(onFailure = { if (draft.isBlank()) draft = line }, onDone = { state = state.copy(commandRunning = false) }) {
                    val result = connection.runCommand(line) { commands?.isSkill(it) == true }
                    if (result.notice.isNotBlank()) state = state.copy(notice = result.notice)
                    when (result) {
                        is CommandResult.Output -> addOutput(CommandOutput(nextOutputKey(), line, result.text, result.warning))
                        // The command stands for a message. A running reply is not interrupted for it.
                        is CommandResult.Send ->
                            if (state.running) {
                                hold(WaitingMessage(nextWaitingKey(), result.message, shownAs = result.shown))
                            } else {
                                connection.send(result.message, mode = SendMode.Auto, shownAs = result.shown)
                            }
                        is CommandResult.Prefill -> if (draft.isBlank()) draft = result.message
                        is CommandResult.Alias -> Unit
                    }
                    // These two cut the conversation: what is shown must be read again.
                    if (name == "/undo" || name == "/retry") connection.refreshStored()
                }
            }
        }
    }

    private fun sendText(text: String, mode: SendMode) = act(onFailure = { if (draft.isBlank()) draft = text }) {
        connection.send(text, mode = mode)
    }

    /** A native confirmation already showed the page's exact text. Submit it as an ordinary message. */
    internal suspend fun sendPreviewPrompt(text: String): Boolean {
        if (!active || state.link != Link.Ready) return false
        return try {
            connection.send(text, mode = SendMode.Auto)
            true
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            state = state.copy(actionError = e)
            false
        }
    }

    private fun addOutput(output: CommandOutput) {
        state = state.copy(commandOutputs = (state.commandOutputs + output).takeLast(MAX_OUTPUTS))
    }

    private fun nextOutputKey() = "out${outputs++}"

    fun dismissNotice() {
        state = state.copy(notice = "")
    }

    private fun nextWaitingKey() = "wait${waitingKeys++}"

    private fun hold(message: WaitingMessage) {
        state = state.copy(waiting = state.waiting + message)
    }

    /**
     * Sends the oldest waiting message once nothing is running. One at a time: the others go
     * on waiting for its reply, and stay changeable until their own turn.
     */
    private fun sendWaiting() {
        val next = state.waiting.firstOrNull() ?: return
        if (!active || draining || state.waitingHeld || state.running || state.compressing || state.link != Link.Ready) return
        draining = true
        state = state.copy(waiting = state.waiting.drop(1))
        act(
            // Not sent after all: back to the head of the line, and no further attempt by itself.
            onFailure = { state = state.copy(waiting = listOf(next) + state.waiting, waitingHeld = true) },
            onDone = { draining = false },
        ) {
            outgoing = UnsentMessage(
                next.text, next.shownAs, next.files.mapNotNull(::pasteOf),
                next.lostAttachments + next.images.size + next.files.count { it.pastedText == null },
            )
            connection.send(next.text, next.images.map { it.outgoing }, next.files.map { it.outgoing }, SendMode.Auto, next.shownAs) { outgoing, path ->
                next.images.firstOrNull { it.outgoing === outgoing }?.let { media?.remember(path, it.bitmap, storedId) }
            }
        }
    }

    /** Takes a waiting message back into the field being written, with its pictures and files. */
    fun editWaiting(key: String) {
        val message = state.waiting.firstOrNull { it.key == key } ?: return
        removeWaiting(key)
        draft = if (draft.isBlank()) message.text else "${draft.trimEnd()}\n${message.text}"
        picked = (picked + message.images).take(MAX_IMAGES)
        pickedFiles = (pickedFiles + message.files).take(MAX_FILES)
    }

    fun removeWaiting(key: String) {
        val left = state.waiting.filterNot { it.key == key }
        state = state.copy(waiting = left, waitingHeld = state.waitingHeld && left.isNotEmpty())
    }

    /** Sends the waiting messages that were held back, one at a time as ever. */
    fun sendWaitingNow() {
        state = state.copy(waitingHeld = false)
        sendWaiting()
    }

    /**
     * Stops the reply in progress, and only that: messages waiting for it go out once it has
     * ended, one at a time, as after any reply.
     */
    fun stop(confirming: String? = null) {
        if (!state.canStop(confirming)) return
        act { connection.interrupt() }
    }

    /** Lets the messages the server holds in its queue run after all. */
    fun resumeQueue() = act { connection.resumeQueue() }

    /** Gives up the replies lost to a server restart, so that what was sent since is answered. */
    fun discardLost() = act { connection.discardLost() }

    internal suspend fun voiceTurn(words: String): String {
        check(state.link == Link.Ready && !state.running && state.waiting.isEmpty())
        val before = state.items.mapTo(HashSet()) { it.key }
        connection.send(words)
        return kotlinx.coroutines.withTimeoutOrNull(180_000) {
            androidx.compose.runtime.snapshotFlow { state }.mapNotNull { snapshot ->
                check(snapshot.link == Link.Ready && snapshot.pending.isEmpty())
                val turn = snapshot.items.indexOfLast { it is UserItem && it.key !in before }
                val input = snapshot.items.getOrNull(turn) as? UserItem
                if (input == null || input.text != words || snapshot.running) null
                else snapshot.items.drop(turn + 1).filterIsInstance<AssistantItem>()
                    .lastOrNull { it.text.isNotBlank() }?.text
            }.first()
        } ?: throw java.io.IOException("No completed reply from this chat")
    }

    /**
     * Sends [words] as a spoken message and returns the reply once it is complete: empty when the
     * turn ended without one. Unlike [voiceTurn] it waits while the agent asks for something on
     * screen (an approval, a question, a secret), since the screen that calls it shows those.
     */
    internal suspend fun spokenTurn(words: String, context: String, interrupted: Boolean): String {
        check(state.link == Link.Ready) { "Not connected" }
        // A reply the caller has just stopped may take a moment to end.
        kotlinx.coroutines.withTimeoutOrNull(15_000) { androidx.compose.runtime.snapshotFlow { state.running }.first { !it } }
            ?: throw java.io.IOException("The chat is still busy")
        val before = state.items.mapTo(HashSet()) { it.key }
        connection.send(words, spoken = me.zerot2.talaria.chat.SpokenTurn(context, interrupted))
        var began = false
        return kotlinx.coroutines.withTimeoutOrNull(30 * 60_000L) {
            androidx.compose.runtime.snapshotFlow { state }.mapNotNull { snapshot ->
                (snapshot.link as? Link.Offline)?.takeIf { it.final }?.let { throw java.io.IOException("Disconnected", it.error) }
                if (snapshot.running) began = true
                val turn = snapshot.items.indexOfLast { it is UserItem && it.key !in before }
                if (turn < 0 || snapshot.running) return@mapNotNull null
                val said = snapshot.items.drop(turn + 1).filterIsInstance<AssistantItem>().lastOrNull { it.text.isNotBlank() }?.text
                // Without a reply, the turn is over only once it was seen to run and to stop.
                said ?: "".takeIf { began }
            }.first()
        } ?: throw java.io.IOException("No completed reply from this chat")
    }

    internal var historyAttachmentReview by mutableStateOf<HistoryAttachmentReview?>(null)
        private set

    internal fun applyHistoryAction(action: MessageHistoryAction, reviewAttachments: Boolean = false) {
        val item = state.items.firstOrNull { it.key == action.key }
        if (item == null || state.historyAction(item) != action || importingFiles || preparingVideo || historyAttachmentReview != null) {
            state = state.copy(actionError = HistoryChanged())
            return
        }
        state = state.copy(commandRunning = true)
        var restore: (() -> Unit)? = null
        act(onFailure = { restore?.invoke() }, onDone = { state = state.copy(commandRunning = false) }) {
            val snapshot = connection.rewindSnapshot()
            val turn = snapshot.turns.firstOrNull { it.id == action.turn }
            val input = turn?.input ?: throw HistoryChanged()
            if (input.text.trim() != action.words.trim() || input.attachments.map { it.path } != action.attachments ||
                action.retry && (snapshot.turns.lastOrNull()?.id != action.turn || snapshot.latestReply != storedRowId(action.key))) {
                throw HistoryChanged()
            }
            val (images, files) = try {
                restoreHistoryAttachments(input, action.turn)
            } catch (e: HistoryAttachmentsUnavailable) {
                state = state.copy(actionError = e.problem)
                return@act
            }
            if (reviewAttachments && (images.isNotEmpty() || files.isNotEmpty())) {
                val review = HistoryAttachmentReview(action, images, files)
                historyAttachmentReview = review
                try {
                    if (!review.decision.await()) return@act
                } finally {
                    historyAttachmentReview = null
                }
                if (state.running || state.link != Link.Ready || importingFiles || preparingVideo ||
                    images.size + picked.size > MAX_IMAGES || files.size + pickedFiles.size > MAX_FILES) throw HistoryChanged()
            }
            fun keepDraft() {
                draft = withRestoredTurn(input.text, draft)
                picked = images + picked
                pickedFiles = files + pickedFiles
            }
            val receipt = connection.rewind(snapshot, action.turn)
            val rewound = (receipt["rewound_count"] as? JsonPrimitive)?.longOrNull
            val prefill = receipt.string("message")
            if (receipt.string("type") == "prefill") {
                val returned = prefill?.let { rewindInput(JsonPrimitive(it)) }
                val supplied = input.attachments.filter { it.path != null }
                if (returned?.text.orEmpty().trim() != input.text.trim() ||
                    returned?.attachments.orEmpty().filter { it.path != null } != supplied) {
                    if (!prefill.isNullOrBlank()) draft = withRestoredTurn(prefill, draft)
                    throw HistoryChanged()
                }
            } else if ((rewound ?: 0) <= 0) {
                throw HistoryChanged()
            }
            if (action.retry) {
                restore = ::keepDraft
                try {
                    connection.send(input.text, images.map { it.outgoing }, files.map { it.outgoing })
                } catch (e: CancellationException) {
                    keepDraft()
                    throw e
                }
            } else {
                keepDraft()
            }
        }
    }

    private class HistoryAttachmentsUnavailable(val problem: Exception) : Exception(problem)

    private suspend fun restoreHistoryAttachments(input: RewindInput, row: Long): Pair<List<PickedImage>, List<PickedFile>> {
        if (input.attachments.isEmpty()) return emptyList<PickedImage>() to emptyList()
        val id = storedId ?: throw HistoryChanged()
        val photos = input.attachments.count { it.image }
        if (photos + picked.size > MAX_IMAGES || input.attachments.size - photos + pickedFiles.size > MAX_FILES) {
            throw HistoryAttachmentsUnavailable(AttachmentSlotsFull())
        }
        val limit = attachmentLimit()
        val photoLimit = minOf(limit, INLINE_ATTACHMENT_BYTES)
        val storedPhotos = if (photos == 0) null else api.originalPrompt(id, row)?.let { originalImageUrls(it, input) }
        val images = mutableListOf<PickedImage>()
        val files = mutableListOf<PickedFile>()
        for (attachment in input.attachments) {
            if (attachment.image) {
                val data = storedPhotos?.get(images.size)
                val name = if (attachment.path != null) attachment.name else {
                    val extension = if (data?.startsWith("data:image/png;") == true) "png" else "jpg"
                    "image-${images.size + 1}.$extension"
                }
                val bytes = if (data != null) decodeHistoryPhoto(data, name, photoLimit) else {
                    val path = attachment.path ?: throw HistoryAttachmentsUnavailable(AttachmentUnreadable())
                    api.restoredAttachment(path, id).bytes
                }
                if (bytes.size > photoLimit) throw HistoryAttachmentsUnavailable(FileTooLarge(name, photoLimit))
                images += restoredPicture(name, bytes) ?: throw HistoryAttachmentsUnavailable(AttachmentUnreadable())
            } else {
                val path = attachment.path ?: throw HistoryAttachmentsUnavailable(AttachmentUnreadable())
                val file = api.restoredAttachment(path, id)
                if (file.bytes.size > limit) throw HistoryAttachmentsUnavailable(FileTooLarge(attachment.name, limit))
                files += PickedFile(OutgoingFile(attachment.name, file.mime, file.bytes))
            }
        }
        if (images.size + picked.size > MAX_IMAGES || files.size + pickedFiles.size > MAX_FILES || importingFiles || preparingVideo) {
            throw HistoryAttachmentsUnavailable(AttachmentSlotsFull())
        }
        return images to files
    }

    private suspend fun decodeHistoryPhoto(url: String, name: String, limit: Int): ByteArray = withContext(Dispatchers.Default) {
        val base64 = url.substringAfter(',')
        if (base64.length > ((limit + 2) / 3) * 4) {
            throw HistoryAttachmentsUnavailable(FileTooLarge(name, limit))
        }
        try {
            java.util.Base64.getDecoder().decode(base64)
        } catch (_: IllegalArgumentException) {
            throw HistoryAttachmentsUnavailable(AttachmentUnreadable())
        }
    }

    internal suspend fun rewindSnapshot() = connection.rewindSnapshot()
    internal suspend fun rewind(snapshot: me.zerot2.talaria.chat.RewindSnapshot, row: Long) = connection.rewind(snapshot, row)
    internal val connectorCard = connection.connectorCard

    init {
        // The chat list shows the card too, after the user has left this chat with it unanswered.
        val cache = cache
        if (cache != null) viewModelScope.launch {
            connectorCard.collect { card ->
                // A new chat learns its stored id from the server shortly after it starts.
                var id = storedId
                var tries = 0
                while (id == null && tries++ < 20) {
                    kotlinx.coroutines.delay(500)
                    id = storedId
                }
                if (id == null) return@collect
                me.zerot2.talaria.chat.PendingConnectionStore.put(cache, scope, id, card?.pendingConnection())
            }
        }
    }
    internal val sessionControls = connection.sessionControls
    internal suspend fun answerConnector(card: kotlinx.serialization.json.JsonObject, target: String?, approve: Boolean, inputs: Map<String, String>) =
        connection.answerConnector(card, target, approve, inputs)
    internal fun clarificationChoices() = connection.clarificationChoices()
    internal val gatewayNotices get() = connection.notices
    internal fun dismissGatewayNotice(notice: me.zerot2.talaria.chat.GatewayNotice) = connection.dismissNotice(notice)
    internal val chatActions get() = connection.chatActions
    internal val hasServerQueue get() = connection.hasServerQueue
    internal suspend fun serverQueue() = connection.serverQueue()
    internal suspend fun chatAction(action: me.zerot2.talaria.management.Operation, values: Map<String, String>) =
        connection.chatAction(action, values)
    internal suspend fun contextBreakdown() = connection.contextBreakdown()
    internal suspend fun processes() = connection.processes()
    internal suspend fun killProcess(id: String) = connection.killProcess(id)

    suspend fun controlAgent(id: String, action: me.zerot2.talaria.chat.AgentAction, text: String) = connection.controlAgent(id, action, text)

    internal suspend fun approvalVisible(request: ApprovalRequest) = connection.approvalVisible(request)

    fun answer(request: ApprovalRequest, choice: String) = act { connection.answer(request, choice) }

    /** @param answers by question id; a missing or null entry skips that question */
    internal fun lockAnswer(request: ClarifyRequest, question: String, answer: String?) = act {
        connection.lockAnswer(request, question, answer)
    }

    fun answer(request: ClarifyRequest, answers: Map<String, String?>, cancelled: Boolean) = act {
        connection.answer(request, answers, cancelled)
    }

    /** Answers a request for a password or a key; an empty [value] declines. The value is not kept. */
    internal fun answerSetup(request: me.zerot2.talaria.chat.SetupRequest, answer: kotlinx.serialization.json.JsonObject) =
        connection.answerSetup(request, answer)

    fun answer(request: SecretRequest, value: String) = act { connection.answer(request, value) }

    /** Opens the usage sheet and reads the numbers afresh: the live counters, and the stored record for the cost. */
    fun openUsage() {
        refreshingUsage?.cancel()
        val connected = state.link == Link.Ready
        state = state.copy(usageSheet = UsageSheetState(loading = connected))
        if (!connected) return
        refreshingUsage = viewModelScope.launch {
            val initialReading = connection.state.value.live.usage
            val details = try {
                connection.usage()
            } catch (e: HermesException) {
                state.usageSheet?.let { state = state.copy(usageSheet = it.copy(error = e)) }
                null
            } catch (e: RpcException) {
                state.usageSheet?.let { state = state.copy(usageSheet = it.copy(error = e)) }
                null
            }
            if (details != null && connection.state.value.live.usage == initialReading) {
                updateUsage(details.copy(averageTps = details.averageTps ?: state.usage?.averageTps).carrying(state.usage).withModel(live.model, live.provider))
            }
            val stored = try {
                storedId?.let { api.row(it) }
            } catch (_: HermesException) {
                null
            }
            state.usageSheet?.let { open ->
                state = state.copy(
                    usageSheet = open.copy(
                        stored = stored,
                        loading = false,
                    ),
                )
            }
        }
    }

    fun closeUsage() {
        state = state.copy(usageSheet = null)
    }

    /** Has the older part of the chat summarised. [focus]: what the summary should keep in particular. */
    fun compress(focus: String) {
        val open = state.usageSheet ?: return
        if (open.compressing) return
        state = state.copy(usageSheet = open.copy(compressing = true, outcome = null, error = null))
        viewModelScope.launch {
            val (outcome, error) = try {
                connection.compress(focus) to null
            } catch (e: HermesException) {
                null to e
            } catch (e: RpcException) {
                null to e
            }
            state.usageSheet?.let { state = state.copy(usageSheet = it.copy(compressing = false, outcome = outcome, error = error)) }
        }
    }

    /** Puts [text] into the message being written as a quotation, to answer it point by point. */
    /**
     * The user picked [emoji] for the message [itemKey]: put on, or taken off when it is the one
     * already there. Shown at once; put back as it was when the server refuses.
     */
    fun react(itemKey: String, emoji: String) {
        val item = state.items.firstOrNull { it.key == itemKey } as? AssistantItem ?: return
        if (!state.canReact(item)) return
        val rowId = storedRowId(itemKey) ?: liveRows[itemKey]
        val before = reactions[itemKey]
        reactions[itemKey] = picked(item.reactions, emoji)
        state = state.copy(items = merged())
        act(onFailure = {
            if (before == null) reactions.remove(itemKey) else reactions[itemKey] = before
            state = state.copy(items = merged())
        }) {
            val result = connection.react(rowId, if (rowId == null) "assistant" else null, emoji)
            if (rowId == null) result.rowId?.let { liveRows[itemKey] = it }
            reactions[itemKey] = result.reactions
            state = state.copy(items = merged())
        }
    }

    /** A message's reactions changed from elsewhere: another device, or the agent itself. */
    private fun reactedElsewhere(rowId: Long, role: String?, list: List<Reaction>) {
        val key = when {
            rowId in rows -> "m$rowId"
            else -> liveRows.entries.firstOrNull { it.value == rowId }?.key
                // A message with no stored row here yet: the newest live one of that kind.
                ?: live.items.lastOrNull { if (role == "user") it is UserItem else it is AssistantItem }?.key
        } ?: return
        reactions[key] = list
        state = state.copy(items = merged())
    }

    /**
     * Makes a new chat that holds this one up to and including the message [itemKey], and asks
     * for it to be opened ([TranscriptState.branched]). This chat stays as it is.
     */
    fun branchFrom(itemKey: String) {
        val id = storedId ?: return
        val item = state.items.firstOrNull { it.key == itemKey } as? AssistantItem ?: return
        if (state.running || state.commandRunning || profile != null) return
        state = state.copy(commandRunning = true)
        act(onDone = { state = state.copy(commandRunning = false) }) {
            // Every stored message, read afresh: what is held may be one page of many, and the
            // newest messages may so far have been seen live only.
            val all = HashMap<Long, MessageRow>()
            do {
                val page = api.messages(id, offset = all.size)
                val known = all.size
                page.messages.forEach { all[it.id] = it }
            } while (page.messages.size >= ChatApi.MESSAGE_PAGE_SIZE && all.size > known)
            val upTo = storedRowId(itemKey) ?: liveRows[itemKey] ?: withContext(Dispatchers.Default) {
                // A message seen live has no row id: it is the newest stored one that reads the same.
                buildTranscript(all.values.toList())
                    .lastOrNull { it is AssistantItem && it.text == item.text }?.let { storedRowId(it.key) }
            }
            val seeds = if (upTo == null) emptyList() else branchSeeds(all.values.toList(), upTo)
            state = if (seeds.isEmpty()) {
                state.copy(actionError = NothingToBranch())
            } else {
                state.copy(branched = connection.branch(seeds, upTo))
            }
        }
    }

    internal fun openPromptTimeline() {
        val id = storedId ?: return
        if (timeline != null) return
        timeline = PromptTimelineState(chat = id)
        loadPromptTimeline()
    }

    internal fun closePromptTimeline() {
        readingTimeline?.cancel()
        timeline = null
    }

    internal fun loadPromptTimeline() {
        val prior = timeline ?: return
        val cursor = prior.next ?: return
        if (prior.loading) return
        timeline = prior.copy(loading = true, error = null)
        readingTimeline = viewModelScope.launch {
            timeline = try {
                val page = api.promptTimeline(prior.chat, cursor)
                if (page == null) {
                    if (cursor != 0L) throw HermesException.NotHermes()
                    prior.copy(next = null, limited = true)
                } else {
                    val visited = prior.visited + cursor
                    val next = if (page.pagination.hasMore) {
                        page.pagination.cursor?.takeIf { it > 0 && it !in visited } ?: throw HermesException.NotHermes()
                    } else null
                    prior.copy(entries = (prior.entries + page.entries).distinctBy(PromptTimelineEntry::row), next = next, visited = visited, error = null)
                }
            } catch (e: HermesException) {
                prior.copy(error = e)
            }
        }
    }

    internal fun timelineEntries(state: PromptTimelineState): List<PromptTimelineEntry> {
        if (!state.limited) return state.entries
        return this.state.items.filterIsInstance<UserItem>().mapNotNull { item ->
            storedRowId(item.key)?.let { PromptTimelineEntry(it, item.text.take(120), item.time) }
        }
    }

    internal fun revealTimelinePrompt(row: Long) {
        closePromptTimeline()
        if (row > 0) revealHistoryTarget("m$row", row, reply = false, ::PromptUnavailable)
    }

    /** Opens "Files in this chat": reads the chat's stored messages and lists what they hold besides talk. */
    fun openArtifacts() {
        val id = storedId
        state = state.copy(artifacts = ArtifactsState(loading = id != null))
        if (id == null) return
        viewModelScope.launch {
            val listed = try {
                val all = HashMap<Long, MessageRow>()
                var pages = 0
                do {
                    val page = api.messages(id, offset = all.size)
                    val known = all.size
                    page.messages.forEach { all[it.id] = it }
                    pages++
                } while (page.messages.size >= ChatApi.MESSAGE_PAGE_SIZE && all.size > known && pages < MAX_ARTIFACT_PAGES)
                val items = withContext(Dispatchers.Default) { artifactsOf(all.values.toList()) }
                ArtifactsState(items, loading = false, partial = pages >= MAX_ARTIFACT_PAGES)
            } catch (e: HermesException) {
                ArtifactsState(loading = false, error = e)
            }
            // Unless the sheet was closed meanwhile.
            if (state.artifacts != null) state = state.copy(artifacts = listed)
        }
    }

    fun closeArtifacts() {
        state = state.copy(artifacts = null)
    }

    /**
     * Reads every older message that is not held yet, for as long as [wanted]. False when the
     * chat's beginning was not reached. What is read is shown like any older page.
     */
    private suspend fun readWhole(wanted: () -> Boolean = { true }): Boolean {
        loading?.join()
        if (!hasOlder || sessionId == null) return true
        if (!wanted()) return false
        loadOlder(whileWanted = wanted)
        loading?.join()
        return !hasOlder && state.error == null
    }

    /** Opens find in chat, and starts reading the rest of the chat so that all of it is looked through. */
    fun openFind(query: String = "") {
        if (state.find != null) return
        state = state.copy(find = FindState(query = query, reading = hasOlder && sessionId != null, focusField = query.isEmpty()))
        viewModelScope.launch {
            val whole = readWhole { state.find != null }
            state.find?.let { state = state.copy(find = it.copy(reading = false, partial = !whole)) }
        }
    }

    /** What is looked for changed: the newest match is shown first. */
    fun find(query: String) {
        state.find?.let { state = state.copy(find = it.copy(query = query, current = null)) }
    }

    /** Shows the match [key]. */
    fun showFound(key: String) {
        state.find?.let { state = state.copy(find = it.copy(current = key)) }
    }

    fun closeFind() {
        state = state.copy(find = null)
    }

    /** Reads the whole chat and offers it ([TranscriptState.export]) to be shared as a document. */
    fun exportChat() {
        if (state.exporting || state.export != null) return
        state = state.copy(exporting = true)
        viewModelScope.launch {
            val whole = readWhole()
            state = state.copy(exporting = false, export = WholeChat(state.title, state.items, partial = !whole))
        }
    }

    /** The document was handed over, or could not be made. */
    fun exported() {
        state = state.copy(export = null)
    }

    /** Whether the stored message [rowId] is among those the screen holds. */
    fun holds(rowId: Long): Boolean = rowId in rows

    /** Closes the sheet and scrolls to the message [rowId]. */
    fun reveal(rowId: Long) {
        state = state.copy(artifacts = null, reveal = rowId)
    }

    fun revealed() {
        state = state.copy(reveal = null, historyTarget = null)
    }

    private data class WaitingReplyPin(
        val store: ReplyPins,
        val pin: ReplyPin,
        val fullText: String,
        var searched: Boolean = false,
        var receipt: AssistantItem? = null,
    )

    internal fun pinReply(store: ReplyPins, reply: AssistantItem, pin: ReplyPin) {
        val key = reply.storedRow?.let { "m$it" } ?: pin.message
        val entry = pin.copy(message = key)
        store.add(entry, state.title)
        if (pinnedReplyRow(key) != null) {
            if (key != reply.key) visiblePinTargets[key] = reply.key
            return
        }
        if (waitingReplyPins.none { it.store == store && it.pin == pin }) {
            waitingReplyPins += WaitingReplyPin(store, pin, reply.text.trim())
        }
        settleReplyPins()
    }

    private fun settleReplyPins(allowRead: Boolean = true, visible: List<TranscriptItem> = stored) {
        if (waitingReplyPins.isEmpty()) return
        val replies = connection.state.value.live.items.filterIsInstance<AssistantItem>().associateBy { it.key }
        val again = mutableListOf<WaitingReplyPin>()
        waitingReplyPins.removeAll { waiting ->
            if (waiting.pin !in waiting.store.entries) return@removeAll true
            replies[waiting.pin.message]?.takeIf {
                it.text.trim() == waiting.fullText && (it.storedRow != null || it.turnRows.isNotEmpty())
            }?.let { waiting.receipt = it }
            val reply = waiting.receipt ?: return@removeAll false
            val key = reply.storedRow?.let { "m$it" } ?: pinnedReplyMatch(reply, visible)
            if (key == null && allowRead && reply.turnRows.isNotEmpty() && !waiting.searched) again += waiting
            if (key == null) return@removeAll false
            waiting.store.associate(waiting.pin, key)
            visiblePinTargets[key] = reply.key
            true
        }
        val id = storedId ?: return
        if (again.isEmpty()) return
        again.forEach { it.searched = true }
        viewModelScope.launch {
            try {
                val page = api.messages(id, offset = 0)
                val recent = withContext(Dispatchers.Default) { buildTranscript(page.messages) }
                settleReplyPins(allowRead = false, visible = recent)
            } catch (_: HermesException) {
                // The pin keeps its text and can still be matched on the next successful transcript read.
            }
        }
    }

    internal suspend fun readReplyHistory(): Boolean = readWhole()

    internal fun revealPinnedReply(key: String) {
        val row = pinnedReplyRow(key) ?: return
        revealHistoryTarget(key, row, reply = true, ::PinnedReplyUnavailable)
    }

    internal fun revealQuotedReply(key: String) {
        val row = pinnedReplyRow(key) ?: return
        revealHistoryTarget(key, row, reply = true, ::QuotedReplyUnavailable)
    }

    private fun revealHistoryTarget(key: String, row: Long, reply: Boolean, unavailable: () -> Exception) {
        openingHistoryTarget?.cancel()
        state = state.copy(readingTarget = true, historyTarget = null, actionError = null)
        openingHistoryTarget = viewModelScope.launch {
            var pages = 0
            fun target(): String? {
                if (!reply) return state.items.firstOrNull { it is UserItem && it.key == key }?.key
                val replies = state.items.filterIsInstance<AssistantItem>()
                return replies.firstOrNull { it.key == key }?.key ?: replies.firstOrNull {
                    it.key == visiblePinTargets[key] || (storedRowId(key) != null && it.storedRow == row)
                }?.key
            }
            while (target() == null && hasOlder && (rows.keys.minOrNull() ?: Long.MAX_VALUE) > row && pages++ < MAX_WHOLE_PAGES) {
                val before = rows.size
                loadOlder()
                loading?.join()
                if (state.error != null || rows.size <= before) break
            }
            val found = target()
            state = if (found != null) state.copy(readingTarget = false, historyTarget = found)
            else state.copy(readingTarget = false, actionError = state.error ?: unavailable())
        }
    }

    /** The branch was opened. */
    fun branchOpened() {
        state = state.copy(branched = null)
    }

    fun quote(text: String) {
        val quoted = text.trim().lines().joinToString("\n") { "> $it" }
        draft = (if (draft.isBlank()) "" else draft.trimEnd() + "\n\n") + quoted + "\n\n"
    }

    /** Opens the model picker and reads what can be picked. Also the retry after a failure. */
    fun openModelPicker(refresh: Boolean = false) {
        state = state.copy(picker = (state.picker ?: ModelPickerState()).copy(provider = live.provider, model = live.model, error = null))
        viewModelScope.launch {
            try {
                val options = settings.modelOptions(refresh)
                state.picker?.let { open ->
                    // A chat that does not exist yet will start on the profile's default.
                    state = state.copy(
                        picker = open.copy(
                            options = options,
                            provider = open.provider.ifEmpty { options.provider },
                            model = open.model.ifEmpty { options.model },
                        ),
                    )
                }
            } catch (e: HermesException) {
                state.picker?.let { state = state.copy(picker = it.copy(error = e)) }
            }
        }
    }

    fun closeModelPicker() {
        state = state.copy(picker = null)
    }

    /** Switches this chat to another model. [confirmed]: the user accepted the server's warning. */
    fun pickModel(provider: String, model: String, confirmed: Boolean = false, onApplied: () -> Unit = {}) = pickerAction {
        val change = connection.setModel(provider, model, confirmed)
        if (change.confirmRequired) {
            state.picker?.let { state = state.copy(picker = it.copy(confirm = PendingModelPick(provider, model, change.message))) }
        } else {
            onApplied()
            closeModelPicker()
        }
    }

    fun cancelModelConfirm() {
        state.picker?.let { state = state.copy(picker = it.copy(confirm = null)) }
    }

    fun pickReasoning(level: String) = pickerAction { connection.setReasoning(level) }

    fun pickSpeed(speed: String) = pickerAction { connection.setSpeed(speed) }

    private fun pickerAction(action: suspend () -> Unit) {
        val picker = state.picker ?: return
        if (picker.busy) return
        state = state.copy(picker = picker.copy(busy = true, error = null, confirm = null))
        viewModelScope.launch {
            val error = try {
                action()
                null
            } catch (e: HermesException) {
                e
            } catch (e: RpcException) {
                e
            }
            state.picker?.let { state = state.copy(picker = it.copy(busy = false, error = error)) }
        }
    }

    private companion object {
        const val MAX_OUTPUTS = 20

        /** Commands that act on a terminal session, which this is not; the app has its own ways. */
        val TERMINAL_ONLY = setOf("/new", "/quit", "/exit", "/clear", "/reset")
        /** How far back "Files in this chat" reads: this many pages of messages. */
        const val MAX_ARTIFACT_PAGES = 40
        /** How far back find and export read: this many pages, some 24,000 messages. */
        const val MAX_WHOLE_PAGES = 200

        /** How many older pages are read to find a message that was sent the last time the chat was open. */
        const val MAX_SETTLING_PAGES = 4
        const val MAX_IMAGES = 4
        const val MAX_FILES = 4
    }

    private fun act(onFailure: () -> Unit = {}, onDone: () -> Unit = {}, action: suspend () -> Unit) {
        state = state.copy(actionError = null)
        viewModelScope.launch {
            try {
                action()
            } catch (e: HermesException) {
                onFailure()
                state = state.copy(actionError = e)
            } catch (e: RpcException) {
                onFailure()
                state = state.copy(actionError = e)
            } catch (e: HistoryChanged) {
                onFailure()
                state = state.copy(actionError = e)
            } finally {
                onDone()
            }
        }
    }

    /** Connects once the first read is over, so the connection does not read the transcript twice. */
    private fun connectWhenLoaded() {
        val firstReadOver = state.loaded || state.error != null
        if (!active || !firstReadOver || connecting?.isActive == true) return
        // A first read that failed is made up for as soon as the connection is there.
        if (state.error != null) connection.reloadOnAttach = true
        connecting = viewModelScope.launch { connection.run() }
    }

    /** Coalesces the gateway's global change notices, then reads this chat's stored rows. */
    private fun onStoreChanged() {
        storeChangePending = true
        readPendingStoreChange()
    }

    private fun canReadStoreChange(): Boolean {
        val update = connection.state.value
        return active && update.link == Link.Ready && !update.live.running
    }

    private fun readPendingStoreChange() {
        if (!storeChangePending || storeChangeRead?.isActive == true || !canReadStoreChange()) return
        storeChangeRead = viewModelScope.launch {
            while (active && storeChangePending) {
                // Allow the store watcher to report the final write even when completion came first.
                delay(750)
                // The notice has no session or author. Read after this reply so other clients'
                // writes are still taken in, including ones that arrive while this chat is busy.
                if (!storeChangePending || !canReadStoreChange()) break
                val id = connection.storedId ?: break
                storeChangePending = false
                if (!reloadNewest(id) && !canReadStoreChange() && active) storeChangePending = true
            }
        }
    }

    private suspend fun reloadForConnection(id: String): Boolean {
        if (!storeChangePending || connection.state.value.link == Link.Ready) return reloadNewest(id)
        // The attach already reads the newest page. A notice that arrives during the read
        // still counts, and a failed read leaves the held notice for the next ready state.
        storeChangePending = false
        return reloadNewest(id).also { if (!it && active) storeChangePending = true }
    }

    /**
     * Re-reads the newest stored messages, for the live connection. If more than a page was
     * written since the last read, what was held is dropped rather than left with a hole in it.
     */
    private suspend fun reloadNewest(storedId: String): Boolean =
        try {
            val page = api.messages(storedId, offset = 0)
            sessionId = page.sessionId.ifEmpty { storedId }
            if (rows.isNotEmpty() && page.messages.none { it.id in rows }) rows.clear()
            // A row that the page's range should hold and does not was withdrawn: the server writes
            // a waiting message when it accepts it and again, as a new row, when its turn comes.
            page.messages.minOfOrNull { it.id }?.let { oldest ->
                val kept = page.messages.mapTo(HashSet()) { it.id }
                rows.keys.removeAll { it >= oldest && it !in kept }
            }
            val startedEmpty = rows.isEmpty()
            page.messages.forEach { rows[it.id] = it }
            // The rows just read carry their own reactions. (Live items keep theirs: their keys are never used twice.)
            val read = page.messages.mapTo(HashSet()) { it.id }
            reactions.keys.removeAll { key -> storedRowId(key) in read }
            if (startedEmpty) hasOlder = page.messages.size >= ChatApi.MESSAGE_PAGE_SIZE
            rebuild()
            firstRead.complete(Unit)
            settleReplyPins(allowRead = false)
            state = state.copy(items = merged(), loaded = true, error = null)
            markSeen()
            true
        } catch (_: HermesException) {
            false
        }

    private suspend fun rebuild(rememberPage: Boolean = true) = rebuilding.withLock {
        val snapshot = rows.values.toList()
        stored = withContext(Dispatchers.Default) { buildTranscript(snapshot) }
        // Remember the newest page for the next time the chat is opened.
        if (rememberPage && cache != null) remember(snapshot.sortedBy { it.id }.takeLast(ChatApi.MESSAGE_PAGE_SIZE))
    }

    /** Files [newest], the chat's last page, under every id the chat may be opened with. */
    private suspend fun remember(newest: List<MessageRow>) {
        for (id in setOfNotNull(initialId, connection.storedId)) {
            cache?.write(scope, "chat:$id", ListSerializer(MessageRow.serializer()), newest)
        }
    }

    /** What is shown: stored and live items, with the reactions that are newer than either. */
    private fun merged(): List<TranscriptItem> {
        val items = laidOver()
        if (reactions.isEmpty()) return items
        return items.map { item ->
            val newer = reactions[item.key] ?: return@map item
            when (item) {
                is AssistantItem -> item.copy(reactions = newer)
                is UserItem -> item.copy(reactions = newer)
                else -> item
            }
        }
    }

    /** Stored items, with the live ones laid over them: see [layOver]. */
    private fun laidOver(): List<TranscriptItem> = layOver(stored, live)
}
