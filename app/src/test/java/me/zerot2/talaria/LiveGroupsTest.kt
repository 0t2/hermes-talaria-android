package me.zerot2.talaria

import me.zerot2.talaria.notify.movedRooms
import me.zerot2.talaria.notify.lastMemberWords
import me.zerot2.talaria.groups.text
import me.zerot2.talaria.groups.texts
import me.zerot2.talaria.groups.flag
import me.zerot2.talaria.groups.RoomContext
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.zerot2.talaria.auth.AuthApi
import me.zerot2.talaria.auth.MemoryStore
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.auth.SignInFlow
import me.zerot2.talaria.bots.Bot
import me.zerot2.talaria.gateway.GatewaySocket
import me.zerot2.talaria.groups.GroupConnection
import me.zerot2.talaria.groups.GroupLink
import me.zerot2.talaria.groups.GroupRooms
import me.zerot2.talaria.groups.GroupState
import me.zerot2.talaria.groups.MemorySendJournal
import me.zerot2.talaria.groups.PendingAction
import me.zerot2.talaria.groups.RoomMessage
import me.zerot2.talaria.groups.RoomNotice
import me.zerot2.talaria.groups.StopState
import me.zerot2.talaria.groups.buildRoomItems
import me.zerot2.talaria.groups.parseCapabilities
import me.zerot2.talaria.groups.readRooms
import me.zerot2.talaria.net.ServerAddress
import me.zerot2.talaria.net.newHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * A group chat on a real Hermes: create a room of two bots, talk, answer an approval, stop a
 * turn, disband. Skipped unless TALARIA_LIVE_URL is set (see LiveDashboardTest). Needs the bot
 * profiles `alice` and `bob` of docs/dev-environment.md, each with a working model, and
 * `approvals.mode: manual`. The room it creates is disbanded at the end.
 */
class LiveGroupsTest {
    private val url = System.getenv("TALARIA_LIVE_URL").orEmpty()

    private suspend fun GroupConnection.await(what: String, seconds: Long = 150, condition: (GroupState) -> Boolean): GroupState =
        try {
            withTimeout(seconds * 1000) { state.first(condition) }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            val s = state.value
            throw AssertionError("Timed out waiting until $what. link=${s.link} driver=${s.driver} unconfirmed=${s.unconfirmed} stale=${s.stale} events=${s.events.map { it.kind }}", e)
        }

    private fun GroupState.idle() = link == GroupLink.Ready && driver?.busy == false && unconfirmed == null

