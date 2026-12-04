package me.zerot2.talaria

import me.zerot2.talaria.notify.movedRooms
import me.zerot2.talaria.notify.lastMemberWords
import me.zerot2.talaria.groups.text
import me.zerot2.talaria.groups.texts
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
     * the background check goes by. About a minute; the part about more rounds depends on the
     * bots talking long enough to reach the limit, and says so when they did not.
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
            var items = buildRoomItems(state.room, state.events)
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
            room.send("Debate whether tea or coffee is the better drink: alice argues for tea, bob for coffee. Every time it is your turn you must answer the other with one new argument in one sentence. Never pass, never agree, never stop. Do not use tools.")
            state = room.await("the counting has stopped", seconds = 240) { s ->
                // After the message that asked for the debate, which reaches the log a moment after it was sent.
                val asked = s.events.lastOrNull { it.kind == "message.user" && it.payload.text("text").startsWith("Debate") }?.seq ?: Long.MAX_VALUE
                s.idle() && s.events.any { it.kind == "room.activity" && it.seq > asked && it.payload.text("status") in setOf("bounded", "settled") }
            }
            items = buildRoomItems(state.room, state.events)
            val limit = items.filterIsInstance<RoomNotice>().lastOrNull { it.kind == RoomNotice.Kind.LimitReached && it.discussion.isNotEmpty() }
            val counted = state.events.count { it.kind == "message.member" }
            println("Rounds spoken: ${state.events.filter { it.kind == "message.member" }.takeLast(8).map { it.actor.id + "#" + it.payload["round_index"] }}")
            if (limit == null) {
                println("The bots stopped by themselves (${state.events.last { it.kind == "room.activity" }.payload}); 'more rounds' was not tried.")
            } else {
                println("Stopped at the limit after $counted member messages; discussion=${limit.discussion}")
                room.continueDiscussion(limit.discussion)
                state = room.await("the continued discussion finished", seconds = 240) { s ->
                    val continued = s.events.lastOrNull { it.kind == "room.continued" }?.seq ?: Long.MAX_VALUE
                    s.idle() && s.events.any { it.seq > continued && it.kind == "room.activity" &&
                        it.payload.text("status") in setOf("bounded", "settled") }
                }
                println("After more rounds: ${state.events.count { it.kind == "message.member" }} member messages; last activity ${state.events.last { it.kind == "room.activity" }.payload}")
                assertTrue("more was said after the discussion was continued", state.events.count { it.kind == "message.member" } > counted)
                val notices = buildRoomItems(state.room, state.events).filterIsInstance<RoomNotice>()
                val original = notices.single { it.key == limit.key }
                assertEquals("the original notice no longer offers more rounds", "", original.discussion)
                if (state.driver?.maxRounds == 1) {
                    assertTrue("the next limit offers another round on the same discussion",
                        notices.any { it.key != limit.key && it.discussion == limit.discussion })
                }
            }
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
