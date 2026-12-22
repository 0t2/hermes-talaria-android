package me.zerot2.talaria.chat

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import me.zerot2.talaria.gateway.Inbound
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** A queued admission can finish without the running reply ending. It owns no generation. */
internal fun Inbound.Event.settlesQueueOnly() =
    type == "message.complete" && generation == null && !payload.string("admission_id").isNullOrBlank() &&
        payload.string("outcome") in setOf("cancelled", "steered")

/** Something the agent is waiting for the user to answer. [id] is the server request's id (`srq-…`). */
sealed interface PendingRequest {
    val id: String
}

internal data class SetupRequest(override val id: String, val beat: String, val question: String, val card: JsonObject) : PendingRequest

/** The agent wants to run a command, or reach a path or host, that needs consent. */
data class ApprovalRequest(
    override val id: String,
    /** The approval's queue id, which `approval.respond` takes. */
    val requestId: String,
    /** `command`, `access` or `network`. */
    val kind: String,
    /** The command, path or host in question. */
    val subject: String,
    /** Why it was flagged. */
    val description: String,
    /** The answers to offer, from `once`, `session`, `always`, `deny`. */
    val choices: List<String>,
    val generation: Long? = null,
) : PendingRequest

/** The agent asks one to five questions. */
data class ClarifyRequest(
    override val id: String,
    val questions: List<ClarifyQuestion>,
    val generation: Long? = null,
    val owner: String? = null,
    val answers: Map<String, String?> = emptyMap(),
) : PendingRequest

data class ClarifyQuestion(
    val qid: String,
    val question: String,
    /** Suggested answers; empty for a free-text question. */
    val choices: List<String>,
    val multiSelect: Boolean,
)

/**
 * The agent needs something secret typed in: the sudo password of the Hermes host, or the value
 * of a key a skill needs. What is typed goes to the server and is kept nowhere in the app.
 */
data class SecretRequest(
    override val id: String,
    /** `sudo` or `secret`. */
    val kind: String,
    /** The command that needs sudo, or the name of the variable asked for. */
    val subject: String,
    /** The server's own wording of the question, or empty. */
    val prompt: String,
) : PendingRequest

data class GatewayPreview(val target: String, val label: String, val sequence: Long? = null, val replayed: Boolean = false) {
    /** Never pass an agent-supplied URI directly to an Android intent. */
    val website: HttpUrl? get() {
        if (target.length > 4096 || !target.startsWith("https://", true) && !target.startsWith("http://", true) ||
            '\\' in target || target.any(Char::isISOControl)) return null
        val authority = target.substringAfter("://").takeWhile { it !in "/?#" }
        if (authority.isBlank() || '@' in authority) return null
        return target.toHttpUrlOrNull()?.takeIf { it.username.isEmpty() && it.password.isEmpty() }
    }

    val key: String? get() = file ?: website?.toString()

    /** A file on this chat's host. Website navigation always requires a tap. */
    val file: String? get() {
        val path = when {
            target.startsWith("file:/", ignoreCase = true) -> runCatching {
                java.net.URI(target).takeIf { it.rawAuthority.isNullOrEmpty() }?.path
            }.getOrNull() ?: return null
            Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:").containsMatchIn(target) -> return null
            else -> target
        }
        return path.takeUnless { it.isBlank() || it.startsWith("//") || '\\' in it || it.any(Char::isISOControl) }
    }
}

/** Custom Tabs resolve these on the Android device. Never resolve a hostname to decide. */
internal fun HttpUrl.isDevicePreview(): Boolean {
    val name = host.trimEnd('.')
    if (name == "localhost" || name.endsWith(".localhost") || name == "::1" || name == "::") return true
    // OkHttp canonicalizes IPv6 (including IPv4-mapped literals). Browsers also accept
    // compact, octal and hexadecimal IPv4 forms such as 127.1, 0177.0.0.1 and 0x7f000001.
    val parts = name.split('.', limit = 5)
    if (parts.size > 4) return false
    val numbers = parts.mapIndexed { index, part ->
        val value = when {
            part.startsWith("0x") -> part.drop(2).toLongOrNull(16)
            part.startsWith('0') -> part.toLongOrNull(8)
            else -> part.toLongOrNull()
        } ?: return false
        val bits = if (index == parts.lastIndex) 8 * (4 - index) else 8
        if (value !in 0 until (1L shl bits)) return false
        value
    }
    val first = if (numbers.size == 1) numbers.first() shr 24 else numbers.first()
    return first == 127L || numbers.all { it == 0L }
}

/** What the live side of a chat looks like at one moment. */
data class LiveSnapshot(
    /** Items of the turns seen live, oldest first. They follow the stored transcript. */
    val items: List<TranscriptItem> = emptyList(),
    /** A turn is in progress. */
    val running: Boolean = false,
    /** A transient line such as "waiting for model response…", or empty. */
    val status: String = "",
    val pending: List<PendingRequest> = emptyList(),
    /** The chat's title, once the server has announced one. */
    val title: String? = null,
    /** The model the chat uses, with its provider's id; empty until the server says. */
    val model: String = "",
    val provider: String = "",
    /** The thinking level: empty = the provider's default, `none` = off, else the level's name. */
    val reasoningEffort: String = "",
    /**
     * [items] hold the reply in progress from its very beginning, although the client joined it
     * part-way: whatever the stored transcript has after its last user message is the same reply,
     * less complete, and must not be shown next to it.
     */
    val coversOpenTurn: Boolean = false,
    /** What the chat has used, once the server has said. */
    val usage: UsageSnapshot? = null,
    /** The agent's task list, when it keeps one. */
    val todos: TodoList? = null,
    /** The chat is being compressed: the server holds it busy, but nothing is being written and nothing can be stopped. */
    val compressing: Boolean = false,
    /**
     * With [coversOpenTurn]: the message the reply in progress answers, as the server holds it.
     * The stored transcript may have later user messages (steered or queued ones written while
     * the reply runs), so "the last user message" is not always where the reply begins.
     */
    val openPrompt: String? = null,
    val preview: GatewayPreview? = null,
    /** The chat's reply speed as a [REPLY_SPEEDS] word; empty until the server says. */
    val speed: String = "",
    /** The server holds what is queued because the reply before it was stopped: none of it runs until the queue is resumed. */
    val queueHeld: Boolean = false,
    /** Replies the server lost to a restart. Until each is discarded, nothing queued behind it runs. */
    val lost: List<LostTurn> = emptyList(),
    /** What is known of where the messages seen live are stored, by item key. */
    val traces: Map<String, StoredTrace> = emptyMap(),
    val queueByKey: Map<String, QueuedPrompt> = emptyMap(),
    /** Inputs from a running resume, until their corresponding history rows are visible. */
    val resumedInputs: List<UserItem> = emptyList(),
    val resumedAfter: Int = 0,
    /** A close may refer to a page known only from the saved chat. Empty closes all pages. */
    val closedPreview: String? = null,
)

