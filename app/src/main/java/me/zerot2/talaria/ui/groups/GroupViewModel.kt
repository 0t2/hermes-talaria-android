package me.zerot2.talaria.ui.groups

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import android.content.ContentResolver
import android.net.Uri
import me.zerot2.talaria.ui.transcript.AttachmentUnreadable
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.bots.Bot
import me.zerot2.talaria.cache.DiskCache
import me.zerot2.talaria.groups.GroupConnection
import me.zerot2.talaria.groups.GroupLink
import me.zerot2.talaria.groups.GroupRefusal
import me.zerot2.talaria.groups.GroupRooms
import me.zerot2.talaria.groups.GroupState
import me.zerot2.talaria.groups.Member
import me.zerot2.talaria.notify.RoomSeenStore
import me.zerot2.talaria.groups.MAX_ROOM_FILES
import me.zerot2.talaria.groups.MAX_ROOM_FILES_BYTES
import me.zerot2.talaria.groups.RoomAttachment
import me.zerot2.talaria.groups.PendingAction
import me.zerot2.talaria.groups.RoomItem
import me.zerot2.talaria.groups.RoomMessage
import me.zerot2.talaria.groups.SendJournal
import me.zerot2.talaria.groups.SendNotRecorded
import me.zerot2.talaria.groups.SendRefused
import me.zerot2.talaria.groups.buildRoomItems
import okhttp3.OkHttpClient

/** A file picked on the phone, to go with the next message. */
class RoomFile(val name: String, val mime: String, val bytes: ByteArray)

/** A file is larger than a room message can carry. */
class RoomFileTooLarge(val name: String) : Exception()

/** More files, or more megabytes, than one room message can carry. */
class TooManyRoomFiles : Exception()

/** A message being replied to: the next send continues its thread. */
data class ReplyTarget(val threadId: String, val author: String, val handle: String)

/**
 * One group chat on screen.
 *
 * @param name the room's name as the list showed it, until the room itself is read
 * @param botsScope where the bot roster is cached, for the bots' names and colours
 */
