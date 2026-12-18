package me.zerot2.talaria.chat

import java.io.IOException
import java.util.Base64
import me.zerot2.talaria.management.Operation
import me.zerot2.talaria.management.additionalChatOperations
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.decodeFromJsonElement
import me.zerot2.talaria.net.ReconnectWake
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.HermesJson
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.gateway.mutateSession
import me.zerot2.talaria.gateway.GatewaySocket
import me.zerot2.talaria.gateway.Inbound
import me.zerot2.talaria.gateway.RpcException
import okhttp3.OkHttpClient

/** A picture ready to be attached to a message: JPEG or PNG bytes, already sized for sending. */
class OutgoingImage(val name: String, val bytes: ByteArray)

/** Any other file to send with a message. The server keeps it and the agent is told where. */
class OutgoingFile(val name: String, val mime: String, val bytes: ByteArray)

/** What to do with a message sent while a reply is running. Without a running reply every one of these just sends. */
enum class SendMode {
    /** Leave it to the server, which is set up to redirect unless told otherwise. */
    Auto,

    /** Answer it when the running reply has ended. The only way with pictures or files attached. */
    Queue,

    /** Hand it to the agent while it works, without stopping it. Text only. */
    Steer,

    /** Stop what the model is writing and follow this instead; finished work is kept. Text only. */
    Redirect,
}

/** Where the live connection of a chat stands. */
/**
 * A message that was spoken and whose reply will be read out.
 *
 * @param context the last few things said either way, which a short spoken message often refers to
 * @param interrupted the user cut the last reply, or the last piece of work, short to say this
 */
class SpokenTurn(val context: String = "", val interrupted: Boolean = false)

sealed interface Link {
    data object Connecting : Link
    data object Ready : Link

    /** Not connected; [error] says why. The connection keeps retrying unless [final]. */
    data class Offline(val error: Throwable, val final: Boolean) : Link

}

data class LiveState(val link: Link = Link.Connecting, val live: LiveSnapshot = LiveSnapshot())

/** A message's reactions after a change, and the stored row it turned out to be. */
enum class AgentAction(val method: String) { Tail("subagent.tail"), Steer("subagent.steer"), Stop("subagent.interrupt") }
data class AgentResponse(val available: Boolean, val text: String = "", val truncated: Boolean = false)

class Reacted(val rowId: Long?, val reactions: List<Reaction>)

/**
 * A message that left for the server and was never answered: what it takes to tell later, also
 * in another run of the app, whether the server has it.
 *
 * @param text the words as they were handed to [ChatConnection.send]
 * @param prompt what was submitted: [text] and the references of its files
 * @param submission the id it was submitted under, to be sent again under the same one
 * @param after the newest stored row held when it was sent
 * @param chat the stored id of the chat it was sent in
 */
class UnconfirmedSend(
    val text: String,
    val shownAs: String?,
    val prompt: String,
    val submission: String,
    val after: Long,
    val chat: String,
)

/**
 * The live side of one chat: keeps a gateway socket attached to the chat's session, turns its
 * events into [LiveState], and sends what the user does. Protocol: docs/api/02-chat-streaming.md.
 *
 * The stored transcript (REST) stays the source of truth. What is seen live is laid over it and
 * dropped again whenever the stored transcript has been re-read: at every attach, and at the end
 * of a turn that was joined part-way.
 *
 * Not thread-safe: call everything, including [run], from one thread.
 *
 * @param storedId the chat's stored id, or null for a chat that does not exist yet
 * @param profile the Hermes profile the chat belongs to, or null for the dashboard's own
 * @param reload re-reads the stored transcript of the given stored id; returns false when it failed
 * @param reloadOnAttach false when the caller has just read the transcript itself
 * @param cutShort whether the transcript the caller has just read stops inside a turn: with a
 *   session that is idle by the first attach, the turn ended in between and its end was not read
 * @param newestRow the id of the newest stored row the caller holds, or 0
 * @param sentSince whether the stored transcript, as last read, has a message of the user's with
 *   this text in a row after the given one: what settles a send the server never answered
 * @param awaiting told the send that waits to be settled, and null once it is; a caller that
 *   goes away in between is never told, and settles what it kept when the chat is next opened
 */