/**
 * Where the stored copy of a message seen live is, as far as the server has said, so that the
 * message shows once when the stored transcript is read again.
 *
 * @property row the row the turn's receipt (`message.complete.persisted_turn`) named for this message
 * @property rows the rows the receipt named for the message's turn: the stored copy is one of them
 * @property after with no receipt, the newest row the client held when the message's turn was sent:
 *   the stored copy is newer
 */
data class StoredTrace(val row: Long? = null, val rows: Set<Long> = emptySet(), val after: Long? = null)

/** Server identity is independent of the text, even for two identical prompts. */
data class QueuedPrompt(val id: String, val text: String, val editable: Boolean, val steerable: Boolean = false)

/** A turn the server can no longer say the outcome of: its process ended while it ran. */
data class LostTurn(val admissionId: String, val generation: Long)

/**
 * Builds the live part of a transcript from gateway events, following docs/api/02-chat-streaming.md
 * (section 4 for events, section 5 for the turn state machine). Not thread-safe: use from one thread.
 *
 * Items appear in the order things happened: text streams into an assistant item until a tool
 * call starts, the tool gets its own item, and text after it starts a new assistant item.
 */
class LiveTranscript {
    private val items = ArrayList<TranscriptItem>()
    private val pending = ArrayList<PendingRequest>()
    private var running = false
    private var status = ""
    private var title: String? = null
    private var model = ""
    private var provider = ""
    private var reasoningEffort = ""
    private var speed = ""

    /** The stored id the server last named for this chat; it changes when the chat is compressed. */
    var storedId: String? = null
        private set

    val isRunning: Boolean get() = running

    /** A turn is open: something was sent or streamed and no end has been seen. */
    private var turnOpen = false

    /**
     * The server follows every `message.complete` with a `session.info` that says "not running".
     * That one is expected and ends nothing: when the user sends the next message at once, it
     * arrives after the new reply was opened, even after its `message.start`.
     */
    private var closingInfoDue = false

    /**
     * A reply has announced itself (`message.start`) and has not ended. This, not [turnOpen], says
     * whose reply the next `message.start` is: [turnOpen] is already true once the user has sent
     * something, and the server can answer "held for later" to a message sent the instant a reply ended.
     */
    private var replyStarted = false

    /** Index of the assistant item still receiving text, or -1. */
    private var open = -1
    // Only the open reply changes between snapshots. Keep its arriving words out of older
    // snapshots, and copy the prefix once per batch instead of once per frame.
    private var writing: StringBuilder? = null
    private var thinking: StringBuilder? = null
    private val turnReplies = mutableSetOf<String>()

    // Identity of the text segment being streamed, for dropping re-sent chunks.
    private var segmentTurn: String? = null
    private var segment = -1
    private var segmentLength = 0
    // A resume snapshot has text but no segment identity. The next stamped delta supplies it.
    private var snapshotKey: String? = null
    private data class Prefix(val turn: String, val segment: Int, val item: AssistantItem)
    private var previousPrefix: Prefix? = null
    private var pendingTail = emptyList<Inbound.Event>()

    internal fun offerTail(events: List<Inbound.Event>) {
        pendingTail = events
    }
    private val sealed = HashSet<Pair<String?, Int>>()
    private var counter = 0

    private var coversOpenTurn = false
    private var usage: UsageSnapshot? = null
    private var todoRevision = 0L
    private var todos: TodoList? = null
    private var compressing = false
    private var openPrompt: String? = null
    private var resumedInputs = emptyList<UserItem>()
    private var resumedAfter = 0
    private var preview: GatewayPreview? = null
    private var closedPreview: String? = null

    /** Messages waiting for the running reply to end. They stay last on screen, after whatever the reply still adds. */
    private var queueByKey = emptyMap<String, QueuedPrompt>()
    private val submissions = mutableMapOf<String, String>()
    private val queued = ArrayList<UserItem>()

    private val traces = HashMap<String, StoredTrace>()

    /** The user's messages of the open turn, in order: the one that opened it, then corrections. */
    private val turnUsers = ArrayList<String>()

    /** The newest stored row the client held when it sent the open turn; null for a turn it did not send. */
    private var turnAfter: Long? = null

    /** Submission ids of messages this client sent that a gateway running the sessions has yet to start. */
    private val admitting = HashSet<String>()

    /** The server keeps the queue itself (a gateway that runs the sessions), and says what is in it. */
    var serverQueue = false
        private set
    private var queueHeld = false
    private var lost = emptyList<LostTurn>()

    fun configureServerQueue(authority: Boolean) {
        serverQueue = authority
        queueHeld = false
        lost = emptyList()
    }

    private fun flushOpen() {
        if (writing == null && thinking == null) return
        val reply = assistant(open)
        items[open] = reply.copy(text = writing?.toString() ?: reply.text, reasoning = thinking?.toString() ?: reply.reasoning)
        writing = null
        thinking = null
    }

    fun snapshot(): LiveSnapshot {
        flushOpen()
        return LiveSnapshot(
            items + queued, running, status, pending.toList(), title, model, provider, reasoningEffort, coversOpenTurn,
            usage?.withModel(model, provider), todos, compressing, openPrompt, preview, speed, queueHeld, lost, traces.toMap(), queueByKey, resumedInputs, resumedAfter, closedPreview,
        )
    }