class GroupViewModel(
    session: Session,
    http: OkHttpClient,
    val roomId: String,
    name: String,
    journal: SendJournal,
    private val cache: DiskCache? = null,
    accountScope: String = "",
    private val botsScope: String = "",
    private val seen: RoomSeenStore? = null,
) : ViewModel() {
    private val scope = accountScope
    private val connection = GroupConnection(session, http, roomId, journal, cache, accountScope)

    var room by mutableStateOf(GroupState())
        private set

    /** The conversation, oldest first. */
    var items by mutableStateOf<List<RoomItem>>(emptyList())
        private set

    /** The room's name: what the server says once it has, else what the list showed. */
    var title by mutableStateOf(name)
        private set

    var draft by mutableStateOf("")
    var replyTo by mutableStateOf<ReplyTarget?>(null)

    /** Files to go with the next message. */
    var files by mutableStateOf<List<RoomFile>>(emptyList())
        private set

    var importingFiles by mutableStateOf(false)
        private set

    /** The last thing the user did failed. */
    var actionError by mutableStateOf<Throwable?>(null)
        private set

    /** This Hermes's bots by profile, for names and colours. */
    var bots by mutableStateOf<Map<String, Bot>>(emptyMap())
        private set

    /** An action is on its way; its buttons wait. */
    var busy by mutableStateOf(false)
        private set
    private var running: Job? = null
    private var active = false
    private var shown: Pair<Any?, Any?>? = null

    init {
        viewModelScope.launch {
            bots = cache?.read(botsScope, "bots", ListSerializer(Bot.serializer())).orEmpty().associateBy { it.profile }
            rebuild(room)
        }
        viewModelScope.launch {
            connection.state.collect { state ->
                room = state
                state.room?.name?.takeIf { it.isNotBlank() }?.let { title = it }
                // Words of a message that never left the device come back to the field.
                connection.takeHandedBack()?.let { if (draft.isBlank()) draft = it }
                rebuild(state)
                // On screen: nothing of what is shown needs announcing later.
                if (active) state.room?.let { seen?.saw(scope, roomId, it.epoch, maxOf(it.latestSeq, state.events.lastOrNull()?.seq ?: 0)) }
            }
        }
    }

    private suspend fun rebuild(state: GroupState) {
        val key = state.events to (state.room?.members to bots)
        if (shown == key) return
        shown = key
        val titles = bots.mapValues { it.value.title }
        items = withContext(Dispatchers.Default) { buildRoomItems(state.room, state.events, titles) }
    }

    /** The screen is visible ([visible]) or not: the connection is kept only while it is. */
    fun setActive(visible: Boolean) {
        active = visible
        if (!visible) {
            running?.cancel()
            running = null
        } else if (running?.isActive != true && room.link !is GroupLink.Gone && room.link != GroupLink.TooOld) {
            running = viewModelScope.launch { connection.run() }
        }
    }

    fun send() {
        val text = draft.trim()
        if (me.zerot2.talaria.ui.transcript.environmentCommand(text) != null) return
        val sending = files
        if (importingFiles || busy || (text.isEmpty() && sending.isEmpty()) || !room.canSend) return
        val thread = replyTo?.threadId
        draft = ""
        files = emptyList()
        replyTo = null
        var handedOver = false
        act(onFailure = { error ->
            // Only a proven refusal, or a message that was never recorded, gives the words back.
            // So does a file that never reached the server: then nothing was sent at all.
            if ((error is SendRefused || error is SendNotRecorded || !handedOver)) {
                if (draft.isBlank()) draft = text
                if (files.isEmpty()) files = sending
            }
        }) {
            // The files first: a message names files the server already holds.
            val stored = sending.map { connection.upload(it.name, it.mime, it.bytes) }
            handedOver = true
            connection.send(text, thread, stored)
        }
    }

    /** The caller keeps the URI grant until the returned job finishes. */
    internal fun importFiles(resolver: ContentResolver, picked: List<Uri>): Job? {
        if (picked.isEmpty() || importingFiles || busy || !room.canSend || !room.can("groups.attachment.upload")) return null
        importingFiles = true
        actionError = null
        return viewModelScope.launch {
            try {
                for (address in picked) {
                    if (!room.canSend || !room.can("groups.attachment.upload")) break
                    if (files.size >= MAX_ROOM_FILES) {
                        actionError = TooManyRoomFiles()
                        break
                    }
                    val file = try {
                        withContext(Dispatchers.IO) { roomFile(resolver, address) }
                    } catch (e: RoomFileTooLarge) {
                        actionError = e
                        continue
                    }
                    when {
                        file == null -> actionError = AttachmentUnreadable()
                        files.sumOf { it.bytes.size.toLong() } + file.bytes.size > MAX_ROOM_FILES_BYTES -> actionError = TooManyRoomFiles()
                        else -> files = files + file
                    }
                }
            } finally {
                importingFiles = false
            }
        }
    }

    fun removeFile(file: RoomFile) {
        files = files - file
    }

    /** Reads a file that came with [message] and hands its bytes to [use]. */
    fun open(message: RoomMessage, attachment: RoomAttachment, use: suspend (ByteArray) -> Unit) = act { use(connection.download(message.eventId, attachment)) }

    /** Has a turn that did not finish cleanly run again. */
    fun retry(turn: PendingAction.Blocked) = act { connection.retry(turn) }

    /** Gives up on a turn that did not finish cleanly. */
    fun discard(turn: PendingAction.Blocked) = act { connection.discard(turn) }

    /** Gives a discussion that stopped at its limit more rounds. */
    fun continueDiscussion(discussion: String) = act { connection.continueDiscussion(discussion) }

    /** Renames the room. [onDone] runs when the server has done it. */
    fun rename(name: String, onDone: () -> Unit) = act {
        connection.rename(name)
        onDone()
    }

    /** Sets what the room is for and who answers. [onDone] runs when the server has taken it. */
    fun saveContext(purpose: String, notes: String, routing: String?, lead: String?, onDone: () -> Unit) = act {
        connection.setContext(purpose, notes, routing, lead)
        onDone()
    }

    /**
     * The bots of this Hermes that may join this room: those the server says it may seat, less
     * the ones already in it. One the roster does not know goes by its profile's name.
     */
    fun joinable(state: GroupState = room): List<Bot> {
        val seated = state.room?.members.orEmpty().map { it.profile }.toSet()
        return state.capabilities?.seatable.orEmpty().filter { it !in seated }.map { bots[it] ?: Bot(it, it) }
    }

    /** Keeps the members in [keep], adds the bots in [add], and lets the others go. [onDone] runs when the server has done it. */
    fun saveMembers(keep: List<Member>, add: List<Bot>, onDone: () -> Unit) {
        if ((keep.size + add.size) !in GroupRooms.MIN_MEMBERS..GroupRooms.MAX_MEMBERS || !room.canEditMembers) return
        act {
            connection.updateMembers(keep, add)
            onDone()
        }
    }

    fun retrySend() = act { connection.retrySend() }

    /** Gives up on the unconfirmed message; its words return to the field unless it was posted after all. */
    fun discardSend() = act { connection.discardSend()?.let { if (draft.isBlank()) draft = it } }

    fun discardBrokenJournal() = act { connection.discardBrokenJournal() }

    fun stop() = act { connection.stop() }

    fun answer(approval: PendingAction.Approval, choice: String) = act { connection.answer(approval, choice) }

    fun loadEarlier() = act { connection.loadEarlier() }

    /** Ends the room for everybody. [onDone] runs when the server has confirmed it. */
    fun disband(onDone: () -> Unit) = act {
        connection.disband()
        onDone()
    }

    /** Starts a reply to [message]: the next send joins its thread, and names the member who wrote it. */
    fun replyTo(message: RoomMessage) {
        val handle = room.room?.members?.firstOrNull { it.id == message.memberId }?.handle.orEmpty()
        replyTo = ReplyTarget(message.threadId, message.author, handle)
        if (handle.isNotEmpty() && "@$handle" !in draft) draft = "@$handle " + draft
    }

    fun quote(message: RoomMessage) {
        val quote = message.text.trim().lineSequence().joinToString("\n") { "> $it".trimEnd() }
        draft = listOf(draft.trimEnd(), "$quote\n\n").filter(String::isNotEmpty).joinToString("\n\n")
        val handle = room.room?.members?.firstOrNull { it.id == message.memberId }?.handle.orEmpty()
        replyTo = ReplyTarget(message.threadId, message.author, handle)
    }

    fun mention(handle: String) {
        draft = (draft.trimEnd() + " @$handle ").trimStart()
    }

    fun dismissError() {
        actionError = null
    }

    private fun act(onFailure: (Throwable) -> Unit = {}, action: suspend () -> Unit) {
        actionError = null
        busy = true
        viewModelScope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e !is HermesException && e !is GroupRefusal && e !is SendRefused && e !is SendNotRecorded) throw e
                onFailure(e)
                actionError = if (e is SendRefused) e.refusal else e
            } finally {
                busy = false
            }
        }
    }
}
