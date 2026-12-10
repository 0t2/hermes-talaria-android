package me.zerot2.talaria.groups

import kotlinx.serialization.json.JsonObject
import me.zerot2.talaria.R
import me.zerot2.talaria.bots.Bot
import me.zerot2.talaria.gateway.RpcException
import me.zerot2.talaria.net.HermesJson
import me.zerot2.talaria.ui.membersRefusal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GroupsTest {
    private fun json(text: String) = HermesJson.decodeFromString<JsonObject>(text)
    private fun refusal(code: Int, message: String, data: String?) = RpcException(code, message, data?.let(::json)).asRefusal()

    @Test
    fun theReasonOfARefusalComesFromItsDataNotFromItsCode() {
        // Every refusal has the same code. Seen on a real server:
        val gone = refusal(4001, "permission_denied", """{"reason":"permission_denied"}""")
        assertEquals("permission_denied", gone.reason)
        assertTrue(gone.gone)
        assertFalse(gone.admittedNothing)

        // Through a dashboard that forwards to the gateway the message is replaced; the data still says why.
        val settled = refusal(4001, "request_failed", """{"reason":"room approval is no longer pending"}""")
        assertEquals("room approval is no longer pending", settled.reason)

        // Only the JSON value false proves that nothing was posted.
        assertTrue(refusal(4001, "invalid_params", """{"reason":"invalid_params","admitted":false,"field":"payload","detail":"unexpected key"}""").admittedNothing)
        assertFalse(refusal(4001, "invalid_params", """{"reason":"invalid_params","admitted":"false"}""").admittedNothing)
        assertFalse(refusal(4001, "invalid_params", """{"reason":"invalid_params","admitted":null}""").admittedNothing)
        assertFalse(refusal(4001, "invalid_params", null).admittedNothing)
        assertEquals("unexpected key", refusal(4001, "x", """{"reason":"invalid_params","detail":"unexpected key"}""").detail)

        // Without data, a bare word in the message is the reason; a sentence is not.
        assertEquals("not_found", refusal(4001, "not_found", null).reason)
        assertEquals("", refusal(4001, "request_failed", null).reason)
        assertEquals("", refusal(5124, "The Hermes gateway did not answer. Try again.", null).reason)
        assertTrue(refusal(5124, "The Hermes gateway did not answer. Try again.", null).notNow)
        assertTrue(refusal(-32601, "unknown method", null).unknownMethod)
    }

    @Test
    fun aRoomAndItsLiveStatusAreRead() {
        val read = parseState(
            json(
                """{"room":{"room_id":"r1","name":"Trip","authority_epoch":3,"latest_seq":12,"created_at":100,"updated_at":200,
                     "members":[{"member_id":"alice","profile":"alice","handle":"alice","display_name":"Alice","target":{"kind":"local","profile":"alice"}},
                                {"member_id":"p1","profile":"zed","handle":"zed","target":{"kind":"peer","peer_id":"x"}},
                                {"profile":"no id"}]},
                    "context":{"purpose":"Plan it","routing":"lead","lead_member_id":"alice"},
                    "driver_status":{"working":true,"blocked":false,"counts":{"running":1,"settled":4},"max_rounds":6,
                      "member_activity":[{"member_id":"alice","status":"running","tool":"terminal"}],
                      "pending_actions":[
                        {"kind":"approval","member_id":"alice","task_id":"t1","execution_generation":2,"request_id":"q1",
                         "approval":{"command":"rm -rf /tmp/x","description":"delete","choices":["once","session","deny"],"request_id":"q1"}},
                        {"kind":"discard","member_id":"p1","task_id":"t2","execution_generation":1},
                        {"kind":"retry","member_id":"alice,zed","task_id":"prepare:r1"}]}}""",
            ),
        )!!
        val members = listOf(
            Member("alice", "alice", "alice", "Alice", target = json("""{"kind":"local","profile":"alice"}""")),
            Member("p1", "zed", "zed", peer = true, target = json("""{"kind":"peer","peer_id":"x"}""")),
        )
        assertEquals(Room("r1", "Trip", members, 3, 12, 100.0, 200.0, null), read.room)
        assertEquals("a room read without a revision is at its first", 0L, read.room.revision)
        assertEquals(7L, parseRoom(json("""{"room_id":"r1","name":"Trip","revision":7}"""))!!.revision)
        assertNull("a live room has no such field at all", read.room.disbandedAt)
        assertEquals(RoomContext("Plan it", "", "lead", "alice"), read.context)
        val driver = read.driver!!
        assertTrue(driver.busy)
        assertEquals(listOf(MemberActivity("alice", "running", "terminal")), driver.activity)
        // Only the two answers this app may give are offered, whatever else the server lists.
        assertEquals(PendingAction.Approval("alice", "t1", 2, "q1", "rm -rf /tmp/x", "delete", listOf("once", "deny")), driver.actions[0])
        // Whatever its kind, something that holds the room up is kept and shown.
        assertEquals(PendingAction.Blocked("discard", "p1", "t2", generation = 1), driver.actions[1])
        assertTrue((driver.actions[2] as PendingAction.Blocked).preparation)

        val disbanded = parseState(json("""{"room":{"room_id":"r1","name":"Trip","disbanded_at":900.5}}"""))!!
        assertEquals(900.5, disbanded.room.disbandedAt!!, 0.0)
        assertNull(disbanded.driver)
        assertNull(parseState(json("""{"room":{"name":"no id"}}""")))
    }

    private fun event(seq: Int) = """{"seq":$seq,"event_id":"e$seq","kind":"message.member","actor":{"kind":"member","id":"alice"},"payload":{"text":"m$seq"}}"""

    @Test
    fun aLogPageMustFollowTheCursorWithoutAGap() {
        val good = checkLogPage(json("""{"events":[${event(4)},${event(5)},${event(6)}],"has_more":true}"""), cursor = 4) as LogPage.Good
        assertEquals("what was held already is left out", listOf(5L, 6L), good.events.map { it.seq })
        assertTrue(good.more)
        assertTrue((checkLogPage(json("""{"events":[],"has_more":false}"""), 9) as LogPage.Good).events.isEmpty())
        assertEquals(LogPage.Broken, checkLogPage(json("""{"events":[${event(7)}],"has_more":false}"""), cursor = 4))
        assertEquals("more is promised but nothing came", LogPage.Broken, checkLogPage(json("""{"events":[${event(3)}],"has_more":true}"""), cursor = 4))
    }

    @Test
    fun theLogBecomesAConversation() {
        val room = Room("r1", "Trip", listOf(Member("alice", "alice", "alice"), Member("bob", "bob", "bob", "Bobby")))
        fun row(seq: Int, kind: String, actor: String, payload: String) =
            parseEvent(json("""{"seq":$seq,"event_id":"e$seq","kind":"$kind","actor":$actor,"payload":$payload,"created_at":$seq}"""))!!
        val user = """{"kind":"user","id":"desktop"}"""
        val events = listOf(
            row(1, "room.created", """{"kind":"system","id":"room-control"}""", "{}"),
            row(2, "message.user", user, """{"text":"Where shall we go?","thread_id":"T1"}"""),
            row(3, "turn.started", """{"kind":"gateway","id":"driver"}""", """{"member_id":"alice"}"""),
            // The member is told by its id; a name inside the event is not trusted over the room's own.
            row(4, "message.member", """{"kind":"member","id":"alice","display_name":"Mallory"}""", """{"text":"**Lisbon**","thread_id":"T1","member_id":"alice"}"""),
            row(5, "turn.settled", """{"kind":"gateway","id":"driver"}""", """{"member_id":"bob","passed":true}"""),
            row(6, "turn.failed", """{"kind":"gateway","id":"driver"}""", """{"member_id":"bob","reason_code":"provider_rate_limit","error":"429 from provider"}"""),
            row(7, "message.user", user, """{"text":"And in winter?","thread_id":"T2"}"""),
            row(8, "message.member", """{"kind":"member","id":"bob"}""", """{"text":"Still Lisbon","thread_id":"T1","member_id":"bob"}"""),
            row(9, "message.user", """{"kind":"user","id":"cron:abc","display_name":"Daily brief"}""", """{"text":"Brief","thread_id":"T3"}"""),
            row(10, "message.user", """{"kind":"user","id":"cron-notice:abc"}""", """{"text":"The brief could not run","thread_id":"T3"}"""),
            row(11, "room.activity", """{"kind":"gateway","id":"driver"}""", """{"status":"settled"}"""),
            row(12, "room.activity", """{"kind":"gateway","id":"driver"}""", """{"status":"bounded"}"""),
            row(13, "something.new", user, "{}"),
            row(14, "room.disbanded", """{"kind":"system","id":"room-control"}""", "{}"),
        )
        val items = buildRoomItems(room, events, botTitles = mapOf("alice" to "Alice the bot"))
        assertEquals(listOf("e1", "e2", "e4", "e6", "e7", "e8", "e9", "e10", "e12", "e14"), items.map { it.key })

        val mine = items[1] as RoomMessage
        assertTrue(mine.mine)
        assertEquals("", mine.author)
        val alice = items[2] as RoomMessage
        assertEquals("the bot's name on this Hermes, as the room gives it none", "Alice the bot", alice.author)
        assertEquals("alice", alice.profile)
        assertEquals("**Lisbon**", alice.text)
        assertEquals(RoomNotice("e6", RoomNotice.Kind.TurnFailed, "Bobby", "provider_rate_limit", "429 from provider"), items[3])
        // Bob answers the first thread after the user opened a second one: the bubble says what it continues.
        assertEquals("Where shall we go?", (items[5] as RoomMessage).continues)
        assertEquals("", (items[4] as RoomMessage).continues)
        val scheduled = items[6] as RoomMessage
        assertTrue(scheduled.scheduled && !scheduled.mine)
        assertEquals("Daily brief", scheduled.author)
        assertEquals(RoomNotice.Kind.Announcement, (items[7] as RoomNotice).kind)
        assertEquals(RoomNotice.Kind.LimitReached, (items[8] as RoomNotice).kind)
        assertEquals(RoomNotice.Kind.Disbanded, (items[9] as RoomNotice).kind)
    }

    @Test
    fun aBotCannotBeSeatedUnderANameTheRoomReadsAsEveryone() {
        val alice = me.zerot2.talaria.bots.Bot("alice", "Alice")
        assertNull(seatProblem(alice, listOf(alice)))
        assertEquals(SeatProblem.ReservedName, seatProblem(me.zerot2.talaria.bots.Bot("All", "All"), emptyList()))
        assertEquals(SeatProblem.SameName, seatProblem(me.zerot2.talaria.bots.Bot("Alice", "Other Alice"), listOf(alice)))
    }

    private fun logRow(seq: Int, kind: String, actor: String, payload: String) =
        parseEvent(json("""{"seq":$seq,"event_id":"e$seq","kind":"$kind","actor":$actor,"payload":$payload}"""))!!

    @Test
    fun aRoomsPreviewIsItsLastMessageWithWhoSaidIt() {
        val room = Room("r1", "Crew", members = listOf(Member("alice", "alice", "alice")), latestSeq = 4)
        val user = """{"kind":"user","id":"desktop"}"""
        val member = """{"kind":"member","id":"alice"}"""
        val said = roomPreview(room, listOf(
            logRow(1, "message.user", user, """{"text":"Where to?","thread_id":"T1"}"""),
            logRow(2, "message.member", member, """{"text":"Lisbon,\n  in spring","thread_id":"T1","member_id":"alice"}"""),
            logRow(3, "turn.settled", """{"kind":"gateway","id":"driver"}""", """{"member_id":"alice"}"""),
        ), botTitles = mapOf("alice" to "Alice"))
        assertEquals(RoomPreview(4, "Alice", false, "Lisbon, in spring"), said)
        val mine = roomPreview(room, listOf(logRow(4, "message.user", user, """{"text":"Thanks","thread_id":"T1"}""")))
        assertEquals(RoomPreview(4, "", true, "Thanks"), mine)
        // Turns alone leave nothing to show.
        assertNull(roomPreview(room, listOf(logRow(3, "turn.settled", """{"kind":"gateway","id":"driver"}""", "{}"))))
    }

    @Test
    fun aMessagesFilesAreKeptWithWhatIsNeededToFetchThem() {
        val user = """{"kind":"user","id":"desktop"}"""
        val items = buildRoomItems(
            null,
            listOf(logRow(1, "message.user", user, """{"text":"see this","thread_id":"T","attachments":[
                {"attachment_id":"att_1","kind":"file","mime":"text/plain","name":"hello.txt","size":18},
                {"attachment_id":"att_2","kind":"image","mime":"image/png","name":"shot.png"},
                {"attachment_id":"att_3","kind":"file"}]}""")),
        )
        assertEquals(
            listOf(RoomAttachment("att_1", "file", "hello.txt", 18, "text/plain"), RoomAttachment("att_2", "image", "shot.png", 0, "image/png")),
            (items.single() as RoomMessage).attachments,
        )
        assertEquals("image", attachmentKind("image/jpeg", "a.jpg"))
        assertEquals("pdf", attachmentKind("application/octet-stream", "Report.PDF"))
        assertEquals("file", attachmentKind("text/plain", "a.txt"))
    }

    @Test
    fun leadAssignmentsNameTheMembersChosenToAnswer() {
        val event = logRow(1, "room.assignment", """{"kind":"gateway","id":"g"}""",
            """{"discussion_event_id":"d1","lead_member_id":"alice","member_ids":["bob"],"fallback":false}""")
        val notice = buildRoomItems(null, listOf(event)).single() as RoomNotice
        assertEquals(RoomNotice.Kind.Assigned, notice.kind)
        assertEquals("bob", notice.who)
    }

    @Test
    fun aDiscussionThatStoppedAtItsLimitCanBeContinuedOnlyWhileNothingHasHappenedSince() {
        val user = """{"kind":"user","id":"desktop"}"""
        val gateway = """{"kind":"gateway","id":"g"}"""
        val member = """{"kind":"member","id":"alice"}"""
        val stopped = listOf(
            logRow(1, "message.user", user, """{"text":"debate","thread_id":"T"}"""),
            logRow(2, "message.member", member, """{"text":"point","thread_id":"T","member_id":"alice"}"""),
            logRow(3, "room.activity", gateway, """{"status":"settled","discussion_event_id":"d0"}"""),
            logRow(4, "room.activity", gateway, """{"status":"bounded","discussion_event_id":"d1","thread_id":"T"}"""),
        )
        fun limits(events: List<RoomEvent>) = buildRoomItems(null, events).filterIsInstance<RoomNotice>().filter { it.kind == RoomNotice.Kind.LimitReached }.map { it.discussion }
        assertEquals("only a discussion that hit its limit says so", listOf("d1"), limits(stopped))
        val continued = stopped + logRow(5, "room.continued", gateway, "{}")
        val boundedAgain = logRow(6, "room.activity", gateway, """{"status":"bounded","discussion_event_id":"d1"}""")
        assertEquals("only the latest limit can offer more rounds", listOf("", "d1"), limits(continued + boundedAgain))
        assertEquals("continued already", listOf(""), limits(stopped + logRow(5, "room.continued", gateway, "{}")))
        assertEquals("a member answering does not close it", listOf("d1"), limits(stopped + logRow(5, "message.member", member, """{"text":"late","thread_id":"T","member_id":"alice"}""")))
        assertEquals("a new message from the user starts another discussion", listOf(""), limits(stopped + logRow(5, "message.user", user, """{"text":"new topic","thread_id":"U"}""")))
    }

    @Test
    fun aChangeOfMembersSaysWhoJoinedAndWhoLeftAndWhoLeftIsStillNamed() {
        val room = Room("r1", "Trip", listOf(Member("alice", "alice", "alice"), Member("carol", "carol", "carol")))
        val system = """{"kind":"system","id":"room-control"}"""
        val events = listOf(
            logRow(1, "message.member", """{"kind":"member","id":"bob"}""", """{"text":"I was here","thread_id":"T","member_id":"bob"}"""),
            logRow(2, "room.members_changed", system, """{"previous_members":[
                {"member_id":"alice","profile":"alice","handle":"alice","target":{"kind":"local","profile":"alice"}},
                {"member_id":"bob","profile":"bob","handle":"bob","display_name":"Bobby","target":{"kind":"local","profile":"bob"}}],
              "members":[
                {"member_id":"alice","profile":"alice","handle":"alice","target":{"kind":"local","profile":"alice"}},
                {"member_id":"carol","profile":"carol","handle":"carol","target":{"kind":"local","profile":"carol"}}],
              "expected_revision":4}"""),
            logRow(3, "room.members_changed", system, """{"previous_members":[{"member_id":"alice","profile":"alice","handle":"alice"}],"members":[]}"""),
            logRow(4, "room.members_changed", system, "{}"),
            logRow(5, "room.something_new", system, """{"members":"not a list"}"""),
        )
        val items = buildRoomItems(room, events, botTitles = mapOf("carol" to "Carol"))
        assertEquals(listOf("e1", "e2", "e3", "e4"), items.map { it.key })
        assertEquals("a member who left is named as the room named it", "Bobby", (items[0] as RoomMessage).author)
        assertEquals("bob", (items[0] as RoomMessage).profile)
        assertEquals(RoomNotice("e2", RoomNotice.Kind.MembersChanged, "Carol", "", "", left = "Bobby"), items[1])
        assertEquals(RoomNotice("e3", RoomNotice.Kind.MembersChanged, "", "", "", left = "alice"), items[2])
        assertEquals("without the rosters it is still a line, never raw JSON", RoomNotice("e4", RoomNotice.Kind.MembersChanged, "", "", ""), items[3])
    }

    @Test
    fun aRosterEditKeepsSeatsAsTheServerHoldsThemAndSeatsNewBotsAsDesktopDoes() {
        val peerTarget = json("""{"kind":"peer","peer_id":"p","installation_id":"i","profile":"zed","capability_digest":"${"a".repeat(64)}"}""")
        assertEquals(
            json("""{"member_id":"far","profile":"zed","handle":"zed","display_name":"Zed","target":$peerTarget}"""),
            keptSeat(Member("far", "zed", "zed", "Zed", peer = true, target = peerTarget)),
        )
        assertEquals("a seat stored without a target is sent back without one", json("""{"member_id":"a","profile":"a","handle":"A"}"""), keptSeat(Member("a", "a", "A")))
        assertEquals(
            json("""{"member_id":"carol","profile":"carol","handle":"carol","display_name":"Carol","target":{"kind":"local","profile":"carol"}}"""),
            newSeat(Bot("carol", "Carol")),
        )
        assertEquals(json("""{"member_id":"dan","profile":"dan","handle":"dan","target":{"kind":"local","profile":"dan"}}"""), newSeat(Bot("dan", "dan")))

        // A bot that comes back gets its old seat's id and handle, which the server insists on.
        val left = parseEvent(json("""{"seq":9,"event_id":"m","kind":"room.members_changed","actor":{"kind":"system","id":"room-control"},
            "payload":{"previous_members":[{"member_id":"dana-1","profile":"dana","handle":"Dana","target":{"kind":"local","profile":"dana"}},
                                           {"member_id":"far","profile":"zed","handle":"zed","target":$peerTarget}],"members":[]}}"""))!!
        val former = formerSeats(listOf(left))
        assertEquals(setOf("dana"), former.keys)
        assertEquals(
            json("""{"member_id":"dana-1","profile":"dana","handle":"Dana","display_name":"Dana Bot","target":{"kind":"local","profile":"dana"}}"""),
            newSeat(Bot("dana", "Dana Bot"), former["dana"]),
        )

        // Names the room cannot tell apart are not offered.
        val kept = listOf(Member("Alice", "Alice", "Alice"))
        assertEquals(SeatProblem.SameName, joinProblem(Bot("alice", "alice"), kept, emptyList()))
        assertEquals(SeatProblem.ReservedName, joinProblem(Bot("everyone", "Everyone"), kept, emptyList()))
        assertNull(joinProblem(Bot("bob", "Bob"), kept, listOf(Bot("carol", "Carol"))))
    }

    @Test
    fun aRefusedRosterEditIsSaidInWords() {
        fun words(reason: String, message: String, field: String = ""): Int? {
            val about = if (field.isEmpty()) "" else ""","field":"$field","detail":"member 2 profile 'x': not seatable""""
            return membersRefusal(refusal(4001, message, """{"reason":"$reason"$about}"""))
        }
        // On the server the message is the rule's own sentence; the reason is the same for cases that differ.
        assertEquals(R.string.group_error_members_busy, words("room_membership_busy", "Finish the current Group Chat work before editing members."))
        assertEquals(R.string.group_error_members_changed, words("room_membership_conflict", "This Group Chat changed. Reopen Manage members and try again."))
        assertEquals(R.string.group_error_members_lead, words("room_membership_lead", "Change the room's lead before removing it."))
        assertEquals(R.string.group_error_members_peer_remove, words("room_membership_peer", "A Bot from another gateway cannot be removed from this room yet."))
        assertEquals(R.string.group_error_members_peer_add, words("room_membership_peer", "Adding a Bot from another gateway is only available when creating a room."))
        assertEquals(R.string.group_error_members_former, words("room_membership_identity", "A former member's handle cannot be reused for a different Bot."))
        assertEquals(R.string.group_error_members_former, words("room_membership_identity", "A former member's identity cannot be reused for a different Bot."))
        assertEquals(R.string.group_error_members_kept, words("room_membership_identity", "Existing member identities must be kept unchanged."))
        assertEquals(R.string.group_error_members_invalid, words("invalid_params", "invalid_params", field = "members"))
        assertEquals("member 2 profile 'x': not seatable", refusal(4001, "invalid_params", """{"reason":"invalid_params","field":"members","detail":"member 2 profile 'x': not seatable"}""").detail)
        assertNull("other refusals keep their own sentences", words("invalid_params", "invalid_params"))
        assertNull(words("authority_conflict", "This Group Chat is managed by another gateway."))
    }
}
