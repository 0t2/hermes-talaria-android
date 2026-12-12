package me.zerot2.talaria

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.zerot2.talaria.auth.AuthApi
import me.zerot2.talaria.auth.MemoryStore
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.auth.SignInFlow
import me.zerot2.talaria.chat.ApprovalRequest
import me.zerot2.talaria.chat.AssistantItem
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.chat.ChatConnection
import me.zerot2.talaria.chat.ClarifyRequest
import me.zerot2.talaria.chat.Link
import me.zerot2.talaria.chat.MediaApi
import me.zerot2.talaria.chat.OutgoingFile
import me.zerot2.talaria.chat.OutgoingImage
import me.zerot2.talaria.chat.SecretRequest
import me.zerot2.talaria.chat.LiveState
import me.zerot2.talaria.chat.NoticeItem
import me.zerot2.talaria.chat.ToolItem
import me.zerot2.talaria.chat.UserItem
import me.zerot2.talaria.chat.buildTranscript
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.ServerAddress
import me.zerot2.talaria.net.fetch
import me.zerot2.talaria.net.newHttpClient
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Real conversations with a real Hermes dashboard, normally the test container of
 * docs/dev-environment.md with `approvals.mode: manual`. Skipped unless TALARIA_LIVE_URL is set
 * (see LiveDashboardTest for the command). It spends a few thousand model tokens.
 */
class LiveChatTest {
    private val url = System.getenv("TALARIA_LIVE_URL").orEmpty()
    private val username = System.getenv("HERMES_DASHBOARD_BASIC_AUTH_USERNAME").orEmpty()
    private val password = System.getenv("HERMES_DASHBOARD_BASIC_AUTH_PASSWORD").orEmpty()

    private suspend fun ChatConnection.await(what: String, seconds: Long = 120, condition: (LiveState) -> Boolean): LiveState =
        try {
            withTimeout(seconds * 1000) { state.first(condition) }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            val current = state.value
            throw AssertionError(
                "Timed out waiting until $what. Link=${current.link::class.simpleName} " +
                    "running=${current.live.running} items=${current.live.items.size} pending=${current.live.pending.size}",
                e,
            )
        }

    private fun LiveState.idle() = link == Link.Ready && !live.running

    private fun newReplyAfter(count: Int): (LiveState) -> Boolean = { state ->
        state.idle() && state.live.items.size > count && state.live.items.lastOrNull() is AssistantItem
    }

    private fun requestOrReplyAfter(count: Int, secretOnly: Boolean = false): (LiveState) -> Boolean = { state ->
        state.live.pending.any { !secretOnly || it is SecretRequest } || newReplyAfter(count)(state)
    }

    private fun assertStoredUserWordsMatch(live: List<me.zerot2.talaria.chat.TranscriptItem>, stored: List<me.zerot2.talaria.chat.TranscriptItem>, authority: Boolean) {
        val liveWords = live.filterIsInstance<UserItem>().map { item ->
            // A 1.0 authority fills an image-only prompt with these words when it persists the row.
            if (authority && item.text.isBlank() && item.images.isNotEmpty()) "What do you see in this image?" else item.text
        }
        assertEquals(liveWords, stored.filterIsInstance<UserItem>().map { it.text })
    }

    private fun assertReloadedCurrentChat(chat: ChatConnection, reloads: List<String>) {
        assertTrue("the stored transcript was read again", reloads.isNotEmpty())
        assertEquals("the last read follows any stored-id rotation", chat.storedId, reloads.last())
    }

    private fun caughtUpText(state: LiveState): String? {
        if (!state.live.coversOpenTurn) return null
        assertEquals("echo talaria-reconnect", state.live.items.filterIsInstance<ToolItem>().single().summary)
        val text = (state.live.items.last() as AssistantItem).text
        assertFalse("the text has its beginning", text.startsWith("…"))
        assertTrue(text.length > 40)
        return text
    }