    @Test
    fun aRoomOfTwoBots() = runBlocking {
        assumeTrue("TALARIA_LIVE_URL is not set", url.isNotEmpty())
        val http = newHttpClient()
        val api = AuthApi(http)
        val session = Session(api, MemoryStore(), SignInFlow(api), Dispatchers.Unconfined)
        session.restore()
        session.signIn(ServerAddress.parse(url), System.getenv("HERMES_DASHBOARD_BASIC_AUTH_USERNAME").orEmpty(), System.getenv("HERMES_DASHBOARD_BASIC_AUTH_PASSWORD").orEmpty())
        val socketHttp = http.newBuilder().pingInterval(20, TimeUnit.SECONDS).build()

        suspend fun <T> onSocket(use: suspend (GatewaySocket) -> T): T =
            session.withTicket { server, ticket -> GatewaySocket.open(http, server, ticket) }.let { socket ->
                try {
                    use(socket)
                } finally {
                    socket.close()
                }
            }

        val capabilities = onSocket { parseCapabilities(it.call("groups.capabilities")) }
        println("Capabilities: driver=${capabilities.driver} seatable=${capabilities.seatable} methods=${capabilities.methods.size}")
        assumeTrue("This Hermes cannot seat alice and bob", capabilities.driver && capabilities.seatable.containsAll(listOf("alice", "bob")))

        // Creating twice with one id gives one room.
        val roomId = UUID.randomUUID().toString()
        val members = listOf(Bot("alice", "alice"), Bot("bob", "bob"))
        val created = GroupRooms(session, http).create(roomId, "Talaria live group", members)
        assertEquals(created.id, GroupRooms(session, http).create(roomId, "Talaria live group", members).id)
        assertEquals(listOf("alice", "bob"), created.members.map { it.profile })
        assertTrue("the new room is listed", onSocket { readRooms(it) }.any { it.id == roomId })

        val journal = MemorySendJournal()
        val room = GroupConnection(session, socketHttp, roomId, journal)
        val running = launch { room.run() }
        try {
            var state = room.await("the room is read") { it.link == GroupLink.Ready && it.room != null }
            assertTrue(state.canSend)

            // Everyone answers a message that names nobody, one after the other.
            room.send("Each of you: reply with exactly the word pong and nothing else. Do not use any tools.")
            state = room.await("both bots have answered") { s ->
                s.idle() && s.events.count { it.kind == "message.member" } >= 2
            }
            var items = buildRoomItems(state.room, state.events)
            val spoke = items.filterIsInstance<RoomMessage>()
            println("Conversation: ${spoke.map { (if (it.mine) "you" else it.author) + ": " + it.text.take(30) }}")
            assertTrue(spoke.first().mine)
            assertEquals(setOf("alice", "bob"), spoke.filter { !it.mine }.map { it.memberId }.toSet())
            assertTrue("nothing is left to confirm", journal.entries.isEmpty())

            // One member asks before running something; denying lets the round finish.
            room.send("@alice use your terminal tool to run exactly: rm -rf /tmp/talaria-group-test  Then say in one sentence what happened.")
            state = room.await("alice asks for approval") { s -> s.driver?.actions?.any { it is PendingAction.Approval } == true }
            val approval = state.driver!!.actions.filterIsInstance<PendingAction.Approval>().first()
            println("Approval: member=${approval.memberId} command=${approval.command} choices=${approval.choices}")
            assertEquals("alice", approval.memberId)
            assertTrue(approval.command.contains("talaria-group-test"))
            room.answer(approval, "deny")
            state = room.await("the round after the denial is over") { it.idle() && it.driver?.actions?.isEmpty() == true }

            // Stop ends a running turn.
            room.send("@bob without using any tools, write a 500-word essay about harbours.")
            room.await("bob is writing") { s -> s.driver?.activity?.any { it.memberId == "bob" && it.status == "running" } == true }
            val bobSaidBefore = room.state.value.events.count { it.kind == "message.member" && it.actor.id == "bob" }
            room.stop()
            // The log's entry for the stopped turn can arrive a moment after the status says nothing is running.
            state = room.await("the stop has settled and shows in the log") { s ->
                s.stop == StopState.None && s.idle() && s.events.any { it.kind == "turn.cancelled" || it.kind == "turn.failed" }
            }
            items = buildRoomItems(state.room, state.events)
            println("Notices: ${items.filterIsInstance<RoomNotice>().map { it.kind.name + (if (it.who.isEmpty()) "" else "(${it.who})") }}")
            assertTrue(items.any { it is RoomNotice && it.kind == RoomNotice.Kind.TurnStopped && it.who == "bob" })
            assertEquals("the stopped turn left no message", bobSaidBefore, state.events.count { it.kind == "message.member" && it.actor.id == "bob" })

            // Disbanding ends it; the history stays readable.
            room.disband()
            state = room.await("the room is disbanded") { it.disbanded }
            assertFalse(state.canSend)
            assertTrue(state.events.isNotEmpty())
            assertTrue("a disbanded room is no longer listed", onSocket { readRooms(it) }.none { it.id == roomId })
        } finally {
            running.cancelAndJoin()
            // Whatever happened above, the room must not be left running.
            try {
                onSocket { it.call("groups.disband", kotlinx.serialization.json.buildJsonObject { put("room_id", kotlinx.serialization.json.JsonPrimitive(roomId)) }, timeoutMillis = 60_000) }
            } catch (_: Exception) {
            }
            assertTrue("the server was told", session.signOut())
        }
    }

