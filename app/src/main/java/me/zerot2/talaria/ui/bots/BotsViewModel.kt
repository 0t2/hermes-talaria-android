package me.zerot2.talaria.ui.bots

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.bots.Bot
import me.zerot2.talaria.bots.BotChat
import me.zerot2.talaria.bots.BotChatUnclear
import me.zerot2.talaria.bots.BotChats
import me.zerot2.talaria.bots.BotMetaNotSaved
import me.zerot2.talaria.bots.ROSTER_ORDER
import me.zerot2.talaria.bots.changeBotMeta
import me.zerot2.talaria.bots.hiddenChanges
import me.zerot2.talaria.chat.ActiveChatSessions
import me.zerot2.talaria.chat.ChatActivity
import me.zerot2.talaria.chat.VisibleChatPreview
import me.zerot2.talaria.chat.string
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.zerot2.talaria.bots.parseRoster
import me.zerot2.talaria.bots.readAvatar
import me.zerot2.talaria.cache.DiskCache
import me.zerot2.talaria.gateway.GatewaySocket
import me.zerot2.talaria.gateway.Inbound
import me.zerot2.talaria.gateway.RpcException
import me.zerot2.talaria.groups.GroupCapabilities
import me.zerot2.talaria.groups.Room
import me.zerot2.talaria.groups.asRefusal
import me.zerot2.talaria.groups.parseCapabilities
import me.zerot2.talaria.groups.readRooms
import me.zerot2.talaria.groups.RoomPreview
import me.zerot2.talaria.groups.readRoomPreview
import me.zerot2.talaria.groups.GroupRefusal
import me.zerot2.talaria.groups.disbandRoom
import me.zerot2.talaria.net.ReconnectWake
import okhttp3.OkHttpClient

/** Where the Bots tab keeps its roster in the disk cache, under the dashboard's data scope: every bot, hidden ones too. */
internal const val BOTS_CACHE_KEY = "bots"

data class BotsState(
    /** The bots to show, in order. Bots hidden here or on another client are left out. */
    val bots: List<Bot> = emptyList(),
    /** The bots hidden from the list, in the same order; the Hidden section at its end shows them. */
    val hiddenBots: List<Bot> = emptyList(),
    /** False until a roster was read or remembered. */
    val loaded: Boolean = false,
    /** The roster could not be read just now. [bots] still holds the last one. */
    val error: Throwable? = null,
    /** The profile of the bot whose chat is being opened, or null. */
    val opening: String? = null,
    /** Opening a bot's chat failed. */
    val openError: Throwable? = null,
    val groups: GroupsSection = GroupsSection(),
    /** Names confirmed by a live roster, including profiles hidden from bot chat shortcuts. */
    val rosterProfiles: Set<String> = emptySet(),
    /** What each bot is doing now, by profile; a bot doing nothing is absent. */
    val activity: Map<String, ChatActivity> = emptyMap(),
    /** When each bot's chat was last seen here, as its `lastActive`, by profile. See [Bot.unread]. */
    val seen: Map<String, Double> = emptyMap(),
    /** Pinning or unpinning a bot failed. */
    val pinError: Throwable? = null,
    /** Hiding a bot, or showing it again, failed. */
    val hideError: Throwable? = null,
    /** The last message of each room, by room id; a room nothing was said in is absent. */
    val roomPreviews: Map<String, RoomPreview> = emptyMap(),
    /** The id of the room being disbanded from this list, or null. */
    val disbanding: String? = null,
    /** Disbanding a room from this list failed. */
    val disbandError: Throwable? = null,
)

/** The group chats of this Hermes, shown above the bots. */
data class GroupsSection(
    /** False when the server has no group chats at all; then nothing about them is shown. */
    val supported: Boolean = false,
    /** What may be done, as of this connection; null while not connected. */
    val capabilities: GroupCapabilities? = null,
    val rooms: List<Room> = emptyList(),
    /** The rooms could not be read just now. [rooms] still holds the last list. */
    val error: Throwable? = null,
) {
    /** A new room can be made here now. */
    val canCreate: Boolean
        get() = capabilities?.let { it.driver && "groups.create" in it.methods && it.seatable.size >= 2 } == true
}

/**
 * The bot roster. Only the chat connection carries it, so while the screen is visible this keeps
 * one open, reads the roster again when the server says chats changed, and once in a while anyway.
 *
 * @param decodeAvatar turns a picture's bytes into something to draw; null leaves pictures out
 */
