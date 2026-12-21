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

    @Test fun batchUsesTheWholeReportWindowAndOnlyTheChosenProfile() = runBlocking {
        val reads = java.util.concurrent.CopyOnWriteArrayList<String>()
        gateway.handler = { method, params ->
            when (method) {
                "profiles.list" -> roster
                "inbox.list" -> {
                    reads += "reports:" + params.profile() + ":" + params["limit"]
                    inbox("old")
                }
                "session.active_list" -> """{"sessions":[{"session_key":"pending","status":"waiting"}]}"""
                else -> "{}"
            }
        }
        server.api["/api/sessions"] = { url ->
            reads += "chats:" + url.queryParameter("profile")
            FakeDashboard.json(200, chats(chat("pending", "Needs input"), chat("done", "Ready")))
        }
        val reports = dash.collectInbox("default", "alice", reportsOnly = true)
        assertEquals(listOf("reports:alice:200"), reads)
        assertEquals("old", reports.single().target)
        val all = dash.collectInbox("default", null, reportsOnly = false)
        assertEquals(2, all.count { it.target == "old" })
        assertEquals(2, all.count { it.target == "done" })
        assertFalse(all.any { it.target == "pending" })
    }

    @Test
    fun openingAReplyClearsOnlyThatChatForItsOwner() = runBlocking {
        quietGateway()
        val patches = java.util.concurrent.CopyOnWriteArrayList<JsonObject>()
        server.api["/api/sessions"] = { url ->
            FakeDashboard.json(200, if (url.queryParameter("profile") == "alice")
                chats(chat("a-1", "Hers", unread = patches.isEmpty())) else chats(chat("c-1", "Mine")))
        }
        server.api["/api/sessions/a-1/mutation-snapshot"] = { FakeDashboard.json(200, """{"runtime_revision":4}""") }
        server.routes["/api/sessions/a-1"] = { request ->
            if (request.method == "PATCH") patches += kotlinx.serialization.json.Json.decodeFromString<JsonObject>(request.body.utf8())
            FakeDashboard.json(200, "{}")
        }
        val item = readAttention(dash).items.single { it.target == "a-1" }
        dash.readChatReply(item.target, item.profile)
        assertEquals("alice", patches.single().profile())
        assertEquals(kotlinx.serialization.json.JsonPrimitive(false), patches.single()["unread"])
        assertEquals(setOf("r-1", "c-1"), readAttention(dash).items.map { it.target }.toSet())
    }

    @Test
    fun toolProgressIsNotAReplyAndWaitingWinsOverUnreadAcrossProfiles() {
        server.api["/api/sessions"] = { url ->
            val id = if (url.queryParameter("profile") == "alice") "side" else "mine"
            FakeDashboard.json(200, chats(chat(id, "In progress")))
        }
        for (status in listOf("starting", "working", "streaming", "resuming", "waiting", "idle")) {
            quietGateway(active = """{"sessions":[{"id":"a","session_key":"mine","status":"$status","started_at":10},
                {"id":"b","session_key":"side","status":"$status","started_at":10}]}""")
            val items = read().items.filter { it.kind != NoteKind.Report }
            val expected = when (status) {
                "idle" -> listOf(NoteKind.Reply, NoteKind.Reply)
                "waiting" -> listOf(NoteKind.Request, NoteKind.Request)
                else -> emptyList()
            }
            assertEquals(status, expected, items.map { it.kind })
        }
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
        assertEquals(setOf(null, "alice"), gateway.calls("session.active_list").map { it.profile() }.toSet())
    }

    @Test
    fun selectedBotReportsKeepTheirOwnerAndExactRunWhenTheDashboardHasItsOwnInbox() = runBlocking {
        dash.session.setProfile("alice")
        server.api["/api/sessions"] = { FakeDashboard.json(200, chats()) }
        gateway.handler = { method, params ->
            when (method) {
                "profiles.list" -> roster
                "inbox.list" -> if (params.profile() == "alice") inbox("new-run", "earlier-run") else inbox("host-run")
                "session.transcript" -> """{"rows":[{"role":"assistant","text":"Earlier result"}]}"""
                else -> "{}"
            }
        }
        val waiting = readAttention(dash)
        assertEquals(3, waiting.items.size)
        val row = waiting.items.single { it.target == "earlier-run" }
        assertEquals("Alice", row.owner)
        dash.session.setProfile("default")
        val route = me.zerot2.talaria.ui.notifications.attentionRoute(row.kind, row.profile, row.target, row.title, false)
        assertEquals(me.zerot2.talaria.ui.InboxRoute("alice", "earlier-run"), route)
        val inbox = me.zerot2.talaria.management.ScheduledInbox(dash.session, dash.socketHttp, row.profile)
        val page = inbox.list(200)
        assertEquals("earlier-run", page.rows(row.target).single().sessionId)
        assertTrue(page.rows("missing").isEmpty())
        assertEquals("Earlier result", inbox.report(row.target) { error("Expected the native transcript") })
        inbox.mark(row.target, true)
        for (method in listOf("session.transcript", "inbox.read")) {
            val call = gateway.calls(method).single()
            assertEquals("alice", call.profile())
            assertEquals("earlier-run", call["session_id"]?.jsonPrimitive?.content)
        }
    }

    @Test
    fun readingOneRunDoesNotSilenceANewRunOfTheSameJob() = runBlocking {
        val service = me.zerot2.talaria.management.ScheduledInbox(dash.session, dash.socketHttp, "alice")
        var runs = inbox("first", "previous")
        gateway.handler = { _, _ -> runs }
        val scope = dash.session.dataScope("alice")
        dash.reports.sawInbox(scope, "alice", "Alice", service.list(200), "first")
        runs = inbox("new", "first", "previous")
        val page = service.list(200)
        dash.reports.sawInbox(scope, "alice", "Alice", page, "first")
        val news = newReports(dash.reports.marks(scope), page.items).first
        assertEquals(listOf("new"), news.map { it.sessionId })
        assertEquals(3, dash.reports.unread.value!!.single().count)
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
        assertEquals(listOf("r-1"), result.items.filter { it.kind == NoteKind.Report }.map { it.target })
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
