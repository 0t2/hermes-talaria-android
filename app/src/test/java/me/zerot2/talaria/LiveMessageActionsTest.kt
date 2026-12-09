package me.zerot2.talaria

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.zerot2.talaria.auth.AuthApi
import me.zerot2.talaria.auth.MemoryStore
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.auth.SignInFlow
import me.zerot2.talaria.chat.AgentItem
import me.zerot2.talaria.chat.ApprovalRequest
import me.zerot2.talaria.chat.AssistantItem
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.chat.ChatConnection
import me.zerot2.talaria.chat.Link
import me.zerot2.talaria.chat.LiveState
import me.zerot2.talaria.chat.Reaction
import me.zerot2.talaria.chat.asSeed
import me.zerot2.talaria.chat.branchSeeds
import me.zerot2.talaria.chat.buildTranscript
import me.zerot2.talaria.chat.storedRowId
import me.zerot2.talaria.gateway.RpcException
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.ServerAddress
import me.zerot2.talaria.net.newHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * What can be done with a message, and the cards of delegated agents, on a real Hermes: a
 * reaction put on, changed and taken off; a chat branched at an earlier reply; a task handed to
 * another agent that works on after the reply ended. Skipped unless TALARIA_LIVE_URL is set (see
 * LiveDashboardTest). About a minute and a half; the delegation depends on the model calling the tool.
 */
class LiveMessageActionsTest {
    private val url = System.getenv("TALARIA_LIVE_URL").orEmpty()

    private suspend fun ChatConnection.await(what: String, seconds: Long = 150, condition: (LiveState) -> Boolean): LiveState =
        try {
            withTimeout(seconds * 1000) { state.first(condition) }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            throw AssertionError("Timed out waiting until $what. State: ${state.value}", e)
        }

    private fun LiveState.idle() = link == Link.Ready && !live.running
    private fun LiveState.said(word: String) = live.items.filterIsInstance<AssistantItem>().any { it.text.contains(word, ignoreCase = true) }
    private fun LiveState.agents() = live.items.filterIsInstance<AgentItem>()

