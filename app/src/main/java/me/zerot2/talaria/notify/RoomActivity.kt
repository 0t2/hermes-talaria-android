package me.zerot2.talaria.notify

import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import me.zerot2.talaria.cache.DiskCache
import me.zerot2.talaria.groups.Room
import me.zerot2.talaria.groups.RoomEvent
import me.zerot2.talaria.groups.text

/**
 * How far the user has seen a group chat: the last entry of its log, counted within one
 * [epoch]. When another gateway takes the room over the count starts again, and so does this.
 */
@Serializable
data class RoomMark(val epoch: Long, val seq: Long)

/**
 * Picks the group chats whose log has grown since the user last saw it, for a background check.
 * A room met for the first time is not news: watching it begins where its log stands now.
 *
 * @return the rooms to look into, and [seen] with every room of [rooms] marked as it stands
 */
fun movedRooms(seen: Map<String, RoomMark>, rooms: List<Room>): Pair<List<Room>, Map<String, RoomMark>> {
    val live = rooms.filter { it.disbandedAt == null }
    val moved = live.filter { room ->
        val mark = seen[room.id] ?: return@filter false
        room.epoch != mark.epoch || room.latestSeq > mark.seq
    }
    // Rooms that are gone are forgotten with the rest.
    return moved to live.associate { it.id to RoomMark(it.epoch, it.latestSeq) }
}

/** The newest thing a member said among [events], as "name: words", or null when no member spoke. */
fun lastMemberWords(room: Room, events: List<RoomEvent>): String? {
    val said = events.lastOrNull { it.kind == "message.member" && it.payload.text("text").isNotBlank() } ?: return null
    val memberId = said.payload.text("member_id").ifEmpty { said.actor.id }
    val member = room.members.firstOrNull { it.id == memberId }
    val name = member?.displayName?.ifBlank { null } ?: member?.handle?.ifBlank { null } ?: said.actor.displayName.ifBlank { memberId }
    return "$name: ${said.payload.text("text")}"
}

/** Keeps the marks on the device, per account. Lost with the cache, in which case watching starts again from now. */
class RoomSeenStore(private val cache: DiskCache) {
    suspend fun read(scope: String): Map<String, RoomMark> = cache.read(scope, KEY, SERIALIZER).orEmpty()

    suspend fun write(scope: String, marks: Map<String, RoomMark>) = cache.write(scope, KEY, SERIALIZER, marks)

    /** The room was just on screen, or the user was just told about it, up to [seq]. */
    suspend fun saw(scope: String, roomId: String, epoch: Long, seq: Long) {
        val marks = read(scope)
        val known = marks[roomId]
        if (known == null || known.epoch != epoch || seq > known.seq) write(scope, marks + (roomId to RoomMark(epoch, seq)))
    }

    private companion object {
        const val KEY = "seen-rooms"
        val SERIALIZER = MapSerializer(String.serializer(), RoomMark.serializer())
    }
}