class ChatConnection(
    private val session: Session,
    private val http: OkHttpClient,
    storedId: String?,
    private val reload: suspend (storedId: String) -> Boolean,
    private val profile: () -> String? = { null },
    /**
     * Somebody else changed a message's reactions: the stored row's id, the message's role, and
     * the reactions it has now.
     */
    private val reacted: (rowId: Long, role: String?, reactions: List<Reaction>) -> Unit = { _, _, _ -> },
    reloadOnAttach: Boolean = false,
    private val retryDelaysMillis: List<Long> = listOf(1_000, 2_000, 5_000, 10_000, 30_000),
    initialCwd: String? = null,
    private val newestRow: () -> Long = { 0 },
    private val sentSince: (row: Long, text: String) -> Boolean = { _, _ -> false },
    private val cutShort: () -> Boolean = { false },
    private val awaiting: (UnconfirmedSend?) -> Unit = {},
    /** A broadcast says that stored chats changed, possibly from another client. */
    private val storeChanged: () -> Unit = {},
) {
    internal var windowRequest: (suspend (String, JsonObject) -> JsonObject?)? = null
    internal var revealPane: ((String) -> Unit)? = null
    private val chatFiles by lazy { ChatApi(DashboardApi(http, session), profile) }
    private val live = LiveTranscript()
    private val prefixes = session.replyPrefixes
    private fun prefixKey(epoch: String): ReplyPrefixes.Key? {
        return ReplyPrefixes.Key(noticeProfile, storedId ?: return null, runtimeId ?: return null, epoch)
    }

    private var publishingText: Job? = null
    private val noticeStore = session.gatewayNotices
    private val noticeProfile = profile()?.ifEmpty { null } ?: "default"
    internal val notices = noticeStore.observe(noticeProfile)
    internal fun dismissNotice(notice: GatewayNotice) = noticeStore.dismiss(noticeProfile, notice)

    // A token belongs to a single in-flight command on this viewer, never to the whole chat.
    private val commandOwners = mutableSetOf<String>()

    private fun foreignChoice(method: String, params: JsonObject): Boolean =
        method == "clarify" && params.string("owner")?.let { it !in commandOwners } == true

    /**
     * Whether the next attach re-reads the stored transcript first. Every attach after the first
     * does; the first one does unless the caller has just read it.
     */
    var reloadOnAttach: Boolean = reloadOnAttach
    private val _state = MutableStateFlow(LiveState())
    val state: StateFlow<LiveState> = _state.asStateFlow()

    /** The chat's stored id, once it has one. It can change when the server compresses the chat. */
    var storedId: String? = storedId
        private set

    /** A new topic can change folders without replacing the connection or losing its draft. */
    @Volatile internal var startFolder: String? = initialCwd

    private var lastSessionInfo: JsonObject? = null
    private var socket: GatewaySocket? = null

    /** The server's in-memory session id; valid for one attach on one server process. */
    private var runtimeId: String? = null
    private var acceptsActivity = false
    private var declinesNotShown = false
    private var generation = 0L

    /** Route authority session calls to the same profile as create/resume, including follow-up controls. */
    private suspend fun GatewaySocket.chatCall(method: String, params: JsonObject, timeoutMillis: Long = 30_000, onSent: () -> Unit = {}): JsonObject {
        val selected = profile()
        val scoped = if (hello.sessionAuthority && selected != null && "profile" !in params) {
            JsonObject(params + ("profile" to JsonPrimitive(selected)))
        } else params
        return call(method, scoped, timeoutMillis, onSent)
    }

    /** The highest event number applied for [runtimeId]; anything at or below it was seen already. */
    private var lastSeq = 0L
    private var replayEpoch = ""
    private data class ReplayPoint(val session: String, val epoch: String, val seq: Long)
    private var disconnectedAt: ReplayPoint? = null
    private var recoveryDue = false

    /** The stored transcript is behind what the server has: re-read it when the turn ends. */
    private var reloadAtTurnEnd = false
    private var link: Link = Link.Connecting

    /** Completed by the first `session.info` event after attaching: the agent is ready for settings. */
    private var agentBuilt = CompletableDeferred<Unit>()

    /** What became of a message that left and was never answered. */
    private enum class Fate {
        /** The server has it: the send succeeded after all. */
        Taken,

        /** The chat was attached to again and the server has no trace of it. */
        NotTaken,

        /** Nobody could ask: the connection was given up. */
        Unknown,
    }

    /**
     * A message whose `prompt.submit` left and was never answered: the server may have taken it or
     * not (docs/api/02-chat-streaming.md, section 7), so it is neither taken back nor sent again
     * until the next attach has told.
     *
     * @param after the newest stored row held when it was sent
     */
    private class Unconfirmed(val key: String, val prompt: String, val after: Long, val wasRunning: Boolean) {
        val fate = CompletableDeferred<Fate>()
    }

    private var unconfirmed: Unconfirmed? = null

    /**
     * The words and the submission id of the last message that left without an answer. The same
     * words sent again go under the same id, so that a gateway that knows ids takes them once.
     */
    private var resend: Pair<String, String>? = null

    /**
     * Has these words go under [submission] when they are next sent unchanged: they left once
     * under it, in an earlier run of the app, and the server turned out not to have them.
     */
    fun sendAgainAs(prompt: String, submission: String) {
        resend = prompt to submission
    }

    /** [run] is going: only then does an attach follow a lost connection. */
    private var looping = false
    private val retry = ReconnectWake()

    internal fun retryNow() {
        if ((link as? Link.Offline)?.final == false) retry.wake()
    }

    /**
     * Connects and stays connected, reconnecting with a growing delay, until cancelled or until
     * the connection cannot work at all (signed out, unsupported server, chat gone).
     */
    suspend fun run() {
        looping = true
        try {
            retry.observe(session.networkAvailable) { stayConnected() }
        } finally {
            looping = false
            // No attach will tell any more: the words go back to whoever sent them.
            unconfirmed?.fate?.complete(Fate.Unknown)
        }
    }

    private suspend fun stayConnected() {
        var attempt = 0
        while (true) {
            retry.attempting()
            publish(Link.Connecting)
            val history = session.disconnects
            val openedAt = java.util.concurrent.atomic.AtomicReference<Long?>()
            fun record(error: Throwable) {
                openedAt.get()?.let { history.record(error, System.nanoTime() - it) }
            }
            var opened: GatewaySocket? = null
            val failure: Throwable = try {
                opened = session.withTicket { server, ticket ->
                    GatewaySocket.open(http, server, ticket, onOpened = { openedAt.set(System.nanoTime()) })
                }
                // Without this the server sends no approval or clarify requests at all.
                val capabilities = opened.call("client.capabilities", buildJsonObject { put("server_requests", true) })
                acceptsActivity = capabilities.bool("client_activity") == true
                declinesNotShown = capabilities.bool("declines_not_shown") == true
                socket = opened
                live.configureServerQueue(opened.hello.sessionAuthority)
                attach(opened)
                attempt = 0
                publish(Link.Ready)
                val connected = opened
                coroutineScope {
                    try {
                        for (frame in connected.inbound) {
                            if (frame is Inbound.Request && frame.method == "preview.act" &&
                                frame.params.string("action") in setOf("click", "type", "press") && frame.params.string("session_id") == runtimeId) {
                                // A native confirmation must not stop chat events from being consumed.
                                launch { handle(connected, frame) }
                            } else {
                                val attached = runtimeId
                                handle(connected, frame)
                                if (attached != runtimeId) coroutineContext.cancelChildren()
                            }
                        }
                    } finally {
                        coroutineContext.cancelChildren()
                    }
                }
                HermesException.Unreachable(IOException("The chat connection ended"))
            } catch (e: CancellationException) {
                throw e
            } catch (e: HermesException.SessionExpired) {
                record(e)
                publish(Link.Offline(e, final = true))
                return
            } catch (e: HermesException) {
                e
            } catch (e: RpcException) {
                val reason = (e.data as? JsonObject)?.string("reason")
                if (e.code in FINAL_RESUME_ERRORS || (opened?.hello?.sessionAuthority == true &&
                        reason in setOf("not_found", "permission_denied", "profile_mismatch"))) {
                    record(e)
                    publish(Link.Offline(e, final = true))
                    return
                }
                e
            } catch (e: Exception) {
                // An event or a snapshot this code did not expect. The app must not end over it:
                // the connection is made anew, which reads the stored transcript again.
                e
            } finally {
                lastSessionInfo = null
                socket = null
                prefixKey(replayEpoch)?.let { key ->
                    live.departedPrefix(lastSeq)?.let { prefixes.save(key, it) }
                }
                if (lastSeq > 0) runtimeId?.let { disconnectedAt = ReplayPoint(it, replayEpoch, lastSeq) }
                runtimeId = null
                generation = 0
                lastSeq = 0
                opened?.close()
            }
            record(failure)
            live.connectionLost()
            publish(Link.Offline(failure, final = false))
            retry.waitMillis(retryDelaysMillis[minOf(attempt, retryDelaysMillis.lastIndex)])
            attempt++
        }
    }

    /**
     * Sends a message, with pictures and files if any. The chat is created on the first one.
     *
     * @param images pictures to attach, already sized for sending
     * @param files other files to attach
     * @param mode what to do with it when a reply is running
     * @param shownAs what the user's bubble says when that is not [text]: a command that stands for a longer prompt
     * @param onStaged told the server path of each picture, in order, once the server has it
     * @throws HermesException
     * @throws RpcException
     */
    suspend fun send(
        text: String,
        images: List<OutgoingImage> = emptyList(),
        files: List<OutgoingFile> = emptyList(),
        mode: SendMode = SendMode.Auto,
        shownAs: String? = null,
        spoken: SpokenTurn? = null,
        onStaged: (OutgoingImage, String) -> Unit = { _, _ -> },
    ) {
        val socket = socket ?: throw HermesException.Unreachable(IOException("Not connected"))
        val wasRunning = live.isRunning
        // Pictures and files can only wait their turn: the other two ways carry text alone.
        val way = when {
            !wasRunning -> SendMode.Auto
            mode != SendMode.Auto && (images.isNotEmpty() || files.isNotEmpty()) -> SendMode.Queue
            else -> mode
        }
        var key: String? = null
        val staged = ArrayList<String>()
        // The frame that hands the message over went out: from then on a failure may be a lost answer.
        var left = false
        // The chat was attached to again while this waited: the live state is the server's by now.
        var reattached = false
        // The caller was told that this waits to be settled, and is yet to be told that it is.
        var told = false
        try {
            if (runtimeId == null) {
                if (storedId == null) create(socket) else resume(socket)
            }
            // Pictures are staged on the server first; the next prompt takes them along.
            for (image in images) {
                val path = withSession(socket) { attach(socket, image) }
                staged += path
                onStaged(image, path)
            }
            // A file is only known to the agent through the reference in the message's text.
            val references = files.map { file ->
                val upload = if (file.bytes.size > INLINE_ATTACHMENT_BYTES) chatFiles.stageChatFile(file) else null
                withSession(socket) { attach(socket, file, upload) }
            }
            // The server renames a file whose name is taken; show the name it kept.
            val attached = references.map(::splitAttachments)
            val names = attached.mapIndexed { i, ref -> ref.names.firstOrNull() ?: files[i].name }
            // Shown at once, the way it was meant; the server's answer then says how it was really taken.
            val meant = when (way) {
                SendMode.Auto -> UserTag.None
                SendMode.Queue -> UserTag.Queued
                SendMode.Steer -> UserTag.Steered
                SendMode.Redirect -> UserTag.Redirected
            }
            val bubble = live.addUser(shownAs ?: text, staged, names, meant, attached.map { it.paths.firstOrNull() })
            key = bubble
            publish()
            val prompt = (listOf(text) + references).filter { it.isNotEmpty() }.joinToString("\n")
            val submission = resend?.takeIf { it.first == prompt }?.second ?: UUID.randomUUID().toString()
            val after = newestRow()
            live.sent(bubble, after, submission.takeIf { socket.hello.sessionAuthority })
            val onSent: () -> Unit = { left = true }
            val media = JsonArray(staged.zip(images).map { (path, image) ->
                buildJsonObject {
                    put("path", path)
                    put("mime", if (image.bytes.firstOrNull() == 0x89.toByte()) "image/png" else "image/jpeg")
                }
            })
            val taken = try {
                when (way) {
                    SendMode.Auto -> withSession(socket) { submit(socket, prompt, submission, media, wasRunning, queued = false, spoken = spoken, onSent = onSent) }
                    SendMode.Queue -> withSession(socket) { submit(socket, prompt, submission, media, wasRunning, queued = true, onSent = onSent) }
                    // When the agent cannot take it that way (the reply just ended, or it is between steps),
                    // the words become an ordinary message, waiting if a reply is still running.
                    SendMode.Steer, SendMode.Redirect ->
                        correct(socket, way, prompt, onSent)
                            ?: withSession(socket) { submit(socket, prompt, submission, media, wasRunning, queued = live.isRunning, onSent = onSent) }
                }
            } catch (e: HermesException) {
                if (!left) throw e
                // It left and no answer came back: the server may have it all the same. Taking it
                // back now could make two of it when the user sends it again; the next attach says
                // which it was.
                resend = prompt to submission
                val chat = storedId
                if (looping && chat != null) {
                    told = true
                    awaiting(UnconfirmedSend(text, shownAs, prompt, submission, after, chat))
                }
                when (fate(socket, Unconfirmed(bubble, prompt, after, wasRunning))) {
                    Fate.Taken -> {
                        resend = null
                        awaiting(null)
                        publish()
                        return
                    }
                    Fate.NotTaken -> reattached = true
                    Fate.Unknown -> Unit
                }
                throw e
            }
            resend = null
            live.retag(bubble, taken)
            publish()
        } catch (e: Exception) {
            if (e !is HermesException && e !is RpcException) throw e
            // A refusal is an answer: these words were not taken, and sent again they are a new message.
            if (e is RpcException) resend = null
            key?.let { if (reattached) live.withdraw(it) else live.sendFailed(it, wasRunning) }
            publish()
            // Staged pictures must not ride along with whatever is sent next.
            val current = this.socket ?: socket
            for (path in staged) {
                try {
                    current.chatCall("image.detach", buildJsonObject {
                        put("session_id", runtimeId)
                        put("path", path)
                    })
                } catch (_: HermesException) {
                } catch (_: RpcException) {
                }
            }
            // Only now, with nothing left to wait for before the caller has the words back.
            if (told) awaiting(null)
            throw e
        }
    }

    /**
     * Waits for the next attach to tell what became of [sent]. The socket is closed for it, so
     * that one follows also when the connection only went quiet.
     */
    private suspend fun fate(socket: GatewaySocket, sent: Unconfirmed): Fate {
        if (!looping) return Fate.Unknown
        unconfirmed = sent
        socket.close()
        // Attached again already, on another socket, before this was known to be waited for.
        this.socket?.takeIf { it !== socket && link == Link.Ready }?.close()
        try {
            return sent.fate.await()
        } finally {
            if (unconfirmed === sent) unconfirmed = null
        }
    }

    /**
     * Whether the live session, as [snapshot] tells it, holds [sent]: as the turn in progress, a
     * correction to it, or waiting in the queue.
     */
    private fun holds(snapshot: JsonObject, sent: Unconfirmed): Boolean {
        val words = splitAttachments(sent.prompt).text.trim()
        fun same(text: String?) = text != null && (text == sent.prompt || splitAttachments(text).text.trim() == words)
        val inflight = snapshot["inflight"] as? JsonObject
        // A reply that was already running has a prompt of its own, which may read the same.
        val opened = snapshot.bool("running") == true && !sent.wasRunning && same(inflight?.string("user"))
        val corrected = (inflight?.get("corrections") as? JsonArray).orEmpty().any { same((it as? JsonPrimitive)?.content) }
        val waiting = same((snapshot["queued"] as? JsonObject)?.string("user")) ||
            (snapshot["pending"] as? JsonArray).orEmpty().any { same((it as? JsonObject)?.string("text")) }
        return opened || corrected || waiting
    }

    /**
     * Settles a send that was never answered, now that the server's own account of the chat was
     * read again: the live session holds the message, or it is a stored row that was not there
     * before. Otherwise the server never had it. Only called with one of the two known: see [attach].
     *
     * @param reloaded the stored transcript was read again, so [sentSince] speaks of it as it is now
     */
    private fun settleUnconfirmed(snapshot: JsonObject, reloaded: Boolean) {
        val sent = unconfirmed ?: return
        unconfirmed = null
        val taken = holds(snapshot, sent) || (reloaded && sentSince(sent.after, splitAttachments(sent.prompt).text.trim()))
        sent.fate.complete(if (taken) Fate.Taken else Fate.NotTaken)
    }

    /** Runs a call that names the live session; if the server forgot the session, attaches again, once. */
    private suspend fun <T> withSession(socket: GatewaySocket, call: suspend () -> T): T =
        try {
            call()
        } catch (e: RpcException) {
            // Idle reap or a server restart.
            if (socket.hello.sessionAuthority || e.code != SESSION_NOT_FOUND || storedId == null) throw e
            resume(socket)
            call()
        }

    private suspend fun attach(socket: GatewaySocket, image: OutgoingImage): String {
        val result = socket.chatCall(
            "image.attach_bytes",
            buildJsonObject {
                put("session_id", runtimeId)
                put("content_base64", Base64.getEncoder().encodeToString(image.bytes))
                put("filename", image.name)
            },
            timeoutMillis = 120_000,
        )
        return result.string("path") ?: throw HermesException.NotHermes()
    }

    /** @return the reference to put in the message, `@file:<path>` */
    private suspend fun attach(socket: GatewaySocket, file: OutgoingFile, upload: StagedChatFile?): String {
        val result = socket.chatCall(
            "file.attach",
            buildJsonObject {
                put("session_id", runtimeId)
                if (upload == null) {
                    put("data_url", "data:${file.mime};base64," + Base64.getEncoder().encodeToString(file.bytes))
                } else {
                    put("path", upload.path)
                    upload.descriptor?.let { put("staged_upload", it) }
                }
                put("name", file.name)
            },
            timeoutMillis = 120_000,
        )
        return result.string("ref_text") ?: throw HermesException.NotHermes()
    }

    private val authorityActions = setOf("prompt.cancel", "prompt.replace_queued", "prompt.steer_queued",
        "prompt.resolve_unknown", "prompt.receipt", "rollback.session_diff", "session.account_usage")
    internal fun clarificationChoices() = JsonArray(live.snapshot().pending.filterIsInstance<ClarifyRequest>().filter { it.generation == null }.flatMap { request ->
        request.questions.map { question -> buildJsonObject {
            put("request_id", request.id)
            put("question_id", question.qid)
            put("question", question.question)
        } }
    })
    internal val hasServerQueue get() = socket?.hello?.sessionAuthority == true
    internal val chatActions get() = additionalChatOperations.filter { operation ->
        when (operation.route) {
            in authorityActions -> hasServerQueue
            "session.undo" -> !hasServerQueue
            "clarify.lock" -> live.snapshot().pending.any { it is ClarifyRequest && it.generation == null }
            else -> true
        }
    }

    internal suspend fun serverQueue(): JsonElement {
        val connected = socket ?: throw HermesException.Unreachable(IOException("Not connected"))
        require(connected.hello.sessionAuthority)
        ensureLive(connected)
        return resume(connected)["pending"] ?: JsonArray(emptyList())
    }

    internal suspend fun rewindSnapshot(): RewindSnapshot {
        val connected = socket ?: throw HermesException.Unreachable(IOException("Not connected"))
        ensureLive(connected)
        val snapshot = connected.chatCall("session.resume", buildJsonObject {
            put("session_id", storedId ?: runtimeId)
            put("inline_images", false)
            profile()?.let { put("profile", it) }
        })
        return RewindSnapshot.from(snapshot)
    }

    internal suspend fun rewind(snapshot: RewindSnapshot, row: Long): JsonObject {
        val connected = socket ?: throw HermesException.Unreachable(IOException("Not connected"))
        val index = snapshot.turns.indexOfFirst { it.id == row }
        if (index < 0 || snapshot.runtime != runtimeId) throw HistoryChanged()
        val receipt = if (connected.hello.sessionAuthority) {
            val revision = snapshot.revision ?: throw HermesException.NotHermes()
            val generation = snapshot.generation ?: throw HermesException.NotHermes()
            connected.chatCall("session.mutate", buildJsonObject {
                put("session_id", snapshot.runtime)
                put("request_id", UUID.randomUUID().toString())
                put("expected_revision", revision)
                put("expected_generation", generation)
                put("operation", "rewind")
                putJsonObject("payload") { put("target_message_id", row) }
            })
        } else {
            if (rewindSnapshot() != snapshot || socket !== connected) throw HistoryChanged()
            executeSlash(connected, "/undo " + (snapshot.turns.size - index))
        }
        refreshStored()
        return receipt
    }

    private val connector = MutableStateFlow<JsonObject?>(null)
    internal val connectorCard = connector.asStateFlow()
    internal val sessionControls = MutableStateFlow<JsonObject?>(null)

    private fun updateConnector(next: JsonObject) {
        val old = connector.value
        if (old != null && old.string("op_id") == next.string("op_id") &&
            (next.int("seq") ?: 0) <= (old.int("seq") ?: 0)) return
        connector.value = next.takeUnless { it.bool("settled") == true }
    }

    // UNKNOWN_TARGET also uses 4004 and must leave the other targets on screen.
    private fun RpcException.isClosedConnector() =
        code == 4004 && (data as? JsonObject)?.string("reason") == "UNKNOWN_OPERATION"

    /** The browser can return before the provider finalizes sign-in. Only Hermes settles the card. */
    internal suspend fun refreshConnector(card: JsonObject) {
        val op = card.string("op_id") ?: return
        val current = socket ?: return
        val id = runtimeId ?: return
        fun stillOpen() = socket === current && runtimeId == id && connector.value?.string("op_id") == op
        if (!stillOpen()) return
        val params = buildJsonObject {
            putJsonObject("owner") { put("type", "session"); put("session_id", id) }
            put("op_id", op)
        }
        try {
            current.chatCall("connectors.operation.wake", params)
            if (!stillOpen()) return
            val snapshot = current.chatCall("connectors.operation.status", params)
            if (stillOpen() && snapshot.string("op_id") == op) updateConnector(snapshot)
        } catch (e: RpcException) {
            if (!e.isClosedConnector()) throw e
            if (stillOpen()) connector.value = null
        }
    }

    internal suspend fun answerConnector(card: JsonObject, target: String?, approve: Boolean, inputs: Map<String, String>) {
        require(card == connector.value)
        val current = socket ?: throw HermesException.Unreachable(IOException("Not connected"))
        val id = runtimeId ?: throw HermesException.NotHermes()
        val targets = (card["targets"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        val row = if (target == null) null else targets.single { it.string("name") == target && it.bool("resolved") != true }
        val allowed = (row?.get("required_env") as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        require(inputs.keys.all { key -> allowed.any { it.string("name") == key } })
        if (approve) require(allowed.filter { it.bool("required") == true }.all { !inputs[it.string("name")].isNullOrBlank() })
        val receipt = try {
            current.chatCall("connection.respond", buildJsonObject {
                putJsonObject("owner") { put("type", "session"); put("session_id", id) }
                put("op_id", requireNotNull(card.string("op_id")))
                putJsonObject("result") {
                    if (target == null) put("settled_by", "continue")
                    val answer = if (row == null) emptyList() else listOf(buildJsonObject {
                        put("name", target)
                        put("status", if (approve) "approved" else "skipped")
                        if (approve && inputs.isNotEmpty()) putJsonObject("env") {
                            inputs.filterValues { it.isNotBlank() }.forEach { (name, value) -> put(name, value) }
                        }
                    })
                    put("targets", JsonArray(answer))
                }
            })
        } catch (e: RpcException) {
            if (!e.isClosedConnector()) throw e
            if (socket === current && runtimeId == id && connector.value?.string("op_id") == card.string("op_id")) connector.value = null
            return
        }
        if (receipt.bool("settled") == true && connector.value?.string("op_id") == card.string("op_id")) connector.value = null
    }

    private fun replacementParams(body: JsonObject): JsonObject {
        val id = queuedEdit?.takeIf { it.first == body }?.second ?: UUID.randomUUID().toString()
        queuedEdit = body to id
        return JsonObject(body + ("submission_id" to JsonPrimitive(id)))
    }

    private var queuedEdit: Pair<JsonObject, String>? = null

    internal suspend fun chatAction(action: Operation, values: Map<String, String>): JsonObject {
        require(action in chatActions)
        if (action.route == "commands.catalog") return commandCatalogData()
        val connected = socket ?: throw HermesException.Unreachable(IOException("Not connected"))
        ensureLive(connected)
        val method = action.route
        if (method == "clarify.lock") {
            val request = live.snapshot().pending.filterIsInstance<ClarifyRequest>().single { it.id == values["request_id"] }
            return lockAnswer(request, values.getValue("question_id"), values["answer"]?.ifEmpty { null }) ?: JsonObject(emptyMap())
        }
        if (method == "session.control.read") sessionControls.value = null
        val inputs = action.prepare(values, null).body
        val result = withSession(connected) {
            val body = buildJsonObject {
                inputs.forEach { (key, value) -> put(key, value) }
                if (method !in setOf("subagent.roster", "session.events.stats"))
                    put("session_id", runtimeId ?: throw HermesException.NotHermes())
                if (method !in setOf("reload.mcp", "session.info")) profile()?.let { put("profile", it) }
            }
            val params = if (method == "prompt.replace_queued") replacementParams(body) else body
            try { connected.call(method, params, timeoutMillis = 120_000) }
            catch (e: RpcException) {
                if (method == "session.info" && e.code == -32601) lastSessionInfo ?: throw e else throw e
            }
        }
        if (method == "prompt.replace_queued") queuedEdit = null
        if (method == "session.undo") refreshStored()
        return result
    }

    private suspend fun sessionDiagnostic(method: String, process: String? = null): JsonObject {
        val connected = socket ?: throw HermesException.Unreachable(IOException("Not connected"))
        ensureLive(connected)
        return withSession(connected) {
            connected.chatCall(method, buildJsonObject {
                put("session_id", runtimeId ?: throw HermesException.NotHermes())
                if (method.startsWith("process.")) profile()?.let { put("profile", it) }
                process?.let { put("process_id", it) }
            })
        }
    }

    internal suspend fun contextBreakdown(): ContextBreakdown =
        HermesJson.decodeFromJsonElement(sessionDiagnostic("session.context_breakdown"))

    internal suspend fun processes(): List<BackgroundProcess> =
        HermesJson.decodeFromJsonElement<ProcessList>(sessionDiagnostic("process.list")).processes

    internal suspend fun killProcess(id: String) {
        val result = sessionDiagnostic("process.kill", id)
        when (result.string("status")) {
            "killed", "already_exited", "not_found" -> return
            else -> throw IOException(result.string("error") ?: "Process termination failed")
        }
    }

    /** Each control addresses a particular subagent of this attached session. */
    suspend fun controlAgent(agentId: String, action: AgentAction, text: String = ""): AgentResponse {
        val socket = socket ?: throw HermesException.Unreachable(IOException("Not connected"))
        val id = runtimeId ?: throw HermesException.NotHermes()
        val response = socket.chatCall(action.method, buildJsonObject {
            put("session_id", id)
            put("subagent_id", agentId)
            if (action == AgentAction.Steer) put("text", text)
        })
        return when (action) {
            AgentAction.Tail -> AgentResponse(response.bool("available") ?: throw HermesException.NotHermes(),
                response.string("text").orEmpty(), response.bool("truncated") == true)
            AgentAction.Stop -> AgentResponse(response.bool("found") ?: throw HermesException.NotHermes())
            AgentAction.Steer -> AgentResponse(when (response.string("status")) {
                "queued" -> true
                "rejected" -> false
                else -> throw HermesException.NotHermes()
            })
        }
    }

    internal suspend fun reportActivity(idleSeconds: Double, visible: Boolean) {
        val current = socket ?: return
        val id = storedId ?: runtimeId ?: return
        if (!acceptsActivity || id.length > 256) return
        try {
            current.call("client.activity", buildJsonObject {
                put("sessions", JsonArray(if (visible) listOf(JsonPrimitive(id)) else emptyList()))
                put("idle_seconds", idleSeconds)
                put("basis", "page")
                put("can_alert", visible)
                put("away", !visible)
            })
        } catch (_: HermesException) { /* Disconnecting drops this socket's presence. */ }
        catch (_: RpcException) { /* A dashboard can disable presence while running. */ }
    }

    internal suspend fun approvalVisible(request: ApprovalRequest) {
        val current = socket ?: return
        if (current.hello.sessionAuthority || request.requestId.isBlank() || request !in live.snapshot().pending) return
        val params = buildJsonObject {
            put("session_id", runtimeId ?: return)
            put("request_id", request.requestId)
            profile()?.let { put("profile", it) }
        }
        try { current.call("approval.received", params) }
        catch (_: RpcException) { /* Older dashboards have no receipt. The card still accepts an answer. */ }
        catch (_: HermesException) { /* On reconnect the server sends pending approvals again. */ }
    }

    /**
     * Stops the running turn, and only that: where the server keeps the queue, what is queued runs
     * next as after any reply. The turn's end arrives as events; this only asks.
     */
    suspend fun interrupt(): Boolean {
        val socket = socket ?: return false
        val runtime = runtimeId ?: return false
        val result = socket.chatCall("session.interrupt", buildJsonObject {
            put("session_id", runtime)
            if (socket.hello.sessionAuthority) put("execution_generation", generation)
        })
        return result.bool("interrupted") != false && result.string("status") !in setOf("not_interrupted", "rejected", "failed")
    }

    /** A local waiting message must never fall back to a fresh submission if the turn just ended. */
    internal suspend fun steerWaiting(text: String) {
        val current = socket ?: throw HistoryChanged()
        val runtime = runtimeId ?: throw HistoryChanged()
        val turn = generation
        val after = newestRow()
        if (!live.isRunning || text.isBlank()) throw HistoryChanged()
        val tag = correct(current, SendMode.Steer, text) ?: throw HistoryChanged()
        if (current === socket && runtime == runtimeId && turn == generation && live.isRunning) {
            live.sent(live.addUser(text, tag = tag), after)
            publish()
        }
    }

    internal suspend fun steerQueued(input: QueuedPrompt) {
        val current = socket ?: throw HistoryChanged()
        val runtime = runtimeId ?: throw HistoryChanged()
        val turn = generation
        val snapshot = live.snapshot()
        if (!current.hello.sessionAuthority || !snapshot.running || snapshot.queueHeld || !input.steerable) throw HistoryChanged()
        val key = snapshot.queueByKey.entries.singleOrNull { it.value == input }?.key ?: throw HistoryChanged()
        val after = newestRow()
        val receipt = current.chatCall("prompt.steer_queued", buildJsonObject {
            put("session_id", runtime)
            put("admission_id", input.id)
        })
        if (receipt.string("status") != "started" || receipt.string("admission_id") != input.id) throw HistoryChanged()
        if (current === socket && runtime == runtimeId && turn == generation && live.isRunning) {
            prefixKey(replayEpoch)?.let { prefixes.accepted(it, turn, input.text) }
            live.confirmSteer(key, input, after)
            publish()
        }
    }

    /** Only withdraw a still-queued admission. Hermes also accepts cancel for a started
     * turn, so check the receipt first and never interrupt the session as a fallback. */
    internal suspend fun changeQueued(input: QueuedPrompt, text: String?) {
        val current = socket ?: throw HistoryChanged()
        val runtime = runtimeId ?: throw HistoryChanged()
        fun present() = current === socket && runtimeId == runtime && current.hello.sessionAuthority &&
            input in live.snapshot().queueByKey.values
        if (!present()) throw HistoryChanged()
        val target = buildJsonObject {
            put("session_id", runtime)
            put("admission_id", input.id)
        }
        if (text == null) {
            val receipt = current.chatCall("prompt.receipt", target)
            if (receipt.string("status") != "queued" || !present()) throw HistoryChanged()
            current.chatCall("prompt.cancel", target)
        } else {
            if (!input.editable || text.isBlank() || text == input.text) throw HistoryChanged()
            // Reuse the submission id on an exact retry after an uncertain acknowledgement.
            val body = JsonObject(target + ("text" to JsonPrimitive(text)))
            current.chatCall("prompt.replace_queued", replacementParams(body))
            queuedEdit = null
        }
    }

    /**
     * Lets a queue the server holds run again. This app never asks for the hold, but another client
     * can, with its stop. Sending a new message does the same.
     */
    suspend fun resumeQueue() {
        val socket = socket ?: throw HermesException.Unreachable(IOException("Not connected"))
        val runtime = runtimeId ?: return
        socket.chatCall("prompt.resume_queue", buildJsonObject { put("session_id", runtime) })
    }

    /**
     * Gives up the replies the server lost to a restart: it cannot say how they ended, and holds
     * everything queued behind them until it is told they will not be waited for.
     */
    suspend fun discardLost() {
        val socket = socket ?: throw HermesException.Unreachable(IOException("Not connected"))
        val runtime = runtimeId ?: return
        for (turn in live.snapshot().lost) {
            socket.chatCall("prompt.resolve_unknown", buildJsonObject {
                put("session_id", runtime)
                put("admission_id", turn.admissionId)
                put("execution_generation", turn.generation)
            })
        }
    }

    /** Answers an approval with one of its [ApprovalRequest.choices]. */
    suspend fun answer(request: ApprovalRequest, choice: String) {
        val socket = socket ?: throw HermesException.Unreachable(IOException("Not connected"))
        if (request.generation != null) {
            socket.chatCall("approval.respond", buildJsonObject {
                put("session_id", runtimeId)
                put("prompt_id", request.id)
                put("execution_generation", request.generation)
                put("choice", choice)
            })
        } else if (request.requestId.isEmpty()) {
            socket.respond(JsonPrimitive(request.id), buildJsonObject { put("choice", choice) })
        } else {
            socket.chatCall(
                "approval.respond",
                buildJsonObject {
                    put("session_id", runtimeId.orEmpty())
                    put("request_id", request.requestId)
                    put("choice", choice)
                },
            )
        }
        live.removeRequest(request.id)
        publish()
    }

    /**
     * Saves the answer to one question of a clarify request, or skips it with null.
     *
     * @return the server's answer, or null when the request no longer waits here: answered or
     *   withdrawn a moment ago, with the card still on screen
     */
    internal suspend fun lockAnswer(request: ClarifyRequest, question: String, answer: String?): JsonObject? {
        require(request.generation == null && request.questions.any { it.qid == question })
        if (live.snapshot().pending.none { it is ClarifyRequest && it.id == request.id && it.owner == request.owner }) return null
        if (request.owner != null && request.owner !in commandOwners) return null
        val connected = socket ?: throw HermesException.Unreachable(IOException("Not connected"))
        val result = connected.chatCall("clarify.lock", buildJsonObject {
            put("request_id", request.id)
            put("question_id", question)
            put("answer", answer?.let(::JsonPrimitive) ?: JsonNull)
            profile()?.let { put("profile", it) }
        })
        when (result.string("status")) {
            "expired" -> live.removeRequest(request.id)
            "ok" -> if ((result["remaining"] as? JsonArray)?.isEmpty() == true) live.removeRequest(request.id)
                else live.recordLock(request.id, question, answer)
        }
        publish()
        return result
    }

    /**
     * Answers a clarify request in one go.
     *
     * @param answers by question id; a missing key preserves the server answer, an explicit null skips the question.
     * A multi-select answer is a JSON array in a string.
     */
    suspend fun answer(request: ClarifyRequest, answers: Map<String, String?>, cancelled: Boolean = false) {
        if (request !in live.snapshot().pending || (request.owner != null && request.owner !in commandOwners)) return
        val socket = socket ?: throw HermesException.Unreachable(IOException("Not connected"))
        if (request.generation != null) {
            socket.chatCall("clarify.respond", buildJsonObject {
                put("session_id", runtimeId)
                put("execution_generation", request.generation)
                put("prompt_id", request.id)
                put("answer", answers[request.questions.single().qid].orEmpty())
            })
        } else socket.respond(
            JsonPrimitive(request.id),
            buildJsonObject {
                putJsonObject("answers") {
                    for (question in request.questions) {
                        if (question.qid !in answers) continue
                        val answer = answers[question.qid]
                        if (answer == null) put(question.qid, JsonNull) else put(question.qid, answer)
                    }
                }
                put("outcome", if (cancelled) "cancelled" else "submitted")
            },
        )
        live.removeRequest(request.id)
        publish()
    }

    /**
     * Answers a request for a password or a key. An empty [value] declines it.
     * The value is passed on and not kept.
     */
    internal fun answerSetup(request: SetupRequest, answer: JsonObject) {
        val current = socket ?: return
        if (request !in live.snapshot().pending) return
        current.respond(JsonPrimitive(request.id), answer)
        live.removeRequest(request.id)
        publish()
    }

    fun answer(request: SecretRequest, value: String) {
        if (request !in live.snapshot().pending) return
        val socket = socket ?: return
        if (!socket.respond(JsonPrimitive(request.id), buildJsonObject { put("value", value) })) return
        live.removeRequest(request.id)
        publish()
    }

    /**
     * Attaches to the chat: subscribes to its events, re-reads its stored transcript, then takes
     * over the live state.
     */
    private suspend fun attach(socket: GatewaySocket, snapshotOnly: Boolean = false) {
        val stored = storedId
        if (stored == null) {
            // A chat that does not exist yet. Once it does, what the caller read before covers
            // none of it: every later attach must read the stored transcript.
            reloadOnAttach = true
            // Nor is there anything to ask the server about by name.
            unconfirmed?.fate?.complete(Fate.Unknown)
            return
        }
        // Subscribe before reading history, on a new connection as after an overflow, which retires
        // the subscription: this socket's queue then covers anything committed during that read.
        // Read first, a reply that ended before the subscription would be cut short in what was
        // read, and nothing would say so: the snapshot reports an idle chat.
        val recovering = recoveryDue || snapshotOnly
        val snapshot = resume(socket)
        // What the caller read stops inside a turn, and the session is idle: the turn ended after
        // that read, so its end is stored and was not read. An idle session whose transcript ends
        // with a finished reply, the usual case, is not read again.
        val endedMeanwhile = !reloadOnAttach && snapshot.bool("running") != true && cutShort()
        val reloaded = if (reloadOnAttach || recovering || endedMeanwhile) reload(stored) else true
        reloadOnAttach = true
        if (recovering && !reloaded) throw HermesException.Unreachable(IOException("Could not restore chat history"))
        // A send that was never answered and that the live session does not hold is settled by the
        // stored transcript alone. Unread, it says nothing: calling the message lost would hand it
        // back to be sent a second time. The attach is given up, and the next one reads again.
        if (!reloaded && unconfirmed?.let { !holds(snapshot, it) } == true) {
            throw HermesException.Unreachable(IOException("Could not read chat history to settle a message"))
        }
        val requests = (snapshot["open_requests"] as? JsonArray).orEmpty().mapNotNull { element ->
            val request = element as? JsonObject ?: return@mapNotNull null
            val id = request.string("id") ?: return@mapNotNull null
            val method = request.string("method").orEmpty()
            val params = request["params"] as? JsonObject ?: JsonObject(emptyMap())
            if (foreignChoice(method, params)) return@mapNotNull null
            LiveTranscript.parseRequest(id, method, params)
                ?: null.also { decline(socket, JsonPrimitive(id), method) }
        }
        val prompts = (snapshot["prompts"] as? JsonArray).orEmpty().mapNotNull { row ->
            (row as? JsonObject)?.let { authorityPrompt(it) }
        }
        val running = snapshot.bool("running") == true
        live.reset(running, requests + prompts, clearItems = reloaded)
        live.setTodos((snapshot["todo_state"] as? JsonObject)?.let(::parseTodos))
        reloadAtTurnEnd = running || !reloaded
        val epoch = snapshot.string("replay_epoch") ?: socket.hello.replayEpoch
        val saved = prefixKey(epoch)?.let(prefixes::take)?.takeIf { running && reloaded }
        saved?.let(live::offerPrefix)
        val previousSeq = if (replayEpoch == epoch && lastSeq > 0) lastSeq else
            disconnectedAt?.takeIf { it.session == runtimeId && it.epoch == epoch }?.seq
                ?: saved?.seq?.takeIf { it > 0 }
        disconnectedAt = null
        if (replayEpoch != epoch) lastSeq = 0
        replayEpoch = epoch
        if (recovering) lastSeq = (snapshot["last_sequence"] as? JsonPrimitive)?.longOrNull ?: 0
        val inflight = snapshot["inflight"] as? JsonObject
        if (snapshotOnly) {
            runtimeId?.let { noticeStore.releaseSession(noticeProfile, epoch, it, lastSeq) }
            if (running) {
                val text = inflight?.string("assistant")
                if (!text.isNullOrEmpty()) live.restoreText(text)
                else if (lastSeq > 128) {
                    // The full journal was evicted. Try one recent window up to the
                    // resume watermark. The socket owns all later frames.
                    recoverRecentText(readReplay(socket, epoch, lastSeq - 128, textThrough = lastSeq).orEmpty())
                }
            }
        } else if (!running) {
            // An idle session can have withdrawn its last notice while this viewer was away.
            val cursor = runtimeId?.let { noticeStore.cursor(noticeProfile, epoch, it) }
            if (cursor != null && readReplay(socket, epoch, cursor) == null) {
                recoveryDue = true
                return attach(socket, snapshotOnly = true)
            }
        } else if (reloaded) {
            // The journal may have evicted the start of a long turn but still hold
            // every frame since this viewer disconnected. Only reuse a matching cursor.
            val events = readReplay(socket, epoch, 0)
                ?: previousSeq?.let { readReplay(socket, epoch, it) }?.takeIf { tail ->
                    tail.any { it.type == "message.delta" &&
                        live.previousText(it.payload.string("turn_id"), it.payload.int("segment")) != null }
                }
            if (events == null) {
                recoveryDue = true
                return attach(socket, snapshotOnly = true)
            }
            val soFar = inflight?.string("assistant")
            if (!replay(stored, soFar, events) && !soFar.isNullOrEmpty() &&
                (events.none { it.type == "message.delta" } || "last_sequence" in snapshot)) {
                // Even an empty or evicted replay can have a complete in-flight snapshot.
                // Frames after this watermark extend it, not a second, tail-only bubble.
                live.restoreText(soFar)
                lastSeq = maxOf(lastSeq, (snapshot["last_sequence"] as? JsonPrimitive)?.longOrNull ?: 0)
            }
            if (live.snapshot().coversOpenTurn) {
                // The stored transcript is cut where the open reply begins; a message that waits
                // behind that reply is stored after the cut and is shown from here instead.
                live.setOpenPrompt(inflight?.string("user"))
                (snapshot["queued"] as? JsonObject)?.string("user")?.takeIf { it.isNotBlank() }?.let {
                    live.addUser(splitAttachments(it), UserTag.Queued)
                }
            }
        }
        val key = prefixKey(epoch)
        if (!running || !live.isRunning) key?.let(prefixes::forgetSteers)
        else if (reloaded) live.restoreInputs(snapshot, key?.let { prefixes.acceptedFor(it, generation) }.orEmpty())
        if (socket.hello.sessionAuthority) live.applyServerQueue(snapshot)
        if (socket.hello.sessionAuthority && reloaded) {
            for (row in (snapshot["pending"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()) {
                if (row.string("display_kind") != "hidden" && row.string("status") == "queued" &&
                    row.string("admission_id") == null && row.bool("steering") != true) {
                    row.string("text")?.takeIf(String::isNotBlank)?.let { live.addUser(it, tag = UserTag.Queued) }
                }
            }
        }
        recoveryDue = false
        // Agents at work in the background: a delegation leaves them behind when its reply ends.
        try {
            val agents = socket.chatCall("subagent.list", buildJsonObject { put("session_id", runtimeId) })
            (agents["subagents"] as? JsonArray).orEmpty().forEach { (it as? JsonObject)?.let(live::addAgent) }
        } catch (_: RpcException) {
            // A server without the list: an agent's card then appears with its next event.
        }
        // Last, so that whoever waits for it goes on with the chat attached.
        settleUnconfirmed(snapshot, reloaded)
    }

    /** Never replay an earlier turn's prompts, tools or completed text from a partial journal. */
    private fun recoverRecentText(events: List<Inbound.Event>) {
        val boundary = events.indexOfLast {
            !it.settlesQueueOnly() && when (it.type) {
                "message.start", "message.interim", "message.complete", "error", "tool.start" -> true
                else -> false
            }
        }
        val deltas = events.drop(boundary + 1).filter { it.type == "message.delta" }
        val last = deltas.lastOrNull()?.payload ?: return
        val turn = last.string("turn_id") ?: return
        val segment = last.int("segment") ?: return
        val piece = deltas.takeLastWhile {
            it.payload.string("turn_id") == turn && it.payload.int("segment") == segment &&
                it.payload.int("offset") != null
        }
        if (piece.isEmpty()) return
        if (piece.first().payload.int("offset") == 0 || live.previousText(turn, segment) != null) {
            piece.forEach { live.apply(it, replayed = true) }
        } else {
            // Confirm a disjoint tail against the next live delta before showing it.
            live.offerTail(piece)
        }
    }

    private suspend fun readReplay(
        socket: GatewaySocket,
        epoch: String,
        after: Long,
        textThrough: Long? = null,
    ): List<Inbound.Event>? {
        val kept = try {
            socket.chatCall(
                "session.events.since",
                buildJsonObject {
                    put("session_id", runtimeId)
                    put("last_seen", after)
                    if (socket.hello.sessionAuthority && epoch.isNotEmpty()) put("replay_epoch", epoch)
                },
            )
        } catch (_: RpcException) {
            return emptyList()
        }
        if (kept.bool("snapshot_required") == true) return null
        val journalEpoch = kept.string("epoch")
        if (!journalEpoch.isNullOrEmpty() && epoch.isNotEmpty() && journalEpoch != epoch) return null
        return (kept["events"] as? JsonArray).orEmpty().mapNotNull { element ->
            val event = element as? JsonObject ?: return@mapNotNull null
            val frame = Inbound.Event(
                type = event.string("type") ?: return@mapNotNull null,
                sessionId = event.string("session_id").orEmpty(),
                payload = event["payload"] as? JsonObject ?: JsonObject(emptyMap()),
                seq = (event["seq"] as? JsonPrimitive)?.longOrNull,
                replayEpoch = event.string("replay_epoch"),
            )
            if (frame.sessionId.isNotEmpty() && frame.sessionId != runtimeId) return@mapNotNull null
            if (!frame.replayEpoch.isNullOrEmpty() && epoch.isNotEmpty() && frame.replayEpoch != epoch) return@mapNotNull null
            // A text-only recovery must not resurrect notifications or touch their cursor.
            if (textThrough != null) return@mapNotNull frame.takeIf { it.seq != null && it.seq <= textThrough }
            if (noticeStore.apply(noticeProfile, epoch, frame)) null else frame
        }
    }

    /**
     * Catches up on a reply that is already under way, so that it is shown from its beginning
     * rather than from where the client came in.
     *
     * The server keeps the last few hundred events of a chat. While they still hold the reply's
     * start, the reply is rebuilt from them in full. A fast model streams past that within
     * seconds; then only the text being written is completed, from [soFar], and the earlier
     * steps of the reply are the ones the stored transcript already has.
     *
     * @param soFar the reply's whole text up to the moment of attaching (`inflight.assistant`)
     */
    private suspend fun replay(stored: String, soFar: String?, events: List<Inbound.Event>): Boolean {
        // Earlier replies are in the stored transcript already; only the one in progress is wanted.
        val start = events.indexOfLast { it.type == "message.start" }
        val turn = if (start >= 0) events.subList(start, events.size) else openText(events, soFar) ?: run {
            if (soFar.isNullOrEmpty()) recoverRecentText(events)
            return false
        }
        // Historical queue snapshots can replay the opening admission as a second user
        // message. The attach snapshot supplies the current queue after this full replay.
        turn.forEach { event ->
            val frame = if (event.type == "session.info") event.copy(payload = JsonObject(event.payload - "pending")) else event
            live.apply(frame, replayed = true)
        }
        // What arrives from now on with a number up to this one was just applied.
        lastSeq = maxOf(lastSeq, events.last().seq ?: 0)
        // Only these end a reply for certain. A `session.info` saying "not running" can be a late
        // one from the reply before, overtaken by this reply's start (seen on a real server).
        if (turn.any { (it.type == "message.complete" && !it.settlesQueueOnly()) || it.type == "error" }) {
            // It finished in the meantime: the stored transcript has all of it.
            if (reload(stored)) {
                live.remove(live.keys())
                reloadAtTurnEnd = false
            }
        } else if (start >= 0) {
            live.coversOpenTurn()
        }
        return true
    }

    /**
     * For a reply whose start is no longer among the kept [events]: the events from the first
     * kept chunk of the text now being written, preceded by a chunk that supplies the part of
     * that text which came before. Null when that part cannot be told with confidence.
     */
    private fun openText(events: List<Inbound.Event>, soFar: String?): List<Inbound.Event>? {
        fun Inbound.Event.piece() = if (type == "message.delta") payload.string("turn_id") to payload.int("segment") else null
        val piece = events.lastOrNull { it.type == "message.delta" }?.piece() ?: return null
        if (piece.first == null || piece.second == null) return null
        val first = events.indexOfFirst { it.piece() == piece }
        val offset = events[first].payload.int("offset") ?: return null
        val tail = events.subList(first, events.size)
        if (offset == 0) return tail
        // appendText can join overlapping or adjacent chunks to the disconnected bubble.
        val previous = live.previousText(piece.first, piece.second)
        if (previous != null && offset <= previous.length) return tail
        // [soFar] ends somewhere inside the kept chunks: where it does tells where this text starts in it.
        val text = soFar ?: return null
        val keptText = tail.filter { it.piece() == piece }.joinToString("") { it.payload.string("text").orEmpty() }
        val overlap = (keptText.length downTo 1).firstOrNull { text.endsWith(keptText.substring(0, it)) } ?: return null
        if (overlap < minOf(keptText.length, MIN_OVERLAP)) return null
        val from = text.length - overlap - offset
        if (from < 0) return null
        val before = Inbound.Event(
            type = "message.delta",
            sessionId = events[first].sessionId,
            payload = buildJsonObject {
                put("text", text.substring(from, from + offset))
                put("turn_id", piece.first)
                put("segment", piece.second)
                put("offset", 0)
            },
        )
        return listOf(before) + tail
    }

    /** `session.resume`: makes this socket receive the chat's events. Sets [runtimeId]. */
    private suspend fun resume(socket: GatewaySocket): JsonObject {
        val snapshot = socket.chatCall(
            "session.resume",
            buildJsonObject {
                put("session_id", storedId)
                put("cols", COLUMNS)
                put("omit_messages", true)
                profile()?.let { put("profile", it) }
            },
            timeoutMillis = 60_000,
        )
        adopt(snapshot)
        (snapshot.string("stored_session_id") ?: snapshot.string("session_key") ?: snapshot.string("resumed"))?.takeIf { it.isNotEmpty() }?.let { storedId = it }
        return snapshot
    }

    /** `session.create`: a new chat. Its row is written by the first message, not by this call. */
    private suspend fun create(socket: GatewaySocket) {
        // A retry of this call must not create a second chat.
        val key = UUID.randomUUID().toString()
        val cwd = startFolder
        suspend fun create(source: String?) = socket.chatCall(
            "session.create",
            buildJsonObject {
                if (socket.hello.sessionAuthority) {
                    put("request_id", key)
                    put("source", "gui")
                } else {
                    put("cols", COLUMNS)
                    put("idempotency_key", key)
                    source?.let { put("source", it) }
                }
                profile()?.let { put("profile", it) }
                cwd?.let {
                    put("cwd", it)
                    put("cwd_explicit", true)
                }
            },
        )
        val created = try {
            create(CLIENT_KIND)
        } catch (e: RpcException) {
            // A server too old to know the parameter refuses it by name: the chat is made without.
            if (socket.hello.sessionAuthority || e.code != BAD_PARAMS) throw e
            create(null)
        }
        adopt(created)
        replayEpoch = created.string("replay_epoch") ?: socket.hello.replayEpoch
        created.string("stored_session_id")?.takeIf { it.isNotEmpty() }?.let { storedId = it }
    }

    private fun adopt(result: JsonObject) {
        val runtime = result.string("session_id") ?: throw HermesException.NotHermes()
        // Events are numbered per runtime session.
        if (runtime != runtimeId) {
            lastSeq = 0
            sessionControls.value = null
        }
        connector.value = result["pending_connection"] as? JsonObject
        runtimeId = runtime
        generation = (result["execution_generation"] as? JsonPrimitive)?.longOrNull ?: 0L
        // Create and a cold resume answer before the agent exists; a `session.info` event follows when it does.
        agentBuilt = CompletableDeferred<Unit>().also { if ("authority_epoch" in result) it.complete(Unit) }
        (result["info"] as? JsonObject)?.let(live::applyInfo)
    }

    /** What the server did with a request to change the chat's model. */
    class ModelChange(
        /** Nothing was changed: the pick needs the user's consent, explained by [message]. */
        val confirmRequired: Boolean,
        val message: String,
        /** A reply is running; the change applies from the next one. */
        val deferred: Boolean,
    )

    /**
     * Switches this chat to another model, creating the chat first if it does not exist yet.
     *
     * @param confirmed the user accepted the warning of an earlier [ModelChange.confirmRequired]
     */
    private val modelConfirmations = mutableMapOf<Triple<String, String, String>, String>()

    suspend fun setModel(provider: String, model: String, confirmed: Boolean = false): ModelChange {
        val current = socket ?: throw HermesException.Unreachable(IOException("Not connected"))
        val result = if (current.hello.sessionAuthority) {
            ensureLive(current)
            val id = runtimeId ?: throw HermesException.NotHermes()
            val key = Triple(id, provider, model)
            val response = current.mutateSession(id, profile(), "model", buildJsonObject {
                put("provider", provider)
                put("model", model)
                if (confirmed) modelConfirmations[key]?.let { put("confirm", it) }
            })
            modelConfirmations.remove(key)
            response.string("confirm")?.let { if (response.bool("confirm_required") == true) modelConfirmations[key] = it }
            response
        } else configSet("model", "$model --provider $provider --session") {
            if (confirmed) put("confirm_expensive_model", true)
        }
        return ModelChange(
            confirmRequired = result.bool("confirm_required") == true,
            message = (result.string("confirm_message") ?: result.string("warning")).orEmpty(),
            deferred = result.bool("deferred") == true,
        )
    }

    /** Sets how hard the model thinks in this chat. */
    suspend fun setReasoning(level: String) {
        val current = socket ?: throw HermesException.Unreachable(IOException("Not connected"))
        val accepted = try {
            configSet("reasoning", level) {}.string("value") ?: return
        } catch (e: RpcException) {
            val reason = (e.data as? JsonObject)?.string("reason") ?: e.message
            // Some authority gateways reject the legacy setting verb for this key.
            if (!current.hello.sessionAuthority || reason != "invalid_params") throw e
            val id = runtimeId ?: throw HermesException.NotHermes()
            current.mutateSession(id, profile(), "reasoning", buildJsonObject { put("effort", level) })
            level
        }
        live.applyInfo(buildJsonObject { put("reasoning_effort", accepted) })
        publish()
    }

    /** Sets how fast this chat's replies are served, as a [REPLY_SPEEDS] word. Only this chat changes. */
    suspend fun setSpeed(speed: String) {
        val accepted = configSet("fast", speed) {}.string("value") ?: return
        live.applyInfo(buildJsonObject { put("service_tier", accepted) })
        publish()
    }

    /**
     * Puts an emoji on a stored message, takes it off when it is the one already there, or
     * clears the user's reaction with null.
     *
     * @param rowId the stored message's row id, when it is known
     * @param newestRole otherwise `assistant` or `user`: the chat's newest message of that kind
     * @return the row id of the message and its reactions after the change
     * @throws HermesException
     * @throws RpcException
     */
    suspend fun react(rowId: Long?, newestRole: String?, emoji: String?): Reacted {
        val socket = socket ?: throw HermesException.Unreachable(IOException("Not connected"))
        ensureLive(socket)
        val result = withSession(socket) {
            socket.chatCall(
                "message.react",
                buildJsonObject {
                    put("session_id", runtimeId)
                    if (rowId != null) put("row_id", rowId) else put("newest_role", newestRole)
                    put("emoji", emoji)
                },
            )
        }
        return Reacted((result["row_id"] as? JsonPrimitive)?.longOrNull ?: rowId, parseReactions(result["reactions"]))
    }

    /**
     * Makes a new chat that holds the given messages, as a branch of this one. This chat is left
     * as it is. The call goes out on a connection of its own: the server attaches the calling
     * connection to the new chat, and this one belongs to the old.
     *
     * @param messages role (`user` or `assistant`) and text, oldest first
     * @return the stored id of the new chat
     * @throws HermesException
     * @throws RpcException
     */
    suspend fun branch(messages: List<Pair<String, String>>, throughRow: Long? = null): String {
        val parent = storedId ?: throw HermesException.NotHermes()
        val other = session.withTicket { server, ticket -> GatewaySocket.open(http, server, ticket) }
        try {
            if (other.hello.sessionAuthority) {
                val row = requireNotNull(throughRow)
                val branch = other.mutateSession(parent, profile(), "branch", buildJsonObject { put("through_message_id", row) })
                return branch.string("branched_session_id") ?: throw HermesException.NotHermes()
            }
            val created = other.call(
                "session.create",
                buildJsonObject {
                    put("parent_session_id", parent)
                    put("messages", JsonArray(messages.map { (role, text) ->
                        buildJsonObject {
                            put("role", role)
                            put("content", text)
                        }
                    }))
                    put("cols", COLUMNS)
                    // A repeat of this call must not make a second branch.
                    put("idempotency_key", UUID.randomUUID().toString())
                    put("source", CLIENT_KIND)
                    profile()?.let { put("profile", it) }
                },
                timeoutMillis = 60_000,
            )
            return created.string("stored_session_id")?.takeIf { it.isNotEmpty() } ?: throw HermesException.NotHermes()
        } finally {
            other.close()
        }
    }

    private suspend fun executeSlash(socket: GatewaySocket, command: String): JsonObject {
        suspend fun call(owner: String?): JsonObject = socket.chatCall("slash.exec", buildJsonObject {
            put("session_id", runtimeId)
            put("command", command)
            owner?.let { put("ask_owner", it) }
        }, timeoutMillis = if (owner == null) 60_000 else Long.MAX_VALUE)
        if (!socket.hello.sessionAuthority) return call(null)
        val token = UUID.randomUUID().toString()
        commandOwners += token
        try {
            return call(token)
        } catch (e: RpcException) {
            // v0.23.5 rejects the extra parameter during parsing, before executing the command.
            if (e.message != "invalid_params" && (e.data as? JsonObject)?.string("reason") != "invalid_params") throw e
        } finally {
            commandOwners -= token
            live.snapshot().pending.filterIsInstance<ClarifyRequest>().filter { it.owner == token }.forEach { live.removeRequest(it.id) }
            publish()
        }
        return call(null)
    }

    /** The commands this chat's profile offers. Works before the chat exists. */
    suspend fun catalog(): CommandCatalog = parseCatalog(commandCatalogData())

    private suspend fun commandCatalogData(): JsonObject {
        val socket = socket ?: throw HermesException.Unreachable(IOException("Not connected"))
        return socket.chatCall(
            "commands.catalog",
            buildJsonObject {
                runtimeId?.let { put("session_id", it) }
                profile()?.let { put("profile", it) }
            },
        )
    }

    /**
     * Runs a slash command, as typed ([line] starts with `/`).
     *
     * The server has two ways in: one runs commands in a helper process, the other resolves
     * skills and a few others into "send this instead". A skill goes to the second at once;
     * anything else to the first, and on to the second only when the first says so. An answer
     * from the second is final.
     *
     * @param isSkill whether a command name (with its `/`) is a skill, from the catalogue
     * @throws HermesException
     * @throws RpcException
     */
    suspend fun runCommand(line: String, isSkill: (String) -> Boolean = { false }): CommandResult {
        val socket = socket ?: throw HermesException.Unreachable(IOException("Not connected"))
        ensureLive(socket)
        var command = line.trim()
        repeat(MAX_ALIAS_HOPS) {
            val name = command.removePrefix("/").substringBefore(' ').lowercase()
            val argument = command.substringAfter(' ', "").trim()
            suspend fun dispatch() = withSession(socket) {
                socket.chatCall(
                    "command.dispatch",
                    buildJsonObject {
                        put("name", name)
                        put("arg", argument)
                        put("session_id", runtimeId)
                    },
                    timeoutMillis = 60_000,
                )
            }
            val result = if (isSkill("/$name")) {
                dispatch()
            } else {
                try {
                    withSession(socket) {
                        executeSlash(socket, command)
                    }
                } catch (e: RpcException) {
                    if (e.code != WRONG_ENTRY_POINT) throw e
                    dispatch()
                }
            }
            val parsed = parseCommandResult(result, command)
            if (parsed !is CommandResult.Alias || parsed.target.isBlank()) return parsed
            command = parsed.target
        }
        throw RpcException(0, "The command keeps pointing to another command", null)
    }

    /** Reads the stored transcript again and gives up what was seen live: for commands that cut the conversation. */
    suspend fun refreshStored() {
        val stored = storedId ?: return
        val covered = live.keys()
        if (reload(stored)) {
            live.remove(covered)
            publish()
        }
    }

    /** Read the chat's current usage counters from Hermes. */
    suspend fun usage(): UsageSnapshot {
        val socket = socket ?: throw HermesException.Unreachable(IOException("Not connected"))
        ensureLive(socket)
        // A gateway that runs the sessions itself has no such method: there the counters come only as
        // events, so the ones already here are the current ones.
        if (socket.hello.sessionAuthority) return live.snapshot().usage ?: UsageSnapshot()
        val result = withSession(socket) { socket.chatCall("session.usage", buildJsonObject { put("session_id", runtimeId) }, timeoutMillis = 60_000) }
        return parseUsage(result)
    }

    /**
     * Has the server summarise the older part of the chat, to free room in the model's context.
     * The stored transcript is read again afterwards: the messages stay readable, the model no
     * longer sees them word for word.
     *
     * @param focus what the summary should keep in particular, or blank
     * @throws HermesException
     * @throws RpcException
     */
    suspend fun compress(focus: String): CompressOutcome {
        val socket = socket ?: throw HermesException.Unreachable(IOException("Not connected"))
        val stored = storedId ?: return CompressOutcome.NothingToDo
        ensureLive(socket)
        live.setCompressing(true)
        publish()
        try {
            val result = try {
                if (socket.hello.sessionAuthority) {
                    socket.mutateSession(stored, profile(), "compress", buildJsonObject {
                        if (focus.isNotBlank()) put("focus", focus.trim())
                    }, timeout = 660_000)
                } else withSession(socket) {
                    socket.chatCall(
                        "session.compress",
                        buildJsonObject {
                            put("session_id", runtimeId)
                            if (focus.isNotBlank()) put("focus_topic", focus.trim())
                        },
                        // A model writes the summary.
                        timeoutMillis = 660_000,
                    )
                }
            } catch (e: RpcException) {
                // A reply is running, or another compression is.
                if (e.code == SESSION_BUSY) return CompressOutcome.Busy(e.message.orEmpty()) else throw e
            }
            if (result.bool("lock_held") == true) return CompressOutcome.Busy(result.string("message").orEmpty())
            (result["info"] as? JsonObject)?.let(live::applyInfo)
            live.storedId?.let { storedId = it }
            val summary = result["summary"] as? JsonObject ?: JsonObject(emptyMap())
            val outcome = when {
                result.string("status") == "aborted" || summary.bool("aborted") == true -> CompressOutcome.Aborted
                summary.bool("noop") == true -> CompressOutcome.NothingToDo
                else -> CompressOutcome.Compressed(
                    headline = summary.string("headline").orEmpty(),
                    detail = listOfNotNull(summary.string("token_line"), summary.string("note")).filter { it.isNotBlank() }.joinToString("\n"),
                )
            }
            // What is shown comes from the stored transcript again, not from what was seen live.
            val covered = live.keys()
            if (reload(storedId ?: stored)) live.remove(covered)
            return outcome
        } finally {
            live.setCompressing(false)
            publish()
        }
    }

    /** Makes sure the server has this chat in memory, as every call that names it needs. */
    private suspend fun ensureLive(socket: GatewaySocket) {
        if (runtimeId == null) {
            if (storedId == null) create(socket) else resume(socket)
            publish()
        }
    }

    private suspend fun configSet(key: String, value: String, extra: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): JsonObject {
        val socket = socket ?: throw HermesException.Unreachable(IOException("Not connected"))
        if (runtimeId == null) {
            if (storedId == null) create(socket) else resume(socket)
            publish()
        }
        // A setting changed while the agent is still being built is overtaken by the build's own
        // `session.info`, which reports the old value. Wait for the build to announce itself.
        withTimeoutOrNull(AGENT_BUILD_WAIT_MILLIS) { agentBuilt.await() }
        suspend fun call() = socket.chatCall(
            "config.set",
            buildJsonObject {
                put("key", key)
                put("value", value)
                put("session_id", runtimeId)
                profile()?.let { put("profile", it) }
                extra()
            },
        )
        return try {
            call()
        } catch (e: RpcException) {
            if (socket.hello.sessionAuthority || e.code != SESSION_NOT_FOUND || storedId == null) throw e
            resume(socket)
            call()
        }
    }

    /**
     * `prompt.submit`. It never fails for being busy; the answer says what was done with the text.
     *
     * @param queued hold it for the next turn whatever the server would otherwise do
     */
    private suspend fun submit(
        socket: GatewaySocket, text: String, submission: String, media: JsonArray, wasRunning: Boolean, queued: Boolean,
        spoken: SpokenTurn? = null, onSent: () -> Unit = {},
    ): UserTag {
        val result = socket.chatCall(
            "prompt.submit",
            buildJsonObject {
                put("session_id", runtimeId)
                put("text", text)
                if (queued) put("queued", true)
                if (spoken != null) {
                    // The agent is told that it was heard, not typed, and that its reply will be read out.
                    put("surface", "voice-live")
                    if (spoken.context.isNotBlank()) put("voice_context", spoken.context.takeLast(6000))
                    if (spoken.interrupted) put("interrupted", true)
                }
                if (socket.hello.sessionAuthority) {
                    put("submission_id", submission)
                    if (media.isNotEmpty()) put("attachments", media)
                }
            },
            timeoutMillis = 180_000,
            onSent = onSent,
        )
        if (socket.hello.sessionAuthority) {
            (result["execution_generation"] as? JsonPrimitive)?.longOrNull?.let { generation = maxOf(generation, it) }
            // Even a new turn can initially be admitted as queued. Show the queued badge only behind a running turn.
            if (!queued && result.string("status") == "queued" && !wasRunning) return UserTag.None
        }
        return when (result.string("status")) {
            "queued" -> UserTag.Queued
            "steered" -> UserTag.Steered
            "redirected" -> UserTag.Redirected
            // `streaming`: an ordinary turn, also when the reply that was running ended just before.
            else -> UserTag.None
        }
    }

    /**
     * `session.steer` or `session.redirect`: changes the course of the reply in progress.
     *
     * @return how the server took it, or null when it did not take it this way at all
     */
    private suspend fun correct(socket: GatewaySocket, way: SendMode, text: String, onSent: () -> Unit = {}): UserTag? {
        val steer = way == SendMode.Steer
        val turn = generation
        val key = prefixKey(replayEpoch)
        val result = try {
            socket.chatCall(
                if (steer) "session.steer" else "session.redirect",
                buildJsonObject {
                    put("session_id", runtimeId)
                    put("text", text)
                    if (socket.hello.sessionAuthority) put("execution_generation", generation)
                },
                onSent = onSent,
            )
        } catch (e: RpcException) {
            // The agent cannot be steered or redirected right now, or the server forgot the chat.
            if (!socket.hello.sessionAuthority && (e.code == CANNOT_CORRECT || e.code == SESSION_NOT_FOUND)) return null
            throw e
        }
        if (socket.hello.sessionAuthority) {
            if (result.bool("voice_stopped") == true) return UserTag.None
            when (result.string("status")) {
                "queued", "redirected" -> Unit
                "rejected" if result.bool("delivered") == false -> return null
                else -> throw RpcException(CANNOT_CORRECT, "The gateway could not confirm delivery", result)
            }
        }
        return when (result.string("status")) {
            "redirected" -> UserTag.Redirected
            // For a steer this is "accepted"; for a redirect it means "held for the next turn".
            "queued" -> if (steer) {
                if (key != null && socket === this.socket && turn == generation && live.isRunning) {
                    prefixes.accepted(key, turn, text)
                }
                UserTag.Steered
            } else UserTag.Queued
            else -> null
        }
    }

    private suspend fun CoroutineScope.handle(socket: GatewaySocket, frame: Inbound) {
        when (frame) {
            is Inbound.Event -> {
                if (frame.type == "sessions.changed") {
                    if (storedId != null) storeChanged()
                    return
                }
                // Broadcasts have no session id; everything else must be about this chat.
                if (frame.type == "session.reclaimed" && frame.payload.string("session_id") == runtimeId && runtimeId != null) {
                    runtimeId = null
                    lastSeq = 0
                    connector.value = null
                    sessionControls.value = null
                    live.connectionLost()
                    publish(Link.Connecting)
                    attach(socket, snapshotOnly = true)
                    publish(Link.Ready)
                    return
                }
                val ownSession = frame.sessionId.isNotEmpty() && frame.sessionId == runtimeId
                if (ownSession && frame.type != "session.replay_gap" && !frame.replayEpoch.isNullOrEmpty() &&
                    replayEpoch.isNotEmpty() && frame.replayEpoch != replayEpoch) return
                if (noticeStore.apply(noticeProfile, if (ownSession) replayEpoch else socket.hello.replayEpoch, frame)) return
                if (frame.sessionId.isNotEmpty() && frame.sessionId != runtimeId) return
                if (frame.type == "session.replay_gap") {
                    if (frame.sessionId.isNotEmpty() && frame.sessionId == runtimeId) {
                        if (storedId == null && socket.hello.sessionAuthority) storedId = frame.sessionId
                        recoveryDue = true
                        // Not ready meanwhile, as for a reclaimed session: a message sent during the
                        // attach would be shown and then dropped with everything else seen live.
                        publish(Link.Connecting)
                        attach(socket)
                        publish(Link.Ready)
                    }
                    return
                }
                if (frame.seq != null && frame.sessionId.isNotEmpty()) {
                    if (frame.seq <= lastSeq) return
                    lastSeq = frame.seq
                }
                if (frame.sessionId == runtimeId) {
                    when (frame.type) {
                        "connection.request", "connection.update" -> updateConnector(frame.payload)
                        "session.control.update" -> sessionControls.value = frame.payload["control"] as? JsonObject
                        "pane.reveal" -> frame.payload.string("pane")?.let { revealPane?.invoke(it) }
                    }
                }
                if (socket.hello.sessionAuthority && frame.sessionId == runtimeId) {
                    frame.generation?.let { generation = maxOf(generation, it) }
                    when (frame.type) {
                        "approval.request", "clarify.request" -> {
                            authorityPrompt(frame.payload, frame.generation)?.let(live::addRequest)
                            publish()
                            return
                        }
                        "approval.settled", "clarify.settled" -> {
                            frame.payload.string("prompt_id")?.let(live::removeRequest)
                            publish()
                            return
                        }
                    }
                }
                if (frame.type == "session.info" && frame.sessionId == runtimeId) {
                    lastSessionInfo = frame.payload
                    agentBuilt.complete(Unit)
                }
                if (frame.type == "message.reaction") {
                    val row = (frame.payload["row_id"] as? JsonPrimitive)?.longOrNull ?: return
                    reacted(row, frame.payload.string("role"), parseReactions(frame.payload["reactions"]))
                    return
                }
                if (!ownSession && (frame.type == "preview.open" || frame.type == "preview.close")) return
                val turnEnded = live.apply(frame)
                live.storedId?.let { storedId = it }
                // Every event advances replay and segment offsets immediately. Only the immutable
                // picture for the UI waits, and a tool, question or turn boundary publishes it now.
                if (frame.type == "message.delta" || frame.type == "reasoning.delta" || frame.type == "thinking.delta") {
                    if (publishingText?.isActive != true) publishingText = launch {
                        delay(33)
                        publishingText = null
                        publish()
                    }
                } else publish()
                if (turnEnded) prefixKey(replayEpoch)?.let(prefixes::forgetSteers)
                if (turnEnded && reloadAtTurnEnd) {
                    val covered = live.keys()
                    val stored = storedId
                    if (stored != null && reload(stored)) {
                        live.remove(covered)
                        reloadAtTurnEnd = false
                        publish()
                    }
                }
            }
            is Inbound.Request -> {
                // A decline settles an authority request. Leave another command viewer's waiter alone.
                if (foreignChoice(frame.method, frame.params)) return
                val mine = frame.params.string("session_id") == runtimeId
                if (frame.method in WINDOW_OWNED) {
                    val result = if (mine) windowRequest?.invoke(frame.method, frame.params) else null
                    if (result == null) decline(socket, frame.id, frame.method)
                    else socket.respond(frame.id, buildJsonObject { put("value", result.toString()) })
                } else if (mine && live.addRequest(frame.id.content, frame.method, frame.params)) {
                    publish()
                } else {
                    decline(socket, frame.id, frame.method)
                }
            }
        }
    }

    /** Refuses a request the app has no interface for, so the tool behind it fails at once. */
    private fun decline(socket: GatewaySocket, id: JsonPrimitive, method: String) {
        if (method in WINDOW_OWNED) {
            // Older servers would settle a global request on any error.
            if (declinesNotShown) socket.decline(id, 4404, "no window here owns this surface")
        } else {
            socket.decline(id, -32601, "no handler for server request: $method")
        }
    }

    private fun publish(link: Link = this.link) {
        publishingText?.cancel()
        publishingText = null
        this.link = link
        _state.value = LiveState(link, live.snapshot())
    }

    private companion object {
        const val COLUMNS = 80
        /**
         * What kind of client a new chat says it was made by. The server picks by it what the model
         * is told it may write: for `desktop`, Markdown, formulas, and `::preview` for a page it wrote
         * to a file. Without it the model is told its reader is a terminal, and shows a page by
         * taking a screenshot of it on the server.
         */
        const val CLIENT_KIND = "desktop"
        private const val BAD_PARAMS = 4000
        const val SESSION_NOT_FOUND = 4001
        const val SESSION_BUSY = 4009
        const val CANNOT_CORRECT = 4010
        const val WRONG_ENTRY_POINT = 4018
        const val MAX_ALIAS_HOPS = 3
        const val AGENT_BUILD_WAIT_MILLIS = 30_000L

        /** How much of the kept text must match the end of the snapshot to trust where it lines up. */
        const val MIN_OVERLAP = 12

        /** `session.resume` answers that will not change by trying again: gone, too large, a Kanban worker. */
        val FINAL_RESUME_ERRORS = setOf(4007, 4130, 4132)

        /** Requests only the desktop window showing the chat can answer. */
        val WINDOW_OWNED = setOf("terminal.read", "preview.read", "window.read", "preview.act", "tour")
    }
}