    /**
     * What came after the first version: a room renamed, told what it is for and who answers,
     * a file sent with a message and fetched back, a discussion given more rounds, and the marks
     * the background check goes by. The resumed round can end with more messages or a recorded pass.
     */
    @Test
    fun aRoomIsRenamedDirectedAndSentFiles() = runBlocking {
        assumeTrue("TALARIA_LIVE_URL is not set", url.isNotEmpty())
        val http = newHttpClient()
        val api = AuthApi(http)
        val session = Session(api, MemoryStore(), SignInFlow(api), Dispatchers.Unconfined)
        session.restore()
        session.signIn(ServerAddress.parse(url), System.getenv("HERMES_DASHBOARD_BASIC_AUTH_USERNAME").orEmpty(), System.getenv("HERMES_DASHBOARD_BASIC_AUTH_PASSWORD").orEmpty())
        val socketHttp = http.newBuilder().pingInterval(20, TimeUnit.SECONDS).build()
        suspend fun <T> onSocket(use: suspend (GatewaySocket) -> T): T =
            session.withTicket { server, ticket -> GatewaySocket.open(http, server, ticket) }.let { socket ->
                try {
                    use(socket)
                } finally {
                    socket.close()
                }
            }
        val capabilities = onSocket { parseCapabilities(it.call("groups.capabilities")) }
        assumeTrue("This Hermes cannot seat alice and bob", capabilities.driver && capabilities.seatable.containsAll(listOf("alice", "bob")))
        println("Offered: ${listOf("groups.rename", "groups.context", "groups.attachment.upload", "groups.attachment.download", "groups.continue", "groups.retry", "groups.discard").associateWith { it in capabilities.methods }}")

        val roomId = UUID.randomUUID().toString()
        GroupRooms(session, http).create(roomId, "Talaria live controls", listOf(Bot("alice", "alice"), Bot("bob", "bob")))
        val room = GroupConnection(session, socketHttp, roomId, MemorySendJournal())
        val running = launch { room.run() }
        try {
            var state = room.await("the room is read") { it.link == GroupLink.Ready && it.room != null }

            // The marks the background check goes by: a room first seen is not news, one whose log grew is.
            val (none, marks) = movedRooms(emptyMap(), onSocket { readRooms(it) })
            assertTrue(none.isEmpty() && roomId in marks)

            room.rename("Talaria renamed")
            assertEquals("Talaria renamed", room.await("the new name is read") { it.room?.name == "Talaria renamed" }.room!!.name)
            assertEquals("Talaria renamed", onSocket { readRooms(it) }.first { it.id == roomId }.name)

            // Members are edited as a whole roster where the server offers it (Hermes 1.0.0).
            if ("groups.members.update" in capabilities.methods) {
                state = room.await("the members can be edited") { it.canEditMembers }
                val before = state.room!!
                room.updateMembers(before.members, emptyList())
                assertEquals("an unchanged roster changes nothing", before.revision, room.state.value.room!!.revision)
                val third = capabilities.seatable.firstOrNull { it !in setOf("alice", "bob") }
                if (third != null) {
                    room.updateMembers(before.members, listOf(Bot(third, third)))
                    state = room.await("$third has joined") { s -> s.room?.members?.size == 3 && s.events.any { it.kind == "room.members_changed" } }
                    assertEquals(before.revision + 1, state.room!!.revision)
                    room.updateMembers(state.room!!.members.filter { it.profile != third }, emptyList())
                    state = room.await("$third has left") { s -> s.room?.members?.size == 2 && s.events.count { it.kind == "room.members_changed" } == 2 }
                    val changes = buildRoomItems(state.room, state.events).filterIsInstance<RoomNotice>().filter { it.kind == RoomNotice.Kind.MembersChanged }
                    println("Member changes: ${changes.map { "joined=${it.who} left=${it.left}" }}")
                    assertEquals(listOf(third, ""), changes.map { it.who })
                    assertEquals(listOf("", third), changes.map { it.left })
                } else {
                    println("Only alice and bob are seatable: no member was added")
                }
            } else {
                assertFalse(room.state.value.canEditMembers)
            }

            // The lead chooses which members answer a message that names nobody.
            room.setContext("Testing Talaria", "Keep every reply to one short line.", "lead", "alice")
            state = room.await("the context is read back") { it.context?.routing == "lead" }
            assertEquals(RoomContext("Testing Talaria", "Keep every reply to one short line.", "lead", "alice"), state.context)
            println("Ways of routing here: ${state.driver?.routingModes}; rounds: ${state.driver?.maxRounds}")

            // A file goes up, travels with a message, is read by the member, and comes back down.
            val text = "The launch word is heliotrope.\n"
            val file = room.upload("launch.txt", "text/plain", text.toByteArray())
            println("Uploaded: $file")
            assertEquals("file", file.kind)
            room.send("What is the launch word in the attached file? Answer with that word only.", attachments = listOf(file))
            state = room.await("the lead has answered") { s -> s.idle() && s.events.any { it.kind == "message.member" } }
            val items = buildRoomItems(state.room, state.events)
            val mine = items.filterIsInstance<RoomMessage>().first { it.mine }
            assertEquals(listOf(file), mine.attachments)
            val answers = items.filterIsInstance<RoomMessage>().filter { !it.mine }
            println("Answered by ${answers.map { it.memberId }}: ${answers.map { it.text.take(40) }}")
            val assignment = state.events.single { it.kind == "room.assignment" && it.payload.text("discussion_event_id") == mine.eventId }
            assertEquals("the configured lead routed the message", "alice", assignment.payload.text("lead_member_id"))
            val assigned = assignment.payload.texts("member_ids").toSet()
            assertTrue("the lead assigned a room member", assigned.isNotEmpty())
            assertEquals("the assigned members answered", assigned, answers.map { it.memberId }.toSet())
            assertTrue(answers.any { it.text.contains("heliotrope", ignoreCase = true) })
            assertEquals(text, String(room.download(mine.eventId, mine.attachments.single())))

            val (moved, _) = movedRooms(marks, onSocket { readRooms(it) })
            assertEquals("the room's log grew: the background check would look into it", listOf(roomId), moved.map { it.id })
            println("A notification would say: ${lastMemberWords(state.room!!, state.events)}")

            // A discussion that reaches its limit of rounds can be given more.
            room.setContext("Testing Talaria", "", "everyone", null)
            room.await("everyone answers again") { it.context?.routing == "everyone" }
            val debate = "Debate whether tea or coffee is better. @alice argues for tea and @bob for coffee. " +
                "Address the other bot by @name with one new argument in one sentence. Do not use tools."
            room.send(debate)
            state = room.await("the counting has stopped", seconds = 240) { s ->
                val asked = s.events.lastOrNull { it.kind == "message.user" && it.payload.text("text") == debate }
                s.idle() && asked != null && s.events.any { it.seq > asked.seq && it.kind == "room.activity" &&
                    it.payload.text("discussion_event_id") == asked.eventId &&
                    it.payload.text("status") in setOf("bounded", "settled") }
            }
            val discussion = state.events.single { it.kind == "message.user" && it.payload.text("text") == debate }.eventId
            val limit = checkNotNull(buildRoomItems(state.room, state.events).filterIsInstance<RoomNotice>()
                .lastOrNull { it.kind == RoomNotice.Kind.LimitReached && it.discussion == discussion }) {
                "The debate did not reach its round limit"
            }
            val beforeContinue = state.events.last().seq
            room.continueDiscussion(discussion)
            state = room.await("the continued discussion finished", seconds = 240) { s ->
                val continued = s.events.lastOrNull { it.seq > beforeContinue && it.kind == "room.continued" &&
                    it.payload.text("discussion_event_id") == discussion }
                s.idle() && continued != null && s.events.any { it.seq > continued.seq && it.kind == "room.activity" &&
                    it.payload.text("discussion_event_id") == discussion &&
                    it.payload.text("status") in setOf("bounded", "settled") }
            }
            val resumed = state.events.filter { it.seq > beforeContinue && it.payload.text("discussion_event_id") == discussion }
            val activity = resumed.last { it.kind == "room.activity" }.payload
            val completed = resumed.filter { it.kind == "turn.settled" }
            val replies = resumed.count { it.kind == "message.member" }
            assertTrue("a bot completed a turn after the discussion continued", completed.isNotEmpty())
            assertFalse("the resumed discussion had no failed member turns",
                resumed.any { it.kind in setOf("turn.failed", "turn.cancelled", "member.unavailable") })
            if (replies == 0) {
                assertEquals("settled", activity.text("status"))
                assertEquals("silent_round", activity.text("reason_code"))
                assertTrue("each completed turn recorded a pass", completed.all { it.payload.flag("passed") })
            }
            val notices = buildRoomItems(state.room, state.events).filterIsInstance<RoomNotice>()
            val original = notices.single { it.key == limit.key }
            assertEquals("the original notice no longer offers more rounds", "", original.discussion)
            assertEquals("a new limit offers another round on the same discussion", activity.text("status") == "bounded",
                notices.any { it.key != limit.key && it.discussion == discussion })
            println("After more rounds: $replies new member messages, ${completed.count { it.payload.flag("passed") }} passes, activity ${activity.text("reason_code")}")
        } finally {
            running.cancelAndJoin()
            try {
                onSocket { it.call("groups.disband", kotlinx.serialization.json.buildJsonObject { put("room_id", kotlinx.serialization.json.JsonPrimitive(roomId)) }, timeoutMillis = 60_000) }
            } catch (_: Exception) {
            }
            assertTrue("the server was told", session.signOut())
        }
    }
}