    /**
     * What a gateway that runs the sessions says of its queue, on attaching and with each change:
     * `pending` lists the inputs not yet settled, `queue_held` says a stop is holding the queued ones
     * (another client's: this app never asks for the hold).
     */
    fun applyServerQueue(info: JsonObject) {
        (info["pending"] as? JsonArray)?.let { rows ->
            syncQueued(rows.filterIsInstance<JsonObject>())
            lost = rows.filterIsInstance<JsonObject>().filter { it.string("status") == "unknown" }.mapNotNull { row ->
                val id = row.string("admission_id")?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                LostTurn(id, (row["execution_generation"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null)
            }
        }
        if ("queue_held" in info) queueHeld = info.bool("queue_held") == true
    }

    // A newer snapshot can already have moved or retired this admission before the RPC returns.
    internal fun confirmSteer(key: String, input: QueuedPrompt, after: Long) {
        val bubble = if (items.any { it.key == key } || queued.any { it.key == key }) {
            retag(key, UserTag.Steered)
            key
        } else addUser(splitAttachments(input.text), UserTag.Steered)
        queueByKey = queueByKey - key
        sent(bubble, after)
    }

    // A snapshot can arrive before the submit acknowledgement. Bind the optimistic
    // bubble by submission id, then follow its admission id through later snapshots.
    private fun syncQueued(rows: List<JsonObject>) {
        val previous = queueByKey.entries.associate { it.value.id to it.key }
        val next = mutableMapOf<String, QueuedPrompt>()
        for (row in rows) {
            val id = row.string("admission_id")?.takeIf { it.isNotBlank() } ?: continue
            val old = previous[id]
            if (row.string("status") == "started" && old != null) {
                retag(old, if (row.bool("steering") == true || row.string("display_kind") == "steer") UserTag.Steered else UserTag.None)
                continue
            }
            if (row.string("status") != "queued" || row.string("display_kind") == "hidden" || row.bool("automation") == true) continue
            val text = row.string("text").orEmpty()
            val local = submissions[row.string("input_id")]
            // A normal submit may be queued momentarily before its first turn.
            if (local != null && items.any { it.key == local }) continue
            val key = old ?: local?.takeIf { k -> queued.any { it.key == k } } ?: addUser(splitAttachments(text), UserTag.Queued)
            val controls = (row["controls"] as? JsonArray).orEmpty()
            next[key] = QueuedPrompt(id, text, editable = JsonPrimitive("replace") in controls,
                steerable = text.isNotBlank() && JsonPrimitive("steer") in controls)
        }
        val retired = queueByKey.keys - next.keys
        val removed = queued.filter { it.key in retired }.mapTo(hashSetOf()) { it.key }
        if (removed.isNotEmpty()) drop(removed)
        queueByKey = next
    }

    /**
     * Takes the task list the server reports on attaching. Null clears it: task lists are
     * numbered per live session, so one from before the attach cannot be compared.
     */
    fun setTodos(list: TodoList?) {
        todoRevision = list?.revision ?: 0L
        todos = list?.takeIf { it.items.isNotEmpty() }
    }

    fun setCompressing(value: Boolean) {
        compressing = value
    }

    private fun takeTodos(holder: JsonObject) {
        val list = parseTodos(holder) ?: return
        // The whole list arrives every time; an older one can still be on its way.
        if (list.revision >= todoRevision) setTodos(list)
    }

    /** The reply in progress, still running, was rebuilt from its beginning; see [LiveSnapshot.coversOpenTurn]. */
    fun coversOpenTurn() {
        coversOpenTurn = true
        running = true
        turnOpen = true
    }

    /**
     * What is on screen from here that the stored transcript has once it is read again. Messages in a
     * server's own queue are not among them: they are stored only when their turn comes.
     */
    fun keys(): Set<String> = (if (serverQueue) items else items + queued).mapTo(HashSet()) { it.key }

    /**
     * Takes over the state the server reports when the client attaches to the chat.
     *
     * @param clearItems forget what was seen live, because the stored transcript was read again
     */
    fun reset(running: Boolean, requests: List<PendingRequest>, clearItems: Boolean) {
        flushOpen()
        if (!running || !clearItems) previousPrefix = null
        else rememberPrefix()
        if (clearItems) {
            turnReplies.clear()
            items.clear()
            queued.clear()
            queueByKey = emptyMap()
            submissions.clear()
            traces.clear()
            coversOpenTurn = false
            openPrompt = null
            resumedInputs = emptyList()
            resumedAfter = 0
        }
        if (clearItems || !running) {
            turnUsers.clear()
            turnAfter = null
        }
        admitting.clear()
        pending.clear()
        pending += requests
        this.running = running
        turnOpen = running
        // Attached to a chat that is busy: its reply began before this connection did.
        replyStarted = running
        status = ""
        closingInfoDue = false
        closeSegment()
    }

    /** Drops the items with these keys, now that the stored transcript, just re-read, covers them. */
    fun remove(keys: Set<String>) {
        drop(keys)
        coversOpenTurn = false
        openPrompt = null
        resumedInputs = emptyList()
        resumedAfter = 0
    }

    private fun drop(keys: Set<String>) {
        flushOpen()
        if (items.removeAll { it.key in keys }) open = -1
        turnReplies.removeAll(keys)
        queued.removeAll { it.key in keys }
        submissions.values.removeAll(keys)
        queueByKey = queueByKey - keys
        traces.keys.removeAll(keys)
        turnUsers.removeAll(keys)
    }

    /**
     * Shows a message the user just sent, before the server confirms it. Returns its key.
     *
     * @param images server paths of the pictures sent along
     * @param files names of the other files sent along
     */
    fun addUser(
        text: String,
        images: List<String> = emptyList(),
        files: List<String> = emptyList(),
        tag: UserTag = UserTag.None,
        filePaths: List<String?> = emptyList(),
    ): String {
        val attachments = ParsedAttachments(
            text, images.map { it.substringAfterLast('/') } + files,
            images + filePaths.filterNotNull().filter(::isImagePath),
            images + files.indices.map { filePaths.getOrNull(it) },
            images.toSet(),
        )
        return addUser(attachments, tag)
    }

    internal fun addUser(message: ParsedAttachments, tag: UserTag): String {
        flushOpen()
        val key = nextKey()
        val item = UserItem(key, message.text, message.names, message.images, tag, attachmentPaths = message.paths)
        if (tag == UserTag.Queued) {
            // The running reply goes on above it.
            queued += item
            return key
        }
        open = -1
        items += item
        joinTurn(listOf(key))
        running = true
        turnOpen = true
        return key
    }

    /**
     * The message [key] left: [after] is the newest stored row the client held then. [submission]
     * is the id it was sent with to a gateway that runs the sessions, or null.
     */
    fun sent(key: String, after: Long, submission: String? = null) {
        if (items.none { it.key == key } && queued.none { it.key == key }) return
        if (submission != null && serverQueue) submissions[submission] = key
        traces[key] = StoredTrace(after = after)
        if (turnUsers.firstOrNull() == key) turnAfter = after
        if (submission != null && serverQueue && !replyStarted && key in turnUsers) admitting += submission
    }

    /** These messages, in order, are part of the turn that is open, or open one when none is. */
    private fun joinTurn(keys: List<String>) {
        if (keys.isEmpty()) return
        if (!running) {
            turnUsers.clear()
            turnAfter = traces[keys.first()]?.after
        }
        turnUsers += keys
    }

    /** The server said how it took the message with this [key]; show it that way. */
    fun retag(key: String, tag: UserTag) {
        flushOpen()
        val waiting = queued.indexOfFirst { it.key == key }
        if (waiting >= 0) {
            if (tag == UserTag.Queued) return
            // Not held after all: it is part of the conversation now, at its end.
            open = -1
            items += queued.removeAt(waiting).copy(tag = tag)
            joinTurn(listOf(key))
            running = true
            turnOpen = true
            return
        }
        val index = items.indexOfFirst { it.key == key }
        val item = items.getOrNull(index) as? UserItem ?: return
        if (tag == UserTag.Queued) {
            items.removeAt(index)
            open = -1
            queued += item.copy(tag = tag)
            turnUsers.remove(key)
        } else {
            items[index] = item.copy(tag = tag)
        }
    }

    /** The message the reply in progress answers, from the server's snapshot on attaching. */
    fun setOpenPrompt(text: String?) {
        openPrompt = text
    }

    // A full replay contains assistant steps but no user bubbles. The opening
    // admission and steers may still be absent from the REST page on re-entry.
    internal fun restoreInputs(snapshot: JsonObject, local: List<String>) {
        val inflight = (snapshot["inflight"] as? JsonObject)?.takeIf {
            it.string("display_kind").isNullOrEmpty() && it.bool("automation") != true
        }
        val started = (snapshot["pending"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().filter {
            it.string("status") == "started" && !it.string("admission_id").isNullOrBlank() &&
                it.bool("automation") != true && it.string("display_kind").orEmpty() in setOf("", "steer") &&
                (snapshot["execution_generation"] == null || it["execution_generation"] == snapshot["execution_generation"])
        }.distinctBy { it.string("admission_id") }
        val (steers, prompts) = started.partition { it.bool("steering") == true || it.string("display_kind") == "steer" }
        val prompt = prompts.firstOrNull()?.string("text") ?: inflight?.takeIf {
            (snapshot["pending"] as? JsonArray).orEmpty().isEmpty()
        }?.string("user")
        if (!prompt.isNullOrBlank()) openPrompt = prompt

        // Reconcile by occurrence. Sending the same correction twice is intentional.
        val words = steers.mapNotNull { it.string("text") }.toMutableList()
        fun merge(texts: List<String>) {
            val unmatched = words.toMutableList()
            for (text in texts) if (!unmatched.remove(text)) words += text
        }
        merge((inflight?.get("corrections") as? JsonArray).orEmpty().mapNotNull {
            (it as? JsonPrimitive)?.takeIf { part -> part.isString }?.content
        })
        merge(local)
        resumedAfter = items.size
        resumedInputs = buildList {
            fun addInput(raw: String, tag: UserTag) {
                val message = splitAttachments(raw.trim())
                if (message.text.isBlank() && message.names.isEmpty()) return
                add(UserItem("resumed:${nextKey()}", message.text, message.names, message.images, tag,
                    attachmentPaths = message.paths))
            }
            if (!prompt.isNullOrBlank()) addInput(prompt, UserTag.None)
            for (text in words) addInput(text, UserTag.Steered)
        }
    }

    /** The turn of the waiting messages has come: they join the conversation as ordinary messages. */
    private fun releaseQueued(tag: UserTag) {
        // An authority starts one admission at a time. Its pending snapshot identifies
        // that one; a message.start must not promote the rest of the queue.
        val ready = queued.filterNot { it.key in queueByKey }
        if (ready.isEmpty()) return
        open = -1
        ready.forEach { items += it.copy(tag = tag) }
        if (tag == UserTag.Dropped) traces.keys.removeAll(ready.map { it.key }.toSet()) else joinTurn(ready.map { it.key })
        queued.removeAll(ready.toSet())
    }

    /** The send behind [addUser] failed: take the message back. */
    fun sendFailed(key: String, turnWasRunning: Boolean) {
        drop(setOf(key))
        if (!turnWasRunning) {
            running = false
            turnOpen = false
            admitting.clear()
        }
    }

    /**
     * Takes back a message the server turned out not to have, after the chat was attached to
     * again: whether a reply runs is by then what the server said, and is left alone.
     */
    fun withdraw(key: String) = drop(setOf(key))

    /** The server no longer has the live session; nothing more will arrive for the open turn. */
    fun connectionLost() {
        flushOpen()
        rememberPrefix()
        turnReplies.clear()
        status = ""
        pending.clear()
        stopTools()
        open = -1
    }

    /**
     * Applies one event of this chat.
     *
     * @return true when the event ended a turn
     */
    fun apply(event: Inbound.Event, replayed: Boolean = false): Boolean {
        if (event.settlesQueueOnly()) return false
        if (event.type != "message.delta" && event.type != "reasoning.delta") flushOpen()
        val payload = event.payload
        when (event.type) {
            "preview.open" -> {
                val target = payload.string("url")?.trim()?.takeIf { it.length in 1..4096 } ?: return false
                val offer = GatewayPreview(target, payload.string("label").orEmpty().take(160), event.seq, replayed)
                if (offer.key == null) return false
                closedPreview = null
                preview = offer
            }
            "preview.close" -> {
                val target = payload.string("url").orEmpty().trim()
                val current = preview
                if (current == null || target.isEmpty() || target == current.target ||
                    current.key?.let { it == GatewayPreview(target, "").key } == true) {
                    preview = null
                    closedPreview = target
                }
            }
            "message.start" -> {
                val kind = payload.string("display_kind")
                val marker = payload.string("display_text")
                    ?: if (kind in BACKGROUND_NOTICES) payload.string("text") else null
                if (!marker.isNullOrBlank() && kind != null && kind != "hidden" &&
                    payload.string("notification_category") != "diagnostic") {
                    val identity = payload.string("turn_id") ?: event.seq?.toString()
                    val key = identity?.let { "turn-marker:$it" } ?: nextKey()
                    if (items.none { it.key == key }) items += NoticeItem(key, kind, marker)
                }
                // A reply that starts when none was under way is the answer to what was waiting.
                if (!replyStarted) releaseQueued(UserTag.None)
                replyStarted = true
                admitting.clear()
                running = true
                turnOpen = true
            }

            "message.delta" -> {
                val text = payload.string("text") ?: return false
                appendText(text, payload.string("turn_id"), payload.int("segment"), payload.int("offset"))
            }

            "message.interim" -> seal(payload)

            "reasoning.delta", "reasoning.available" -> {
                val text = payload.string("text") ?: return false
                // Thinking that follows finished text belongs to the next part of the reply.
                if (writing != null) flushOpen()
                if (open >= 0 && assistant(open).text.isNotEmpty()) open = -1
                if (open < 0) updateOpen { it }
                val words = thinking ?: StringBuilder(assistant(open).reasoning).also { thinking = it }
                words.append(text)
                markRunning()
            }

            "thinking.delta" -> status = payload.string("text").orEmpty().trim()

            "tool.start" -> {
                val id = payload.string("tool_id") ?: return false
                open = -1
                putTool(
                    ToolItem(
                        key = "t$id",
                        name = payload.string("name").orEmpty(),
                        label = payload.labelText(),
                        summary = payload.string("context") ?: payload.string("preview") ?: summarize(payload["args"]),
                        details = payload.detailFields("labels", "preview"),
                        arguments = (payload["args"]?.takeIf { it !is JsonNull }?.let(::pretty) ?: payload.string("args_text")).orEmpty().clip(MAX_TOOL_TEXT),
                        result = null,
                        running = true,
                    ),
                )
                markRunning()
            }

            "tool.complete" -> {
                val id = payload.string("tool_id") ?: return false
                val index = items.indexOfFirst { it.key == "t$id" }
                val name = (items.getOrNull(index) as? ToolItem)?.name?.takeIf { it.isNotEmpty() }
                    ?: payload.string("name").orEmpty()
                val result = (payload["result"]?.takeIf { it !is JsonNull }?.let(::pretty)
                    ?: payload.string("result_text") ?: payload.string("summary").orEmpty()).clip(toolResultLimit(name))
                // The task tool's result carries the list as it now is.
                takeTodos(payload)
                val details = payload.detailFields("duration_s", "inline_diff", "labels", "image_path")
                if (index >= 0) {
                    val tool = items[index] as ToolItem
                    val arguments = tool.arguments.ifBlank {
                        payload["args"]?.takeIf { it !is JsonNull }?.let(::pretty).orEmpty().clip(MAX_TOOL_TEXT)
                    }
                    items[index] = tool.copy(name = name, arguments = arguments, result = result, running = false, details = tool.details + details)
                } else {
                    open = -1
                    items += ToolItem(
                        key = "t$id",
                        name = payload.string("name").orEmpty(),
                        label = payload.labelText(),
                        summary = summarize(payload["args"]),
                        arguments = payload["args"]?.takeIf { it !is JsonNull }?.let(::pretty).orEmpty().clip(MAX_TOOL_TEXT),
                        result = result, details = details,
                    )
                }
            }

            "notification.show" -> {
                val detail = payload.string("detail") ?: payload.string("text") ?: return false
                val id = payload.string("key") ?: payload.string("id")
                val key = id?.let { "notice:$it" } ?: nextKey()
                items.removeAll { it.key == key }
                items += NoticeItem(key, event.type, detail)
            }
            "notification.clear" -> payload.string("key")?.let { id -> items.removeAll { it.key == "notice:$id" } }
            "session.resume_progress", "browser.progress" -> status = listOf("level", "phase", "status", "message", "message_count")
                .mapNotNull { payload.detailFields(it)[it] }.distinct().joinToString(" · ")
            "voice.status" -> status = payload.string("state").orEmpty()
            "voice.partial" -> status = payload.string("text").orEmpty()
            "voice.interrupted" -> status = ""
            // A reaction signal has no message ID. Keep it transient so it cannot split a stored reply.
            "reaction" -> payload.string("kind")?.let { status = it }
            "tool.generating" -> status = payload.string("name").orEmpty()
            "tool.progress" -> {
                val detail = payload.detailFields("progress", "total", "percent", "message")
                status = listOfNotNull(payload.string("name"), detail["percent"]?.let { "$it%" }
                    ?: detail["progress"]?.let { done -> listOfNotNull(done, detail["total"]).joinToString("/") },
                    payload.string("message")).joinToString(" · ")
                val at = items.indexOfFirst { it.key == "t${payload.string("tool_id")}" }
                (items.getOrNull(at) as? ToolItem)?.let { items[at] = it.copy(details = it.details + detail) }
            }
            "moa.aggregating", "moa.phase", "moa.progress" -> status = listOfNotNull(payload.string("aggregator"),
                payload.string("label"), payload.string("phase"), payload.int("refs_done")?.let { done ->
                    payload.int("refs_total")?.let { total -> "$done/$total" }
                }).joinToString(" · ")
            "tool.output_risk" -> {
                val risk = ToolOutputRisk.parse(payload)
                val key = if (risk.toolId.isEmpty()) nextKey() else "t${risk.toolId}"
                val existing = items.firstOrNull { it.key == key } as? ToolItem
                putTool((existing ?: ToolItem(key, payload.string("name").orEmpty(), "", "", "", null)).copy(risk = risk))
            }
            "plugin.card", "background.complete", "btw.complete", "preview.restart.complete", "moa.reference" -> {
                val text = payload.string("text") ?: return false
                val key = event.seq?.let { "event:${event.replayEpoch.orEmpty()}:$it" } ?: nextKey()
                val item = when (event.type) {
                    "plugin.card" -> pluginNotice(payload, text, key)
                    "moa.reference" -> NoticeItem(key, event.type, text, EventDetails.Reference(
                        payload.string("label"), payload.int("index"), payload.int("count")))
                    else -> {
                        val task = payload.string("task_id")
                        NoticeItem(task?.let { "${event.type}:$it" } ?: key, event.type, text,
                            EventDetails.Task(task, payload.string("question")))
                    }
                }
                val index = items.indexOfFirst { it.key == item.key }
                if (index >= 0) items[index] = item else items += item
            }
            "notice" -> payload.string("message")?.let { items += NoticeItem(nextKey(), event.type, it) }
            "voice.transcript" -> {
                status = ""
                val kind = when {
                    payload.bool("no_speech_limit") == true -> "voice_silence"
                    payload.bool("stop_phrase") != true -> "voice.transcript"
                    payload.bool("typed") == true -> "voice_typed_stop"
                    else -> "voice_spoken_stop"
                }
                val text = payload.string("text").orEmpty()
                if (text.isNotBlank() || kind != "voice.transcript") items += NoticeItem(nextKey(), kind, text)
            }

            "review.summary", "agent.print", "tip.show" -> {
                val text = listOfNotNull(payload.string("title"), payload.string("text")).joinToString("\n")
                if (text.isNotBlank()) items += NoticeItem(nextKey(), event.type, text)
            }

            "message.complete" -> return complete(payload)

            "session.info" -> {
                applyInfo(payload)
                if (serverQueue) applyServerQueue(payload)
                val nowRunning = payload.bool("running") ?: return false
                // The authoritative flag. A turn can end without `message.complete` (cancelled
                // before the agent was ready, or its thread was already gone at an interrupt).
                if (nowRunning) {
                    running = true
                    turnOpen = true
                } else if (awaitingClaim(payload)) {
                    // The server took the message just sent and will start it: only not yet. Anything
                    // that says "not running" from here on is about that reply, not the one before.
                    closingInfoDue = false
                } else if (closingInfoDue) {
                    closingInfoDue = false
                } else {
                    return endTurn()
                }
            }

            "session.usage" -> usage = mergeUsageFrame(usage, normalizeUsageEvent(payload, usage))

            // The agent says what it is busy with: also the only sign of a compression.
            "status.update" -> {
                val kind = payload.string("kind").orEmpty()
                val text = payload.string("text").orEmpty().trim()
                when (kind) {
                    "compressing", "compacting" -> {
                        compressing = true
                        status = text
                    }
                    "compacted" -> compressing = false
                    "status" -> if (text == "ready") {
                        compressing = false
                        status = ""
                    } else {
                        status = text
                    }
                    else -> status = text
                }
            }

            "todo.updated" -> takeTodos(payload)

            "subagent.spawn_requested", "subagent.start", "subagent.progress", "subagent.thinking", "subagent.tool", "subagent.complete" ->
                agentEvent(event.type.removePrefix("subagent."), payload)

            "session.title" -> payload.string("title")?.takeIf { it.isNotBlank() }?.let { title = it }

            "error" -> {
                open = -1
                items += AssistantItem(nextKey(), payload.string("message").orEmpty(), "", failed = true).also { turnReplies += it.key }
                failureNotice(payload)
                turnOpen = true
                return endTurn()
            }

            "request.cancel" -> {
                val id = payload.string("id") ?: return false
                pending.removeAll { it.id == id }
            }

            "approval.cancelled" -> {
                val ids = (payload["request_ids"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }
                pending.removeAll { it is ApprovalRequest && it.requestId in ids }
            }
        }
        return false
    }

    /** Takes the chat's settings from a `SessionLiveInfo` object, leaving the running state alone. */
    fun applyInfo(info: JsonObject) {
        info.string("title")?.takeIf { it.isNotBlank() }?.let { title = it }
        info.string("stored_session_id")?.takeIf { it.isNotEmpty() }?.let { storedId = it }
        info.string("model")?.let { model = it }
        info.string("provider")?.let { provider = it }
        info.string("reasoning_effort")?.let { reasoningEffort = it }
        // Normal is announced as null, so the key's presence is what counts.
        if ("service_tier" in info) speed = replySpeedWord(info.string("service_tier"))
        usage = usageAfterInfo(usage, info)
    }

    /**
     * Records a request the app can show.
     *
     * @return false for a request the app has no interface for; the caller must decline it
     */
    fun addRequest(id: String, method: String, params: JsonObject): Boolean {
        val request = parseRequest(id, method, params) ?: return false
        addRequest(request)
        return true
    }

    fun recordLock(id: String, question: String, answer: String?) {
        val index = pending.indexOfFirst { it.id == id }
        val request = pending.getOrNull(index) as? ClarifyRequest ?: return
        pending[index] = request.copy(answers = request.answers + (question to answer))
    }

    fun addRequest(request: PendingRequest) {
        pending.removeAll { it.id == request.id }
        pending += request
    }

    fun removeRequest(id: String) {
        pending.removeAll { it.id == id }
    }

    private fun currentPrefix(): Prefix? {
        flushOpen()
        val turn = segmentTurn ?: return null
        if (open < 0 || segmentLength == 0) return null
        val item = assistant(open)
        if (item.incomplete || item.text.length != segmentLength) return null
        return Prefix(turn, segment, item)
    }

    private fun rememberPrefix() {
        currentPrefix()?.let { previousPrefix = it }
    }

    internal fun departedPrefix(seq: Long): ReplyPrefixes.Entry? = currentPrefix()?.let {
        ReplyPrefixes.Entry(it.turn, it.segment, it.item.text, seq)
    }

    internal fun offerPrefix(entry: ReplyPrefixes.Entry) {
        // A new viewer allocates its own keys. Keep the original on a same-viewer reconnect.
        if (previousPrefix == null) previousPrefix = Prefix(
            entry.turn, entry.segment, AssistantItem(nextKey(), entry.text, "", failed = false),
        )
    }

    internal fun previousText(turn: String?, index: Int?): String? =
        previousPrefix?.takeIf { it.turn == turn && it.segment == index }?.item?.text

    internal fun restoreText(text: String) {
        if (text.isEmpty()) return
        updateOpen { it.copy(text = text, incomplete = false) }
        snapshotKey = assistant(open).key
    }

    private fun appendText(chunk: String, turn: String?, segmentIndex: Int?, offset: Int?) {
        if (pendingTail.isNotEmpty()) {
            val tail = pendingTail
            pendingTail = emptyList()
            val first = tail.first().payload
            if (turn == first.string("turn_id") && segmentIndex == first.int("segment") &&
                offset != null && offset > (first.int("offset") ?: offset)) {
                tail.forEach(::apply)
            }
        }
        var text = chunk
        var gap = false
        if (turn != null && segmentIndex != null) {
            if (turn to segmentIndex in sealed) return // a re-sent chunk of a segment that is already complete
            if (turn != segmentTurn || segmentIndex != segment) {
                flushOpen()
                // A new piece of text starts a new message, unless the open one holds only the
                // thinking that led up to this text.
                val previous = previousPrefix
                previousPrefix = null
                val restored = open >= 0 && assistant(open).key == snapshotKey && offset != null
                snapshotKey = null
                if (!restored && open >= 0 && assistant(open).text.isNotEmpty()) open = -1
                segmentTurn = turn
                segment = segmentIndex
                segmentLength = 0
                if (restored) {
                    // inflight.assistant spans segments. Offsets count UTF-16 units within
                    // just the active one. Earlier commentary is already in stored history.
                    val full = assistant(open).text
                    val prefix = if (segmentIndex == 0) full else full.takeLast(offset)
                    segmentLength = prefix.length
                    if (prefix != full) updateOpen { it.copy(text = prefix) }
                } else if (previous != null && previous.turn == turn && previous.segment == segmentIndex &&
                    offset != null && offset > 0) {
                    // Only reuse a disconnected bubble when the server identifies the same
                    // turn and segment. Never infer continuity from a chat id alone.
                    if (open < 0) {
                        items += previous.item
                        turnReplies += previous.item.key
                        open = items.lastIndex
                    } else {
                        updateOpen { it.copy(text = previous.item.text) }
                    }
                    segmentLength = previous.item.text.length
                }
            }
            if (offset != null) {
                if (offset < segmentLength) {
                    // Overlaps what is already here: a replay, or a second socket on the same chat.
                    val overlap = segmentLength - offset
                    if (overlap >= text.length) return
                    text = text.substring(overlap)
                } else if (offset > segmentLength) {
                    // Chunks before this one were never received (the client attached mid-reply).
                    gap = true
                    segmentLength = offset
                }
            }
        }
        if (text.isEmpty()) return
        segmentLength += text.length
        if (open < 0) updateOpen { it }
        val words = writing ?: StringBuilder(assistant(open).text).also { writing = it }
        if (gap) {
            if (words.isNotEmpty()) words.append("\n\n[…]\n\n")
            updateOpen { it.copy(incomplete = true) }
        }
        words.append(text)
        markRunning()
    }

    /** `message.interim`: the text streamed so far is one finished piece; what follows is another. */
    private fun seal(payload: JsonObject) {
        val text = payload.string("text") ?: return
        val identity = payload.string("turn_id") to (payload.int("segment") ?: -1)
        if (identity.second >= 0 && !sealed.add(identity)) return
        val streamed = payload.bool("already_streamed") == true
        if (open >= 0 && !streamed && assistant(open).text.isNotEmpty()) open = -1
        updateOpen { it.copy(text = text, incomplete = false) }
        open = -1
        markRunning()
    }

    private fun complete(payload: JsonObject): Boolean {
        // The turn's last word on what was used.
        usage = mergeUsageFrame(usage, payload)
        val text = payload.string("text").orEmpty()
        val alreadyShown = payload.bool("response_previewed") == true || payload.bool("response_reused") == true
        val status = payload.string("status")
        // The final text is authoritative for the last piece of the reply. Files the agent
        // attached are lines of that text.
        if (text.isNotEmpty() && !alreadyShown) {
            val (body, media) = splitMedia(text)
            updateOpen { it.copy(text = body, media = media, incomplete = false) }
        }
        payload.string("reasoning")?.takeIf { it.isNotBlank() && !alreadyShown }?.let { final ->
            // It is the turn's latest thinking (`_last_turn_reasoning`), often that of the step
            // before a tool call, which is shown there already and stored with that step.
            val shownBefore = items.withIndex().any { (i, item) ->
                i != open && item is AssistantItem && item.key in turnReplies && item.reasoning.trim() == final.trim()
            }
            if (!shownBefore) updateOpen { it.copy(reasoning = final) }
        }
        // A note from the server about how the turn went, in its own words.
        payload.string("warning")?.takeIf { it.isNotBlank() }?.let { items += NoticeItem(nextKey(), "turn_outcome", it.take(8192)) }
        if (status == "error") {
            if (open < 0) {
                items += AssistantItem(nextKey(), payload.string("error").orEmpty(), "", failed = true).also { turnReplies += it.key }
            } else {
                items[open] = assistant(open).copy(failed = true)
            }
            failureNotice(payload)
        }
        if (status == "interrupted" && payload.bool("paused") != true) {
            items += NoticeItem(nextKey(), "interrupted", "")
            // Stopping a reply also discards what was waiting behind it. A gateway that runs the
            // sessions keeps its queue: held when asked to, otherwise the next message simply starts.
            if (!serverQueue) releaseQueued(UserTag.Dropped)
        }
        if (status == null || status == "complete") markStoredReplies(payload, alreadyShown)
        turnOpen = true
        return endTurn(payload["persisted_turn"] as? JsonObject).also { closingInfoDue = true }
    }

    /**
     * A gateway that runs the sessions announces a message it admitted with "not running": the
     * message waits to be claimed, and its reply starts with the claim. True for such an
     * announcement about a message this client sent and is waiting on. A held queue, one paused
     * behind a lost turn, or one that no longer lists the message, ends the turn as usual.
     */
    private fun awaitingClaim(info: JsonObject): Boolean {
        if (!serverQueue || !turnOpen || replyStarted || queueHeld || admitting.isEmpty() || lost.isNotEmpty()) return false
        val rows = (info["pending"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        // A turn whose outcome the server lost pauses the queue until it is discarded: nothing is claimed.
        if (rows.any { it.string("status") == "unknown" }) return false
        return rows.any { row -> row.string("status") in setOf("queued", "started") && row.string("input_id") in admitting }
    }

    /**
     * Records where the turn that ends was stored, from its [receipt] (`persisted_turn`) when it
     * has one: the rows it names for the user's messages, in order, and for the final reply. The
     * turn's other replies, a failed one too (Hermes stores a failed turn's end in its own words),
     * are among the rows it names. Without a receipt, its replies are newer than the row the client
     * held when it sent the turn.
     */
    private fun settleTurn(receipt: JsonObject?) {
        val replies = items.filterIsInstance<AssistantItem>().filter { it.key in turnReplies }
        if (receipt != null) {
            val rows = rowIds(receipt["row_ids"]).toSet()
            val users = rowIds(receipt["user_row_ids"]).ifEmpty { rowIds(receipt["user_row_id"]) }
            val bubbles = turnUsers.filter { key -> items.any { it.key == key && it is UserItem } }
            // Only a list that names every message can be paired with them in order.
            if (users.isNotEmpty() && users.size == bubbles.size) {
                bubbles.forEachIndexed { i, key -> traces[key] = (traces[key] ?: StoredTrace()).copy(row = users[i]) }
            }
            for (reply in replies) traces[reply.key] = StoredTrace(row = reply.storedRow, rows = rows)
        } else {
            turnAfter?.let { after -> for (reply in replies) traces[reply.key] = StoredTrace(after = after) }
        }
    }

    private fun rowIds(element: JsonElement?): List<Long> = when (element) {
        is JsonArray -> element.mapNotNull { (it as? JsonPrimitive)?.longOrNull?.takeIf { id -> id > 0 } }
        is JsonPrimitive -> listOfNotNull(element.longOrNull?.takeIf { it > 0 })
        else -> emptyList()
    }

    /** What to do about a failed turn, from how Hermes classified it; nothing when it did not, or the app has no words for it. */
    private fun failureNotice(payload: JsonObject) {
        val failure = failureOf(payload) ?: return
        if (hintFor(failure) != null) items += NoticeItem(nextKey(), "turn_failure", "", failure = failure)
    }

    private fun markStoredReplies(payload: JsonObject, alreadyShown: Boolean) {
        val receipt = payload["persisted_turn"] as? JsonObject ?: return
        val committed = (receipt["row_ids"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonPrimitive)?.longOrNull?.takeIf { id -> id > 0 } }.toSet()
        val final = (receipt["final_assistant_row_id"] as? JsonPrimitive)?.longOrNull?.takeIf { it in committed }
        val candidates = if (receipt.bool("complete") == true) committed - setOfNotNull(final) else emptySet()
        if (final == null && candidates.isEmpty()) return
        val replies = items.filterIsInstance<AssistantItem>().filter { it.key in turnReplies }
        val counts = replies.groupingBy { it.text.trim() }.eachCount()
        val raw = payload.string("text").orEmpty()
        val finalKey = when {
            final == null || raw.isBlank() -> null
            !alreadyShown -> items.getOrNull(open)?.key
            else -> replies.singleOrNull { it.text.trim() == splitMedia(raw).first.trim() }?.key
        }
        for (index in items.indices) {
            val item = items[index] as? AssistantItem ?: continue
            if (item.key !in turnReplies) continue
            items[index] = item.copy(
                storedRow = final.takeIf { item.key == finalKey },
                turnRows = if (counts[item.text.trim()] == 1) candidates else emptySet(),
            )
        }
    }

    private fun endTurn(receipt: JsonObject? = null): Boolean {
        settleTurn(receipt)
        turnUsers.clear()
        turnAfter = null
        admitting.clear()
        turnReplies.clear()
        running = false
        replyStarted = false
        compressing = false
        status = ""
        stopTools()
        closeSegment()
        previousPrefix = null
        val ended = turnOpen
        turnOpen = false
        return ended
    }

    private fun closeSegment() {
        pendingTail = emptyList()
        snapshotKey = null
        open = -1
        segmentTurn = null
        segment = -1
        segmentLength = 0
        sealed.clear()
    }

    private fun stopTools() {
        for (i in items.indices) {
            val item = items[i]
            if (item is ToolItem && item.running) items[i] = item.copy(running = false)
        }
    }

    /**
     * An agent that is at work as the chat is attached to, as `subagent.list` describes it. A
     * delegation usually runs in the background: the reply that started it ends, the agent goes
     * on, and the server starts a new reply by itself when the agent is done.
     */
    fun addAgent(fields: JsonObject) = agentEvent("list", fields)

    /**
     * One step in the life of an agent the main one delegated to. All six kinds of event carry
     * the same fields; each updates the agent's one card. This never marks the chat as running,
     * and the end of a reply ends no agent: the server says when an agent is done, whatever
     * happens to the reply that started it (Stop leaves a background agent running).
     */
    private fun agentEvent(step: String, payload: JsonObject) {
        val index = payload.int("task_index") ?: 0
        val goal = payload.string("goal").orEmpty()
        // Old servers leave the id out; then the delegation and the place in it, or the goal, must do.
        val id = payload.string("subagent_id") ?: payload.string("delegation_id")?.let { "$it#$index" } ?: "$goal#$index"
        val key = "a$id"
        val at = items.indexOfFirst { it.key == key }
        val known = items.getOrNull(at) as? AgentItem
        val status = payload.string("status") ?: when (step) {
            "spawn_requested" -> "queued"
            "complete" -> "completed"
            else -> "running"
        }
        val updated = (known ?: AgentItem(key, goal, status)).let { card ->
            card.copy(
                goal = goal.ifBlank { card.goal },
                // A late progress event must not bring a finished agent back to life.
                status = if (card.finished && step != "complete") card.status else status,
                model = payload.string("model") ?: card.model,
                lastTool = payload.string("tool_name") ?: payload.string("last_tool") ?: card.lastTool,
                toolCount = payload.int("tool_count") ?: card.toolCount,
                summary = payload.string("summary") ?: card.summary,
                durationSeconds = (payload["duration_seconds"] as? JsonPrimitive)?.content?.toDoubleOrNull() ?: card.durationSeconds,
                depth = payload.int("depth") ?: card.depth,
                subagentId = payload.string("subagent_id") ?: card.subagentId,
                details = card.details + payload.detailFields("parent_id", "child_session_id", "delegation_id", "task_index",
                    "task_count", "toolsets", "input_tokens", "output_tokens", "reasoning_tokens", "api_calls", "files_read",
                    "files_written", "output_tail", "text", "tool_preview"),
            )
        }
        if (at >= 0) {
            items[at] = updated
            return
        }
        // Under the tool call that started it, after the cards already there.
        var after = items.indexOfLast { it is ToolItem && it.name == "delegate_task" }
        while (after >= 0 && items.getOrNull(after + 1) is AgentItem) after++
        when {
            after >= 0 -> {
                items.add(after + 1, updated)
                if (open > after) open++
            }
            // The call is not among what was seen live (the chat was opened later). Above a
            // message that is being written, so that the message goes on in one piece.
            open >= 0 -> items.add(open++, updated)
            else -> items += updated
        }
    }

    private fun markRunning() {
        running = true
        turnOpen = true
        status = ""
        // The reply is producing output: whatever says "not running" from here on is about it.
        closingInfoDue = false
    }

    private fun putTool(tool: ToolItem) {
        val index = items.indexOfFirst { it.key == tool.key }
        if (index >= 0) {
            val previous = items[index] as ToolItem
            items[index] = tool.copy(risk = tool.risk ?: previous.risk, details = previous.details + tool.details)
        } else items += tool
    }

    /** Changes the assistant item still receiving text, starting one if there is none. */
    private fun updateOpen(change: (AssistantItem) -> AssistantItem) {
        if (open < 0) {
            items += AssistantItem(nextKey(), "", "", failed = false)
            open = items.lastIndex
        }
        items[open] = change(assistant(open))
        turnReplies += items[open].key
    }

    private fun assistant(index: Int) = items[index] as AssistantItem

    private fun nextKey() = "live${counter++}"

    companion object {
        /** Builds the pending request for a server request, or null when the app cannot show that kind. */
        fun parseRequest(id: String, method: String, params: JsonObject): PendingRequest? = when (method) {
            "approval" -> {
                val kind = params.string("kind") ?: "command"
                val target = when (kind) {
                    "access" -> params.string("path")
                    "network" -> params.string("host")
                    else -> params.string("command")
                }
                if (kind in setOf("access", "network") && target.isNullOrBlank()) null else ApprovalRequest(
                    id = id,
                    requestId = params.string("request_id").orEmpty(),
                    kind = kind,
                    subject = target.orEmpty(),
                    description = listOfNotNull(params.string("description"), params.string("risk"), params.string("access"),
                        params.string("label"), params.string("tool_name")).filter(String::isNotBlank).distinct().joinToString("\n"),
                    choices = (params["choices"] as? JsonArray).orEmpty()
                        .mapNotNull { (it as? JsonPrimitive)?.content }
                        .ifEmpty { listOf("once", "deny") }
                        .filterNot { (it == "session" && params.bool("allow_session") == false) || (it == "always" && params.bool("allow_permanent") == false) },
                )
            }
            "clarify" -> {
                val questions = (params["questions"] as? JsonArray).orEmpty().mapNotNull { element ->
                    val fields = element as? JsonObject ?: return@mapNotNull null
                    ClarifyQuestion(
                        qid = fields.string("qid") ?: return@mapNotNull null,
                        question = fields.string("question").orEmpty(),
                        choices = (fields["choices"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content },
                        multiSelect = fields.bool("multi_select") == true,
                    )
                }
                val locked = (params["answers"] as? JsonObject).orEmpty()
                val answers = questions.filter { it.qid in locked }.associate { it.qid to (locked[it.qid] as? JsonPrimitive)?.let { v ->
                    if (v is JsonNull) null else v.content.ifEmpty { null }
                } }
                if (questions.isEmpty()) null else ClarifyRequest(id, questions, owner = params.string("owner"), answers = answers)
            }
            "setup_beat" -> {
                val beat = params.string("beat").orEmpty()
                if (beat !in setOf("name", "theme", "layout", "tour", "build", "plugins", "connectors")) null
                else SetupRequest(id, beat, params.string("question").orEmpty(), params["card"] as? JsonObject ?: JsonObject(emptyMap()))
            }
            "vault.unlock_prompt" -> SecretRequest(id, method, params.string("display_name") ?: params.string("backend").orEmpty(), "")
            "vault.code" -> SecretRequest(id, method, params.string("site").orEmpty(), params.string("hint").orEmpty())
            "vault.save_login" -> SecretRequest(id, method, params.string("origin").orEmpty(), params.string("site").orEmpty())
            "sudo" -> SecretRequest(id, "sudo", params.string("command").orEmpty(), "")
            "secret" -> SecretRequest(id, "secret", params.string("env_var").orEmpty(), params.string("prompt").orEmpty())
            else -> null
        }

        private fun JsonObject.labelText(): String {
            val first = (this["labels"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return ""
            return first.string("text").orEmpty()
        }
    }
}

internal fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

internal fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