    private suspend fun attachedTextFileRoundTrip(chat: ChatConnection, chats: ChatApi, stored: String, picture: ByteArray): LiveState {
        // A picture alone, without words.
        try {
            val beforePictureOnly = chat.state.value.live.items.size
            chat.send("", listOf(OutgoingImage("red2.png", picture)))
            chat.await("the picture-only turn is complete", condition = newReplyAfter(beforePictureOnly))
            println("A picture without text is accepted")
        } catch (e: me.zerot2.talaria.gateway.RpcException) {
            println("A picture without text is refused: ${e.code} ${e.message}")
        }

        val question = "What is the secret word in the attached file? Reply with the word only."
        val fileName = "talaria notes ${System.currentTimeMillis()}.txt"
        val beforeFile = chat.state.value.live.items.size
        chat.send(question, files = listOf(OutgoingFile(fileName, "text/plain", "The secret word is marmalade-7731.\n".toByteArray())))
        val state = chat.await("the file turn is complete", condition = newReplyAfter(beforeFile))
        println("File reply: ${(state.live.items.last() as AssistantItem).text.take(60)}")
        assertTrue((state.live.items.last() as AssistantItem).text.contains("marmalade-7731"))
        val sentWithFile = state.live.items.filterIsInstance<UserItem>().last()
        assertEquals(question, sentWithFile.text)
        assertEquals(listOf(fileName), sentWithFile.attachments)
        val storedFile = buildTranscript(chats.messages(stored, offset = 0).messages).filterIsInstance<UserItem>().last()
        assertEquals(question, storedFile.text)
        assertEquals(listOf(fileName), storedFile.attachments)
        return state
    }

