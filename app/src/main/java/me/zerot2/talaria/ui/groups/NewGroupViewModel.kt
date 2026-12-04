package me.zerot2.talaria.ui.groups

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.util.UUID
import kotlinx.coroutines.launch
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.bots.Bot
import me.zerot2.talaria.bots.parseRoster
import me.zerot2.talaria.gateway.GatewaySocket
import me.zerot2.talaria.gateway.RpcException
import me.zerot2.talaria.groups.GroupRefusal
import me.zerot2.talaria.groups.GroupRooms
import me.zerot2.talaria.groups.Room
import me.zerot2.talaria.groups.SeatProblem
import me.zerot2.talaria.groups.asRefusal
import me.zerot2.talaria.groups.parseCapabilities
import me.zerot2.talaria.groups.seatProblem
import okhttp3.OkHttpClient

/** Picking the bots for a new group chat. */
class NewGroupViewModel(
    private val session: Session,
    private val http: OkHttpClient,
    private val rooms: GroupRooms = GroupRooms(session, http),
) : ViewModel() {
    /** The bots that may sit in a room; null until read. */
    var candidates by mutableStateOf<List<Bot>?>(null)
        private set
    var picked by mutableStateOf<List<Bot>>(emptyList())
        private set
    var name by mutableStateOf("")

    /** The user typed a name; it is no longer made up from the picked bots. */
    private var named = false
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<Throwable?>(null)
        private set

    // The same id for every repeat of the same request, so a repeat cannot make a second room.
    private var roomId = UUID.randomUUID().toString()
    private var asked: List<String>? = null

    init {
        load()
    }

    /** Reads who can be seated. Also the retry after a failure. */
    fun load() {
        error = null
        viewModelScope.launch {
            try {
                val socket = session.withTicket { server, ticket -> GatewaySocket.open(http, server, ticket) }
                try {
                    val roster = parseRoster(socket.call("profiles.list"))
                    val seatable = parseCapabilities(socket.call("groups.capabilities")).seatable
                    // A bot hidden on the roster can still sit in a room; a seatable profile the roster lacks goes by its plain name.
                    candidates = seatable.map { profile -> roster.firstOrNull { it.profile == profile } ?: Bot(profile, profile) }
                } finally {
                    socket.close()
                }
            } catch (e: HermesException) {
                error = e
            } catch (e: RpcException) {
                error = e.asRefusal()
            }
        }
    }

    fun rename(text: String) {
        name = text.take(GroupRooms.MAX_NAME)
        named = text.isNotBlank()
    }

    fun toggle(bot: Bot) {
        picked = if (bot in picked) picked - bot else if (picked.size < GroupRooms.MAX_MEMBERS) picked + bot else picked
        if (!named) name = picked.joinToString(", ") { it.title }.take(GroupRooms.MAX_NAME)
    }

    /** Why [bot] cannot be picked with the others, or null. */
    fun problem(bot: Bot): SeatProblem? = seatProblem(bot, picked)

    val canCreate: Boolean
        get() = !busy && picked.size >= GroupRooms.MIN_MEMBERS && name.isNotBlank() && picked.none { seatProblem(it, picked) != null }

    fun create(onCreated: (Room) -> Unit) {
        if (!canCreate) return
        val members = picked
        // A different choice after a request that may have gone through is a different room.
        val profiles = members.map { it.profile }
        if (asked != null && asked != profiles) roomId = UUID.randomUUID().toString()
        asked = profiles
        busy = true
        error = null
        viewModelScope.launch {
            try {
                onCreated(rooms.create(roomId, name, members))
            } catch (e: HermesException) {
                error = e
            } catch (e: GroupRefusal) {
                error = e
            } finally {
                busy = false
            }
        }
    }
}
