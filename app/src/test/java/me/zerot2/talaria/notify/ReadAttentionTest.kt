package me.zerot2.talaria.notify

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.auth.FakeDashboard
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.MemoryStore
import me.zerot2.talaria.auth.Saved
import me.zerot2.talaria.chat.FakeGateway
import me.zerot2.talaria.chat.FakeRpcError
import me.zerot2.talaria.net.newHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** What waits for the user, read from a dashboard and a gateway that answer as Hermes does, or fail as it can. */
class ReadAttentionTest {
    private val server = FakeDashboard()
    private val gateway = FakeGateway().also { server.gateway = it }
    private val folder: File = Files.createTempDirectory("attention").toFile()
    private val dash = Dashboard(Saved(id = "d-1", address = server.address.value), MemoryStore(), newHttpClient(), File(folder, "cache"), File(folder, "sends")).also {
        runBlocking {
            it.session.restore()
            it.session.signIn(server.address, server.username, server.password)
        }
    }

    private val roster = """{"profiles":[{"name":"default","display_name":"Hermes"},{"name":"alice","display_name":"Alice"}]}"""
    private val damaged = """{"sessions":[],"total":0,"storage":{"default":"corrupt"}}"""

    private fun chat(id: String, title: String, unread: Boolean = true) =
        """{"id":"$id","title":"$title","started_at":10,"last_active":20,"message_count":2,"preview":"Done","unread":$unread}"""

    private fun chats(vararg rows: String) = """{"sessions":[${rows.joinToString(",")}],"total":${rows.size},"storage":{}}"""

    private fun inbox(vararg ids: String) =
        """{"items":[${ids.joinToString(",") { """{"session_id":"$it","job_id":"j","job_name":"Brief","delivered_at":30,"preview":"Done","running":false,"unread":true}""" }}],"unread_count":${ids.size}}"""

    private fun JsonObject.profile() = this["profile"]?.jsonPrimitive?.contentOrNull

    /** A gateway with a roster, a report for the profile in use, and no chat at work. */
    private fun quietGateway(active: String = """{"sessions":[]}""") {
        gateway.handler = { method, params ->
            when (method) {
                "profiles.list" -> roster
                "inbox.list" -> if (params.profile() == "alice") inbox() else inbox("r-1")
                "session.active_list" -> active
                "approval.pending" -> """{"approvals":[{"request_id":"approve-1"}]}"""
                else -> "{}"
            }
        }
    }

    private fun read() = runBlocking { readAttention(dash) }

    @After
    fun release() {
        server.close()
        folder.deleteRecursively()
    }

    @Test
    fun reportsAndUnreadChatsOfEveryBotShownAreRead() {
        quietGateway()
        server.api["/api/sessions"] = { url ->
            FakeDashboard.json(200, if (url.queryParameter("profile") == "alice") chats(chat("a-1", "Hers")) else chats(chat("c-1", "Mine"), chat("c-2", "Read", unread = false)))
        }
        val read = read()
        assertFalse(read.partial)
        assertEquals(setOf("r-1", "c-1", "a-1"), read.items.map { it.target }.toSet())
        assertEquals(NoteKind.Report, read.items.first().kind)
        assertEquals("alice", read.items.single { it.target == "a-1" }.profile)
        assertEquals(1, gateway.connections.get())
        assertEquals(setOf(null, "default", "alice"), gateway.calls("session.active_list").map { it.profile() }.toSet())
    }

    @Test
    fun theShelfUsesTheListSocketAndCountsTheSelectedChatsAndInbox() {
        quietGateway(active = """{"sessions":[{"id":"runtime","session_key":"wait-1","status":"waiting","started_at":10}]}""")
        server.api["/api/sessions"] = { url ->
            assertFalse(url.queryParameter("exclude_sources").orEmpty().split(",").contains("gui"))
            FakeDashboard.json(200, if (url.queryParameter("profile") == "alice") chats()
                else chats(chat("c-1", "Mine"), chat("wait-1", "Waiting", unread = false)))
        }
        val result = runBlocking {
            val socket = dash.session.withTicket { url, ticket ->
                me.zerot2.talaria.gateway.GatewaySocket.open(dash.socketHttp, url, ticket)
            }
            try {
                readAttention(dash, changeSocket = socket).also {
                    socket.call("session.active_list")
                }
            } finally {
                socket.close()
            }
        }
        assertEquals(listOf(NoteKind.Request to "wait-1", NoteKind.Report to "r-1", NoteKind.Reply to "c-1"),
            result.items.map { it.kind to it.target })
        assertEquals(listOf("r-1"), result.beyondChatList().map { it.target })
        assertEquals(1, gateway.connections.get())
    }

    @Test
    fun aDamagedChatStoreLeavesTheReportsAndSaysThatSomethingIsMissing() {
        quietGateway()
        server.api["/api/sessions"] = { FakeDashboard.json(200, damaged) }
        val read = read()
        assertTrue(read.partial)
        assertEquals(listOf("r-1"), read.items.map { it.target })
    }

    @Test
    fun anotherBotsDamagedChatStoreLeavesTheRest() {
        quietGateway()
        server.api["/api/sessions"] = { url ->
            FakeDashboard.json(200, if (url.queryParameter("profile") == "alice") damaged else chats(chat("c-1", "Mine")))
        }
        val read = read()
        assertTrue(read.partial)
        assertEquals(listOf("r-1", "c-1"), read.items.map { it.target })
    }

    @Test
    fun aListOfLiveChatsThatIsNotWhatHermesSendsLeavesTheChatsByTheirUnreadMark() {
        // An entry without the fields every entry has.
        quietGateway(active = """{"sessions":[{"id":"x"}]}""")
        server.api["/api/sessions"] = { url ->
            FakeDashboard.json(200, if (url.queryParameter("profile") == "alice") chats() else chats(chat("c-1", "Mine")))
        }
        val read = read()
        assertTrue(read.partial)
        assertEquals(listOf("r-1", "c-1"), read.items.map { it.target })
    }

    @Test
    fun aDamagedChatStoreAndAGatewayThatRefusesAreAFailureToShowNotOneThatEndsTheApp() {
        gateway.handler = { _, _ -> throw FakeRpcError(-32000, "store unavailable") }
        server.api["/api/sessions"] = { FakeDashboard.json(200, damaged) }
        try {
            read()
            fail("Expected the read to fail: nothing could be read")
        } catch (e: Exception) {
            assertTrue("one of the failures the screen shows, not ${e::class.simpleName}", isAttentionFailure(e))
        }
    }

    @Test
    fun aServerThatCannotBeReachedIsAFailureToShow() {
        server.close()
        try {
            read()
            fail("Expected the read to fail")
        } catch (e: HermesException) {
            assertTrue(isAttentionFailure(e))
        }
    }
}