    @Test
    fun reactBranchAndDelegate() = runBlocking {
        assumeTrue("TALARIA_LIVE_URL is not set", url.isNotEmpty())
        val http = newHttpClient()
        val api = AuthApi(http)
        val session = Session(api, MemoryStore(), SignInFlow(api), Dispatchers.Unconfined)
        session.restore()
        session.signIn(ServerAddress.parse(url), System.getenv("HERMES_DASHBOARD_BASIC_AUTH_USERNAME").orEmpty(), System.getenv("HERMES_DASHBOARD_BASIC_AUTH_PASSWORD").orEmpty())
        val socketHttp = http.newBuilder().pingInterval(20, TimeUnit.SECONDS).build()
        val chats = ChatApi(DashboardApi(http, session))
        val chat = ChatConnection(session, socketHttp, storedId = null, reload = { true })
        val loops = ArrayList<Job>()
        loops += launch { chat.run() }
        chat.await("ready") { it.link == Link.Ready }
        var child: String? = null

        suspend fun turn(on: ChatConnection, word: String) {
            on.send("Reply with exactly: $word")
            on.await("the reply '$word' is over") { it.idle() && it.said(word) }
        }
        suspend fun storedReply(id: String, rowId: Long) =
            buildTranscript(chats.messages(id, offset = 0).messages).first { it.key == "m$rowId" } as AssistantItem

        try {
            turn(chat, "alpha")
            turn(chat, "bravo")
            turn(chat, "charlie")
            val parent = chat.storedId!!

            // 1. Reactions. The newest reply has no row id on this side: the server says which row it is.
            val first = chat.react(null, "assistant", "👍")
            val rowId = first.rowId!!
            assertEquals(listOf(Reaction("👍")), first.reactions)
            val stored = storedReply(parent, rowId)
            assertTrue("the newest reply is the one that was reacted to: ${stored.text}", stored.text.contains("charlie", ignoreCase = true))
            assertEquals("the stored row carries it", listOf(Reaction("👍")), stored.reactions)
            assertTrue("the same emoji again takes it off", chat.react(rowId, null, "👍").reactions.isEmpty())
            assertTrue(storedReply(parent, rowId).reactions.isEmpty())
            chat.react(rowId, null, "❤️")
            assertEquals("one reaction a message: another emoji replaces the first", listOf(Reaction("🎉")), chat.react(rowId, null, "🎉").reactions)
            assertTrue("no emoji clears it", chat.react(rowId, null, null).reactions.isEmpty())
            try {
                chat.react(999_999_999, null, "👍")
                fail("a row that does not exist took a reaction")
            } catch (e: RpcException) {
                println("A reaction to a row that does not exist: ${e.code} ${e.message}")
                // 4040 from a dashboard that runs the chats itself, 4001 `not_found` from a gateway.
                assertTrue("refused as not found: ${e.code} ${e.message}", e.code == 4040 || (e.code == 4001 && e.message.orEmpty().contains("not_found")))
            }

            // 2. Branch at the second reply: a new chat with the first two exchanges; this one unchanged.
            val rows = chats.messages(parent, offset = 0).messages
            val second = buildTranscript(rows).first { it is AssistantItem && it.text.contains("bravo", ignoreCase = true) }
            val through = storedRowId(second.key)!!
            val seeds = branchSeeds(rows, through)
            assertEquals(4, seeds.size)
            child = chat.branch(seeds, through)
            assertNotEquals(parent, child)
            assertEquals("this chat is still this chat", parent, chat.storedId)
            val childRows = chats.messages(child, offset = 0).messages
            assertEquals("the branch holds what it was given", seeds, childRows.mapNotNull { it.asSeed() })
            assertEquals("the parent was not touched", rows.size, chats.messages(parent, offset = 0).messages.size)
            val listed = chats.row(child)
            println("The branch as the chat list has it: title='${listed?.title}' source=${listed?.source} preview='${listed?.preview?.take(40)}'")
            turn(chat, "delta")

            val branch = ChatConnection(session, socketHttp, storedId = child, reload = { true })
            val branchLoop = launch { branch.run() }
            branch.await("the branch is attached") { it.link == Link.Ready }
            branch.send("Which word did I ask you to reply with in my last message before this one? Answer with just that word.")
            val answered = branch.await("the branch answered") { it.idle() && it.live.items.any { item -> item is AssistantItem && item.text.isNotBlank() } }
            val answer = answered.live.items.filterIsInstance<AssistantItem>().last().text.trim()
            println("The branch remembers: $answer")
            assertTrue("the branch ends at 'bravo' and never saw 'charlie': $answer", answer.contains("bravo", ignoreCase = true))
            branchLoop.cancelAndJoin()

            // 3. Delegation. The call returns at once and the reply ends; the agent works on.
            chat.send(
                "Use the delegate_task tool to hand this goal to a subagent: 'Use the terminal tool to run: sleep 15 && echo sub-ok ; " +
                    "then report what it printed.' After it finishes, tell me in one line what the subagent reported.",
            )
            var state = chat.await("an agent's card appears") { s -> s.agents().isNotEmpty() || s.live.pending.isNotEmpty() }
            (state.live.pending.firstOrNull() as? ApprovalRequest)?.let { chat.answer(it, "once") }
            state = chat.await("the reply that started the agent is over") { s -> s.idle() && s.agents().isNotEmpty() }
            println("When the first reply ended: ${state.agents().map { "${it.status} tools=${it.toolCount} last='${it.lastTool}' model=${it.model} goal='${it.goal.take(30)}'" }}")
            assertTrue("the agent is still at work after the reply ended", state.agents().any { !it.finished })

            // Leaving and coming back while it works: the card is there again, from the server's list.
            loops.removeAt(0).cancelAndJoin()
            val again = ChatConnection(session, socketHttp, storedId = parent, reload = { true })
            loops += launch { again.run() }
            state = again.await("the chat is attached again") { it.link == Link.Ready }
            println("After coming back: ${state.agents().map { "${it.key} ${it.status} tools=${it.toolCount} last='${it.lastTool}'" }}")
            assertTrue("the agent at work has its card again", state.agents().any { !it.finished })
            state = again.await("the agent is done and the main agent has reported") { s ->
                s.idle() && s.agents().all { it.finished } && s.said("sub-ok")
            }
            val card = state.agents().single()
            println("The finished card: status=${card.status} tools=${card.toolCount} seconds=${card.durationSeconds} summary='${card.summary.take(80)}'")
            assertEquals("completed", card.status)
            assertTrue(card.summary.isNotBlank())
            val kinds = chats.messages(parent, offset = 0).messages.takeLast(3).map { "${it.role}${it.displayKind?.let { kind -> "[$kind]" }.orEmpty()}" }
            println("Stored at the end: $kinds")
        } finally {
            loops.forEach { it.cancelAndJoin() }
            chat.storedId?.let { chats.delete(it) }
            child?.let { chats.delete(it) }
            assertTrue("the server was told", session.signOut())
        }
    }
}
