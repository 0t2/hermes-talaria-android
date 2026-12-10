package me.zerot2.talaria.groups

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.bots.Bot
import me.zerot2.talaria.gateway.GatewaySocket
import me.zerot2.talaria.gateway.RpcException
import okhttp3.OkHttpClient

/**
 * The live rooms on this Hermes, most recently changed first.
 *
 * @throws RpcException
 * @throws HermesException
 */
suspend fun readRooms(socket: GatewaySocket): List<Room> {
    val rooms = ArrayList<Room>()
    var offset: Long? = 0
    // The server's cursor is passed back as it came; a few hundred rooms is far more than anyone has.
    while (offset != null && rooms.size < 1_000) {
        val page = socket.call(
            "groups.list",
            buildJsonObject {
                put("limit", 100)
                put("offset", offset)
            },
        )
        rooms += page.list("rooms").mapNotNull(::parseRoom).filter { it.disbandedAt == null }
        offset = page.whole("next_offset")
    }
    return rooms
}

/** What a room's row shows under its name: the last thing said in it, as of [seq]. */
@Serializable
data class RoomPreview(val seq: Long, val author: String, val mine: Boolean, val text: String)

/** The last message among [events], read the way the room itself shows it; null when there is none. */
fun roomPreview(room: Room, events: List<RoomEvent>, botTitles: Map<String, String> = emptyMap()): RoomPreview? {
    val last = buildRoomItems(room, events, botTitles).lastOrNull { it is RoomMessage } as? RoomMessage ?: return null
    val text = last.text.ifBlank { last.attachments.joinToString { it.name } }.replace(Regex("\\s+"), " ").trim()
    return RoomPreview(room.latestSeq, last.author, last.mine, text.take(PREVIEW_CHARS))
}

/**
 * Reads the end of a room's log for its row in the list. Turns leave several events per message,
 * so a short window can hold none: then there is no preview rather than a longer read.
 *
 * @throws RpcException
 * @throws HermesException
 */
suspend fun readRoomPreview(socket: GatewaySocket, room: Room, botTitles: Map<String, String>): RoomPreview? {
    if (room.latestSeq <= 0) return null
    val from = (room.latestSeq - PREVIEW_EVENTS).coerceAtLeast(0)
    val page = socket.call(
        "groups.log",
        buildJsonObject {
            put("room_id", room.id)
            put("since_seq", from)
            put("limit", PREVIEW_EVENTS)
        },
    )
    return roomPreview(room, page.list("events").mapNotNull(::parseEvent), botTitles)
}

private const val PREVIEW_EVENTS = 40
private const val PREVIEW_CHARS = 200

/**
 * Ends a room for everybody, for good. Only a tombstone for this room proves the end.
 *
 * @throws GroupRefusal
 * @throws HermesException
 */
suspend fun disbandRoom(socket: GatewaySocket, roomId: String) {
    try {
        val result = socket.call("groups.disband", buildJsonObject { put("room_id", roomId) }, timeoutMillis = 60_000)
        val tombstone = result.child("tombstone")
        if (tombstone?.text("room_id") != roomId || tombstone.number("disbanded_at") == null) throw HermesException.NotHermes()
    } catch (e: RpcException) {
        throw e.asRefusal()
    }
}

/** Why a bot cannot sit in a new room next to the others picked, or null when it can. */
enum class SeatProblem { ReservedName, SameName }

fun seatProblem(bot: Bot, others: Collection<Bot>): SeatProblem? = when {
    // The room reads these two as "everybody".
    bot.profile.lowercase() in setOf("all", "everyone") -> SeatProblem.ReservedName
    others.any { it.profile != bot.profile && it.profile.equals(bot.profile, ignoreCase = true) } -> SeatProblem.SameName
    else -> null
}

/**
 * Why [bot] cannot join a room next to the members who stay ([kept]) and the other bots picked
 * to join ([picked]), or null when it can. The server tells handles, profiles and member ids
 * apart without regard to capitals.
 */
fun joinProblem(bot: Bot, kept: Collection<Member>, picked: Collection<Bot>): SeatProblem? =
    seatProblem(bot, picked) ?: SeatProblem.SameName.takeIf {
        kept.any { member -> member.profile != bot.profile && listOf(member.profile, member.handle, member.id).any { it.equals(bot.profile, ignoreCase = true) } }
    }

/**
 * A seat for one of this Hermes's own bots, the way Hermes Desktop writes it: the profile is
 * also the member id and the handle.
 *
 * @param former the seat the bot had before it left this room, when that is known: it comes back
 * under the same id and handle, which the server insists on
 */
fun newSeat(bot: Bot, former: Member? = null): JsonObject = buildJsonObject {
    put("member_id", former?.id ?: bot.profile)
    put("profile", bot.profile)
    put("handle", former?.handle?.ifBlank { null } ?: bot.profile)
    if (bot.title.isNotBlank() && bot.title != bot.profile) put("display_name", bot.title)
    putJsonObject("target") {
        put("kind", "local")
        put("profile", bot.profile)
    }
}

/** A seat that stays: exactly what the server holds for it, which is the only way the server lets it stay. */
fun keptSeat(member: Member): JsonObject = buildJsonObject {
    put("member_id", member.id)
    put("profile", member.profile)
    put("handle", member.handle)
    if (member.displayName.isNotBlank()) put("display_name", member.displayName)
    member.target?.let { put("target", it) }
}

/**
 * The seats of this Hermes's bots that left the room, by profile, as far as [events] reach back.
 * A bot that joins again must have its old seat's id and handle.
 */
fun formerSeats(events: List<RoomEvent>): Map<String, Member> =
    events.asSequence()
        .filter { it.kind == "room.members_changed" }
        .flatMap { it.payload.list("previous_members") + it.payload.list("members") }
        .mapNotNull(::parseMember)
        .filter { !it.peer && it.profile.isNotBlank() }
        .associateBy { it.profile }

/** Creates rooms. Each call uses a connection of its own. */
class GroupRooms(private val session: Session, private val http: OkHttpClient) {
    /**
     * Creates a room of this Hermes's own bots.
     *
     * @param roomId minted by the caller and reused when the call is repeated: the same id and
     * the same members give the same room, never a second one
     * @throws GroupRefusal
     * @throws HermesException
     */
    suspend fun create(roomId: String, name: String, members: List<Bot>): Room {
        val socket = session.withTicket { server, ticket -> GatewaySocket.open(http, server, ticket) }
        try {
            val result = socket.call(
                "groups.create",
                buildJsonObject {
                    put("room_id", roomId)
                    put("name", name.trim().take(MAX_NAME))
                    putJsonArray("members") {
                        for (bot in members) add(newSeat(bot))
                    }
                },
            )
            return result.child("room")?.let(::parseRoom) ?: throw HermesException.NotHermes()
        } catch (e: RpcException) {
            throw e.asRefusal()
        } finally {
            socket.close()
        }
    }

    companion object {
        const val MAX_NAME = 200
        const val MIN_MEMBERS = 2
        const val MAX_MEMBERS = 6
    }
}
