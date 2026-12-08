package me.zerot2.talaria

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import me.zerot2.talaria.auth.AuthApi
import me.zerot2.talaria.auth.MemoryStore
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.auth.SignInFlow
import me.zerot2.talaria.chat.AssistantItem
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.chat.ChatConnection
import me.zerot2.talaria.chat.Link
import me.zerot2.talaria.chat.LiveState
import me.zerot2.talaria.chat.NoticeItem
import me.zerot2.talaria.chat.ToolItem
import me.zerot2.talaria.chat.UserItem
import me.zerot2.talaria.chat.buildTranscript
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.ServerAddress
import me.zerot2.talaria.net.newHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The Hermes server is restarted in the middle of a reply. Skipped unless TALARIA_LIVE_URL is set
 * and TALARIA_LIVE_CONTAINER names the Docker container to restart:
 *
 *     set -a; . .dev/test-login.env; set +a
 *     TALARIA_LIVE_URL=http://127.0.0.1:9119 TALARIA_LIVE_CONTAINER=hermes-android-dev \
 *         ./gradlew :app:testDebugUnitTest --tests '*LiveRestartTest' --rerun
 */
class LiveRestartTest {
    private val url = System.getenv("TALARIA_LIVE_URL").orEmpty()
    private val container = System.getenv("TALARIA_LIVE_CONTAINER").orEmpty()

    private suspend fun ChatConnection.await(what: String, seconds: Long = 120, condition: (LiveState) -> Boolean): LiveState =
        try {
            withTimeout(seconds * 1000) { state.first(condition) }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            throw AssertionError("Timed out waiting until $what. State: ${state.value}", e)
        }

    private fun docker(vararg arguments: String) {
        val exit = ProcessBuilder("docker", *arguments).redirectErrorStream(true).start().waitFor()
        assertEquals("docker ${arguments.joinToString(" ")}", 0, exit)
    }

    private fun describe(items: List<me.zerot2.talaria.chat.TranscriptItem>) = items.map { item ->
        item::class.simpleName + when (item) {
            is AssistantItem -> "(${item.text.length} chars${if (item.failed) ", failed" else ""})"
            is NoticeItem -> "(${item.kind})"
            is UserItem -> "(${item.text.take(24)})"
            else -> ""
        }
    }

    @Test
    fun aReplyCutShortByAServerRestartIsPickedUpAgain() = runBlocking {
        assumeTrue("TALARIA_LIVE_URL and TALARIA_LIVE_CONTAINER are not both set", url.isNotEmpty() && container.isNotEmpty())
        val http = newHttpClient()
        val api = AuthApi(http)
        val session = Session(api, MemoryStore(), SignInFlow(api), Dispatchers.Unconfined)
        session.restore()
        session.signIn(ServerAddress.parse(url), System.getenv("HERMES_DASHBOARD_BASIC_AUTH_USERNAME").orEmpty(), System.getenv("HERMES_DASHBOARD_BASIC_AUTH_PASSWORD").orEmpty())
        val socketHttp = http.newBuilder().pingInterval(20, TimeUnit.SECONDS).build()
        val chats = ChatApi(DashboardApi(http, session))

        val reloads = ArrayList<String>()
        // Retries every second, so the test does not wait out the app's longer pauses.
        val chat = ChatConnection(session, socketHttp, storedId = null, reload = { reloads += it; true }, retryDelaysMillis = listOf(1_000))
        val running = launch { chat.run() }
        chat.await("the socket is ready") { it.link == Link.Ready }

        suspend fun startEssay(marker: String, topic: String) {
            chat.send("Use your terminal tool to run exactly: echo $marker  Then, without more tools, write a 600-word essay about $topic.")
            chat.await("the essay after the tool call has started") { s ->
                s.live.items.any { it is ToolItem && !it.running && it.summary.contains(marker) } &&
                    (s.live.items.last() as? AssistantItem)?.text.orEmpty().length > 200
            }
        }

        // 1. An orderly restart: the server stops the reply and keeps what was written of it.
        startEssay("talaria-restart", "harbours")
        val stored = chat.storedId!!
        var started = System.currentTimeMillis()
        withContext(Dispatchers.IO) { docker("restart", container) }
        chat.await("the connection is noticed to be gone", seconds = 60) { it.link is Link.Offline }
        var state = chat.await("the app is connected to the restarted server", seconds = 120) { it.link == Link.Ready }
        println("Restart: reconnected after ${(System.currentTimeMillis() - started) / 1000}s, running=${state.live.running}, live=${describe(state.live.items)}, reloads=${reloads.size}")
        assertEquals("the stored transcript was read again", listOf(stored), reloads)
        var kept = buildTranscript(chats.messages(stored, offset = 0).messages)
        println("Restart: stored ${describe(kept)}")
        assertTrue("the prompt survived", kept.any { it is UserItem && it.text.contains("talaria-restart") })
        assertTrue("what was written of the reply was kept", (kept.last() as? AssistantItem)?.text.orEmpty().length > 100)
        chat.send("Reply with exactly: still here")
        chat.await("the reply after the restart is complete") { it.link == Link.Ready && !it.live.running && (it.live.items.lastOrNull() as? AssistantItem)?.text?.contains("still here") == true }

        // 2. A crash: the process is killed. The server takes the reply up again by itself when
        // the chat is attached to, and the app follows it.
        reloads.clear()
        startEssay("talaria-crash", "lighthouses")
        started = System.currentTimeMillis()
        withContext(Dispatchers.IO) {
            docker("kill", container)
            docker("start", container)
        }
        chat.await("the connection is noticed to be gone", seconds = 60) { it.link is Link.Offline }
        state = chat.await("the app is connected to the restarted server", seconds = 120) { it.link == Link.Ready }
        println("Crash: reconnected after ${(System.currentTimeMillis() - started) / 1000}s, running=${state.live.running}, live=${describe(state.live.items)}")
        kept = buildTranscript(chats.messages(stored, offset = 0).messages)
        println("Crash: stored right after ${describe(kept.takeLast(4))}")
        val continued = try {
            withTimeout(60_000) { chat.state.first { it.live.running } }
            true
        } catch (_: kotlinx.coroutines.TimeoutCancellationException) {
            false
        }
        println("Crash: the server continues the reply by itself: $continued; status='${chat.state.value.live.status}'")
        if (continued) {
            state = chat.await("the continued reply is over", seconds = 240) { it.link == Link.Ready && !it.live.running }
            println("Crash: live after the continuation ${describe(state.live.items)}")
        }
        kept = buildTranscript(chats.messages(stored, offset = 0).messages)
        println("Crash: stored in the end ${describe(kept.takeLast(6))}")
        chat.send("Reply with exactly: still here too")
        chat.await("the reply after the crash is complete") { it.link == Link.Ready && !it.live.running && (it.live.items.lastOrNull() as? AssistantItem)?.text?.contains("still here too") == true }

        running.cancelAndJoin()
        chats.delete(stored)
        assertTrue("the server was told", session.signOut())
    }
}
