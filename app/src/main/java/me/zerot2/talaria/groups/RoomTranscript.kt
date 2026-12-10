package me.zerot2.talaria.groups

/** One thing drawn in a room's conversation. [key] is stable and unique within the room. */
sealed interface RoomItem {
    val key: String
}

/** A message: the user's, a member's, or one posted by a scheduled task. */
data class RoomMessage(
    override val key: String,
    val eventId: String,
    /** True for the user's own messages, from whichever client they were sent. */
    val mine: Boolean,
    /** The member who wrote it, or empty when it was not a member. */
    val memberId: String,
    /** Who to name above it. Empty for the user's own. */
    val author: String,
    /** The profile behind [author], for its colour and picture; empty when there is none. */
    val profile: String,
    /** True for a message a scheduled task posted. */
    val scheduled: Boolean,
    val text: String,
    val threadId: String,
    /** The files that came with it. */
    val attachments: List<RoomAttachment>,
    /** The start of the message this one continues, when that is not the message right above. */
    val continues: String,
    /** Unix seconds. */
    val at: Double,
) : RoomItem

/** A line between messages that says something happened. */
data class RoomNotice(
    override val key: String,
    val kind: Kind,
    /** The member or members it is about, already as names; empty when it is about the room. */
    val who: String,
    /** A reason the server gave as a known code, or empty. Shown in words, never as it is. */
    val reason: String,
    /** The server's own text about it, or empty. Plain text from outside: shown as such, cut short. */
    val detail: String,
    /**
     * For [Kind.LimitReached]: the discussion that stopped at its limit and can be given more
     * rounds, or empty once it was continued or another has started.
     */
    val discussion: String = "",
    /** For [Kind.MembersChanged]: who left, as names, while [who] says who joined. */
    val left: String = "",
) : RoomItem {
    enum class Kind {
        Created, Disbanded, TurnFailed, TurnStopped, TurnWaiting, MemberUnavailable, LimitReached,
        Assigned, Continued, StopRequested, Renamed, MembersChanged, AuthorityLost, Announcement,
    }
}

/** The name to show for a member: what the room calls it, else the bot's name on this Hermes, else its handle. */
fun memberName(member: Member, botTitles: Map<String, String>): String =
    member.displayName.ifBlank { botTitles[member.profile].orEmpty().ifBlank { member.handle.ifBlank { member.profile.ifBlank { member.id } } } }

private const val MAX_NAME = 40
private const val MAX_DETAIL = 300

private fun String.oneLine(max: Int): String = replace(Regex("\\s+"), " ").trim().let { if (it.length <= max) it else it.take(max) + "…" }

/**
 * Turns a room's log into what its conversation shows, following docs/features/group-chats.md,
 * section 8: messages and a few notices become rows; everything else is bookkeeping.
 *
 * Who wrote a message is decided by the member id, never by a name in the event.
 *
 * @param events in log order
 * @param botTitles the names of this Hermes's bots by profile
 */