class BotsViewModel(
    private val session: Session,
    private val http: OkHttpClient,
    private val botChats: BotChats,
    private val cache: DiskCache? = null,
    private val scope: String = "",
    /** Whose group chats these are: they belong to the Hermes gateway, not to one profile. */
    private val accountScope: String = "",
    private val decodeAvatar: ((ByteArray) -> ImageBitmap?)? = null,
    private val refreshMillis: Long = 30_000,
    private val retryDelaysMillis: List<Long> = listOf(1_000, 2_000, 5_000, 10_000, 30_000),
    private val includeRooms: Boolean = true,
) : ViewModel() {
    /** Where the Bots tab is scrolled to, kept with the roster so that coming back from another tab finds the same place. */
    val listState = LazyListState()
    internal val feedState = AgentFeedState()

    var state by mutableStateOf(BotsState())
        private set

    /** The roster as the disk cache holds it; the state may already show a move the server has not confirmed. */
    private var savedRoster: List<Bot>? = null

    /** Pictures of the bots that have one, by profile. */
    val avatars = mutableStateMapOf<String, ImageBitmap>()
    private val avatarsAsked = HashSet<String>()
    private var following: Job? = null

    init {
        viewModelScope.launch {
            // The roster as it was last time, until the server answers.
            val remembered = cache?.read(scope, CACHE_KEY, ListSerializer(Bot.serializer()))
            if (remembered != null && !state.loaded) {
                // The whole roster is kept, hidden bots too, so that rooms know their names and colours.
                val (hidden, shown) = remembered.partition { it.hidden }
                state = state.copy(bots = shown, hiddenBots = hidden, loaded = true)
                savedRoster = remembered
            }
            if (includeRooms) {
                val rooms = cache?.read(accountScope, ROOMS_KEY, ListSerializer(Room.serializer()))
                if (rooms != null && state.groups.rooms.isEmpty()) {
                    state = state.copy(groups = state.groups.copy(supported = true, rooms = rooms))
                }
                val previews = cache?.read(accountScope, ROOM_PREVIEWS_KEY, MapSerializer(String.serializer(), RoomPreview.serializer()))
                if (previews != null && state.roomPreviews.isEmpty()) state = state.copy(roomPreviews = previews)
            }
            val seen = cache?.read(scope, SEEN_KEY, MapSerializer(String.serializer(), Double.serializer()))
            if (seen != null) state = state.copy(seen = seen + state.seen)
        }
    }

    /** A side conversation must never advance the mark of the bot's own chat. */
    fun readOwnChat(profile: String, id: String, at: Double?, knownOwn: Boolean = false) {
        // The notification list may have a newer roster than the inactive Bots tab, or be opened before it loads.
        if (knownOwn && at != null) {
            recordSeen(profile, at)
            return
        }
        val bot = state.bots.firstOrNull { it.profile == profile && it.chat?.id == id } ?: return
        if (at == null || (bot.chat?.lastActive ?: return) <= at) markSeen(bot)
    }

    /** The user has seen [bot]'s chat as it is now. */
    fun markSeen(bot: Bot) {
        recordSeen(bot.profile, bot.chat?.lastActive ?: return)
    }

    private fun recordSeen(profile: String, last: Double) {
        if ((state.seen[profile] ?: -1.0) >= last) return
        state = state.copy(seen = state.seen + (profile to last))
        saveSeen()
    }

    private fun saveSeen() {
        val seen = state.seen
        viewModelScope.launch { cache?.write(scope, SEEN_KEY, MapSerializer(String.serializer(), Double.serializer()), seen) }
    }

    /** Pins [bot] to the top, or unpins it, for every client: the setting is kept on the server. */
    fun setPinned(bot: Bot, pinned: Boolean) {
        state = state.withPinned(bot.profile, pinned).copy(pinError = null)
        changeMeta(bot.profile, mapOf("pinned" to JsonPrimitive(pinned))) { e ->
            // Only this bot goes back: whatever else changed meanwhile stays.
            state = state.withPinned(bot.profile, !pinned).copy(pinError = e)
        }
    }

    /**
     * Hides [bot] from the list, or shows it there again, for every client: `hidden` in its
     * `ui_meta["hermes-bots"]`, as Talaria web and Hermes Desktop read it. The bot moves at once.
     */
    fun setHidden(bot: Bot, hidden: Boolean) {
        state = state.withHidden(bot.profile, hidden).copy(hideError = null)
        changeMeta(bot.profile, hiddenChanges(hidden)) { e ->
            state = state.withHidden(bot.profile, !hidden).copy(hideError = e)
        }
    }

    /**
     * Writes [changes] to [profile]'s display settings, then reads the roster again. [undo] runs
     * only when the write itself failed: once it is saved, a failed read leaves the list as it is.
     */
    private fun changeMeta(profile: String, changes: Map<String, JsonElement?>, undo: (Exception) -> Unit) {
        viewModelScope.launch {
            val socket = try {
                session.withTicket { server, ticket -> GatewaySocket.open(http, server, ticket) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e !is HermesException && e !is RpcException) throw e
                undo(e)
                return@launch
            }
            try {
                try {
                    socket.changeBotMeta(profile, changes)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (e !is HermesException && e !is RpcException && e !is BotMetaNotSaved) throw e
                    undo(e)
                    return@launch
                }
                // Saved either way; the next read of the follow loop catches up.
                try {
                    read(socket)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (e !is HermesException && e !is RpcException) throw e
                }
            } finally {
                socket.close()
            }
        }
    }

    fun dismissHideError() {
        state = state.copy(hideError = null)
    }

    /** Ends [room] for everybody, then calls [onDone]; on a failure [BotsState.disbandError] says why. */
    fun disband(room: Room, onDone: () -> Unit) {
        if (state.disbanding != null) return
        state = state.copy(disbanding = room.id, disbandError = null)
        viewModelScope.launch {
            try {
                val socket = session.withTicket { server, ticket -> GatewaySocket.open(http, server, ticket) }
                try {
                    disbandRoom(socket, room.id)
                    state = state.copy(
                        groups = state.groups.copy(rooms = state.groups.rooms.filter { it.id != room.id }),
                        roomPreviews = state.roomPreviews - room.id,
                        disbanding = null,
                    )
                    onDone()
                    // The room is gone either way; a failed read only leaves the list as it is.
                    try {
                        read(socket)
                    } catch (e: Exception) {
                        if (e !is HermesException && e !is RpcException) throw e
                    }
                } finally {
                    socket.close()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e !is HermesException && e !is GroupRefusal) throw e
                state = state.copy(disbanding = null, disbandError = e)
            }
        }
    }

    fun dismissDisbandError() {
        state = state.copy(disbandError = null)
    }

    fun dismissPinError() {
        state = state.copy(pinError = null)
    }

    /** What each bot's chat said last, as read for the chat as it then stood. Kept while the screen is away, so that coming back shows it at once. */
    private data class PreviewRead(val chat: BotChat, val value: VisibleChatPreview?)
    private val previews = mutableStateMapOf<String, PreviewRead>()

    /** What [bot]'s chat said last, once read. */
    internal fun previewOf(bot: Bot): VisibleChatPreview? = previews[bot.profile]?.takeIf { it.chat == bot.chat }?.value

    /** What [bot]'s chat said last is still being read: its row shows a placeholder line rather than one that is about to change. */
    internal fun previewPending(bot: Bot): Boolean = bot.chat != null && previews[bot.profile]?.chat != bot.chat

    internal suspend fun loadPreview(bot: Bot) {
        val chat = bot.chat ?: return
        if (previews[bot.profile]?.chat == chat) return
        // A failed read leaves the roster's own preview in its place.
        val value = try {
            botChats.preview(bot)
        } catch (_: HermesException) {
            null
        }
        previews[bot.profile] = PreviewRead(chat, value)
    }

    /** The screen is visible ([visible]) or not: the connection is kept only while it is. */

    fun setActive(visible: Boolean) {
        if (!visible) {
            following?.cancel()
            following = null
        } else if (following?.isActive != true) {
            state = state.copy(rosterProfiles = emptySet())
            avatarsAsked.clear()
            following = viewModelScope.launch { follow() }
        }
    }

    /**
     * Opens [bot]'s own chat, creating it if the bot has none.
     *
     * @param onOpen told the stored id of the chat to show
     */
    fun open(bot: Bot, onOpen: (sessionId: String) -> Unit) {
        if (state.opening != null) return // one at a time: two creations for one bot must not race
        state = state.copy(opening = bot.profile, openError = null)
        viewModelScope.launch {
            try {
                val id = botChats.open(bot.profile, bot.chat?.id)
                state = state.copy(opening = null)
                onOpen(id)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e !is HermesException && e !is RpcException && e !is BotChatUnclear) throw e
                state = state.copy(opening = null, openError = e)
            }
        }
    }

    fun dismissOpenError() {
        state = state.copy(openError = null)
    }

    private suspend fun follow() {
        val retry = ReconnectWake()
        retry.observe(session.networkAvailable) { follow(retry) }
    }

    private suspend fun follow(retry: ReconnectWake) {
        var attempt = 0
        while (true) {
            retry.attempting()
            var socket: GatewaySocket? = null
            val failure: Exception = try {
                socket = session.withTicket { server, ticket -> GatewaySocket.open(http, server, ticket) }
                read(socket)
                attempt = 0
                while (true) {
                    when (val frame = withTimeoutOrNull(refreshMillis) { socket.inbound.receive() }) {
                        null -> read(socket)
                        is Inbound.Event -> if (frame.type == "sessions.changed" || frame.type == "groups.changed") {
                            // Several arrive in a burst while a reply is written; one read answers them all.
                            delay(SETTLE_MILLIS)
                            while (socket.inbound.tryReceive().isSuccess) Unit
                            read(socket)
                        }
                        // No chat is attached to this connection, so nothing here can be answered.
                        is Inbound.Request -> socket.decline(frame.id, -32601, "no handler for server request: ${frame.method}")
                    }
                }
                @Suppress("UNREACHABLE_CODE")
                error("unreachable")
            } catch (e: CancellationException) {
                throw e
            } catch (e: HermesException) {
                e
            } catch (e: RpcException) {
                e
            } finally {
                socket?.close()
            }
            // What may be done with group chats is only known while connected.
            state = state.copy(error = failure, loaded = true, groups = state.groups.copy(capabilities = null))
            if (failure is HermesException.SessionExpired) return
            retry.waitMillis(retryDelaysMillis[minOf(attempt, retryDelaysMillis.lastIndex)])
            attempt++
        }
    }

    private suspend fun read(socket: GatewaySocket) {
        val bots = parseRoster(socket.call("profiles.list"))
        // A bot seen for the first time starts as read: only what it says from now on is new.
        val seen = state.seen + bots.mapNotNull { bot -> bot.chat?.lastActive?.takeIf { bot.profile !in state.seen }?.let { bot.profile to it } }
        val (hidden, shown) = bots.partition { it.hidden }
        // Against what the cache holds, not the state: a pin or hide may already show there.
        val rosterChanged = bots != savedRoster
        val seenChanged = seen != state.seen
        state = state.copy(bots = shown, hiddenBots = hidden, rosterProfiles = bots.mapTo(mutableSetOf()) { it.profile },
            loaded = true, error = null, seen = seen)
        if (rosterChanged) {
            savedRoster = bots
            // Hidden bots too, each with its `hidden`: rooms read their names and colours from here.
            cache?.write(scope, CACHE_KEY, ListSerializer(Bot.serializer()), bots)
        }
        // A notification may have been opened while the roster was being saved.
        if (seenChanged) cache?.write(scope, SEEN_KEY, MapSerializer(String.serializer(), Double.serializer()), state.seen)
        readActivity(socket)
        if (includeRooms) readGroups(socket)
        val decode = decodeAvatar ?: return
        val everyBot = state.bots + state.hiddenBots
        val pictured = everyBot.filter { it.hasAvatar }.mapTo(HashSet()) { it.profile }
        avatars.keys.retainAll(pictured)
        avatarsAsked.retainAll(pictured)
        for (bot in everyBot) {
            if (!bot.hasAvatar || bot.profile in avatarsAsked) continue
            try {
                val bytes = socket.readAvatar(bot.profile)
                val image = bytes?.let { withContext(Dispatchers.Default) { decode(it) } }
                if (image == null) avatars.remove(bot.profile) else {
                    avatars[bot.profile] = image
                    avatarsAsked.add(bot.profile)
                }
            } catch (_: RpcException) {
                // A bot without its picture is still a bot.
            }
        }
    }

    /** What the bots are doing. Like the rooms, a failure here leaves the roster as it is. */
    private suspend fun readActivity(socket: GatewaySocket) {
        val live = try {
            val payload = socket.call("session.active_list", buildJsonObject {})
            activeJson.decodeFromString<ActiveChatSessions>(payload.toString()).sessions
        } catch (_: RpcException) {
            state = state.copy(activity = emptyMap())
            return
        } catch (_: SerializationException) {
            emptyList()
        }
        // A bot's chat that waits may be waiting for the user to approve something: ask about those.
        val everyBot = state.bots + state.hiddenBots
        val chats = everyBot.mapNotNull { it.chat?.id }.toSet()
        val checked = live.map { entry ->
            if (entry.status != "waiting" || entry.sessionKey !in chats || entry.runtimeId.isEmpty()) return@map entry
            val approvals = try {
                socket.call("approval.pending", buildJsonObject { put("session_id", entry.runtimeId) }, timeoutMillis = 1_800)["approvals"] as? JsonArray
            } catch (_: RpcException) {
                null
            }
            entry.copy(requiresApproval = approvals.orEmpty().any { it is JsonObject && !it.string("request_id").isNullOrBlank() })
        }
        val now = System.currentTimeMillis() / 1000.0
        state = state.copy(activity = everyBot.mapNotNull { bot -> bot.activity(checked, now)?.let { bot.profile to it } }.toMap())
    }

    /** A failure here must not take the roster down with it: it only changes the group chats section. */
    private suspend fun readGroups(socket: GatewaySocket) {
        try {
            val capabilities = parseCapabilities(socket.call("groups.capabilities"))
            val rooms = readRooms(socket)
            val changed = rooms != state.groups.rooms
            state = state.copy(groups = GroupsSection(supported = true, capabilities = capabilities, rooms = rooms))
            if (changed) cache?.write(accountScope, ROOMS_KEY, ListSerializer(Room.serializer()), rooms)
            readRoomPreviews(socket, rooms)
        } catch (e: RpcException) {
            val refusal = e.asRefusal()
            state = state.copy(
                groups = if (refusal.unknownMethod) GroupsSection() else state.groups.copy(error = refusal),
            )
        }
    }

    /** Reads again only the rooms whose log moved since their preview, the newest first. */
    private suspend fun readRoomPreviews(socket: GatewaySocket, rooms: List<Room>) {
        val known = state.roomPreviews
        // A hidden bot still speaks in rooms, under its own name.
        val titles = (state.bots + state.hiddenBots).associate { it.profile to it.title }
        val previews = HashMap<String, RoomPreview>()
        for (room in rooms.take(MAX_ROOM_PREVIEWS)) {
            val kept = known[room.id]?.takeIf { it.seq == room.latestSeq }
            val preview = kept ?: try {
                readRoomPreview(socket, room, titles)
            } catch (_: RpcException) {
                // The row then keeps what it showed, or only its name.
                known[room.id]
            }
            if (preview != null) previews[room.id] = preview
        }
        if (previews != known) {
            state = state.copy(roomPreviews = previews)
            cache?.write(accountScope, ROOM_PREVIEWS_KEY, MapSerializer(String.serializer(), RoomPreview.serializer()), previews)
        }
    }

    /** [profile] pinned or not, wherever it is listed. */
    private fun BotsState.withPinned(profile: String, pinned: Boolean): BotsState {
        fun List<Bot>.pin() = map { if (it.profile == profile) it.copy(pinned = pinned) else it }
        return copy(bots = bots.pin().sortedWith(ROSTER_ORDER), hiddenBots = hiddenBots.pin().sortedWith(ROSTER_ORDER))
    }

    /** [profile] moved to the list or to the hidden ones, the rest as they are now. */
    private fun BotsState.withHidden(profile: String, hidden: Boolean): BotsState {
        val moved = (bots + hiddenBots).firstOrNull { it.profile == profile }?.copy(hidden = hidden) ?: return this
        val shown = bots.filter { it.profile != profile }
        val kept = hiddenBots.filter { it.profile != profile }
        return copy(
            bots = if (hidden) shown else (shown + moved).sortedWith(ROSTER_ORDER),
            hiddenBots = if (hidden) (kept + moved).sortedWith(ROSTER_ORDER) else kept,
        )
    }

    private companion object {
        const val ROOMS_KEY = "groups"
        const val ROOM_PREVIEWS_KEY = "group-previews"
        const val MAX_ROOM_PREVIEWS = 30
        const val CACHE_KEY = BOTS_CACHE_KEY
        const val SEEN_KEY = "bots-seen"
        val activeJson = Json { ignoreUnknownKeys = true }
        const val SETTLE_MILLIS = 1_000L
    }
}
