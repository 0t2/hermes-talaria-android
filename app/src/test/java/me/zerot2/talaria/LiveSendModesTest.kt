package me.zerot2.talaria

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.zerot2.talaria.auth.AuthApi
import me.zerot2.talaria.auth.MemoryStore
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.auth.SignInFlow
import me.zerot2.talaria.chat.ApprovalRequest
import me.zerot2.talaria.chat.AssistantItem
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.chat.ChatConnection
import me.zerot2.talaria.chat.Link
import me.zerot2.talaria.chat.LiveState
import me.zerot2.talaria.chat.SendMode
import me.zerot2.talaria.chat.ToolItem
import me.zerot2.talaria.chat.UserItem
import me.zerot2.talaria.chat.UserTag
import me.zerot2.talaria.chat.buildTranscript
import me.zerot2.talaria.ui.transcript.StoredHistory
import me.zerot2.talaria.ui.transcript.layOver
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.ServerAddress
import me.zerot2.talaria.net.newHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Sending while a reply runs, on a real Hermes: queue, steer, redirect, and what Stop does to a
 * message that waits. Skipped unless TALARIA_LIVE_URL is set (see LiveDashboardTest). About two
 * minutes: it needs replies slow enough to send into, which a `sleep` in the terminal tool gives.
 */
class LiveSendModesTest {
    private val url = System.getenv("TALARIA_LIVE_URL").orEmpty()

    private suspend fun ChatConnection.await(what: String, seconds: Long = 150, condition: (LiveState) -> Boolean): LiveState =
        try {
            withTimeout(seconds * 1000) { state.first(condition) }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            throw AssertionError("Timed out waiting until $what. State: ${state.value}", e)
        }

    private fun LiveState.idle() = link == Link.Ready && !live.running
    private fun LiveState.user(text: String) = live.items.filterIsInstance<UserItem>().lastOrNull { it.text == text }

