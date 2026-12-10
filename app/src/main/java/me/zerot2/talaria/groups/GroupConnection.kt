package me.zerot2.talaria.groups

import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import kotlinx.serialization.json.add
import kotlinx.serialization.json.putJsonArray
import java.util.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.bots.Bot
import me.zerot2.talaria.cache.DiskCache
import me.zerot2.talaria.gateway.GatewaySocket
import me.zerot2.talaria.gateway.Inbound
import me.zerot2.talaria.gateway.RpcException
import me.zerot2.talaria.net.ReconnectWake
import okhttp3.OkHttpClient

/** Where the connection to a room stands. */
sealed interface GroupLink {
    data object Connecting : GroupLink
    data object Ready : GroupLink

    /** Not connected; the connection keeps trying unless [final]. */
    data class Offline(val error: Throwable, val final: Boolean) : GroupLink

    /** This Hermes has no group chats. */
    data object TooOld : GroupLink

    /** The room is not there for this user any more. */
    data class Gone(val refusal: GroupRefusal) : GroupLink
}

/** A message that was sent and is not known to have arrived. */
data class UnconfirmedSend(val text: String, val sending: Boolean)

enum class StopState { None, Requesting, Requested }

data class GroupState(
    val link: GroupLink = GroupLink.Connecting,
    /** Null until this connection has asked; nothing may be sent or changed before. */
    val capabilities: GroupCapabilities? = null,
    val room: Room? = null,
    val context: RoomContext? = null,
    /** Null without a running worker, for a disbanded room, and for anything shown from the cache. */
    val driver: DriverStatus? = null,
    val events: List<RoomEvent> = emptyList(),
    /** The log has events before the first one held. */
    val hasEarlier: Boolean = false,
    val unconfirmed: UnconfirmedSend? = null,
    /** A message is kept on the device that cannot be read; nothing can be sent until it is discarded. */
    val journalBroken: Boolean = false,
    val stop: StopState = StopState.None,
    /** The last read failed; what is shown is the last good one. */
    val stale: Throwable? = null,
) {
    val disbanded: Boolean get() = room?.disbandedAt != null

    fun can(method: String): Boolean = capabilities?.methods?.contains(method) == true

    /**
     * Members may be added and removed now. The server edits a roster only with its worker
     * running, so a server that lists the call but has no worker is not offered it either.
     */
    val canEditMembers: Boolean
        get() = link == GroupLink.Ready && capabilities?.driver == true && can("groups.members.update") && room != null && !disbanded

    /** A message may be sent now. */
    val canSend: Boolean
        get() = link == GroupLink.Ready && capabilities?.driver == true && can("groups.send") && room != null &&
            !disbanded && unconfirmed == null && !journalBroken
}

/** What is kept of a room between visits. Never the live status. */
@Serializable
private data class CachedRoom(val room: Room, val context: RoomContext? = null, val cursor: Long, val events: List<RoomEvent>)

/** The words a refused send hands back to the composer, with why. */
class SendRefused(val text: String, val refusal: GroupRefusal) : Exception(refusal.message, refusal)

/** The message could not be recorded on the device, so it was not sent. */
class SendNotRecorded(cause: IOException) : Exception(cause)

/**
 * The connection to one room: reads its state and log while the room is on screen, and carries
 * what the user does. Design: docs/features/group-chats.md, sections 4 to 6.
 *
 * It shares nothing with the chat connection on purpose. There a certain error code means "the
 * server forgot this chat, attach again and repeat the call"; here the same code is every refusal
 * there is, and a refused call is never repeated. The one thing sent twice is a message with the
 * same id, which the server posts once.
 *
 * Not thread-safe: call everything, including [run], from one thread.
 */