fun buildRoomItems(room: Room?, events: List<RoomEvent>, botTitles: Map<String, String> = emptyMap()): List<RoomItem> {
    // Members who left are still named as they were: their seats are kept in the events that changed the roster.
    val seats = events.asSequence()
        .filter { it.kind == "room.members_changed" }
        .flatMap { it.payload.list("previous_members") + it.payload.list("members") }
        .mapNotNull(::parseMember)
        .associateBy { it.id }
    val members = seats + room?.members.orEmpty().associateBy { it.id }
    fun name(memberId: String, fallback: String = ""): String =
        (members[memberId]?.let { memberName(it, botTitles) } ?: fallback.ifBlank { memberId }).oneLine(MAX_NAME)

    val items = ArrayList<RoomItem>(events.size)
    val threadStarts = HashMap<String, String>()
    var lastThread: String? = null

    /** A discussion that stopped at its limit can be continued only while nothing has happened since. */
    fun closeLimits() {
        for (i in items.indices) {
            val item = items[i]
            if (item is RoomNotice && item.discussion.isNotEmpty()) items[i] = item.copy(discussion = "")
        }
    }

    for (event in events) {
        val payload = event.payload
        val key = "e${event.seq}"
        val memberId = payload.text("member_id").ifEmpty { event.actor.id }
        fun notice(kind: RoomNotice.Kind, who: String = "", reason: String = "", detail: String = "") {
            items += RoomNotice(key, kind, who, reason, detail.trim().let { if (it.length <= MAX_DETAIL) it else it.take(MAX_DETAIL) + "…" })
        }
        when (event.kind) {
            "message.user", "message.member" -> {
                val text = payload.text("text")
                val isMember = event.kind == "message.member"
                // A notice a scheduled task leaves is not somebody speaking.
                if (!isMember && event.actor.id.startsWith("cron-notice:")) {
                    notice(RoomNotice.Kind.Announcement, detail = text)
                    continue
                }
                val attachments = payload.list("attachments").mapNotNull { file ->
                    RoomAttachment(
                        id = file.text("attachment_id"),
                        kind = file.text("kind"),
                        name = file.text("name").ifEmpty { return@mapNotNull null },
                        size = file.whole("size") ?: 0,
                        mime = file.text("mime"),
                    )
                }
                if (text.isBlank() && attachments.isEmpty()) continue
                val thread = payload.text("thread_id")
                // A new message from the user starts another discussion: the one that stopped is over.
                if (!isMember) closeLimits()
                // Every client's sends carry this actor, so a message sent from Hermes Desktop is the user's too.
                val mine = !isMember && event.actor.id == "desktop" && event.actor.displayName.isBlank()
                val member = if (isMember) members[memberId] else null
                val opensThread = thread !in threadStarts
                if (opensThread) threadStarts[thread] = text.oneLine(60)
                items += RoomMessage(
                    key = key,
                    eventId = event.eventId,
                    mine = mine,
                    memberId = if (isMember) memberId else "",
                    author = when {
                        mine -> ""
                        isMember -> name(memberId, event.actor.displayName)
                        else -> event.actor.displayName.ifBlank { event.actor.id }.oneLine(MAX_NAME)
                    },
                    profile = member?.profile ?: if (isMember) event.actor.profile else "",
                    scheduled = !isMember && event.actor.id.startsWith("cron:"),
                    text = text,
                    threadId = thread,
                    attachments = attachments,
                    continues = if (!opensThread && lastThread != null && thread != lastThread) threadStarts[thread].orEmpty() else "",
                    at = event.createdAt,
                )
                lastThread = thread
            }
            "turn.failed" -> notice(
                RoomNotice.Kind.TurnFailed, name(memberId),
                reason = payload.text("reason_code").ifEmpty { payload.text("reason") }, detail = payload.text("error"),
            )
            "turn.cancelled" -> notice(RoomNotice.Kind.TurnStopped, name(memberId))
            "turn.deferred" -> notice(RoomNotice.Kind.TurnWaiting, name(memberId), reason = payload.text("reason_code").ifEmpty { payload.text("reason") })
            "member.unavailable" -> notice(RoomNotice.Kind.MemberUnavailable, name(memberId), detail = payload.text("error"))
            "room.activity" -> if (payload.text("status") == "bounded") {
                items += RoomNotice(key, RoomNotice.Kind.LimitReached, "", "", "", discussion = payload.text("discussion_event_id"))
            }
            "room.routed", "room.assignment" -> {
                val assigned = payload.texts("member_ids").ifEmpty { payload.texts("members") }
                notice(RoomNotice.Kind.Assigned, assigned.joinToString(", ") { name(it) })
            }
            "room.continued" -> {
                notice(RoomNotice.Kind.Continued)
                closeLimits()
            }
            "room.stop_requested" -> notice(RoomNotice.Kind.StopRequested)
            "room.created" -> notice(RoomNotice.Kind.Created)
            "room.renamed" -> notice(RoomNotice.Kind.Renamed)
            "room.members_changed" -> {
                val before = payload.list("previous_members").mapNotNull(::parseMember)
                val after = payload.list("members").mapNotNull(::parseMember)
                val joined = after.filter { seat -> before.none { it.id == seat.id } }
                val left = before.filter { seat -> after.none { it.id == seat.id } }
                fun names(seats: List<Member>) = seats.joinToString(", ") { memberName(it, botTitles).oneLine(MAX_NAME) }
                items += RoomNotice(key, RoomNotice.Kind.MembersChanged, who = names(joined), reason = "", detail = "", left = names(left))
            }
            "room.disbanded" -> notice(RoomNotice.Kind.Disbanded)
            "authority.lost" -> notice(RoomNotice.Kind.AuthorityLost)
            // turn.started, turn.settled, turn.reassigned, room.assignment, room.context_set,
            // authority.claimed and anything not known: nothing to show.
        }
    }
    return items
}
