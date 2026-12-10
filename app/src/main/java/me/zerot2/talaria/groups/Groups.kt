package me.zerot2.talaria.groups

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import me.zerot2.talaria.gateway.RpcException

// Group chats ("hosted rooms"): a conversation between the user and two to six bots. The gateway
// owns the room's log and runs the bots' turns; the app reads and adds to it.
// Protocol: docs/api/06-bots-groups.md, sections 3 to 8. Client design: docs/features/group-chats.md.
//
// Everything here is parsed defensively: an unknown kind is kept as its text and never breaks a read.

internal fun JsonObject.text(key: String): String = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
internal fun JsonObject.number(key: String): Double? = (this[key] as? JsonPrimitive)?.doubleOrNull
internal fun JsonObject.whole(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
internal fun JsonObject.flag(key: String): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull == true
internal fun JsonObject.child(key: String): JsonObject? = this[key] as? JsonObject
internal fun JsonObject.list(key: String): List<JsonObject> = (this[key] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
internal fun JsonObject.texts(key: String): List<String> =
    (this[key] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }

/** What this Hermes can do with group chats, as of one socket opening. */
@Serializable
data class GroupCapabilities(
    /** The worker that runs the bots' turns is up. Without it nothing can be sent or created. */
    val driver: Boolean,
    /** The calls this server answers. A control is offered only when its call is listed. */
    val methods: Set<String>,
    /** The profiles that may be seated in a new room. */
    val seatable: List<String> = emptyList(),
)

fun parseCapabilities(result: JsonObject) = GroupCapabilities(
    driver = result.flag("driver"),
    methods = result.texts("methods").toSet(),
    seatable = result.texts("seatable_profiles"),
)

@Serializable
data class Member(
    val id: String,
    val profile: String,
    val handle: String,
    val displayName: String = "",
    /** The member runs on another Hermes. */
    val peer: Boolean = false,
    /** Where the member runs, exactly as the server gave it; sent back unchanged when the roster is edited. */
    val target: JsonObject? = null,
)

@Serializable
data class Room(
    val id: String,
    val name: String,
    val members: List<Member> = emptyList(),
    /** Changes when another gateway takes the room over; the log then starts again. */
    val epoch: Long = 0,
    val latestSeq: Long = 0,
    val createdAt: Double = 0.0,
    val updatedAt: Double = 0.0,
    /** Null for a live room. */
    val disbandedAt: Double? = null,
    /** Counts the changes to the room's record, such as its members; an edit names the one it was based on. */
    val revision: Long = 0,
)

/** One seat of a roster as the server writes it, in a room or in a `room.members_changed` event. Null without an id. */
fun parseMember(member: JsonObject): Member? = Member(
    id = member.text("member_id").ifEmpty { return null },
    profile = member.text("profile"),
    handle = member.text("handle"),
    displayName = member.text("display_name"),
    peer = member.child("target")?.text("kind") == "peer",
    target = member.child("target"),
)

fun parseRoom(row: JsonObject): Room? {
    val id = row.text("room_id").ifEmpty { return null }
    return Room(
        id = id,
        name = row.text("name"),
        members = row.list("members").mapNotNull(::parseMember),
        epoch = row.whole("authority_epoch") ?: 0,
        latestSeq = row.whole("latest_seq") ?: 0,
        createdAt = row.number("created_at") ?: 0.0,
        updatedAt = row.number("updated_at") ?: 0.0,
        // Absent on a live room, not null.
        disbandedAt = row.number("disbanded_at"),
        revision = row.whole("revision") ?: 0,
    )
}

@Serializable
data class Actor(val kind: String = "", val id: String = "", val displayName: String = "", val profile: String = "")

/** One entry of a room's log. [seq] counts up by one within an [Room.epoch]. */
@Serializable
data class RoomEvent(
    val seq: Long,
    val eventId: String,
    val kind: String,
    val actor: Actor = Actor(),
    val payload: JsonObject = JsonObject(emptyMap()),
    val createdAt: Double = 0.0,
)

fun parseEvent(row: JsonObject): RoomEvent? {
    val actor = row.child("actor") ?: JsonObject(emptyMap())
    return RoomEvent(
        seq = row.whole("seq") ?: return null,
        eventId = row.text("event_id"),
        kind = row.text("kind"),
        actor = Actor(actor.text("kind"), actor.text("id"), actor.text("display_name"), actor.text("profile")),
        payload = row.child("payload") ?: JsonObject(emptyMap()),
        createdAt = row.number("created_at") ?: 0.0,
    )
}

/** A file that travels with a room message. */
@Serializable
data class RoomAttachment(
    val id: String,
    /** `image`, `pdf` or `file`. */
    val kind: String,
    val name: String,
    val size: Long = 0,
    val mime: String = "",
)

/** The largest file a room message can carry, how many it can carry, and how much they may weigh together: the server counts in decimal megabytes. */
const val MAX_ROOM_FILE_BYTES = 15_000_000L
const val MAX_ROOM_FILES = 8
const val MAX_ROOM_FILES_BYTES = 25_000_000L

/** How the server sorts a file by its type: pictures and PDFs are shown to the members as such. */
fun attachmentKind(mime: String, name: String): String = when {
    mime.startsWith("image/") -> "image"
    mime == "application/pdf" || name.endsWith(".pdf", ignoreCase = true) -> "pdf"
    else -> "file"
}

/** What the room is for, and who answers. */
@Serializable
data class RoomContext(val purpose: String = "", val notes: String = "", val routing: String = "", val leadMemberId: String = "")

/** What one member is doing right now. */
data class MemberActivity(
    val memberId: String,
    /** `queued`, `running` or `stopping`. */
    val status: String,
    /** The tool the member is in, when the server says. */
    val tool: String,
)

/** Something the room waits for. */
sealed interface PendingAction {
    val memberId: String

    /** A member wants to run something that needs consent. */
    data class Approval(
        override val memberId: String,
        val taskId: String,
        val generation: Long,
        val requestId: String,
        val command: String,
        val description: String,
        /** From `once` and `deny`; only these may be offered. */
        val choices: List<String>,
    ) : PendingAction

    /**
     * A turn that did not end cleanly and holds the room up until it is retried or discarded.
     * [kind] is the server's word for what it offers: `retry`, `discard`, or another.
     */
    data class Blocked(val kind: String, override val memberId: String, val taskId: String, val generation: Long = 0) : PendingAction {
        /** The members could not even be started; sending again tries once more. */
        val preparation: Boolean get() = taskId.startsWith("prepare:")
    }
}

/** The live side of a room. Never cached: it is only true at the moment it was read. */
data class DriverStatus(
    val working: Boolean,
    val blocked: Boolean,
    val counts: Map<String, Int>,
    val activity: List<MemberActivity>,
    val actions: List<PendingAction>,
    val lastError: String,
    val maxRounds: Int,
    /** The ways of deciding who answers that this server knows: `everyone`, `lead`, `auto`. */
    val routingModes: List<String> = emptyList(),
) {
    /** Turns are queued, running or stopping, or a member waits for an answer. */
    val busy: Boolean
        get() = working || activity.isNotEmpty() || actions.any { it is PendingAction.Approval } ||
            LIVE_COUNTS.any { (counts[it] ?: 0) > 0 }

    private companion object {
        val LIVE_COUNTS = listOf("queued", "running", "stopping")
    }
}

class RoomRead(val room: Room, val context: RoomContext?, val driver: DriverStatus?)

/** Reads the answer of `groups.state`. Null when it holds no room. */
fun parseState(result: JsonObject): RoomRead? {
    val room = result.child("room")?.let(::parseRoom) ?: return null
    val context = result.child("context")?.let {
        RoomContext(it.text("purpose"), it.text("notes"), it.text("routing"), it.text("lead_member_id"))
    }
    val driver = result.child("driver_status")?.let { status ->
        DriverStatus(
            working = status.flag("working"),
            blocked = status.flag("blocked"),
            counts = status.child("counts").orEmpty().mapNotNull { (key, value) ->
                (value as? JsonPrimitive)?.intOrNull?.let { key to it }
            }.toMap(),
            activity = status.list("member_activity").map { MemberActivity(it.text("member_id"), it.text("status"), it.text("tool")) },
            actions = status.list("pending_actions").map { action ->
                val approval = action.child("approval")
                if (action.text("kind") == "approval" && approval != null) {
                    PendingAction.Approval(
                        memberId = action.text("member_id"),
                        taskId = action.text("task_id"),
                        generation = action.whole("execution_generation") ?: 0,
                        requestId = action.text("request_id").ifEmpty { approval.text("request_id") },
                        command = approval.text("command"),
                        description = approval.text("description"),
                        choices = approval.texts("choices").filter { it == "once" || it == "deny" },
                    )
                } else {
                    // Whatever it is, it holds the room up and is shown.
                    PendingAction.Blocked(action.text("kind"), action.text("member_id"), action.text("task_id"), action.whole("execution_generation") ?: 0)
                }
            },
            lastError = status.text("last_error"),
            maxRounds = (status["max_rounds"] as? JsonPrimitive)?.intOrNull ?: 0,
            routingModes = status.texts("routing_modes"),
        )
    }
    return RoomRead(room, context, driver)
}

/**
 * A group call the server refused. Every such refusal has the same error code, whatever went
 * wrong, so the code says nothing: the reason is in the error's data.
 */
class GroupRefusal(
    /** The server's word for what was wrong, such as `invalid_params`; empty when it gave none. */
    val reason: String,
    /**
     * The server states that nothing was posted. Only this proves that a message that was being
     * sent did not go through; its absence proves nothing.
     */
    val admittedNothing: Boolean,
    /** More about [reason], when the server says: why. */
    val detail: String,
    val code: Int,
    cause: RpcException,
    /** The part of the request [reason] is about, such as `members`, when the server says. */
    val field: String = "",
) : Exception(cause.message, cause) {
    /** The server has no such call: it is too old for group chats, or for this control. */
    val unknownMethod: Boolean get() = code == -32601

    /** The gateway behind the dashboard did not answer; later it may. */
    val notNow: Boolean get() = code == 5124 || reason == "storage_unavailable"

    /** The room is not there for this user, and asking again will not change that. */
    val gone: Boolean get() = reason in GONE
    val text: String get() = cause?.message.orEmpty()

    private companion object {
        val GONE = setOf("permission_denied", "not_found", "room_history_expired")
    }
}

private val BARE_CODE = Regex("""[a-z][a-z0-9_]*""")

/** Reads a refused group call. The reason comes from the data; the message is only trusted when it is a bare word. */
fun RpcException.asRefusal(): GroupRefusal {
    val fields = data as? JsonObject ?: JsonObject(emptyMap())
    val text = message.orEmpty()
    val reason = fields.text("reason").ifEmpty { text.takeIf { BARE_CODE.matches(it) && it != "request_failed" }.orEmpty() }
    val admitted: JsonElement? = fields["admitted"]
    return GroupRefusal(
        reason = reason,
        admittedNothing = admitted is JsonPrimitive && admitted !is JsonNull && !admitted.isString && admitted.booleanOrNull == false,
        detail = fields.text("detail"),
        code = code,
        cause = this,
        field = fields.text("field"),
    )
}

/** A page of `groups.log`, checked against the cursor it was asked from. */
sealed interface LogPage {
    /** [events] follow the cursor without a gap; [more] says another page is waiting. */
    class Good(val events: List<RoomEvent>, val more: Boolean) : LogPage

    /** The answer does not follow the cursor: what is held cannot be extended and must be read again. */
    data object Broken : LogPage
}

/**
 * Applies the rule of docs/api/06, section 7, to one page: keep what is after [cursor]; those
 * events must number on from it one by one; a page that promises more must bring something.
 */
fun checkLogPage(result: JsonObject, cursor: Long): LogPage {
    val events = result.list("events").mapNotNull(::parseEvent).filter { it.seq > cursor }
    val more = result.flag("has_more")
    if (more && events.isEmpty()) return LogPage.Broken
    events.forEachIndexed { i, event -> if (event.seq != cursor + 1 + i) return LogPage.Broken }
    return LogPage.Good(events, more)
}
