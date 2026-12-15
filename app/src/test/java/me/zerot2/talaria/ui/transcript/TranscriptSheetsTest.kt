package me.zerot2.talaria.ui.transcript

import androidx.lifecycle.viewModelScope
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.zerot2.talaria.TestViewModels
import me.zerot2.talaria.auth.FakeDashboard.Companion.json
import me.zerot2.talaria.auth.SignedInFixture
import me.zerot2.talaria.chat.AssistantItem
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.chat.ContextUsage
import me.zerot2.talaria.chat.FakeGateway
import me.zerot2.talaria.chat.FakeRpcError
import me.zerot2.talaria.chat.Link
import me.zerot2.talaria.chat.SettingsApi
import me.zerot2.talaria.chat.string
import me.zerot2.talaria.gateway.RpcException
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.newHttpClient
import okhttp3.Call
import okhttp3.EventListener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class TranscriptSheetsTest {
    private val fixture = SignedInFixture()
    private val server = fixture.dashboard
    private val gateway = FakeGateway()
    private val models = TestViewModels()
    private val row = "/api/sessions/K"
    private val messages = "$row/messages"

    @Before fun setUp() {
        models.setUp()
        server.gateway = gateway
        server.api[messages] = { json(200, """{"session_id":"K","messages":[{"id":7,"role":"user","content":"Hello"}]}""") }
        server.api[row] = { json(200, """{"id":"K","actual_cost_usd":0.25}""") }
    }

    @After fun tearDown() {
        try { models.tearDown() } finally { server.close() }
    }

    private fun onMain(action: () -> Unit) = runBlocking(Dispatchers.Main) { action() }

    private fun TranscriptViewModel.await(condition: TranscriptState.() -> Boolean): TranscriptState =
        runBlocking(Dispatchers.Main) {
            withTimeout(5_000) {
                while (!state.condition()) delay(10)
                state
            }
        }

    private fun chat(api: DashboardApi = fixture.api, profile: String? = null, usage: () -> String = { "{}" }): TranscriptViewModel {
        gateway.handler = { method, _ -> when (method) {
            "session.resume" -> """{"session_id":"K","stored_session_id":"K","running":false}"""
            "session.usage" -> usage()
            else -> "{}"
        } }
        val model = models.track(TranscriptViewModel(ChatApi(api) { profile }, SettingsApi(api) { profile },
            fixture.session, newHttpClient(), "K", "A chat", profile = profile))
        onMain { model.setActive(true) }
        model.await { link == Link.Ready }
        return model
    }

    @Test fun anEventDuringAUsageReadBeatsTheOlderRpcAnswerButStillGetsTheCost() {
        gateway.deferUsage = true
        val chat = chat()
        onMain { chat.openUsage() }
        val answer = gateway.awaitUsageRequest()
        gateway.event("session.usage", "K", """{"usage":{"calls":6,"context_used":70,"context_max":100}}""")
        chat.await { usage?.calls == 6L }
        answer("""{"calls":4,"context_used":30,"context_max":100}""")
        val shown = chat.await { usageSheet?.loading == false }
        assertEquals(6L, shown.usage?.calls)
        assertEquals(ContextUsage(70, 100, 70, false), shown.lastContextUsage)
        assertEquals(0.25, shown.usageSheet?.stored?.actualCostUsd)
    }

    @Test fun anEarlierUsageReplyArrivingAfterReopenCannotReplaceTheNewerOne() {
        gateway.deferUsage = true
        val chat = chat()
        onMain { chat.openUsage() }
        val old = gateway.awaitUsageRequest()
        onMain {
            chat.closeUsage()
            assertNull(chat.state.usageSheet)
            chat.openUsage()
        }
        val current = gateway.awaitUsageRequest()
        current("""{"calls":9}""")
        assertEquals(9L, chat.await { usageSheet?.loading == false }.usage?.calls)
        old("""{"calls":2}""")
        // The title follows the late reply on the same socket.
        gateway.event("session.title", "K", """{"title":"Renamed"}""")
        val shown = chat.await { title == "Renamed" }
        assertEquals(9L, shown.usage?.calls)
        assertEquals(1, server.count(row))
        assertEquals(0.25, shown.usageSheet?.stored?.actualCostUsd)
    }

    @Test fun closingUsageDropsALateReplyWithoutStoppingLiveCounters() {
        gateway.deferUsage = true
        val chat = chat()
        gateway.event("session.usage", "K", """{"usage":{"calls":3}}""")
        chat.await { usage?.calls == 3L }
        onMain { chat.openUsage() }
        val late = gateway.awaitUsageRequest()
        onMain { chat.closeUsage() }
        late("""{"calls":1}""")
        gateway.event("session.title", "K", """{"title":"After dismissal"}""")
        val closed = chat.await { title == "After dismissal" }
        assertNull(closed.usageSheet)
        assertEquals(3L, closed.usage?.calls)
        assertEquals(0, server.count(row))
        gateway.event("session.usage", "K", """{"usage":{"calls":4}}""")
        assertNull(chat.await { usage?.calls == 4L }.usageSheet)
    }

    @Test fun aUsageRpcFailureKeepsStoredCostAndReopeningClearsTheError() {
        var first = true
        val chat = chat {
            if (first) {
                first = false
                throw FakeRpcError(-32000, "Unavailable")
            }
            """{"calls":3}"""
        }
        onMain { chat.openUsage() }
        val failed = chat.await { usageSheet?.loading == false }.usageSheet!!
        assertEquals(-32000, (failed.error as RpcException).code)
        assertEquals(0.25, failed.stored?.actualCostUsd)

        server.api[row] = { json(404, "{}") }
        onMain { chat.closeUsage(); chat.openUsage() }
        val fresh = chat.await { usageSheet?.loading == false }
        assertNull(fresh.usageSheet?.error)
        assertNull(fresh.usageSheet?.stored)
        assertEquals(3L, fresh.usage?.calls)
    }

    @Test fun aBotOnTheSessionAuthorityReadsItsOwnCostAndUsesEventCounters() {
        gateway.readyPayload = """{"session_authority":true}"""
        val chat = chat(profile = "alice")
        gateway.event("session.usage", "K", """{"usage":{"calls":3,"input":87}}""")
        chat.await { usage?.calls == 3L }
        onMain { chat.openUsage() }
        val shown = chat.await { usageSheet?.loading == false }
        assertEquals(87L, shown.usage?.input)
        assertEquals(0.25, shown.usageSheet?.stored?.actualCostUsd)
        assertTrue(gateway.calls("session.usage").isEmpty())
        assertEquals("alice", gateway.calls("session.resume").single().string("profile"))
        assertEquals("alice", server.seen.single { it.path == row }.url.queryParameter("profile"))
    }

    @Test fun switchingBotsDuringACostReadKeepsIdenticalChatIdsSeparate() {
        gateway.readyPayload = """{"session_authority":true}"""
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.api[messages] = { url ->
            val bot = url.queryParameter("profile")
            json(200, """{"session_id":"K","messages":[{"id":7,"role":"assistant","content":"$bot"}]}""")
        }
        server.api[row] = { url ->
            val alice = url.queryParameter("profile") == "alice"
            if (alice) {
                started.countDown()
                check(release.await(10, TimeUnit.SECONDS))
            }
            json(200, """{"id":"K","actual_cost_usd":${if (alice) 0.25 else 0.5}}""")
        }
        val alice = chat(profile = "alice")
        onMain { alice.openUsage() }
        val bob = try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            onMain { alice.setActive(false) }
            chat(profile = "bob").also { bot ->
                onMain { bot.openUsage() }
                assertEquals(0.5, bot.await { usageSheet?.loading == false }.usageSheet?.stored?.actualCostUsd)
            }
        } finally { release.countDown() }
        val previous = alice.await { usageSheet?.loading == false }
        assertEquals(0.25, previous.usageSheet?.stored?.actualCostUsd)
        assertEquals("alice", (previous.items.single() as AssistantItem).text)
        assertEquals("bob", (bob.state.items.single() as AssistantItem).text)
        assertEquals(0.5, bob.state.usageSheet?.stored?.actualCostUsd)
        assertEquals(listOf("alice", "bob"), gateway.calls("session.resume").map { it.string("profile") })
    }

    @Test fun reconnectRestoresTheStoredReactionAndRemovesAWithdrawnRow() {
        val first = """{"id":7,"role":"user","content":"Question"},{"id":8,"role":"assistant","content":"Answer"}"""
        server.api[messages] = { json(200, """{"messages":[$first,{"id":9,"role":"assistant","content":"Withdrawn"}]}""") }
        val chat = chat()
        gateway.event("message.reaction", "K", """{"row_id":8,"role":"assistant","reactions":[{"emoji":"👍","author":"user"}]}""")
        chat.await { (items[1] as AssistantItem).reactions.isNotEmpty() }
        server.api[messages] = { json(200, """{"messages":[$first,{"id":10,"role":"assistant","content":"New reply"}]}""") }
        gateway.drop()
        chat.await { link is Link.Offline || gateway.connections.get() >= 2 }
        onMain { chat.retryNow() }
        val resumed = chat.await { link == Link.Ready && gateway.connections.get() >= 2 }
        assertEquals(listOf("m7", "m8", "m10"), resumed.items.map { it.key })
        assertTrue((resumed.items[1] as AssistantItem).reactions.isEmpty())
        assertEquals(2, server.count(messages))
    }

    @Test fun cancellingTheScreenScopeReleasesTheSocketAndBothPanelReads() {
        val cancelled = ConcurrentHashMap.newKeySet<String>()
        val http = newHttpClient().newBuilder().eventListener(object : EventListener() {
            override fun canceled(call: Call) { cancelled += call.request().url.encodedPath }
        }).build()
        val chat = chat(DashboardApi(http, fixture.session))
        val started = CountDownLatch(2)
        val release = CountDownLatch(1)
        for (path in listOf(row, messages)) server.api[path] = {
            started.countDown()
            check(release.await(10, TimeUnit.SECONDS))
            json(200, """{"id":"K","messages":[]}""")
        }
        try {
            onMain { chat.openUsage(); chat.openArtifacts() }
            assertTrue(started.await(5, TimeUnit.SECONDS))
            runBlocking { withTimeout(5_000) { chat.viewModelScope.coroutineContext.job.cancelAndJoin() } }
            chat.await { gateway.openConnections == 0 }
            assertEquals(setOf(row, messages), cancelled)
        } finally { release.countDown() }
    }

    private fun cancelDuringRead(
        path: String, open: (TranscriptViewModel) -> Unit, close: (TranscriptViewModel) -> Unit,
    ): TranscriptState {
        val cancelled = CountDownLatch(1)
        val http = newHttpClient().newBuilder().eventListener(object : EventListener() {
            override fun canceled(call: Call) {
                if (call.request().url.encodedPath == path) cancelled.countDown()
            }
        }).build()
        val chat = chat(DashboardApi(http, fixture.session))
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        server.api[path] = {
            started.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            json(200, """{"id":"K","messages":[]}""")
        }
        onMain { open(chat) }
        try {
            assertTrue(started.await(5, TimeUnit.SECONDS))
            onMain { close(chat) }
            assertTrue(cancelled.await(5, TimeUnit.SECONDS))
            return chat.state
        } finally { release.countDown() }
    }

    @Test fun closingUsageCancelsTheCostRequestAlreadyInFlight() {
        val closed = cancelDuringRead(row, TranscriptViewModel::openUsage, TranscriptViewModel::closeUsage)
        assertNull(closed.usageSheet)
        assertEquals(Link.Ready, closed.link)
    }

    @Test fun showingAMessageClosesFilesAndCancelsThePendingHttpRequest() {
        val closed = cancelDuringRead(messages, TranscriptViewModel::openArtifacts) { it.reveal(7) }
        assertEquals(7L, closed.reveal)
        assertNull(closed.artifacts)
    }

    @Test fun retryAfterAnOlderPageFailsStartsAtTheNewestPageAgain() {
        val chat = chat()
        val before = server.seen.size
        val page = (1..ChatApi.MESSAGE_PAGE_SIZE).joinToString(",") {
            """{"id":$it,"role":"assistant","content":"https://example.com/old"}"""
        }
        server.api[messages] = { url ->
            if (url.queryParameter("offset") == "0") json(200, """{"messages":[$page]}""")
            else json(503, """{"detail":"Try again"}""")
        }
        onMain { chat.openArtifacts() }
        val failed = chat.await { artifacts?.loading == false }
        assertTrue(failed.artifacts?.error != null)

        server.api[messages] = { json(200, """{"messages":[{"id":200,"role":"assistant","content":"https://example.com/new"}]}""") }
        onMain { chat.openArtifacts() }
        val retried = chat.await { artifacts?.loading == false }
        assertNull(retried.artifacts?.error)
        assertEquals("https://example.com/new", retried.artifacts?.items?.single()?.target)
        assertEquals(failed.items, retried.items)
        assertEquals(listOf("0", ChatApi.MESSAGE_PAGE_SIZE.toString(), "0"),
            server.seen.drop(before).filter { it.path == messages }.map { it.url.queryParameter("offset") })
    }
}