    @Test
    fun queueSteerRedirectAndStop() = runBlocking {
        assumeTrue("TALARIA_LIVE_URL is not set", url.isNotEmpty())
        val http = newHttpClient()
        val api = AuthApi(http)
        val session = Session(api, MemoryStore(), SignInFlow(api), Dispatchers.Unconfined)
        session.restore()
        session.signIn(ServerAddress.parse(url), System.getenv("HERMES_DASHBOARD_BASIC_AUTH_USERNAME").orEmpty(), System.getenv("HERMES_DASHBOARD_BASIC_AUTH_PASSWORD").orEmpty())
        val socketHttp = http.newBuilder().pingInterval(20, TimeUnit.SECONDS).build()
        val chats = ChatApi(DashboardApi(http, session))
        val chat = ChatConnection(session, socketHttp, storedId = null, reload = { true })
        val running = launch { chat.run() }
        chat.await("ready") { it.link == Link.Ready }

        /** Starts a reply that stays busy in a tool for [seconds], and waits until the tool runs. */
        suspend fun slowReply(seconds: Int, word: String) {
            chat.send("Use your terminal tool to run exactly: sleep $seconds && echo $word  Then reply with exactly: $word")
            val state = chat.await("the slow command runs (or asks first)") { s ->
                s.live.pending.isNotEmpty() || s.live.items.any { it is ToolItem && it.running }
            }
            (state.live.pending.firstOrNull() as? ApprovalRequest)?.let {
                chat.answer(it, "once")
                chat.await("the slow command runs") { s -> s.live.items.any { item -> item is ToolItem && item.running } }
            }
        }
        suspend fun storedTail(count: Int) = chats.messages(chat.storedId!!, offset = 0).messages.takeLast(count)
            .joinToString(" | ") { "${it.id}:${it.role}${it.displayKind?.let { kind -> "[$kind]" }.orEmpty()}:${(it.displayContent ?: it.content.toString()).replace("\n", " ").take(40)}" }

        try {
            if (chat.hasServerQueue) {
                slowReply(20, "queue-check")
                chat.send("Reply with exactly: withdraw-this", mode = SendMode.Queue)
                val first = chat.await("editable admission") { s ->
                    s.live.queueByKey.values.any { it.text.endsWith("withdraw-this") && it.editable }
                }.live.queueByKey.values.single { it.text.endsWith("withdraw-this") }
                chat.changeQueued(first, "Reply with exactly: withdraw-edited")
                val edited = chat.await("replacement admitted") { s ->
                    s.live.queueByKey.values.any { it.text.endsWith("withdraw-edited") }
                }.live.queueByKey.values.single { it.text.endsWith("withdraw-edited") }
                assertTrue(first.id != edited.id)
                chat.changeQueued(edited, null)
                assertTrue(chat.await("withdrawn during the same reply") { it.live.queueByKey.isEmpty() }.live.running)
                chat.await("the original reply completes") { s ->
                    s.idle() && s.live.items.filterIsInstance<AssistantItem>().any { it.text.contains("queue-check") }
                }
                assertTrue(!storedTail(8).contains("withdraw-"))

                slowReply(12, "promote-check")
                val extra = "Keep the original response unchanged."
                chat.send(extra, mode = SendMode.Queue)
                val queued = chat.await("steerable admission") { s ->
                    s.live.queueByKey.values.any { it.text == extra && it.steerable }
                }.live.queueByKey.values.single { it.text == extra }
                chat.steerQueued(queued)
                val promoted = chat.await("promoted admission") { it.live.queueByKey.isEmpty() && it.user(extra)?.tag == UserTag.Steered }
                assertTrue(promoted.live.running)
                assertEquals(1, promoted.live.items.filterIsInstance<UserItem>().count { it.text == extra })
                chat.await("promoted turn completes") { it.idle() }
            }

            // 1. Queue: answered after the running reply, in order.
            slowReply(10, "first-done")
            chat.send("Reply with exactly: second-done", mode = SendMode.Queue)
            assertEquals(UserTag.Queued, chat.state.value.user("Reply with exactly: second-done")!!.tag)
            println("Queued; stored while it waits: ${storedTail(3)}")
            var state = chat.await("both replies have arrived") { s ->
                s.idle() && s.live.items.filterIsInstance<AssistantItem>().any { it.text.contains("second-done") }
            }
            val said = state.live.items.filterIsInstance<AssistantItem>().map { it.text.trim() }.filter { it.isNotEmpty() }
            println("Replies in order: ${said.map { it.take(20) }}")
            assertTrue(said.indexOfFirst { it.contains("first-done") } in 0 until said.indexOfFirst { it.contains("second-done") })
            assertEquals("its turn came: an ordinary message now", UserTag.None, state.user("Reply with exactly: second-done")!!.tag)
            println("Stored afterwards: ${storedTail(5)}")

            // 2. Steer: the agent reads it while it works.
            slowReply(10, "steer-done")
            chat.steerWaiting("In your final reply, add the word BANANA at the very end.")
            val steered = chat.state.value.user("In your final reply, add the word BANANA at the very end.")!!.tag
            assertEquals(UserTag.Steered, steered)
            state = chat.await("the steered reply is over") { it.idle() }
            println("Steered reply: ${state.live.items.filterIsInstance<AssistantItem>().last().text.trim().take(80)}")
            println("Stored after the steer: ${storedTail(5)}")
            val history = StoredHistory(buildTranscript(chats.messages(chat.storedId!!, offset = 0).messages))
            val shown = layOver(history, state.live).filterIsInstance<UserItem>()
            assertEquals(1, shown.count { it.text.contains("sleep 10 && echo steer-done") })
            assertEquals(UserTag.Steered, shown.single { it.text.contains("BANANA") }.tag)

            // 3. Redirect: the model drops what it is writing.
            chat.send("Without using any tools, write a 500-word essay about rivers.")
            chat.await("the essay is being written") { s -> (s.live.items.lastOrNull() as? AssistantItem)?.text.orEmpty().length > 150 }
            chat.send("Forget the essay. Reply with exactly: redirected-ok", mode = SendMode.Redirect)
            val redirected = chat.state.value.user("Forget the essay. Reply with exactly: redirected-ok")!!.tag
            println("Redirect was taken as: $redirected")
            state = chat.await("the redirected reply is over") { it.idle() }
            println("After the redirect: ${state.live.items.filterIsInstance<AssistantItem>().last().text.trim().takeLast(60)}")
            println("Stored after the redirect: ${storedTail(4)}")

            // 4. Stop with a queued message: Stop ends only the reply. A server that keeps the queue
            // itself answers the queued message next; the legacy dashboard drops it (Hermes's own doing).
            slowReply(20, "never-finished")
            val queued = "Reply with exactly: queued-after-stop"
            chat.send(queued, mode = SendMode.Queue)
            chat.interrupt()
            if (chat.hasServerQueue) {
                var sawHeld = false
                chat.await("the queued message is answered without being let go by hand") {
                    if (it.live.queueHeld) sawHeld = true
                    it.idle() && it.live.items.filterIsInstance<AssistantItem>().lastOrNull()?.text?.contains("queued-after-stop") == true
                }
                assertTrue("the queue was never held", !sawHeld && !chat.state.value.live.queueHeld)
            } else {
                state = chat.await("the stopped reply is over") { it.idle() }
                assertEquals(UserTag.Dropped, state.user(queued)!!.tag)
                delay(8_000)
                assertTrue("nothing started after the queue was dropped", chat.state.value.idle())
            }
            println("Stored after Stop with a message waiting: ${storedTail(4)}")
        } finally {
            running.cancelAndJoin()
            chat.storedId?.let { chats.delete(it) }
            assertTrue("the server was told", session.signOut())
        }
    }
}