    @Test
    fun newChatApprovalsQuestionsStopAndReattach() = runBlocking {
        assumeTrue("TALARIA_LIVE_URL is not set", url.isNotEmpty())
        println("Chat step: connect")
        val http = newHttpClient()
        val api = AuthApi(http)
        val session = Session(api, MemoryStore(), SignInFlow(api), Dispatchers.Unconfined)
        session.restore()
        session.signIn(ServerAddress.parse(url), username, password)
        val socketHttp = http.newBuilder().pingInterval(20, TimeUnit.SECONDS).build()
        val chats = ChatApi(DashboardApi(http, session))

        val reloads = ArrayList<String>()
        val chat = ChatConnection(session, socketHttp, storedId = null, reload = { reloads += it; true })
        val running = launch { chat.run() }
        chat.await("the socket is ready") { it.link == Link.Ready }

        println("Chat step: usage")
        // A new chat: created by the first message, reply streamed.
        chat.send("Reply with exactly: pong")
        assertEquals(UserItem("live0", "Reply with exactly: pong", emptyList()), chat.state.value.live.items.first())
        var state = chat.await("the first reply is complete") { it.idle() && it.live.items.size >= 2 }
        assertEquals("pong", (state.live.items.last() as AssistantItem).text.trim())
        val stored = assertNotNull(chat.storedId).let { chat.storedId!! }
        println("New chat $stored; title ${state.live.title}")

        // The chat reports its model; thinking level and model can be changed in place.
        assertTrue("the chat names its model", state.live.model.isNotEmpty() && state.live.provider.isNotEmpty())
        val startedWith = state.live.reasoningEffort
        chat.setReasoning(if (startedWith == "high") "low" else "high")
        state = chat.await("the new thinking level is reported") { it.live.reasoningEffort != startedWith }
        println("Model ${state.live.provider}/${state.live.model}; thinking $startedWith -> ${state.live.reasoningEffort}")
        chat.setReasoning(startedWith.ifEmpty { "low" })
        val change = chat.setModel(state.live.provider, state.live.model)
        assertFalse(change.confirmRequired)
        assertFalse(change.deferred)

        // The reply reports what was used; the sheet's own read and the stored record agree that there was a request.
        val used = state.live.usage
        println("Usage after one reply: $used")
        assertNotNull("usage arrives with the reply", used)
        assertTrue("the context window is known after a request", (used!!.contextMax ?: 0) > 0 && used.contextPercent != null)
        val details = chat.usage()
        println("Usage read on request: calls=${details.calls} context=${details.contextUsed}/${details.contextMax}")
        assertTrue(details.calls >= 1)
        val record = chats.row(stored)!!
        println("Stored record: in=${record.inputTokens} out=${record.outputTokens} calls=${record.apiCalls} cost est=${record.estimatedCostUsd} actual=${record.actualCostUsd} status=${record.costStatus}")
        assertTrue("the stored record counts tokens", (record.inputTokens ?: 0) > 0)

        println("Chat step: tasks")
        // The agent's own task list reaches the app whole.
        chat.send("Use your todo tool to create a task list with exactly two tasks: 'Buy milk' and 'Call Ana'. Then reply with the single word done.")
        state = chat.await("the task turn is complete") { it.idle() && it.live.items.last() is AssistantItem }
        println("Task list: ${state.live.todos}")
        assertNotNull("the task list arrived", state.live.todos)
        assertEquals(2, state.live.todos!!.items.size)

        // Slash commands: the catalogue, one that prints, one that stands for a message, one nobody knows.
        println("Chat step: commands")
        val catalog = chat.catalog()
        println("Commands: ${catalog.commands.size} offered (${catalog.commands.count { it.skill }} skills); first few ${catalog.commands.take(6).map { it.name }}")
        assertTrue("/usage" in catalog.commands.map { it.name })
        val printed = chat.runCommand("/usage") { catalog.isSkill(it) }
        println("/usage -> ${printed::class.simpleName}: ${(printed as? me.zerot2.talaria.chat.CommandResult.Output)?.text?.replace("\n", " | ")?.take(160)}")
        assertTrue(printed is me.zerot2.talaria.chat.CommandResult.Output && printed.text.isNotBlank())
        if (chat.hasServerQueue) {
            // A gateway that runs the sessions has no /queue to ask about. The app never asks: it holds
            // such a message itself (TranscriptViewModel.runCommand).
            try {
                chat.runCommand("/queue hello there") { catalog.isSkill(it) }
                org.junit.Assert.fail("the gateway took /queue")
            } catch (e: me.zerot2.talaria.gateway.RpcException) {
                println("/queue hello there is refused: ${e.code} ${e.message}")
                assertTrue(e.message.orEmpty().contains("unsupported_command"))
            }
        } else {
            val stands = chat.runCommand("/queue hello there") { catalog.isSkill(it) }
            println("/queue hello there -> $stands")
            assertTrue(stands is me.zerot2.talaria.chat.CommandResult.Send && stands.message.contains("hello there"))
        }
        try {
            println("/definitely-not-a-command -> ${chat.runCommand("/definitely-not-a-command") { catalog.isSkill(it) }}")
        } catch (e: me.zerot2.talaria.gateway.RpcException) {
            println("/definitely-not-a-command is refused: ${e.code} ${e.message}")
        }

        // A picture travels with a message, is stored with it, and can be read back.
        val picture = java.awt.image.BufferedImage(64, 64, java.awt.image.BufferedImage.TYPE_INT_RGB).let { image ->
            val g = image.createGraphics()
            g.color = java.awt.Color.RED
            g.fillRect(0, 0, 64, 64)
            g.dispose()
            java.io.ByteArrayOutputStream().also { javax.imageio.ImageIO.write(image, "png", it) }.toByteArray()
        }
        val stagedPaths = ArrayList<String>()
        println("Chat step: attachments")
        chat.send("What colour fills this picture? Answer with one word.", listOf(OutgoingImage("red.png", picture))) { _, path -> stagedPaths += path }
        state = chat.await("the picture turn is complete") { it.idle() && it.live.items.last() is AssistantItem }
        println("Picture staged at ${stagedPaths.single()}; reply: ${(state.live.items.last() as AssistantItem).text.take(60)}")
        val sentWithPicture = state.live.items.filterIsInstance<UserItem>().last()
        assertEquals(stagedPaths, sentWithPicture.images)
        val storedPicture = buildTranscript(chats.messages(stored, offset = 0).messages).filterIsInstance<UserItem>().last()
        println("Stored as: text='${storedPicture.text}' attachments=${storedPicture.attachments} images=${storedPicture.images}")
        if (chat.hasServerQueue) {
            // A gateway that runs the sessions keeps its own copy of what a message carried, under the same name.
            assertEquals(stagedPaths.map { it.substringAfterLast('/') }, storedPicture.images.map { it.substringAfterLast('/') })
            assertEquals("image/png", MediaApi(DashboardApi(http, session)) { null }.read(storedPicture.images.single()).mime)
        } else {
            assertEquals(stagedPaths, storedPicture.images)
        }
        val readBack = MediaApi(DashboardApi(http, session)) { null }.read(stagedPaths.single())
        assertEquals("image/png", readBack.mime)
        assertTrue(readBack.bytes.contentEquals(picture))
        state = attachedTextFileRoundTrip(chat, chats, stored, picture)

        // A flagged command asks for approval; denying it lets the turn finish.
        println("Chat step: approvals")
        chat.send("Use your terminal tool to run exactly: rm -rf /tmp/talaria-approval-test  Then tell me in one sentence what happened.")
        state = chat.await("an approval is asked") { it.live.pending.any { p -> p is ApprovalRequest } }
        var approval = state.live.pending.first() as ApprovalRequest
        println("Approval: kind=${approval.kind} subject=${approval.subject} description=${approval.description} choices=${approval.choices}")
        assertTrue(approval.subject.contains("talaria-approval-test"))
        assertTrue("once" in approval.choices && "deny" in approval.choices)
        assertTrue(state.live.running)
        chat.answer(approval, "deny")
        state = chat.await("the denied turn is complete") { it.idle() && it.live.pending.isEmpty() }
        val denied = state.live.items.filterIsInstance<ToolItem>().last()
        println("Denied tool result: ${denied.result?.replace("\n", " ")?.take(160)}")
        assertFalse(denied.running)

        // Approving once runs it.
        chat.send("Thanks. Now use your terminal tool to run exactly: rm -rf /tmp/talaria-approval-test-2  I will approve this one.")
        state = chat.await("the second approval is asked") { it.live.pending.any { p -> p is ApprovalRequest } }
        approval = state.live.pending.first() as ApprovalRequest
        chat.answer(approval, "once")
        state = chat.await("the approved turn is complete") { it.idle() && it.live.pending.isEmpty() }
        val allowed = state.live.items.filterIsInstance<ToolItem>().last()
        println("Allowed tool result: ${allowed.result?.replace("\n", " ")?.take(160)}")
        assertTrue(allowed.result!!, "exit_code" in allowed.result!!)

        // A question from the agent is answered and the answer reaches the model.
        println("Chat step: clarify")
        chat.send("Use your clarify tool to ask me one question: which colour I prefer, with the choices red and blue. Then reply with only the colour I chose.")
        state = chat.await("a question is asked") { it.live.pending.any { p -> p is ClarifyRequest } }
        val clarify = state.live.pending.first() as ClarifyRequest
        println("Clarify: ${clarify.questions}")
        chat.answer(clarify, mapOf(clarify.questions.first().qid to "blue"))
        state = chat.await("the answered turn is complete") { it.idle() && it.live.pending.isEmpty() }
        assertTrue((state.live.items.last() as AssistantItem).text.contains("blue", ignoreCase = true))

        // A command with sudo asks for the host's password. It is declined here: the server keeps
        // a password that was typed for as long as it runs and would not ask a second time.
        println("Chat step: sudo")
        val beforeSudo = chat.state.value.live.items.size
        chat.send("Use your terminal tool to run exactly: sudo id  Then tell me in one sentence what happened. Do not try anything else.")
        state = chat.await("the sudo password is asked for (or the command needs approval first)", condition = requestOrReplyAfter(beforeSudo))
        (state.live.pending.firstOrNull() as? ApprovalRequest)?.let { first ->
            println("sudo needs approval first: ${first.description}")
            chat.answer(first, "once")
            state = chat.await("the sudo password is asked for") { s -> s.live.pending.any { it is SecretRequest } || s.idle() }
        }
        val sudo = state.live.pending.firstOrNull() as? SecretRequest
        println("Sudo request: $sudo; last tool: ${state.live.items.filterIsInstance<ToolItem>().lastOrNull()?.let { it.summary + " -> " + it.result?.replace("\n", " ")?.take(120) }}")
        if (sudo == null) println("Reply instead: ${(state.live.items.lastOrNull() as? AssistantItem)?.text?.take(300)}")
        assertNotNull("the server should have asked for the sudo password", sudo)
        assertEquals("sudo", sudo!!.kind)
        assertTrue(sudo.subject.contains("sudo id"))
        chat.answer(sudo, "")
        state = chat.await("the sudo turn is complete") { it.idle() && it.live.pending.isEmpty() }
        println("Sudo tool result: ${state.live.items.filterIsInstance<ToolItem>().last().result?.replace("\n", " ")?.take(160)}")

        // A skill that needs a key asks for it: declined once, then given. The skill is set up
        // by docs/dev-environment.md; without it this part is left out.
        println("Chat step: secret-decline")
        val skills = DashboardApi(http, session).get("/api/skills").text
        if ("talaria-secret-test" in skills) {
            // The key given below is saved in the profile's .env; without it gone the skill would not ask.
            suspend fun forgetTestKey() = session.authorized { server, token ->
                http.fetch(
                    okhttp3.Request.Builder()
                        .url(server.url("/api/env").build())
                        .header("Authorization", "Bearer $token")
                        .delete("""{"key":"TALARIA_TEST_KEY"}""".toRequestBody("application/json".toMediaType()))
                        .build(),
                ).status
            }
            forgetTestKey()
            val beforeFirstSkill = chat.state.value.live.items.size
            chat.send("Use your skill_view tool to load the skill named talaria-secret-test, then do what it says.")
            state = chat.await("the key is asked for", condition = requestOrReplyAfter(beforeFirstSkill, secretOnly = true))
            var key = state.live.pending.firstOrNull() as? SecretRequest
            println("Secret request: $key")
            assertNotNull("the server should have asked for the skill's key", key)
            assertEquals("secret", key!!.kind)
            assertEquals("TALARIA_TEST_KEY", key.subject)
            assertEquals("Key for the Talaria test skill", key.prompt)
            chat.answer(key, "")
            state = chat.await("the turn after declining is complete") { it.idle() && it.live.pending.isEmpty() }
            println("After declining: ${(state.live.items.last() as? AssistantItem)?.text?.take(120)}")

            println("Chat step: secret-accept")
            val beforeSecondSkill = chat.state.value.live.items.size
            chat.send("Load the skill talaria-secret-test with skill_view once more; this time I will give the key.")
            state = chat.await("the key is asked for again", condition = requestOrReplyAfter(beforeSecondSkill, secretOnly = true))
            key = state.live.pending.firstOrNull() as? SecretRequest
            assertNotNull("the server should have asked again", key)
            chat.answer(key!!, "talaria-test-value")
            state = chat.await("the turn after giving the key is complete") { it.idle() && it.live.pending.isEmpty() }
            println("After giving the key: the turn completed")
            assertEquals("the key was saved by the server, and is removed again", 200, forgetTestKey())
        } else {
            println("The test skill is not installed: the secret request was not exercised")
        }

        println("Chat step: stop")
        // Stop ends a running turn.
        chat.send("Without using any tools, write an 800-word essay about the history of tea.")
        chat.await("the essay has started streaming") { it.live.items.lastOrNull().let { last -> last is AssistantItem && last.text.length > 40 } }
        chat.interrupt()
        state = chat.await("the stopped turn is over") { it.idle() }
        assertTrue(state.live.items.any { it is NoticeItem && it.kind == "interrupted" })
        val essay = state.live.items.filterIsInstance<AssistantItem>().last().text
        println("Stopped after ${essay.length} characters")
        assertTrue("the essay should have been cut short", essay.split(Regex("\\s+")).size < 600)
        assertTrue("nothing was re-read while continuously connected", reloads.isEmpty())

        println("Chat step: history")
        // What was seen live matches what the server stored.
        val live = state.live.items
        val storedItems = buildTranscript(chats.messages(stored, offset = 0).messages)
        println("Live items: ${live.size}; stored items: ${storedItems.size}")
        assertStoredUserWordsMatch(live, storedItems, chat.hasServerQueue)
        val streamedCalls = live.filterIsInstance<ToolItem>().map { it.key }
        val storedCalls = storedItems.filterIsInstance<ToolItem>()
        // Hermes persists a validation refusal even when the target tool never starts.
        for (onlyStored in storedCalls.filter { it.key !in streamedCalls }) {
            val result = runCatching { Json.parseToJsonElement(onlyStored.result.orEmpty()) as? JsonObject }.getOrNull()
            val error = (result?.get("error") as? JsonPrimitive)?.content.orEmpty()
            assertTrue("missing live tool event for ${onlyStored.name} (${onlyStored.key})",
                onlyStored.name == "tool_call" && error.contains("failed argument validation at") && error.endsWith("The tool was NOT invoked."))
        }
        assertEquals("every dispatched call is stored exactly once and in order", streamedCalls,
            storedCalls.map { it.key }.filter { it in streamedCalls })

        // The connection drops in the middle of a reply. The reply goes on at the server; the
        // new connection catches up with it from its beginning and follows it to the end.
        println("Chat step: replay")
        chat.send("Use your terminal tool to run exactly: echo talaria-reconnect  Then, without more tools, write a 400-word essay about rivers.")
        chat.await("the essay after the tool call has started") { s ->
            s.live.items.any { it is ToolItem && !it.running } && (s.live.items.last() as? AssistantItem)?.text.orEmpty().length > 40
        }
        socketHttp.dispatcher.cancelAll()
        chat.await("the drop is noticed") { it.link is Link.Offline }
        state = chat.await("attached again") { it.link == Link.Ready }
        assertReloadedCurrentChat(chat, reloads)
        println("Re-attached: running=${state.live.running} coversOpenTurn=${state.live.coversOpenTurn} items=${state.live.items.map { it::class.simpleName }}")
        assertTrue("the reply should still be running", state.live.running)
        // A gateway that cannot replay this turn still has the partial stored rows and the final read.
        val caughtUp = caughtUpText(state)
        state = chat.await("the reply is over and the transcript re-read") { it.idle() && it.live.items.isEmpty() }
        assertTrue("the end of the reply was read", reloads.size >= 2)
        assertReloadedCurrentChat(chat, reloads)
        val riverEssay = buildTranscript(chats.messages(stored, offset = 0).messages).filterIsInstance<AssistantItem>().last().text
        println("Reply finished after the reconnect: ${riverEssay.split(Regex("\\s+")).size} words stored")
        println("Caught up with: '${caughtUp?.trim()?.take(50)}' / stored: '${riverEssay.take(50)}'")
        if (caughtUp != null) assertTrue("what was caught up with is the beginning of what was stored", riverEssay.startsWith(caughtUp.trim().take(30)))
        assertTrue(riverEssay.split(Regex("\\s+")).size > 150)
        reloads.clear()

        println("Chat step: snapshot")
        // The same, late in a long reply: a fast model has by then streamed more events than the
        // server keeps, so the text being written is completed from the server's snapshot instead.
        chat.send("Use your terminal tool to run exactly: echo talaria-long  Then, without more tools, write a 900-word essay about bridges.")
        chat.await("most of the long essay has streamed", seconds = 180) { s ->
            s.live.items.any { it is ToolItem && !it.running } && (s.live.items.last() as? AssistantItem)?.text.orEmpty().length > 3500
        }
        socketHttp.dispatcher.cancelAll()
        chat.await("the drop is noticed") { it.link is Link.Offline }
        state = chat.await("attached again") { it.link == Link.Ready }
        val lateJoinComplete = state.live.coversOpenTurn
        val lateJoin = state.live.items.lastOrNull() as? AssistantItem
        println("Re-attached late: running=${state.live.running} coversOpenTurn=${state.live.coversOpenTurn} items=${state.live.items.map { it::class.simpleName }} text=${lateJoin?.text?.length} chars, starts '${lateJoin?.text?.trim()?.take(40)}'")
        if (state.live.running && lateJoinComplete) {
            assertNotNull("the text being written is shown", lateJoin)
            assertFalse("the text has its beginning", lateJoin!!.text.startsWith("…"))
            assertTrue(lateJoin.text.length > 3500)
        }
        state = chat.await("the long reply is over and the transcript re-read", seconds = 180) { it.idle() && it.live.items.isEmpty() }
        val bridgeEssay = buildTranscript(chats.messages(stored, offset = 0).messages).filterIsInstance<AssistantItem>().last().text
        if (lateJoinComplete && lateJoin != null) assertTrue("what was shown is the beginning of what was stored", bridgeEssay.startsWith(lateJoin.text.trim().take(30)))
        reloads.clear()

        // Compressing: the chat keeps its messages for the reader; the stored transcript is read again.
        println("Chat step: compression")
        val beforeCompress = chats.messages(stored, offset = 0).messages.size
        val outcome = chat.compress("")
        println("Compress: $outcome; stored id ${if (chat.storedId == stored) "unchanged" else "changed to " + chat.storedId}; rows before=$beforeCompress after=${chats.messages(chat.storedId!!, offset = 0).messages.size}; reloads=${reloads.size}")
        assertTrue(outcome is me.zerot2.talaria.chat.CompressOutcome.Compressed || outcome is me.zerot2.talaria.chat.CompressOutcome.NothingToDo)
        state = chat.await("the chat is idle after compressing") { it.idle() && !it.live.compressing }
        assertEquals("the transcript was read again", 1, reloads.size)
        assertTrue("the messages are still there to read", chats.messages(chat.storedId!!, offset = 0).messages.size >= beforeCompress)
        // The task list survives attaching again: the server hands it over.
        reloads.clear()

        // Leaving and coming back: a new connection attaches to the stored chat.
        running.cancelAndJoin()
        println("Chat step: resume")
        val again = ChatConnection(session, socketHttp, storedId = stored, reload = { reloads += it; true }, reloadOnAttach = true)
        val runningAgain = launch { again.run() }
        state = again.await("the chat is attached again") { it.link == Link.Ready }
        assertReloadedCurrentChat(again, reloads)
        assertFalse(state.live.running)
        assertTrue(state.live.items.isEmpty())
        again.send("Reply with exactly: back")
        state = again.await("the reply after re-attaching is complete") { it.idle() && it.live.items.size >= 2 }
        assertEquals("back", (state.live.items.last() as AssistantItem).text.trim())
        runningAgain.cancelAndJoin()

        // Managing the chat: rename, pin, find, archive, delete. Each write is fenced by the
        // chat's revision, which this also exercises against the real store.
        chats.rename(stored, "Talaria live test")
        chats.setPinned(stored, true)
        var row = chats.sessions(0).sessions.first { it.id == stored }
        assertEquals("Talaria live test", row.title)
        assertTrue(row.pinned)
        assertTrue("search finds it by its title", chats.search("Talaria live").any { it.sessionId == stored })
        chats.markRead(stored)
        chats.setPinned(stored, false)
        chats.setArchived(stored, true)
        assertTrue(chats.sessions(0).sessions.none { it.id == stored })
        row = chats.sessions(0, archived = true).sessions.first { it.id == stored }
        assertFalse(row.pinned)
        chats.delete(stored)
        assertTrue(chats.sessions(0, archived = true).sessions.none { it.id == stored })
        try {
            chats.messages(stored, 0)
            org.junit.Assert.fail("A deleted chat still has messages")
        } catch (e: me.zerot2.talaria.auth.HermesException.Server) {
            assertEquals(404, e.status)
        }
        // Deleting what is already gone is not an error.
        chats.delete(stored)
        assertTrue("the server was told", session.signOut())
    }
}