class GroupConnection(
    private val session: Session,
    private val http: OkHttpClient,
    private val roomId: String,
    private val journal: SendJournal,
    private val cache: DiskCache? = null,
    private val scope: String = "",
    private val nowMillis: () -> Long = System::currentTimeMillis,
    private val fastPollMillis: Long = 2_000,
    private val slowPollMillis: Long = 15_000,
    private val lingerMillis: Long = 15_000,
    private val retryDelaysMillis: List<Long> = listOf(1_000, 2_000, 5_000, 10_000, 30_000),
) {
    private val _state = MutableStateFlow(GroupState())
    val state: StateFlow<GroupState> = _state.asStateFlow()

    private var socket: GatewaySocket? = null
    private var intent: SendIntent? = null
    private var cursor = 0L
    private var epoch: Long? = null
    private var events: List<RoomEvent> = emptyList()
    private var firstSeq = 0L
    private var cancelId: String? = null

    /** The last roster edit asked for, and its id: the same edit asked again reuses the id, so the server applies it once. */
    private var membersEdit: Pair<String, String>? = null
    private var busyUntil = 0L
    private val wake = Channel<Unit>(Channel.CONFLATED)

    private class Gone(val refusal: GroupRefusal) : Exception()
    private class TooOld : Exception()

    /** Stays connected, reading at a rate that follows what the room is doing, until cancelled or until it cannot work at all. */
    suspend fun run() {
        val retry = ReconnectWake()
        retry.observe(session.networkAvailable) { stayConnected(retry) }
    }

    private suspend fun stayConnected(retry: ReconnectWake) {
        restore()
        var attempt = 0
        while (true) {
            retry.attempting()
            update { it.copy(link = GroupLink.Connecting) }
            var opened: GatewaySocket? = null
            val failure: Throwable = try {
                opened = session.withTicket { server, ticket -> GatewaySocket.open(http, server, ticket) }
                socket = opened
                gate(opened)
                read(opened)
                attempt = 0
                update { it.copy(link = GroupLink.Ready) }
                follow(opened)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Gone) {
                update { it.copy(link = GroupLink.Gone(e.refusal), capabilities = null, driver = null) }
                return
            } catch (_: TooOld) {
                update { it.copy(link = GroupLink.TooOld, capabilities = null, driver = null) }
                return
            } catch (e: HermesException.SessionExpired) {
                update { it.copy(link = GroupLink.Offline(e, final = true), capabilities = null, driver = null) }
                return
            } catch (e: HermesException) {
                e
            } finally {
                socket = null
                opened?.close()
            }
            // The live status is only true while connected, and so is the permission to act.
            update { it.copy(link = GroupLink.Offline(failure, final = false), capabilities = null, driver = null, stop = StopState.None) }
            retry.waitMillis(retryDelaysMillis[minOf(attempt, retryDelaysMillis.lastIndex)])
            attempt++
        }
    }

    /** Shows what is remembered of the room, and a message whose fate is unknown, before anything is read. */
    private suspend fun restore() {
        cache?.read(scope, cacheKey(), CachedRoom.serializer())?.let { kept ->
            events = kept.events
            cursor = kept.cursor
            epoch = kept.room.epoch
            firstSeq = kept.events.firstOrNull()?.seq ?: kept.cursor + 1
            update { it.copy(room = kept.room, context = kept.context, events = events, hasEarlier = firstSeq > 1) }
        }
        when (val entry = journal.read(scope, roomId)) {
            JournalEntry.None -> Unit
            JournalEntry.Unreadable -> update { it.copy(journalBroken = true) }
            is JournalEntry.Pending ->
                if (entry.intent.attempts <= 0) {
                    // Nothing left the device, or the server proved it posted nothing: there is nothing to confirm.
                    journal.clear(scope, roomId)
                    handedBack = entry.intent.text
                } else {
                    intent = entry.intent
                    update { it.copy(unconfirmed = UnconfirmedSend(entry.intent.text, sending = false)) }
                }
        }
    }

    /** Words of a message that was recorded but never sent, to put back into the composer. Read once. */
    var handedBack: String? = null
        private set

    fun takeHandedBack(): String? = handedBack.also { handedBack = null }

    /** The first call on every socket: what may be done here. A restarted gateway may be a different version. */
    private suspend fun gate(socket: GatewaySocket) {
        while (true) {
            try {
                val capabilities = parseCapabilities(socket.call("groups.capabilities"))
                update { it.copy(capabilities = capabilities) }
                return
            } catch (e: RpcException) {
                val refusal = e.asRefusal()
                if (refusal.unknownMethod) throw TooOld()
                update { it.copy(stale = refusal) }
                delay(fastPollMillis)
            }
        }
    }

    /** Reads again whenever the server says the room moved, the user did something, or it is time. */
    private suspend fun follow(socket: GatewaySocket): Nothing {
        var next = nowMillis() + pollMillis()
        while (true) {
            val wait = (next - nowMillis()).coerceAtLeast(0)
            val relevant = withTimeoutOrNull(wait) {
                select {
                    socket.inbound.onReceive { frame -> isAboutThisRoom(socket, frame) }
                    wake.onReceive { true }
                }
            }
            if (relevant == false) continue
            read(socket)
            next = nowMillis() + pollMillis()
        }
    }

    private fun isAboutThisRoom(socket: GatewaySocket, frame: Inbound): Boolean = when (frame) {
        // No session is attached here, so nothing asked on this socket can be answered.
        is Inbound.Request -> false.also { socket.decline(frame.id, -32601, "no handler for server request: ${frame.method}") }
        is Inbound.Event -> frame.type == "groups.changed" && frame.payload.texts("room_ids").let { it.isEmpty() || roomId in it }
    }

    /**
     * Fast while something is happening and for a while after, because bots answer one after
     * another and nobody is "working" between two turns; slow otherwise.
     */
    private fun pollMillis(): Long {
        val state = _state.value
        val active = state.driver?.busy == true || intent != null || state.stop != StopState.None
        if (active) busyUntil = nowMillis() + lingerMillis
        return if (active || nowMillis() < busyUntil) fastPollMillis else slowPollMillis
    }

    /** One read: the room's state, then whatever the log has beyond what is held. */
    private suspend fun read(socket: GatewaySocket) {
        try {
            val result = socket.call(
                "groups.state",
                buildJsonObject {
                    put("room_id", roomId)
                    // Without this a disbanded room cannot be read at all.
                    put("include_disbanded", true)
                },
            )
            val read = parseState(result) ?: throw HermesException.NotHermes()
            val room = read.room
            if (epoch != room.epoch || room.latestSeq < cursor) {
                // Another gateway took the room over, or the log is shorter than what is held: start again.
                events = emptyList()
                epoch = room.epoch
                // A log can hold tens of thousands of events: begin near its end, earlier ones on request.
                cursor = (room.latestSeq - WINDOW).coerceAtLeast(0)
                firstSeq = cursor + 1
            }
            val moved = room.latestSeq > cursor
            if (moved) readLog(socket)
            if (moved) busyUntil = nowMillis() + lingerMillis
            settleIntent()
            val stop = _state.value.stop.let { if (it == StopState.Requested && read.driver?.busy != true) StopState.None else it }
            update { it.copy(room = room, context = read.context, driver = read.driver, events = events, hasEarlier = firstSeq > 1, stop = stop, stale = null) }
            if (moved) remember(room, read.context)
        } catch (e: RpcException) {
            val refusal = e.asRefusal()
            if (refusal.gone) {
                cache?.remove(scope, cacheKey())
                throw Gone(refusal)
            }
            // Not now: what is shown stays, and the next read tries again.
            update { it.copy(stale = refusal) }
        }
    }

    private suspend fun readLog(socket: GatewaySocket) {
        var restarted = false
        while (true) {
            val page = try {
                checkLogPage(
                    socket.call(
                        "groups.log",
                        buildJsonObject {
                            put("room_id", roomId)
                            put("since_seq", cursor)
                            put("limit", PAGE)
                            put("include_disbanded", true)
                        },
                    ),
                    cursor,
                )
            } catch (e: RpcException) {
                // The server answers this when the cursor is ahead of its log.
                if (e.asRefusal().reason == "invalid_params" && cursor > 0) LogPage.Broken else throw e
            }
            when (page) {
                is LogPage.Good -> {
                    if (page.events.isEmpty()) return
                    events = events + page.events
                    cursor = page.events.last().seq
                    if (!page.more) return
                }
                LogPage.Broken -> {
                    // What is held cannot be extended. Read the log from its beginning, once.
                    if (restarted) throw HermesException.NotHermes()
                    restarted = true
                    events = emptyList()
                    cursor = 0
                    firstSeq = 1
                }
            }
        }
    }

    /** Reads the events before the first one held. */
    suspend fun loadEarlier() {
        val socket = socket ?: return
        if (firstSeq <= 1) return
        val from = (firstSeq - 1 - PAGE).coerceAtLeast(0)
        try {
            val result = socket.call(
                "groups.log",
                buildJsonObject {
                    put("room_id", roomId)
                    put("since_seq", from)
                    put("limit", PAGE)
                    put("include_disbanded", true)
                },
            )
            val earlier = result.list("events").mapNotNull(::parseEvent).filter { it.seq > from && it.seq < firstSeq }
            if (earlier.isEmpty()) {
                firstSeq = 1
            } else {
                events = earlier + events
                firstSeq = earlier.first().seq
            }
            update { it.copy(events = events, hasEarlier = firstSeq > 1) }
        } catch (e: RpcException) {
            update { it.copy(stale = e.asRefusal()) }
        }
    }

    /**
     * Sends a message to the room.
     *
     * @param replyThread the thread of the message being replied to, or null to open a new one
     * @throws SendRefused the server proved it posted nothing; the words come back with the reason
     * @throws SendNotRecorded
     */
    suspend fun send(text: String, replyThread: String? = null, attachments: List<RoomAttachment> = emptyList()) {
        val words = text.trim()
        if ((words.isEmpty() && attachments.isEmpty()) || !_state.value.canSend) return
        val eventId = UUID.randomUUID().toString()
        val recorded = SendIntent(roomId, eventId, words, threadId = replyThread ?: eventId, attachments = attachments, attempts = 0, createdAt = nowMillis())
        try {
            // On the device before anything leaves it.
            journal.write(scope, recorded)
        } catch (e: IOException) {
            throw SendNotRecorded(e)
        }
        attempt(recorded)
    }

    /** Sends the unconfirmed message again, exactly as it was. The server posts it once however often it arrives. */
    suspend fun retrySend() {
        attempt(intent ?: return)
    }

    private suspend fun attempt(recorded: SendIntent) {
        val socket = socket ?: return
        val counted = recorded.copy(attempts = recorded.attempts + 1)
        try {
            // Counted before it leaves: from here on it may have been posted.
            journal.write(scope, counted)
        } catch (e: IOException) {
            if (recorded.attempts == 0) journal.clear(scope, roomId)
            throw SendNotRecorded(e)
        }
        intent = counted
        update { it.copy(unconfirmed = UnconfirmedSend(counted.text, sending = true)) }
        try {
            val result = socket.call(
                "groups.send",
                buildJsonObject {
                    put("room_id", roomId)
                    put("event_id", counted.eventId)
                    putJsonObject("payload") {
                        put("text", counted.text)
                        put("thread_id", counted.threadId)
                        if (counted.attachments.isNotEmpty()) {
                            putJsonArray("attachments") {
                                for (file in counted.attachments) {
                                    add(
                                        buildJsonObject {
                                            put("attachment_id", file.id)
                                            put("kind", file.kind)
                                            put("name", file.name)
                                            put("size", file.size)
                                            put("mime", file.mime)
                                        },
                                    )
                                }
                            }
                        }
                    }
                },
            )
            if (result.text("client_event_id") == counted.eventId && result["accepted"]?.toString() != "false") {
                confirmed()
            } else {
                update { it.copy(unconfirmed = UnconfirmedSend(counted.text, sending = false)) }
            }
        } catch (e: RpcException) {
            val refusal = e.asRefusal()
            if (refusal.admittedNothing) {
                // This request posted nothing. If no earlier one may have either, the words go back.
                val left = counted.attempts - 1
                if (left <= 0) {
                    journal.clear(scope, roomId)
                    intent = null
                    update { it.copy(unconfirmed = null) }
                    throw SendRefused(counted.text, refusal)
                }
                intent = counted.copy(attempts = left)
                try {
                    journal.write(scope, intent!!)
                } catch (_: IOException) {
                    // The record still says one attempt more than is true, which only errs towards caution.
                }
            }
            update { it.copy(unconfirmed = UnconfirmedSend(counted.text, sending = false), stale = refusal) }
        } catch (e: HermesException) {
            // No answer: it may or may not have been posted. The record stays.
            update { it.copy(unconfirmed = UnconfirmedSend(counted.text, sending = false)) }
        } finally {
            wake.trySend(Unit)
        }
    }

    private suspend fun confirmed() {
        journal.clear(scope, roomId)
        intent = null
        update { it.copy(unconfirmed = null) }
    }

    /** The server stores a sent message under an id derived from ours: finding it in the log settles a lost answer. */
    private suspend fun settleIntent() {
        val pending = intent ?: return
        val stored = "user:" + sha256(pending.eventId)
        if (events.any { it.eventId == stored }) confirmed()
    }

    /**
     * Gives up on the unconfirmed message after one more look at the log.
     *
     * @return the words to put back into the composer, or null when the message turned out to be posted
     * @throws HermesException when the look could not be had; the message stays unconfirmed
     */
    suspend fun discardSend(): String? {
        val pending = intent ?: return null
        try {
            socket?.let { read(it) }
        } catch (e: Gone) {
            // The room is not there to be looked at any more: said as [run] says it, which ends
            // with its next read. The words still go back.
            update { it.copy(link = GroupLink.Gone(e.refusal), capabilities = null, driver = null) }
            wake.trySend(Unit)
        }
        if (intent == null) return null
        journal.clear(scope, roomId)
        intent = null
        update { it.copy(unconfirmed = null) }
        return pending.text
    }

    /** Removes a kept message that cannot be read, so that sending works again. */
    suspend fun discardBrokenJournal() {
        journal.clear(scope, roomId)
        update { it.copy(journalBroken = false) }
    }

    /** Asks the room to stop its work. The end shows in later reads; this only asks. */
    suspend fun stop() {
        val socket = socket ?: return
        // One id per Stop, the same when the call is repeated: the server treats repeats as one request.
        val id = cancelId ?: UUID.randomUUID().toString().also { cancelId = it }
        update { it.copy(stop = StopState.Requesting) }
        try {
            socket.call(
                "groups.stop",
                buildJsonObject {
                    put("room_id", roomId)
                    put("cancel_id", id)
                },
            )
            cancelId = null
            update { it.copy(stop = StopState.Requested) }
        } catch (e: RpcException) {
            update { it.copy(stop = StopState.None) }
            throw e.asRefusal()
        } catch (e: HermesException) {
            update { it.copy(stop = StopState.None) }
            throw e
        } finally {
            wake.trySend(Unit)
        }
    }

    /** Answers one member's request with `once` or `deny`. */
    suspend fun answer(approval: PendingAction.Approval, choice: String) {
        val socket = socket ?: return
        try {
            socket.call(
                "groups.approve",
                buildJsonObject {
                    put("room_id", roomId)
                    put("member_id", approval.memberId)
                    put("task_id", approval.taskId)
                    put("execution_generation", approval.generation)
                    put("choice", choice)
                    put("request_id", approval.requestId)
                },
            )
        } catch (e: RpcException) {
            val refusal = e.asRefusal()
            // Somebody else answered, or it timed out: nothing to say, the next read drops the card.
            if (NO_LONGER_PENDING !in refusal.reason && NO_LONGER_PENDING !in refusal.text) throw refusal
        } finally {
            wake.trySend(Unit)
        }
    }

    /**
     * Has a turn that did not end cleanly run again.
     *
     * @throws GroupRefusal
     * @throws HermesException
     */
    suspend fun retry(turn: PendingAction.Blocked) = settle("groups.retry", turn)

    /**
     * Gives up on a turn that did not end cleanly: whatever the member had done in it is left as
     * it is, and the room goes on without its answer.
     *
     * @throws GroupRefusal
     * @throws HermesException
     */
    suspend fun discard(turn: PendingAction.Blocked) = settle("groups.discard", turn)

    private suspend fun settle(method: String, turn: PendingAction.Blocked) = control {
        it.call(
            method,
            buildJsonObject {
                put("room_id", roomId)
                put("member_id", turn.memberId)
                put("task_id", turn.taskId)
                put("execution_generation", turn.generation)
            },
            timeoutMillis = 60_000,
        )
    }

    /**
     * Gives a discussion that stopped at its limit of rounds another set of rounds.
     *
     * @param discussion the discussion's id, from the notice that said it stopped
     * @throws GroupRefusal
     * @throws HermesException
     */
    suspend fun continueDiscussion(discussion: String) = control {
        it.call(
            "groups.continue",
            buildJsonObject {
                put("room_id", roomId)
                put("discussion_event_id", discussion)
            },
        )
    }

    /**
     * Gives the room another name, for everybody.
     *
     * @throws GroupRefusal
     * @throws HermesException
     */
    suspend fun rename(name: String) = control { socket ->
        val result = socket.call(
            "groups.rename",
            buildJsonObject {
                put("room_id", roomId)
                // A repeat of this call must not rename twice.
                put("event_id", UUID.randomUUID().toString())
                put("name", name.trim().take(MAX_NAME))
            },
        )
        result.child("room")?.let(::parseRoom)?.let { renamed -> update { it.copy(room = renamed.copy(latestSeq = maxOf(renamed.latestSeq, it.room?.latestSeq ?: 0))) } }
    }

    /**
     * Sets who sits in the room: the members in [keep] stay exactly as they are and the bots in
     * [add] join; any other member leaves. The room, its log and its threads stay. The server
     * takes it only while nothing is going on in the room, and only as an edit of the room as
     * last read: when the room changed meanwhile it refuses, and the read this starts shows the
     * room as it is now.
     *
     * @param keep members of the room as last read
     * @param add bots of this Hermes that may be seated, from [GroupCapabilities.seatable]
     * @throws GroupRefusal
     * @throws HermesException
     */
    suspend fun updateMembers(keep: List<Member>, add: List<Bot>) = control { socket ->
        val room = _state.value.room ?: return@control
        val former = formerSeats(events)
        val roster = JsonArray(keep.map(::keptSeat) + add.map { newSeat(it, former[it.profile]) })
        // A repeat of the same edit must reuse its id, or the server could not tell it from a new one.
        val asked = "${room.revision}\n$roster"
        val eventId = membersEdit?.takeIf { it.first == asked }?.second ?: UUID.randomUUID().toString()
        membersEdit = asked to eventId
        val result = socket.call(
            "groups.members.update",
            buildJsonObject {
                put("room_id", roomId)
                put("event_id", eventId)
                put("expected_revision", room.revision)
                put("members", roster)
            },
        )
        result.child("room")?.let(::parseRoom)?.let { edited -> update { it.copy(room = edited.copy(latestSeq = maxOf(edited.latestSeq, it.room?.latestSeq ?: 0))) } }
    }

    /**
     * Sets what the room is for and who answers.
     *
     * @param routing `everyone`, `lead` or `auto`, or null to leave it as it is
     * @param leadMemberId the member who answers first, for `lead`
     * @throws GroupRefusal
     * @throws HermesException
     */
    suspend fun setContext(purpose: String, notes: String, routing: String?, leadMemberId: String?) = control { socket ->
        val result = socket.call(
            "groups.context",
            buildJsonObject {
                put("room_id", roomId)
                put("event_id", UUID.randomUUID().toString())
                put("purpose", purpose.trim())
                put("notes", notes.trim())
                if (routing != null) put("routing", routing)
                if (routing == "lead" && !leadMemberId.isNullOrEmpty()) put("lead_member_id", leadMemberId)
            },
        )
        result.child("context")?.let { set ->
            update { it.copy(context = RoomContext(set.text("purpose"), set.text("notes"), set.text("routing"), set.text("lead_member_id"))) }
        }
    }

    /**
     * Hands a file to the server, to go with a message sent within the hour.
     *
     * @return what to name in the message
     * @throws GroupRefusal
     * @throws HermesException
     */
    suspend fun upload(name: String, mime: String, bytes: ByteArray): RoomAttachment {
        val socket = socket ?: throw HermesException.Unreachable(IOException("Not connected"))
        try {
            val stored = socket.call(
                "groups.attachment.upload",
                buildJsonObject {
                    put("room_id", roomId)
                    put("upload_id", UUID.randomUUID().toString())
                    put("kind", attachmentKind(mime, name))
                    put("name", name)
                    put("mime", mime)
                    put("data_base64", Base64.getEncoder().encodeToString(bytes))
                },
                timeoutMillis = 180_000,
            )
            return RoomAttachment(
                id = stored.text("attachment_id").ifEmpty { throw HermesException.NotHermes() },
                kind = stored.text("kind"),
                name = stored.text("name"),
                size = stored.whole("size") ?: bytes.size.toLong(),
                mime = stored.text("mime"),
            )
        } catch (e: RpcException) {
            throw e.asRefusal()
        }
    }

    /**
     * Reads a file that came with a message.
     *
     * @param eventId the message's id in the log
     * @throws GroupRefusal
     * @throws HermesException
     */
    suspend fun download(eventId: String, attachment: RoomAttachment): ByteArray {
        val socket = socket ?: throw HermesException.Unreachable(IOException("Not connected"))
        try {
            val read = socket.call(
                "groups.attachment.download",
                buildJsonObject {
                    put("room_id", roomId)
                    put("event_id", eventId)
                    put("attachment_id", attachment.id)
                },
                timeoutMillis = 180_000,
            )
            return try {
                Base64.getDecoder().decode(read.text("data_base64"))
            } catch (_: IllegalArgumentException) {
                throw HermesException.NotHermes()
            }
        } catch (e: RpcException) {
            throw e.asRefusal()
        }
    }

    /** A call that changes the room: refusals come back as such, and the room is read again either way. */
    private suspend fun control(call: suspend (GatewaySocket) -> Unit) {
        val socket = socket ?: throw HermesException.Unreachable(IOException("Not connected"))
        try {
            call(socket)
        } catch (e: RpcException) {
            throw e.asRefusal()
        } finally {
            wake.trySend(Unit)
        }
    }

    /**
     * Ends the room for everybody, for good.
     *
     * @throws GroupRefusal
     * @throws HermesException
     */
    suspend fun disband() {
        val socket = socket ?: throw HermesException.Unreachable(IOException("Not connected"))
        try {
            disbandRoom(socket, roomId)
        } finally {
            wake.trySend(Unit)
        }
    }

    private suspend fun remember(room: Room, context: RoomContext?) {
        cache?.write(scope, cacheKey(), CachedRoom.serializer(), CachedRoom(room, context, cursor, events.takeLast(WINDOW.toInt())))
    }

    private fun cacheKey() = "group:$roomId"

    private inline fun update(change: (GroupState) -> GroupState) {
        _state.value = change(_state.value)
    }

    private fun sha256(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    private companion object {
        /** Events read on a first visit, and kept between visits. */
        const val WINDOW = 300L
        const val PAGE = 200
        const val MAX_NAME = 200
        const val NO_LONGER_PENDING = "no longer pending"
    }
}
