package me.zerot2.talaria.ui

import androidx.lifecycle.viewModelScope
import me.zerot2.talaria.chat.UnsentUnconfirmed
import me.zerot2.talaria.chat.UnsentStore
import me.zerot2.talaria.chat.UnsentMessage
import me.zerot2.talaria.chat.Unsent
import me.zerot2.talaria.chat.MemoryUnsentStore
import me.zerot2.talaria.ui.transcript.NothingToBranch
import me.zerot2.talaria.chat.string
import me.zerot2.talaria.chat.FakeRpcError
import me.zerot2.talaria.chat.Reaction
import kotlinx.serialization.json.JsonArray
import kotlinx.coroutines.runBlocking
import java.util.concurrent.Executors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.job
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import me.zerot2.talaria.auth.FakeDashboard
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.SignedInFixture
import me.zerot2.talaria.bots.BotChats
import me.zerot2.talaria.cache.DiskCache
import me.zerot2.talaria.ui.bots.BotsViewModel
import me.zerot2.talaria.chat.AssistantItem
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.chat.ContextUsage
import me.zerot2.talaria.chat.FakeGateway
import me.zerot2.talaria.chat.Link
import me.zerot2.talaria.chat.SettingsApi
import me.zerot2.talaria.chat.SendMode
import me.zerot2.talaria.chat.ToolItem
import me.zerot2.talaria.chat.UserItem
import me.zerot2.talaria.chat.UserTag
import me.zerot2.talaria.net.newHttpClient
import me.zerot2.talaria.ui.chats.ChatListViewModel
import me.zerot2.talaria.ui.transcript.TranscriptViewModel
import me.zerot2.talaria.ui.transcript.historyAction
import kotlinx.coroutines.launch
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ViewModelTest {
    private val fixture = SignedInFixture()
    private val dashboard = fixture.dashboard
    private val chats = ChatApi(fixture.api)

    // One thread stands in for the main thread, as on a device: view models are not written to
    // be entered from several threads at once.
    private val mainThread = Executors.newSingleThreadExecutor()

    @Before
    fun setUp() = Dispatchers.setMain(mainThread.asCoroutineDispatcher())

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        mainThread.shutdownNow()
        dashboard.close()
    }

    /**
     * Lets a view model finish what it reads from [cache] when it starts. Those reads go one after
     * another on the cache's one thread, each coming back on the main thread before the next, so
     * this moves both threads on in turn until no read can be left. A read still under way when a
     * test ends would come back after the main thread is gone, and fail whichever test runs next.
     */
    private fun settle(cache: DiskCache) {
        repeat(5) {
            mainThread.submit {}.get()
            runBlocking { cache.read("", "settle", kotlinx.serialization.serializer<String>()) }
        }
        mainThread.submit {}.get()
    }

    /** The view models answer on other threads; wait for [condition] instead of sleeping a fixed time. */
    private fun waitUntil(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) throw AssertionError("Timed out waiting until $what")
            Thread.sleep(10)
        }
    }

    private fun sessionRows(ids: Iterable<String>, pinned: Set<String> = emptySet()) =
        ids.joinToString(",") { """{"id":"$it","preview":"chat $it","pinned":${it in pinned}}""" }

    @Test
    fun chatListPagesUntilTheTotalAndDropsRepeatedPinnedChats() {
        // 150 chats; the pinned one is sent again with every page, as the server does.
        dashboard.api["/api/sessions"] = { url ->
            val offset = url.queryParameter("offset")!!.toInt()
            val ids = (offset until minOf(offset + 100, 150)).map { "c$it" } + "c120"
            FakeDashboard.json(200, """{"sessions":[${sessionRows(ids, pinned = setOf("c120"))}],"total":150}""")
        }
        val model = ChatListViewModel(chats)
        waitUntil("the first page is shown") { model.state.loaded }
        // 100 chats of the page plus the pinned one from further down, which goes first.
        assertEquals(101, model.state.chats.size)
        assertEquals("c120", model.state.chats.first().id)

        model.loadMore()
        waitUntil("the second page is shown") { model.state.chats.size == 150 && !model.state.loadingMore }
        assertEquals(150, model.state.chats.map { it.id }.toSet().size)
        assertEquals(listOf("c120", "c0", "c1"), model.state.chats.take(3).map { it.id })

        model.loadMore()
        Thread.sleep(100)
        assertEquals(listOf("0", "100"), dashboard.seen.map { it.url.queryParameter("offset") })
    }

    @Test fun openingAReplyWaitsForItsContentBeforeMarkingItRead() {
        val started = java.util.concurrent.CountDownLatch(1)
        val allowContent = java.util.concurrent.CountDownLatch(1)
        dashboard.gateway = FakeGateway()
        dashboard.api["/api/sessions/K/messages"] = {
            started.countDown()
            check(allowContent.await(5, java.util.concurrent.TimeUnit.SECONDS))
            FakeDashboard.json(200, """{"session_id":"K","messages":[{"id":3,"role":"assistant","content":"Reply"}]}""")
        }
        dashboard.api["/api/sessions/K"] = { FakeDashboard.json(200, """{"id":"K","unread":true}""") }
        dashboard.api["/api/sessions/K/mutation-snapshot"] = { FakeDashboard.json(200, """{"runtime_revision":4}""") }
        val folder = java.nio.file.Files.createTempDirectory("talaria-seen").toFile()
        val model = TranscriptViewModel(chats, SettingsApi(fixture.api) { null }, fixture.session, newHttpClient(),
            "K", "Chat", seen = me.zerot2.talaria.notify.SeenStore(DiskCache(folder)), scope = "me")
        try {
            model.setActive(true)
            assertTrue(started.await(5, java.util.concurrent.TimeUnit.SECONDS))
            assertTrue(dashboard.seen.none { it.method == "PATCH" })
            allowContent.countDown()
            waitUntil("the loaded reply is acknowledged") { model.state.readId == "K" }
            assertTrue(model.state.items.isNotEmpty())
            assertEquals(listOf("/api/sessions/K"), dashboard.seen.filter { it.method == "PATCH" }.map { it.path })
        } finally {
            allowContent.countDown()
            model.setActive(false)
            folder.deleteRecursively()
        }
    }

    @Test fun aLegacyEditRestoresTheOriginalTextBeforeTheExistingDraft() {
        val gateway = FakeGateway().also { dashboard.gateway = it }
        val turns = """{"session_id":"S1","session_key":"K","running":false,"messages":[
            {"row_id":2,"role":"user","text":"Original words"},
            {"row_id":3,"role":"assistant","text":"Original reply"}]}"""
        dashboard.api["/api/sessions/K/messages"] = {
            FakeDashboard.json(200, """{"session_id":"K","messages":[{"id":2,"role":"user","content":"Original words"},
                {"id":3,"role":"assistant","content":"Original reply"}]}""")
        }
        gateway.handler = { method, _ -> when (method) {
            "session.resume" -> turns
            "slash.exec" -> """{"type":"prefill","message":"Original words"}"""
            else -> "{}"
        } }
        val model = TranscriptViewModel(chats, SettingsApi(fixture.api) { null }, fixture.session, newHttpClient(), "K", "Chat")
        model.setActive(true)
        try {
            waitUntil("the chat is ready") { model.state.link == Link.Ready && model.state.items.any { it.key == "m3" } }
            val action = checkNotNull(model.state.historyAction(model.state.items.first { it.key == "m2" }))
            model.draft = "Unsent draft"
            model.applyHistoryAction(action)
            waitUntil("the edited text is restored") { !model.state.commandRunning && model.draft.startsWith("Original") }
            assertEquals("Original words\n\nUnsent draft", model.draft)
            assertEquals("/undo 1", gateway.calls("slash.exec").single().string("command"))
            assertTrue(gateway.calls("prompt.submit").isEmpty())
        } finally {
            model.setActive(false)
        }
    }

    /** A chat whose server drops the connection instead of answering the first message. */
    private fun chatThatLosesTheAnswer(taken: Boolean): Pair<FakeGateway, TranscriptViewModel> {
        val gateway = FakeGateway().also { dashboard.gateway = it }
        val sent = java.util.concurrent.atomic.AtomicBoolean()
        dashboard.api["/api/sessions/K/messages"] = {
            val arrived = if (taken && sent.get()) """,{"id":4,"role":"user","content":"Are you there?"}""" else ""
            FakeDashboard.json(200, """{"session_id":"K","messages":[{"id":2,"role":"user","content":"Original words"},
                {"id":3,"role":"assistant","content":"Original reply"}$arrived]}""")
        }
        gateway.handler = { method, _ -> when (method) {
            "session.resume" -> """{"session_id":"S1","session_key":"K","running":false}"""
            "prompt.submit" -> """{"status":"streaming"}""".also {
                sent.set(true)
                gateway.drop()
            }
            else -> "{}"
        } }
        return gateway to TranscriptViewModel(chats, SettingsApi(fixture.api) { null }, fixture.session, newHttpClient(), "K", "Chat")
    }

    @Test fun withdrawingReturnsOnlyConfirmedQueueTextToTheCurrentDraft() {
        val gateway = FakeGateway().also { dashboard.gateway = it }
        gateway.readyPayload = """{"session_authority":true}"""
        dashboard.api["/api/sessions/K/messages"] = { FakeDashboard.json(200, """{"session_id":"K","messages":[]}""") }
        var started = true
        gateway.handler = { method, _ ->
            when (method) {
                "session.resume" -> """{"session_id":"K","stored_session_id":"K","running":true,"queue_held":false,
                    "pending":[{"admission_id":"queued","status":"queued","text":"> original\n\nreply"}]}"""
                "prompt.receipt" -> if (started) """{"status":"started"}""" else """{"status":"queued"}"""
                else -> "{}"
            }
        }
        val model = TranscriptViewModel(chats, SettingsApi(fixture.api) { null }, fixture.session, newHttpClient(), "K", "Chat")
        model.setActive(true)
        try {
            waitUntil("queued message") { model.state.link == Link.Ready && model.state.queueByKey.size == 1 }
            val input = model.state.queueByKey.values.single()
            onMain {
                model.draft = "draft"
                model.changeQueued(input, null)
            }
            waitUntil("already started") { model.state.actionError != null && !model.state.changingQueue }
            assertEquals("draft", model.draft)
            assertTrue(gateway.calls("prompt.cancel").isEmpty())
            started = false
            onMain { model.changeQueued(input, null) }
            waitUntil("withdrawn") { gateway.calls("prompt.cancel").size == 1 && !model.state.changingQueue }
            assertEquals("> original\n\ndraft\nreply", model.draft)
            assertTrue(gateway.calls("prompt.submit").isEmpty())
        } finally {
            model.setActive(false)
        }
    }

    @Test fun aGatewaysHeldQueueAndLostReplyAreShownAndLetGoByHand() {
        val gateway = FakeGateway().also { dashboard.gateway = it }
        gateway.readyPayload = """{"session_authority":true}"""
        dashboard.api["/api/sessions/K/messages"] = {
            FakeDashboard.json(200, """{"session_id":"K","messages":[{"id":2,"role":"user","content":"Original words"},
                {"id":3,"role":"assistant","content":"Original reply"}]}""")
        }
        gateway.handler = { method, _ ->
            if (method == "session.resume") """{"session_id":"K","stored_session_id":"K","execution_generation":7,"authority_epoch":1,"running":false,
                "queue_held":true,"pending":[{"admission_id":"lost1","status":"unknown","execution_generation":6,"text":"write an essay"}]}"""
            else "{}"
        }
        val model = TranscriptViewModel(chats, SettingsApi(fixture.api) { null }, fixture.session, newHttpClient(), "K", "Chat")
        model.setActive(true)
        try {
            waitUntil("the chat says what the server holds back") { model.state.link == Link.Ready && model.state.lostTurns == 1 && model.state.queueHeld }
            model.discardLost()
            waitUntil("the lost reply is given up") { gateway.calls("prompt.resolve_unknown").size == 1 }
            assertEquals("lost1", gateway.calls("prompt.resolve_unknown").single().string("admission_id"))
            gateway.event("session.info", "K", """{"running":false,"queue_held":true,"pending":[]}""")
            waitUntil("only the held queue is left") { model.state.lostTurns == 0 && model.state.queueHeld }
            model.resumeQueue()
            waitUntil("the queue is resumed") { gateway.calls("prompt.resume_queue").size == 1 }
            gateway.event("session.info", "K", """{"running":false,"queue_held":false,"pending":[]}""")
            waitUntil("nothing is held any more") { !model.state.queueHeld }
        } finally {
            model.setActive(false)
        }
    }

    @Test fun aMessageWhoseAnswerWasLostStaysSentWhenTheTranscriptHasIt() {
        val (gateway, model) = chatThatLosesTheAnswer(taken = true)
        model.setActive(true)
        try {
            waitUntil("the chat is ready") { model.state.link == Link.Ready && model.state.items.any { it.key == "m3" } }
            model.draft = "Are you there?"
            model.send()
            waitUntil("the chat is attached to again") { gateway.connections.get() >= 2 && model.state.link == Link.Ready }
            waitUntil("the stored message is shown") { model.state.items.any { it.key == "m4" } }
            // Not handed back: sent again from the field it would be there twice.
            assertEquals("", model.draft)
            assertNull(model.state.actionError)
            assertEquals(1, model.state.items.count { it is UserItem && it.text == "Are you there?" })
            assertEquals(1, gateway.calls("prompt.submit").size)
        } finally {
            model.setActive(false)
        }
    }

    @Test fun aMessageWhoseAnswerWasLostComesBackToTheFieldWhenTheServerNeverHadIt() {
        val (gateway, model) = chatThatLosesTheAnswer(taken = false)
        model.setActive(true)
        try {
            waitUntil("the chat is ready") { model.state.link == Link.Ready && model.state.items.any { it.key == "m3" } }
            model.draft = "Are you there?"
            model.send()
            waitUntil("the words are handed back") { model.draft == "Are you there?" && model.state.actionError != null }
            // Twice when the new connection was there before the lost answer was noticed.
            assertTrue("only after the chat was attached to again", gateway.connections.get() >= 2)
            assertTrue(model.state.actionError is HermesException)
            waitUntil("the message is taken back") { model.state.items.none { it is UserItem && it.text == "Are you there?" } }
            assertEquals(1, gateway.calls("prompt.submit").size)
        } finally {
            model.setActive(false)
        }
    }

    @Test fun retryRefusesAChangedLatestReplyBeforeAnyMutation() {
        val gateway = FakeGateway().also { dashboard.gateway = it }
        val first = """{"session_id":"S1","session_key":"K","running":false,"messages":[
            {"row_id":2,"role":"user","content":"Original words"},
            {"row_id":3,"role":"assistant","content":"Original reply"}]}"""
        val later = first.replace("row_id\":3", "row_id\":5")
        val current = java.util.concurrent.atomic.AtomicReference(first)
        dashboard.api["/api/sessions/K/messages"] = {
            FakeDashboard.json(200, """{"session_id":"K","messages":[{"id":2,"role":"user","content":"Original words"},
                {"id":3,"role":"assistant","content":"Original reply"}]}""")
        }
        gateway.handler = { method, _ -> if (method == "session.resume") current.get() else "{}" }
        val model = TranscriptViewModel(chats, SettingsApi(fixture.api) { null }, fixture.session, newHttpClient(), "K", "Chat")
        model.setActive(true)
        try {
            waitUntil("the chat is ready") { model.state.link == Link.Ready && model.state.items.any { it.key == "m3" } }
            val action = checkNotNull(model.state.historyAction(model.state.items.first { it.key == "m3" }))
            current.set(later)
            model.applyHistoryAction(action)
            waitUntil("the stale retry is refused") { !model.state.commandRunning && model.state.actionError != null }
            assertTrue(model.state.actionError is me.zerot2.talaria.chat.HistoryChanged)
            assertTrue(gateway.calls("slash.exec").isEmpty())
            assertTrue(gateway.calls("prompt.submit").isEmpty())
        } finally {
            model.setActive(false)
        }
    }

    @Test fun authorityRetryFencesTheRewindAndRecoversTheTextIfSendingFails() {
        val gateway = FakeGateway().also { dashboard.gateway = it }
        gateway.readyPayload = """{"session_authority":true}"""
        val first = """{"session_id":"S1","stored_session_id":"K","running":false,"revision":7,"execution_generation":3,
            "messages":[{"row_id":2,"role":"user","content":"Original words"},{"row_id":3,"role":"assistant","content":"Original reply"}]}"""
        val rewound = """{"session_id":"S1","stored_session_id":"K","running":false,"revision":8,"execution_generation":4,"messages":[]}"""
        val changed = java.util.concurrent.atomic.AtomicBoolean()
        dashboard.api["/api/sessions/K/messages"] = {
            val rows = if (changed.get()) "[]" else """[{"id":2,"role":"user","content":"Original words"},
                {"id":3,"role":"assistant","content":"Original reply"}]"""
            FakeDashboard.json(200, """{"session_id":"K","messages":$rows}""")
        }
        gateway.handler = { method, _ -> when (method) {
            "session.resume" -> if (changed.get()) rewound else first
            "session.mutate" -> {
                changed.set(true)
                """{"rewound_count":2,"execution_generation":4}"""
            }
            "prompt.submit" -> throw FakeRpcError(4004, "Could not send")
            else -> "{}"
        } }
        val model = TranscriptViewModel(chats, SettingsApi(fixture.api) { null }, fixture.session, newHttpClient(), "K", "Chat")
        model.setActive(true)
        try {
            waitUntil("the chat is ready") { model.state.link == Link.Ready && model.state.items.any { it.key == "m3" } }
            val action = checkNotNull(model.state.historyAction(model.state.items.first { it.key == "m3" }))
            model.draft = "Unsent draft"
            model.applyHistoryAction(action)
            waitUntil("the refused resend is recovered") { !model.state.commandRunning && model.state.actionError != null }
            val call = gateway.calls("session.mutate").single()
            assertEquals("7", call["expected_revision"].toString())
            assertEquals("3", call["expected_generation"].toString())
            assertEquals("""{"target_message_id":2}""", call["payload"].toString())
            assertEquals("Original words", gateway.calls("prompt.submit").single().string("text"))
            assertEquals("Original words\n\nUnsent draft", model.draft)
        } finally {
            model.setActive(false)
        }
    }

    @Test fun anEditStagesTheOriginalFileBeforeRewindingAndKeepsAnExistingDraft() {
        val gateway = FakeGateway().also { dashboard.gateway = it }
        val exists = java.util.concurrent.atomic.AtomicBoolean()
        val checked = java.util.concurrent.atomic.AtomicBoolean()
        val text = "Review this\n@file:uploads/draft.txt"
        val encoded = kotlinx.serialization.json.JsonPrimitive(text).toString()
        dashboard.api["/api/sessions/K/messages"] = {
            FakeDashboard.json(200, """{"session_id":"K","messages":[{"id":2,"role":"user","content":$encoded}]}""")
        }
        dashboard.api["/api/fs/read-data-url"] = { request ->
            assertEquals("notes", request.queryParameter("profile"))
            assertEquals("K", request.queryParameter("session_id"))
            assertEquals("uploads/draft.txt", request.queryParameter("path"))
            if (exists.get()) {
                checked.set(true)
                FakeDashboard.json(200, """{"dataUrl":"data:text/plain;base64,YWJj"}""")
            } else FakeDashboard.json(404, """{"detail":"Missing attachment"}""")
        }
        gateway.handler = { method, _ -> when (method) {
            "session.resume" -> """{"session_id":"S1","session_key":"K","messages":[{"row_id":2,"role":"user","text":$encoded}]}"""
            "slash.exec" -> {
                check(checked.get()) { "Rewind happened before the file was read" }
                """{"type":"prefill","message":$encoded}"""
            }
            else -> "{}"
        } }
        val model = TranscriptViewModel(ChatApi(fixture.api) { "notes" }, SettingsApi(fixture.api) { "notes" },
            fixture.session, newHttpClient(), "K", "Chat", pinnedProfile = "notes")
        model.setActive(true)
        try {
            waitUntil("the chat is ready") { model.state.link == Link.Ready && model.state.items.any { it.key == "m2" } }
            val action = checkNotNull(model.state.historyAction(model.state.items.first { it.key == "m2" }))
            model.draft = "Unsent"
            model.applyHistoryAction(action)
            waitUntil("the missing attachment is reported") { !model.state.commandRunning && model.state.actionError != null }
            assertTrue(gateway.calls("slash.exec").isEmpty())
            assertEquals("Unsent", model.draft)
            exists.set(true)
            model.applyHistoryAction(action)
            waitUntil("the draft attachment is restored") { !model.state.commandRunning && model.pickedFiles.isNotEmpty() }
            assertEquals("Review this\n\nUnsent", model.draft)
            assertEquals("draft.txt", model.pickedFiles.single().name)
            assertEquals("abc", model.pickedFiles.single().outgoing.bytes.decodeToString())
            assertEquals("/undo 1", gateway.calls("slash.exec").single().string("command"))
        } finally {
            model.setActive(false)
        }
    }

    @Test fun aPinnedReplyLoadsAnOlderPageAndKeepsItsExactRow() {
        val newest = (3..(2 + ChatApi.MESSAGE_PAGE_SIZE)).joinToString(",") {
            """{"id":$it,"role":"assistant","content":"Same reply"}"""
        }
        dashboard.api["/api/sessions/K/messages"] = { request ->
            val data = if (request.queryParameter("offset") == "0") newest else """{"id":2,"role":"assistant","content":"Same reply"}"""
            FakeDashboard.json(200, """{"session_id":"K","messages":[$data]}""")
        }
        val model = TranscriptViewModel(chats, SettingsApi(fixture.api) { null }, fixture.session, newHttpClient(), "K", "Chat")
        waitUntil("the first page has loaded") { model.state.loaded }
        model.revealPinnedReply("m2")
        waitUntil("the pinned row is found") { !model.state.readingTarget && model.state.historyTarget != null }
        assertEquals("m2", model.state.historyTarget)
        assertEquals(listOf("0", ChatApi.MESSAGE_PAGE_SIZE.toString()),
            dashboard.seen.filter { it.url.encodedPath == "/api/sessions/K/messages" }.map { it.url.queryParameter("offset") })
        model.revealed()
        model.revealPinnedReply("m1")
        waitUntil("the deleted pin is reported") { !model.state.readingTarget && model.state.actionError != null }
        assertTrue(model.state.actionError is me.zerot2.talaria.ui.transcript.PinnedReplyUnavailable)
        assertNull(model.state.historyTarget)
    }

    @Test fun aTimelineCursorLoadsTheNextPageAndCanJumpToAnUnloadedPrompt() {
        val newest = (3..(2 + ChatApi.MESSAGE_PAGE_SIZE)).joinToString(",") {
            if (it == 5) """{"id":5,"role":"user","content":"Later question"}"""
            else """{"id":$it,"role":"assistant","content":"Reply $it"}"""
        }
        dashboard.api["/api/sessions/K/messages"] = { request ->
            val rows = if (request.queryParameter("offset") == "0") newest else """{"id":2,"role":"user","content":"Older question"}"""
            FakeDashboard.json(200, """{"session_id":"K","messages":[$rows]}""")
        }
        dashboard.api["/api/sessions/K/timeline"] = { request ->
            val body = if (request.queryParameter("after_row_id") == "0") {
                """{"entries":[{"row_id":2,"preview":"Older question"}],"pagination":{"has_more":true,"next_cursor":2}}"""
            } else {
                assertEquals("2", request.queryParameter("after_row_id"))
                """{"entries":[{"row_id":2,"preview":"Older question"},{"row_id":5,"preview":"Later question"}],"pagination":{"has_more":false}}"""
            }
            FakeDashboard.json(200, body)
        }
        val model = TranscriptViewModel(chats, SettingsApi(fixture.api) { null }, fixture.session, newHttpClient(), "K", "Chat")
        waitUntil("the newest messages are shown") { model.state.loaded }
        model.openPromptTimeline()
        waitUntil("the first prompt is shown") { model.timeline?.next == 2L }
        model.loadPromptTimeline()
        waitUntil("the second prompt is shown") { model.timeline?.entries?.size == 2 }
        assertEquals(listOf(2L, 5L), model.timeline?.entries?.map { it.row })
        assertNull(model.timeline?.next)
        model.revealTimelinePrompt(2)
        waitUntil("the older prompt is loaded") { model.state.historyTarget == "m2" }
        assertNull(model.timeline)
        assertEquals(listOf("0", ChatApi.MESSAGE_PAGE_SIZE.toString()),
            dashboard.seen.filter { it.url.encodedPath == "/api/sessions/K/messages" }.map { it.url.queryParameter("offset") })
    }

    @Test fun anOlderDashboardTimelineShowsOnlyThePromptsAlreadyInTheChat() {
        dashboard.api["/api/sessions/K/messages"] = {
            FakeDashboard.json(200, """{"session_id":"K","messages":[{"id":2,"role":"user","content":"Question"},
                {"id":3,"role":"assistant","content":"Answer"}]}""")
        }
        dashboard.api["/api/sessions/K/timeline"] = { FakeDashboard.json(404, """{"detail":"Not found"}""") }
        val model = TranscriptViewModel(chats, SettingsApi(fixture.api) { null }, fixture.session, newHttpClient(), "K", "Chat")
        waitUntil("the chat is loaded") { model.state.loaded }
        model.openPromptTimeline()
        waitUntil("the fallback is visible") { model.timeline?.limited == true }
        val timeline = checkNotNull(model.timeline)
        assertEquals(listOf(2L), model.timelineEntries(timeline).map { it.row })
        assertNull(timeline.next)
    }

    @Test
    fun theChatListReadsAgainWhenTheServerSaysChatsChanged() {
        val gateway = FakeGateway().also { dashboard.gateway = it }
        val reads = java.util.concurrent.atomic.AtomicInteger()
        dashboard.api["/api/sessions"] = {
            reads.incrementAndGet()
            FakeDashboard.json(200, """{"sessions":[${sessionRows(listOf("a"))}],"total":1}""")
        }
        val http = newHttpClient()
        val model = ChatListViewModel(chats, openGateway = {
            fixture.session.withTicket { server, ticket -> me.zerot2.talaria.gateway.GatewaySocket.open(http, server, ticket) }
        })
        waitUntil("the list is shown") { model.state.loaded }
        val following = kotlinx.coroutines.CoroutineScope(Dispatchers.Main).launch { model.followChanges() }
        try {
            waitUntil("the list listens") { gateway.connections.get() == 1 }
            val before = reads.get()
            gateway.event("sessions.changed", "")
            waitUntil("the list is read again") { reads.get() > before }
            waitUntil("polling becomes a backstop") { model.activityPollMillis() == 60_000L }
        } finally {
            following.cancel()
        }
    }

    @Test
    fun runningAScheduleInTheBackgroundDoesNotReadTheJobListAgain() {
        val count = java.util.concurrent.atomic.AtomicInteger()
        dashboard.api["/api/cron/jobs"] = {
            count.incrementAndGet()
            FakeDashboard.json(200, """[{"id":"job","live_execution":{}}]""")
        }
        dashboard.api["/api/cron/jobs/job/trigger"] = { FakeDashboard.json(200, "{}") }
        val schedules = me.zerot2.talaria.ui.more.CronViewModel(me.zerot2.talaria.ops.OpsApi(fixture.api) { null })
        waitUntil("cron jobs are loaded") { schedules.loaded }
        onMain { schedules.runNow(schedules.jobs.single()) }
        waitUntil("the trigger returned while the schedule screen was hidden") { schedules.running.isEmpty() }
        assertEquals(1, count.get())
    }

    @Test
    fun refreshingDuringPaginationReadsBackTheLoadedRange() {
        val loading = java.util.concurrent.CountDownLatch(1)
        val unblock = java.util.concurrent.CountDownLatch(1)
        val offsets = java.util.concurrent.CopyOnWriteArrayList<Int>()
        val before = (1..250).map { "chat-$it" }
        val latest = listOf("new") + before
        dashboard.api["/api/sessions"] = { url ->
            val offset = url.queryParameter("offset")!!.toInt()
            offsets += offset
            val all = when {
                offsets.size == 1 -> before
                offsets.size == 2 -> {
                    loading.countDown()
                    check(unblock.await(5, java.util.concurrent.TimeUnit.SECONDS))
                    before
                }
                else -> latest
            }
            val rows = sessionRows(all.drop(offset).take(ChatApi.SESSION_PAGE_SIZE))
            FakeDashboard.json(200, """{"sessions":[$rows],"total":${all.size}}""")
        }
        val model = ChatListViewModel(chats)
        waitUntil("the first page is shown") { model.state.chats.size == 100 }
        onMain { model.loadMore() }
        try {
            assertTrue(loading.await(5, java.util.concurrent.TimeUnit.SECONDS))
            onMain { model.refresh(byUser = false) }
        } finally {
            unblock.countDown()
        }
        waitUntil("the new row and second page are shown") {
            model.state.chats.size == 200 && model.state.chats.first().id == "new"
        }
        assertEquals(latest.take(200), model.state.chats.map { it.id })
        onMain { model.loadMore() }
        waitUntil("the remaining rows are shown") { model.state.chats.size == 251 }
        assertEquals(listOf(0, 100, 0, 100, 200), offsets)
    }

    @Test
    fun aServerWithoutChangeEventsLeavesTheListToPolling() {
        val gateway = FakeGateway().also { dashboard.gateway = it }
        gateway.readyPayload = """{"skin":{},"replay_epoch":"E1"}"""
        dashboard.api["/api/sessions"] = { FakeDashboard.json(200, """{"sessions":[],"total":0}""") }
        val http = newHttpClient()
        val model = ChatListViewModel(chats, openGateway = {
            fixture.session.withTicket { server, ticket -> me.zerot2.talaria.gateway.GatewaySocket.open(http, server, ticket) }
        })
        kotlinx.coroutines.runBlocking { kotlinx.coroutines.withTimeout(5_000) { model.followChanges() } }
        assertEquals(15_000L, model.activityPollMillis())
    }

    @Test
    fun aChatStillOnItsFirstReplyIsListedWithTheUsersOwn() {
        // Hermes stores a chat made in an app as `gui` until its first reply ends, then as `local`.
        dashboard.api["/api/sessions"] = { url ->
            val wanted = url.queryParameter("sources")?.split(",")
            val left = url.queryParameter("exclude_sources").orEmpty().split(",")
            val row = """{"id":"new","source":"gui","preview":"Just sent from the web"}"""
            val listed = if (wanted != null) "gui" in wanted else "gui" !in left
            FakeDashboard.json(200, """{"sessions":[${if (listed) row else ""}],"total":${if (listed) 1 else 0}}""")
        }
        val model = ChatListViewModel(chats)
        waitUntil("the list is shown") { model.state.loaded }
        assertEquals(listOf("new"), model.state.chats.map { it.id })

        // It is not a chat from a messaging platform.
        model.showPlatforms(true)
        waitUntil("the platforms' chats are shown") { model.state.platforms && model.state.loaded }
        assertEquals(emptyList<String>(), model.state.chats.map { it.id })
        assertEquals(emptyList<String>(), model.state.sources)
    }

    @Test
    fun aFailedRefreshKeepsTheChatsAlreadyShown() {
        dashboard.api["/api/sessions"] = { FakeDashboard.json(200, """{"sessions":[${sessionRows(listOf("a", "b"))}],"total":2}""") }
        val model = ChatListViewModel(chats)
        waitUntil("the list is shown") { model.state.loaded }

        dashboard.api["/api/sessions"] = { FakeDashboard.json(503, """{"detail":"Session store is busy"}""") }
        model.refresh(byUser = true)
        waitUntil("the refresh has failed") { model.state.error != null && !model.state.refreshing }
        assertEquals(listOf("a", "b"), model.state.chats.map { it.id })
        assertTrue(model.state.error is HermesException.Server)

        dashboard.api["/api/sessions"] = { FakeDashboard.json(200, """{"sessions":[${sessionRows(listOf("c"))}],"total":1}""") }
        model.refresh(byUser = true)
        waitUntil("the refresh has succeeded") { model.state.chats.map { it.id } == listOf("c") }
        assertNull(model.state.error)
    }

    @Test
    fun theLastChatListAndChatAreShownAgainWhenTheServerCannotBeReached() {
        val cache = DiskCache(java.nio.file.Files.createTempDirectory("talaria-cache").toFile())
        dashboard.api["/api/sessions"] = { FakeDashboard.json(200, """{"sessions":[${sessionRows(listOf("a", "b"))}],"total":2}""") }
        dashboard.api["/api/sessions/a/messages"] = { FakeDashboard.json(200, """{"session_id":"a","messages":[{"id":1,"role":"user","content":"remember me"}]}""") }
        val first = ChatListViewModel(chats, cache, "me")
        waitUntil("the list is shown") { first.state.chats.size == 2 }
        val chat = TranscriptViewModel(chats, SettingsApi(fixture.api) { null }, fixture.session, newHttpClient(), "a", "A chat", cache = cache, scope = "me")
        waitUntil("the chat is shown") { chat.state.items.size == 1 }
        Thread.sleep(200) // the cache is written off the main thread

        // The next launch, with the dashboard down.
        dashboard.api["/api/sessions"] = { FakeDashboard.json(503, """{"detail":"Session store is busy"}""") }
        dashboard.api.remove("/api/sessions/a/messages")
        val again = ChatListViewModel(chats, cache, "me")
        waitUntil("the read has failed") { again.state.error != null }
        assertEquals(listOf("a", "b"), again.state.chats.map { it.id })
        val chatAgain = TranscriptViewModel(chats, SettingsApi(fixture.api) { null }, fixture.session, newHttpClient(), "a", "A chat", cache = cache, scope = "me")
        waitUntil("the read has failed") { chatAgain.state.error != null }
        assertEquals("m1", chatAgain.state.items.single().key)
        assertTrue(chatAgain.state.loaded)

        // Somebody else's data is never shown.
        val other = ChatListViewModel(chats, cache, "someone else")
        waitUntil("the read has failed") { other.state.error != null }
        assertTrue(other.state.chats.isEmpty())
    }

    @Test
    fun filesInChatStopsWhenAFullPageRepeatsWithoutNewRows() {
        val path = "/api/sessions/K/messages"
        dashboard.api[path] = { FakeDashboard.json(200, """{"session_id":"K","messages":[]}""") }
        val chat = TranscriptViewModel(chats, SettingsApi(fixture.api) { null }, fixture.session, newHttpClient(), "K", "A chat")
        waitUntil("the transcript loaded") { chat.state.loaded }
        val rows = (1..ChatApi.MESSAGE_PAGE_SIZE).joinToString(",") {
            """{"id":$it,"role":"assistant","content":"https://example.com/report"}"""
        }
        val offsets = java.util.concurrent.CopyOnWriteArrayList<String>()
        dashboard.api[path] = { url ->
            offsets += url.queryParameter("offset").orEmpty()
            FakeDashboard.json(200, """{"messages":[$rows]}""")
        }
        onMain { chat.openArtifacts() }
        waitUntil("the repeated page ended the read") { chat.state.artifacts?.loading == false }
        assertEquals(listOf("0", ChatApi.MESSAGE_PAGE_SIZE.toString()), offsets)
        assertEquals(ChatApi.MESSAGE_PAGE_SIZE.toLong(), chat.state.artifacts?.items?.single()?.rowId)
    }

    @Test
    fun reopeningFilesInChatCancelsTheFirstRead() {
        val path = "/api/sessions/K/messages"
        dashboard.api[path] = { FakeDashboard.json(200, """{"session_id":"K","messages":[]}""") }
        val chat = TranscriptViewModel(chats, SettingsApi(fixture.api) { null }, fixture.session, newHttpClient(), "K", "A chat")
        waitUntil("the transcript loaded") { chat.state.loaded }
        val loading = java.util.concurrent.CountDownLatch(1)
        val release = java.util.concurrent.CountDownLatch(1)
        val calls = java.util.concurrent.atomic.AtomicInteger()
        dashboard.api[path] = {
            if (calls.incrementAndGet() == 1) {
                loading.countDown()
                check(release.await(5, java.util.concurrent.TimeUnit.SECONDS))
                val old = (1..ChatApi.MESSAGE_PAGE_SIZE).joinToString(",") {
                    """{"id":$it,"role":"assistant","content":"https://example.com/old"}"""
                }
                FakeDashboard.json(200, """{"messages":[$old]}""")
            } else FakeDashboard.json(200, """{"messages":[{"id":1,"role":"assistant","content":"https://example.com/new"}]}""")
        }
        onMain { chat.openArtifacts() }
        try {
            assertTrue(loading.await(5, java.util.concurrent.TimeUnit.SECONDS))
            onMain {
                chat.closeArtifacts()
                assertNull(chat.state.artifacts)
                chat.openArtifacts()
            }
        } finally { release.countDown() }
        waitUntil("the reopened sheet loaded") { chat.state.artifacts?.loading == false }
        assertEquals("https://example.com/new", chat.state.artifacts?.items?.single()?.target)
        assertEquals(2, calls.get())
    }

    @Test
    fun openingUsageBeforeTheFirstMessageDoesNotCreateAChat() {
        val gateway = FakeGateway().also { dashboard.gateway = it }
        val chat = TranscriptViewModel(chats, SettingsApi(fixture.api) { null }, fixture.session, newHttpClient(), null, "")
        runBlocking(Dispatchers.Main) { chat.setActive(true) }
        try {
            waitUntil("the draft is connected") { chat.state.link == Link.Ready }
            runBlocking(Dispatchers.Main) {
                chat.openUsage()
                assertEquals(false, chat.state.usageSheet?.loading)
                assertEquals(false, chat.canReadUsage)
                assertNull(chat.storedId)
            }
            assertTrue(gateway.calls("session.create").isEmpty())
            assertTrue(gateway.calls("session.usage").isEmpty())
        } finally {
            runBlocking(Dispatchers.Main) { chat.setActive(false) }
        }
    }

    @Test
    fun aColdResumeKeepsTheLastContextUntilHermesReportsNewNumbers() {
        val cache = DiskCache(java.nio.file.Files.createTempDirectory("talaria-cache").toFile())
        val gateway = FakeGateway().also { dashboard.gateway = it }
        gateway.handler = { method, _ ->
            when (method) {
                "session.resume" -> """{"session_id":"S","session_key":"K","info":{"usage":{"calls":0}}}"""
                "session.usage" -> """{"input":0,"output":0,"calls":0,"context_max":200000}"""
                else -> "{}"
            }
        }
        dashboard.api["/api/sessions/K/messages"] = {
            FakeDashboard.json(200, """{"session_id":"K","messages":[]}""")
        }
        dashboard.api["/api/sessions/K"] = { FakeDashboard.json(200, """{"id":"K"}""") }
        val main = Dispatchers.Main
        fun openChat(scope: String = "me", id: String = "K") = runBlocking(main) {
            TranscriptViewModel(chats, SettingsApi(fixture.api) { null }, fixture.session, newHttpClient(), id, "A chat",
                cache = cache, scope = scope)
        }

        val chat = openChat()
        runBlocking(main) { chat.setActive(true) }
        waitUntil("the chat is connected") { chat.state.link == Link.Ready }
        gateway.event("session.usage", "S", """{"usage":{"input":70000,"calls":2,"context_used":64000,"context_max":200000,"context_estimated":true}}""")
        val first = ContextUsage(64_000, 200_000, 32, true)
        waitUntil("the first context reading is shown") { chat.state.usage?.context == first }
        runBlocking(main) { chat.setActive(false) }

        val again = openChat()
        runBlocking(main) { again.setActive(true) }
        waitUntil("the last context reading has returned") {
            again.state.link == Link.Ready && again.state.lastContextUsage == first
        }
        assertNull(again.state.usage?.context)
        runBlocking(main) { again.openUsage() }
        waitUntil("the usage sheet is refreshed") { again.state.usageSheet?.loading == false }
        assertNull(again.state.usage?.context)
        assertEquals(first, again.state.lastContextUsage)

        val coldGateway = gateway.handler
        gateway.handler = { method, params ->
            if (method == "session.usage") """{"input":31000,"calls":1,"context_used":30000,"context_max":100000}"""
            else coldGateway(method, params)
        }
        runBlocking(main) {
            again.closeUsage()
            again.openUsage()
        }
        val fresh = ContextUsage(30_000, 100_000, 30, false)
        waitUntil("the new context reading is shown") { again.state.usage?.context == fresh }
        runBlocking(main) { again.setActive(false) }
        val offline = openChat()
        waitUntil("the new reading returns without the gateway") { offline.state.lastContextUsage == fresh }
        runBlocking(main) { offline.openUsage() }
        assertEquals(false, offline.state.usageSheet?.loading)
        assertNull(offline.state.usage)

        val otherProfile = openChat(scope = "other-profile")
        val otherChat = openChat(id = "other-chat")
        waitUntil("the other chat reads finish") { otherProfile.state.loaded && otherChat.state.error != null }
        assertNull(otherProfile.state.lastContextUsage)
        assertNull(otherChat.state.lastContextUsage)
    }

    @Test
    fun aNewChatCanBeOpenedWithoutAConnectionAfterItsFirstReply() {
        val cache = DiskCache(java.nio.file.Files.createTempDirectory("talaria-cache").toFile())
        val gateway = FakeGateway().also { dashboard.gateway = it }
        gateway.handler = { method, _ -> if (method == "session.create") """{"session_id":"S1","stored_session_id":"K1"}""" else "{}" }
        dashboard.api["/api/sessions/K1/messages"] = {
            FakeDashboard.json(200, """{"session_id":"K1","messages":[{"id":1,"role":"user","content":"hello"},{"id":2,"role":"assistant","content":"Hi there"}]}""")
        }
        val chat = TranscriptViewModel(chats, SettingsApi(fixture.api) { null }, fixture.session, newHttpClient(), null, "", cache = cache, scope = "me")
        chat.setActive(true)
        waitUntil("the chat is connected") { chat.state.link == Link.Ready }
        chat.draft = "hello"
        chat.send()
        waitUntil("the message is sent") { gateway.calls("prompt.submit").isNotEmpty() }
        gateway.event("message.start", "S1", """{"turn_id":"T"}""")
        gateway.event("message.delta", "S1", """{"text":"Hi there","turn_id":"T","segment":0,"offset":0}""")
        gateway.event("message.complete", "S1", """{"text":"Hi there","status":"complete","usage":{"context_used":20000,"context_max":200000}}""")
        waitUntil("the reply is complete") { !chat.state.running && chat.state.items.size == 2 }
        assertEquals("what is on screen is left alone", listOf("live0", "live1"), chat.state.items.map { it.key })
        waitUntil("the chat's last page was read for the cache") { dashboard.count("/api/sessions/K1/messages") == 1 }
        Thread.sleep(200) // the cache is written off the main thread
        chat.setActive(false)

        // Later, from the chat list, with the dashboard down.
        dashboard.api.remove("/api/sessions/K1/messages")
        val again = TranscriptViewModel(chats, SettingsApi(fixture.api) { null }, fixture.session, newHttpClient(), "K1", "", cache = cache, scope = "me")
        waitUntil("the read has failed") { again.state.error != null }
        assertEquals(listOf("m1", "m2"), again.state.items.map { it.key })
        waitUntil("the first reply's context reading returns") { again.state.lastContextUsage == ContextUsage(20_000, 200_000, 10, false) }
    }

    @Test
    fun aReplyJoinedPartWayReplacesThePartOfItAlreadyStored() {
        // The server stores a reply step by step: by the time the chat is opened, the running
        // reply's first text and tool call are stored rows already.
        dashboard.api["/api/sessions/K/messages"] = {
            FakeDashboard.json(
                200,
                """{"session_id":"K","messages":[
                    {"id":1,"role":"user","content":"earlier question"},
                    {"id":2,"role":"assistant","content":"earlier answer"},
                    {"id":3,"role":"user","content":"list the files"},
                    {"id":4,"role":"assistant","content":"Looking.","tool_calls":[{"id":"c1","function":{"name":"terminal","arguments":"{\"command\":\"ls\"}"}}]},
                    {"id":5,"role":"tool","content":"a b","tool_call_id":"c1","tool_name":"terminal"}
                ]}""",
            )
        }
        fun kept(seq: Int, type: String, payload: String) = """{"type":"$type","session_id":"S1","payload":$payload,"seq":$seq}"""
        val events = listOf(
            kept(1, "message.start", """{"turn_id":"T"}"""),
            kept(2, "message.delta", """{"text":"Looking.","turn_id":"T","segment":0,"offset":0}"""),
            kept(3, "tool.start", """{"tool_id":"c1","name":"terminal","context":"ls"}"""),
            kept(4, "tool.complete", """{"tool_id":"c1","name":"terminal","summary":"a b"}"""),
            kept(5, "message.delta", """{"text":"Two fi","turn_id":"T","segment":1,"offset":0}"""),
        )
        val gateway = FakeGateway().also { dashboard.gateway = it }
        gateway.handler = { method, _ ->
            when (method) {
                "session.resume" -> """{"session_id":"S1","session_key":"K","running":true}"""
                "session.events.since" -> """{"events":[${events.joinToString(",")}],"latest_seq":5,"truncated":false}"""
                else -> "{}"
            }
        }
        val chat = TranscriptViewModel(chats, SettingsApi(fixture.api) { null }, fixture.session, newHttpClient(), "K", "A chat")
        chat.setActive(true)
        waitUntil("the running reply is shown") { chat.state.link == Link.Ready && chat.state.running }
        // Stored up to the prompt, then the reply as rebuilt from the server's events: nothing twice.
        assertEquals(listOf("m1", "m2", "m3", "live0", "tc1", "live1"), chat.state.items.map { it.key })
        assertEquals("Two fi", (chat.state.items.last() as AssistantItem).text)
        chat.setActive(false)
    }

    @Test
    fun aReplyJoinedPartWayIsCutWhereItBeginsEvenWhenLaterMessagesAreStored() {
        // While the reply to row 3 runs, the server has already stored a steered message (row 6)
        // and one that waits its turn (row 7). "The last user message" is not where the reply begins.
        var rows = """
            {"id":1,"role":"user","content":"earlier question"},
            {"id":2,"role":"assistant","content":"earlier answer"},
            {"id":3,"role":"user","content":"list the files"},
            {"id":4,"role":"assistant","content":"Looking.","tool_calls":[{"id":"c1","function":{"name":"terminal","arguments":"{}"}}]},
            {"id":5,"role":"tool","content":"a b","tool_call_id":"c1","tool_name":"terminal"},
            {"id":6,"role":"user","content":"[steer note for the model]","display_content":"skip hidden files","display_kind":"steer"},
            {"id":7,"role":"user","content":"then count them"}"""
        dashboard.api["/api/sessions/K/messages"] = { FakeDashboard.json(200, """{"session_id":"K","messages":[$rows]}""") }
        fun kept(seq: Int, type: String, payload: String) = """{"type":"$type","session_id":"S1","payload":$payload,"seq":$seq}"""
        val events = listOf(
            kept(1, "message.start", """{"turn_id":"T"}"""),
            kept(2, "message.delta", """{"text":"Looking.","turn_id":"T","segment":0,"offset":0}"""),
            kept(3, "tool.start", """{"tool_id":"c1","name":"terminal"}"""),
            kept(4, "tool.complete", """{"tool_id":"c1","name":"terminal","summary":"a b"}"""),
        )
        val gateway = FakeGateway().also { dashboard.gateway = it }
        gateway.handler = { method, _ ->
            when (method) {
                "session.resume" -> """{"session_id":"S1","session_key":"K","running":true,"inflight":{"user":"list the files","assistant":"Looking."},"queued":{"user":"then count them"}}"""
                "session.events.since" -> """{"events":[${events.joinToString(",")}],"latest_seq":4,"truncated":false}"""
                else -> "{}"
            }
        }
        val chat = TranscriptViewModel(chats, SettingsApi(fixture.api) { null }, fixture.session, newHttpClient(), "K", "A chat")
        chat.setActive(true)
        waitUntil("the running reply is shown") { chat.state.link == Link.Ready && chat.state.running }
        // Stored up to the message the reply answers; the reply as rebuilt from the server's events;
        // the stored steer after the tool and the waiting message last, once, marked as waiting.
        assertEquals(listOf("m1", "m2", "m3", "live0", "tc1", "m6", "live1"), chat.state.items.map { it.key })
        assertEquals(UserTag.Steered, (chat.state.items.single { it.key == "m6" } as UserItem).tag)
        val waiting = chat.state.items.last() as UserItem
        assertEquals("then count them" to UserTag.Queued, waiting.text to waiting.tag)

        // Its turn comes: the server withdraws the row it wrote on accepting it (7) and writes it again (9).
        rows = rows.replace(""",
            {"id":7,"role":"user","content":"then count them"}""", """,
            {"id":8,"role":"assistant","content":"Two files."},
            {"id":9,"role":"user","content":"then count them"}""")
        gateway.event("message.delta", "S1", """{"text":"Two files.","turn_id":"T","segment":1,"offset":0}""", seq = 5)
        gateway.event("message.complete", "S1", """{"text":"Two files.","status":"complete"}""", seq = 6)
        waitUntil("the transcript was read again at the end of the reply") { chat.state.items.any { it.key == "m9" } }
        assertEquals("the withdrawn row is gone, the steered one is marked", listOf("m1", "m2", "m3", "tc1", "m4", "m6", "m8", "m9").sorted(), chat.state.items.map { it.key }.sorted())
        assertEquals(UserTag.Steered, (chat.state.items.first { it.key == "m6" } as UserItem).tag)
        assertEquals("skip hidden files", (chat.state.items.first { it.key == "m6" } as UserItem).text)
        chat.setActive(false)
    }

    @Test
    fun theBotRosterIsKeptCurrentAndOpensABotsOwnChat() {
        val folder = java.nio.file.Files.createTempDirectory("talaria-cache").toFile()
        val cache = DiskCache(folder)
        val gateway = FakeGateway().also { dashboard.gateway = it }
        var roster = """{"profiles":[
            {"name":"alice","display_name":"Alice","has_avatar":true,"canonical_session":{"id":"a1","resolved_id":"a1","preview":"hi","last_active":100,"message_count":2}},
            {"name":"ghost","ui_meta":{"hermes-bots":{"hidden":true}}},
            {"name":"bob"}]}"""
        gateway.handler = { method, _ ->
            when (method) {
                "profiles.get_asset" -> """{"data":"data:image/png;base64,AQID"}"""
                "profiles.list" -> roster
                "session.list" -> """{"sessions":[{"id":"a1","resolved_id":"a2","title":"Bot Chat"}]}"""
                else -> "{}"
            }
        }
        val decoded = java.util.concurrent.CompletableFuture<List<Byte>>()
        fun model() = BotsViewModel(
            fixture.session, newHttpClient(),
            BotChats(fixture.session, newHttpClient()) { profile -> ChatApi(fixture.api) { profile } },
            cache, "me", retryDelaysMillis = listOf(50), decodeAvatar = { decoded.complete(it.toList()); null },
        )
        val bots = model()
        bots.setActive(true)
        waitUntil("the roster is shown") { bots.state.bots.size == 2 }
        assertEquals("a bot hidden on another client is left out", listOf("alice", "bob"), bots.state.bots.map { it.profile })
        assertEquals("and kept for the Hidden section", listOf("ghost"), bots.state.hiddenBots.map { it.profile })

        assertEquals(listOf<Byte>(1, 2, 3), decoded.get(5, java.util.concurrent.TimeUnit.SECONDS))
        val asset = gateway.calls("profiles.get_asset").single()
        assertEquals("alice", asset["name"]?.toString()?.trim('"'))
        assertEquals("avatar", asset["asset"]?.toString()?.trim('"'))

        val entries = folder.listFiles().orEmpty().toList()
        assertEquals(2, entries.size)
        val previousWrite = 1_600_000_000_000L
        entries.forEach { assertTrue(it.setLastModified(previousWrite)) }
        val activityReads = gateway.calls("session.active_list").size
        gateway.event("sessions.changed", "")
        waitUntil("the unchanged roster was read again") { gateway.calls("session.active_list").size > activityReads }
        assertTrue("the unchanged roster and seen marks were not written again", entries.all { it.lastModified() == previousWrite })

        // The server says chats changed: the roster is read again without being asked.
        roster = """{"profiles":[{"name":"alice","display_name":"Alice"},{"name":"bob"},{"name":"carol"}]}"""
        gateway.event("sessions.changed", "")
        waitUntil("the new bot appears") { bots.state.bots.any { it.profile == "carol" } }

        // A side conversation or a stale read cannot clear the bot's newer reply.
        roster = """{"profiles":[{"name":"alice","canonical_session":{"id":"a2","last_active":200,"message_count":3}},{"name":"bob"},{"name":"carol"}]}"""
        gateway.event("sessions.changed", "")
        waitUntil("the next reply arrives") { bots.state.bots.first { it.profile == "alice" }.chat?.id == "a2" }
        bots.readOwnChat("alice", "side", 300.0)
        bots.readOwnChat("alice", "a2", 150.0)
        assertEquals(100.0, bots.state.seen["alice"])

        // Opening goes by the chat's name, on a connection of its own.
        var opened: String? = null
        bots.open(bots.state.bots.first { it.profile == "alice" }) { opened = it }
        waitUntil("the chat is resolved") { opened != null }
        assertEquals("a2", opened)
        assertEquals("resolution is not a successful history read", 100.0, bots.state.seen["alice"])
        bots.readOwnChat("alice", "a2", 200.0)
        assertEquals(200.0, bots.state.seen["alice"])
        // The shelf can be the first screen to see a bot or its next reply.
        bots.readOwnChat("writer", "w1", 250.0, knownOwn = true)
        bots.readOwnChat("writer", "w1", 180.0, knownOwn = true)
        assertEquals(250.0, bots.state.seen["writer"])
        assertNull(bots.state.opening)
        bots.setActive(false)
        Thread.sleep(200) // the cache is written off the main thread

        // The next time, with the dashboard down, the last roster is still shown.
        dashboard.gateway = null
        val again = model()
        again.setActive(true)
        waitUntil("the read has failed") { again.state.error != null }
        assertEquals(listOf("alice", "bob", "carol"), again.state.bots.map { it.profile })
        again.setActive(false)
        settle(cache)
    }

    @Test
    fun hidingABotMovesItAtOnceAndBackWhenTheServerRefuses() {
        val gateway = FakeGateway().also { dashboard.gateway = it }
        var meta = mapOf("alice" to """{"title":"Alice"}""", "bob" to """{"hidden":true}""")
        var refuse = false
        var failReads = false
        var failReadsAfterWrite = false
        gateway.handler = { method, params ->
            when (method) {
                "profiles.list" -> if (failReads) throw FakeRpcError(5000, "busy") else
                    """{"profiles":[${meta.entries.joinToString(",") { (name, m) -> """{"name":"$name","ui_meta_revisions":{"hermes-bots":1},"ui_meta":{"hermes-bots":$m}}""" }}]}"""
                "profiles.configure" -> if (refuse) """{"ok":true,"applied":{"ui_meta":false}}""" else {
                    val name = params["name"].toString().trim('"')
                    meta = meta + (name to ((params["ui_meta"] as kotlinx.serialization.json.JsonObject)["hermes-bots"]).toString())
                    // Another client adds a bot meanwhile: only a read after the write can show it.
                    if ("carol" !in meta) meta = meta + ("carol" to "{}")
                    if (failReadsAfterWrite) failReads = true
                    """{"ok":true,"applied":{"ui_meta":true}}"""
                }
                else -> "{}"
            }
        }
        val bots = BotsViewModel(
            fixture.session, newHttpClient(),
            BotChats(fixture.session, newHttpClient()) { profile -> ChatApi(fixture.api) { profile } },
            retryDelaysMillis = listOf(50), includeRooms = false,
        )
        bots.setActive(true)
        waitUntil("the roster is shown") { bots.state.bots.map { it.profile } == listOf("alice") }
        assertEquals(listOf("bob"), bots.state.hiddenBots.map { it.profile })

        // Shown again: false, as Hermes Desktop writes it, not a removed key.
        bots.setHidden(bots.state.hiddenBots.single(), false)
        assertEquals("it moves at once", listOf("alice", "bob"), bots.state.bots.map { it.profile }.sorted())
        waitUntil("the server has it") { meta["bob"] == """{"hidden":false}""" }
        waitUntil("the roster was read again after the write") { bots.state.bots.any { it.profile == "carol" } }
        assertTrue(bots.state.hiddenBots.isEmpty())

        // Once the server has the change, a read after it that fails neither undoes it nor says so.
        failReadsAfterWrite = true
        val reads = gateway.calls("profiles.list").size
        bots.setHidden(bots.state.bots.first { it.profile == "carol" }, true)
        waitUntil("the server has it") { meta["carol"] == """{"hidden":true}""" }
        waitUntil("the roster was asked for again") { gateway.calls("profiles.list").size > reads + 1 }
        Thread.sleep(200)
        assertNull(bots.state.hideError)
        assertEquals(listOf("carol"), bots.state.hiddenBots.map { it.profile })
        assertEquals(listOf("alice", "bob"), bots.state.bots.map { it.profile }.sorted())
        failReadsAfterWrite = false
        failReads = false

        // A write the server keeps refusing puts only that bot back and says so.
        refuse = true
        bots.setHidden(bots.state.bots.first { it.profile == "alice" }, true)
        waitUntil("the refusal is shown") { bots.state.hideError != null }
        assertTrue(bots.state.hideError is me.zerot2.talaria.bots.BotMetaNotSaved)
        assertEquals(listOf("alice", "bob"), bots.state.bots.map { it.profile }.sorted())
        assertEquals(listOf("carol"), bots.state.hiddenBots.map { it.profile })
        bots.dismissHideError()
        bots.setActive(false)
    }

    @Test
    fun theCacheKeepsHiddenBotsWithTheirNameAndColour() {
        val cache = DiskCache(java.nio.file.Files.createTempDirectory("talaria-cache").toFile())
        val gateway = FakeGateway().also { dashboard.gateway = it }
        var meta = mapOf("alice" to """{"title":"Alice"}""", "ghost" to """{"title":"Ghost","color":"#4b94dd","hidden":true}""")
        gateway.handler = { method, params ->
            when (method) {
                "profiles.list" -> """{"profiles":[${meta.entries.joinToString(",") { (name, m) -> """{"name":"$name","ui_meta_revisions":{"hermes-bots":1},"ui_meta":{"hermes-bots":$m}}""" }}]}"""
                "profiles.configure" -> {
                    val name = params["name"].toString().trim('"')
                    meta = meta + (name to ((params["ui_meta"] as kotlinx.serialization.json.JsonObject)["hermes-bots"]).toString())
                    """{"ok":true,"applied":{"ui_meta":true}}"""
                }
                else -> "{}"
            }
        }
        fun model() = BotsViewModel(
            fixture.session, newHttpClient(),
            BotChats(fixture.session, newHttpClient()) { profile -> ChatApi(fixture.api) { profile } },
            cache, "me", retryDelaysMillis = listOf(50), includeRooms = false,
        )
        fun cached() = runBlocking { cache.read("me", me.zerot2.talaria.ui.bots.BOTS_CACHE_KEY, kotlinx.serialization.builtins.ListSerializer(me.zerot2.talaria.bots.Bot.serializer())) }.orEmpty()
        val bots = model()
        bots.setActive(true)
        waitUntil("the roster is shown") { bots.state.bots.map { it.profile } == listOf("alice") }
        waitUntil("the whole roster is cached") { cached().size == 2 }
        val ghost = cached().single { it.profile == "ghost" }
        assertTrue(ghost.hidden)
        assertEquals("Ghost", ghost.title)
        assertEquals("#4b94dd", ghost.color)

        // The list shows a pin at once; the cache takes it when the server's roster says so, though
        // the list already looked that way.
        bots.setPinned(bots.state.bots.single(), true)
        assertTrue(bots.state.bots.single().pinned)
        waitUntil("the pin is cached") { cached().single { it.profile == "alice" }.pinned }
        bots.setActive(false)

        // The next time, before any read, the hidden bot waits under Hidden with its name and colour.
        dashboard.gateway = null
        val again = model()
        // The inactive model loads seen marks after showing the roster. Finish both reads before
        // tearDown resets Main, or the last read can resume in the next test.
        runBlocking { withTimeout(5_000) { again.viewModelScope.coroutineContext.job.children.forEach { it.join() } } }
        assertTrue(again.state.loaded)
        assertEquals(listOf("alice"), again.state.bots.map { it.profile })
        val hidden = again.state.hiddenBots.single()
        assertEquals("Ghost", hidden.title)
        assertEquals("#4b94dd", hidden.color)
        settle(cache)
    }

    @Test
    fun aFirstReadThatFailsShowsTheErrorNotAnEmptyList() {
        dashboard.api["/api/sessions"] = { FakeDashboard.json(200, """{"sessions":[],"total":0,"storage":{"default":"corrupt"}}""") }
        val model = ChatListViewModel(chats)
        waitUntil("the read has finished") { model.state.loaded }
        assertTrue(model.state.chats.isEmpty())
        assertTrue(model.state.error != null)
    }

    @Test
    fun transcriptReadsBackwardsAndJoinsAToolResultToACallOnAnOlderPage() {
        // 121 stored rows: ids 1..121. Row 1 is a tool call whose result is row 2, so the newest
        // page (rows 2..121) starts with a result whose call arrives only with the older page.
        fun row(id: Int) = when (id) {
            1 -> """{"id":1,"role":"assistant","content":null,"tool_calls":[{"id":"call_1","function":{"name":"terminal","arguments":"{\"command\":\"ls\"}"}}]}"""
            2 -> """{"id":2,"role":"tool","content":"file.txt","tool_call_id":"call_1","tool_name":"terminal"}"""
            else -> """{"id":$id,"role":"${if (id % 2 == 1) "user" else "assistant"}","content":"message $id"}"""
        }
        dashboard.api["/api/sessions/old-id/messages"] = { url ->
            assertEquals("0", url.queryParameter("offset"))
            // The newest page also repeats nothing; the server resolves the id to the newest segment.
            FakeDashboard.json(200, """{"session_id":"tip-id","messages":[${(2..121).joinToString(",", transform = ::row)}]}""")
        }
        dashboard.api["/api/sessions/tip-id/messages"] = { url ->
            assertEquals("120", url.queryParameter("offset"))
            // Overlaps the first page by one row, as happens when a message arrived in between.
            FakeDashboard.json(200, """{"session_id":"tip-id","messages":[${(1..2).joinToString(",", transform = ::row)}]}""")
        }

        val model = TranscriptViewModel(chats, SettingsApi(fixture.api) { null }, fixture.session, newHttpClient(), "old-id", "A chat")
        waitUntil("the newest page is shown") { model.state.loaded }
        assertEquals(120, model.state.items.size)
        assertEquals(ToolItem("m2", "terminal", "", "", "", "file.txt"), model.state.items.first())
        assertEquals("m121", model.state.items.last().key)

        model.loadOlder()
        waitUntil("the older page is shown") { model.state.items.first().key == "tcall_1" && !model.state.loadingOlder }
        assertEquals(120, model.state.items.size)
        assertEquals("file.txt", (model.state.items.first() as ToolItem).result)
        assertEquals("ls", (model.state.items.first() as ToolItem).summary)

        // Fewer rows than a page came back, so there is nothing older to ask for.
        model.loadOlder()
        Thread.sleep(100)
        assertEquals(2, dashboard.seen.size)
    }

    @Test
    fun findPublishesTheOlderPagesTogether() {
        val lastPageRequested = java.util.concurrent.CountDownLatch(1)
        val remaining = java.util.concurrent.CountDownLatch(1)
        dashboard.api["/api/sessions/K/messages"] = { url ->
            val offset = url.queryParameter("offset")!!.toInt()
            val latest = 241 - offset
            if (offset == 240) {
                lastPageRequested.countDown()
                check(remaining.await(5, java.util.concurrent.TimeUnit.SECONDS))
            }
            val messages = (maxOf(1, latest - 119)..latest).joinToString(",") { id ->
                """{"id":$id,"role":"user","content":"line $id"}"""
            }
            FakeDashboard.json(200, """{"session_id":"K","messages":[$messages]}""")
        }
        val model = TranscriptViewModel(chats, SettingsApi(fixture.api) { null }, fixture.session, newHttpClient(), "K", "Chat")
        waitUntil("the newest page is shown") { model.state.items.size == 120 }
        onMain { model.openFind("line 1") }
        try {
            assertTrue(lastPageRequested.await(5, java.util.concurrent.TimeUnit.SECONDS))
            assertEquals(120, model.state.items.size)
        } finally {
            remaining.countDown()
        }
        waitUntil("every page is searchable") { model.state.find?.reading == false }
        assertEquals(241, model.state.items.size)
        assertEquals("m1", model.state.items.first().key)
    }

    @Test
    fun aTranscriptThatCannotBeReadCanBeRetried() {
        val model = TranscriptViewModel(chats, SettingsApi(fixture.api) { null }, fixture.session, newHttpClient(), "missing", "A chat")
        waitUntil("the read has failed") { model.state.error != null }
        assertTrue(!model.state.loaded)

        dashboard.api["/api/sessions/missing/messages"] = { FakeDashboard.json(200, """{"session_id":"missing","messages":[{"id":1,"role":"user","content":"hi"}]}""") }
        model.loadOlder()
        waitUntil("the retry has succeeded") { model.state.loaded }
        assertEquals("m1", model.state.items.single().key)
        assertNull(model.state.error)
    }

    /** Runs [action] on the stand-in main thread, as a tap would. */
    private fun onMain(action: () -> Unit) = runBlocking(Dispatchers.Main) { action() }

    @Test
    fun aReactionIsShownAtOnceAndPutBackWhenTheServerRefuses() {
        dashboard.api["/api/sessions/K/messages"] = {
            FakeDashboard.json(
                200,
                """{"session_id":"K","messages":[
                    {"id":1,"role":"user","content":"hi"},
                    {"id":2,"role":"assistant","content":"hello","display_metadata":{"reactions":[{"emoji":"🎉","author":"agent","at":1.0}]}}
                ]}""",
            )
        }
        val agents = Reaction("🎉", "agent")
        var mine: String? = null
        var refuse = false
        val gateway = FakeGateway().also { dashboard.gateway = it }
        gateway.handler = { method, params ->
            when (method) {
                "session.resume" -> """{"session_id":"S1","session_key":"K","running":false}"""
                "prompt.submit" -> """{"status":"streaming"}"""
                "message.react" -> {
                    if (refuse) throw FakeRpcError(4040, "no such message")
                    // As the server does: the same emoji again takes it off.
                    val emoji = params.string("emoji")
                    mine = emoji.takeIf { it != mine }
                    val user = mine?.let { """,{"emoji":"$it","author":"user","at":2.0}""" }.orEmpty()
                    """{"row_id":${params["row_id"] ?: 9},"reactions":[{"emoji":"🎉","author":"agent"}$user]}"""
                }
                else -> "{}"
            }
        }
        val chat = TranscriptViewModel(chats, SettingsApi(fixture.api) { null }, fixture.session, newHttpClient(), "K", "A chat")
        chat.setActive(true)
        waitUntil("the chat is attached") { chat.state.link == Link.Ready && chat.state.loaded }
        fun reactions(key: String) = (chat.state.items.first { it.key == key } as AssistantItem).reactions
        assertEquals(listOf(agents), reactions("m2"))
        assertTrue(chat.state.canReact(chat.state.items.last()))
        assertTrue("only replies take a reaction from here", !chat.state.canReact(chat.state.items.first()))

        onMain {
            chat.react("m2", "👍")
            assertEquals("shown before the server has answered", listOf(agents, Reaction("👍")), reactions("m2"))
        }
        waitUntil("the server was told") { gateway.calls("message.react").size == 1 }
        assertEquals("""{"session_id":"S1","row_id":2,"emoji":"👍"}""", gateway.calls("message.react").single().toString())

        onMain { chat.react("m2", "👍") }
        waitUntil("the same emoji again took it off") { gateway.calls("message.react").size == 2 && reactions("m2") == listOf(agents) }

        refuse = true
        onMain { chat.react("m2", "❤️") }
        waitUntil("the refusal is shown") { chat.state.actionError != null }
        assertEquals("as it was before the pick", listOf(agents), reactions("m2"))
        refuse = false

        // From another device: shown without anything being asked.
        gateway.event("message.reaction", "S1", """{"row_id":2,"role":"assistant","reactions":[{"emoji":"😂","author":"user"}]}""")
        waitUntil("the reaction from elsewhere is shown") { reactions("m2") == listOf(Reaction("😂")) }

        // A reply seen live has no row id yet: the server is told "the newest reply", and says which row that was.
        onMain {
            chat.draft = "more"
            chat.send()
        }
        waitUntil("the message was sent") { gateway.calls("prompt.submit").isNotEmpty() }
        gateway.event("message.start", "S1", """{"turn_id":"T"}""")
        gateway.event("message.delta", "S1", """{"text":"Sure.","turn_id":"T","segment":0,"offset":0}""")
        waitUntil("the reply is streaming") { (chat.state.items.last() as? AssistantItem)?.text == "Sure." }
        val fresh = chat.state.items.last()
        assertTrue("not while it is being written", !chat.state.canReact(fresh))
        gateway.event("message.complete", "S1", """{"text":"Sure.","status":"complete"}""")
        waitUntil("the reply ended") { !chat.state.running }
        assertTrue(chat.state.canReact(chat.state.items.last()))
        assertTrue("an earlier stored reply still can", chat.state.canReact(chat.state.items.first { it.key == "m2" }))
        mine = null
        onMain { chat.react(fresh.key, "👍") }
        waitUntil("the live reply has the reaction") { gateway.calls("message.react").size == 4 && reactions(fresh.key).size == 2 }
        assertEquals("""{"session_id":"S1","newest_role":"assistant","emoji":"👍"}""", gateway.calls("message.react").last().toString())
        onMain { chat.react(fresh.key, "❤️") }
        waitUntil("the second pick was sent") { gateway.calls("message.react").size == 5 }
        assertEquals("by its row, now that it is known", """{"session_id":"S1","row_id":9,"emoji":"❤️"}""", gateway.calls("message.react").last().toString())
        chat.setActive(false)
    }

    @Test
    fun aBranchReadsTheWholeChatAndAsksForTheNewOneToBeOpened() {
        // 125 stored rows; the screen holds the newest 120. Rows 2 and 3 are a tool call and its result.
        fun row(id: Int) = when (id) {
            2 -> """{"id":2,"role":"assistant","content":null,"tool_calls":[{"id":"c1","function":{"name":"terminal","arguments":"{}"}}]}"""
            3 -> """{"id":3,"role":"tool","content":"a b","tool_call_id":"c1","tool_name":"terminal"}"""
            else -> """{"id":$id,"role":"${if (id % 2 == 1) "user" else "assistant"}","content":"message $id"}"""
        }
        var extra = emptyList<String>()
        dashboard.api["/api/sessions/K/messages"] = { url ->
            val all = (1..125).map(::row) + extra
            val offset = url.queryParameter("offset")!!.toInt()
            val page = all.dropLast(offset).takeLast(120)
            FakeDashboard.json(200, """{"session_id":"K","messages":[${page.joinToString(",")}]}""")
        }
        val gateway = FakeGateway().also { dashboard.gateway = it }
        gateway.handler = { method, _ ->
            when (method) {
                "session.resume" -> """{"session_id":"S1","session_key":"K","running":false}"""
                "session.create" -> """{"session_id":"S2","stored_session_id":"K2"}"""
                "prompt.submit" -> """{"status":"streaming"}"""
                else -> "{}"
            }
        }
        val chat = TranscriptViewModel(chats, SettingsApi(fixture.api) { null }, fixture.session, newHttpClient(), "K", "A chat")
        chat.setActive(true)
        waitUntil("the chat is attached") { chat.state.link == Link.Ready && chat.state.loaded }
        assertEquals("only the newest page is held", "m6", chat.state.items.first().key)

        onMain { chat.branchFrom("m124") }
        waitUntil("the branch was made") { chat.state.branched != null }
        assertEquals("K2", chat.state.branched)
        val create = gateway.calls("session.create").single()
        assertEquals("K", create.string("parent_session_id"))
        val seeds = create["messages"] as JsonArray
        // Rows 1 to 124 without the tool call and its result, which have no text of their own.
        assertEquals(122, seeds.size)
        assertEquals("""{"role":"user","content":"message 1"}""", seeds.first().toString())
        assertEquals("""{"role":"assistant","content":"message 124"}""", seeds.last().toString())
        assertEquals("this chat is still this chat", "K", chat.storedId)
        onMain { chat.branchOpened() }
        assertNull(chat.state.branched)

        // A reply seen live only: found among the stored rows by what it says.
        onMain {
            chat.draft = "one more"
            chat.send()
        }
        waitUntil("the message was sent") { gateway.calls("prompt.submit").isNotEmpty() }
        gateway.event("message.start", "S1", """{"turn_id":"T"}""")
        gateway.event("message.delta", "S1", """{"text":"Fresh answer.","turn_id":"T","segment":0,"offset":0}""")
        waitUntil("the reply is streaming") { (chat.state.items.last() as? AssistantItem)?.text == "Fresh answer." }
        val fresh = chat.state.items.last().key
        onMain { chat.branchFrom(fresh) }
        Thread.sleep(100)
        assertNull(chat.state.pendingBranch)
        onMain {
            chat.branchFrom("m124")
            assertEquals(124L, chat.state.pendingBranch)
            chat.cancelBranch()
            assertNull(chat.state.pendingBranch)
        }
        assertEquals("no branch while a reply is being written", 1, gateway.calls("session.create").size)
        gateway.event("message.complete", "S1", """{"text":"Fresh answer.","status":"complete"}""")
        waitUntil("the reply ended") { !chat.state.running }

        onMain { chat.branchFrom(fresh) }
        waitUntil("the app said the reply is not stored yet") { chat.state.actionError is NothingToBranch }
        extra = listOf("""{"id":126,"role":"user","content":"one more"}""", """{"id":127,"role":"assistant","content":"Fresh answer."}""")
        onMain { chat.branchFrom(fresh) }
        waitUntil("the second branch was made") { chat.state.branched != null }
        val second = gateway.calls("session.create").last()["messages"] as JsonArray
        assertEquals(125, second.size)
        assertEquals("""{"role":"assistant","content":"Fresh answer."}""", second.last().toString())

        onMain { chat.branchOpened() }
        gateway.event("message.start", "S1", """{"turn_id":"T2"}""")
        waitUntil("another turn is running") { chat.state.running }
        onMain {
            chat.branchFrom("m124")
            assertEquals(124L, chat.state.pendingBranch)
            chat.setActive(false)
            assertNull(chat.state.pendingBranch)
        }
    }

    @Test
    fun aMessageWrittenDuringAReplyWaitsInTheAppAndCanBeChangedUntilItIsSent() {
        dashboard.api["/api/sessions/K/messages"] = { FakeDashboard.json(200, """{"session_id":"K","messages":[{"id":1,"role":"user","content":"hi"},{"id":2,"role":"assistant","content":"hello"}]}""") }
        val gateway = FakeGateway().also { dashboard.gateway = it }
        gateway.handler = { method, _ ->
            when (method) {
                "session.resume" -> """{"session_id":"S1","session_key":"K","running":false}"""
                "prompt.submit" -> """{"status":"streaming"}"""
                "session.interrupt" -> """{"status":"interrupted"}"""
                else -> "{}"
            }
        }
        val chat = TranscriptViewModel(chats, SettingsApi(fixture.api) { null }, fixture.session, newHttpClient(), "K", "A chat")
        chat.setActive(true)
        waitUntil("the chat is attached") { chat.state.link == Link.Ready && chat.state.loaded }
        fun submitted() = gateway.calls("prompt.submit").map { it.string("text") to (it["queued"]?.toString() == "true") }
        fun write(text: String, mode: SendMode = SendMode.Auto) = onMain {
            chat.draft = text
            chat.send(mode)
        }
        var turn = 0
        fun replyStarts() {
            turn++
            gateway.event("message.start", "S1", """{"turn_id":"T$turn"}""")
            waitUntil("the reply is running") { chat.state.running }
        }
        fun replyEnds(status: String = "complete") = gateway.event("message.complete", "S1", """{"text":"done $turn","status":"$status"}""")

        write("first")
        waitUntil("the first message was sent") { submitted().size == 1 }
        replyStarts()

        // Written while the reply runs: kept here, the server hears nothing.
        write("second", SendMode.Queue)
        write("third", SendMode.Queue)
        assertEquals(listOf("second", "third"), chat.state.waiting.map { it.text })
        assertEquals("", chat.draft)
        onMain { chat.editWaiting(chat.state.waiting.first().key) }
        assertEquals("taken back into the field", "second", chat.draft)
        write("second, reworded", SendMode.Queue)
        onMain {
            chat.draft = "new draft"
            val key = chat.state.waiting.first { it.text == "third" }.key
            chat.removeWaiting(key)
            chat.removeWaiting(key)
        }
        assertEquals("new draft\nthird", chat.draft)
        assertEquals(listOf("second, reworded"), chat.state.waiting.map { it.text })
        Thread.sleep(100)
        assertEquals("nothing was sent meanwhile", 1, submitted().size)

        // The reply ends: the waiting message goes out as an ordinary message.
        replyEnds()
        waitUntil("the waiting message was sent") { submitted().size == 2 }
        assertEquals("second, reworded" to false, submitted().last())
        assertTrue(chat.state.waiting.isEmpty())

        // Stop ends only the reply: what waits goes out once it has ended, one at a time.
        replyStarts()
        write("after the stop", SendMode.Queue)
        write("after that", SendMode.Queue)
        onMain { chat.stop() }
        waitUntil("the server was asked to stop") { gateway.calls("session.interrupt").size == 1 }
        assertTrue("nothing is held back", !chat.state.waitingHeld)
        Thread.sleep(100)
        assertEquals("nothing was sent before the stopped reply ended", 2, submitted().size)
        replyEnds("interrupted")
        waitUntil("the first waiting message was sent") { submitted().size == 3 }
        assertEquals("after the stop" to false, submitted().last())
        assertEquals(listOf("after that"), chat.state.waiting.map { it.text })
        assertTrue(!chat.state.waitingHeld)
        replyStarts()
        replyEnds()
        waitUntil("the next one was sent after its reply") { submitted().size == 4 }
        assertEquals("after that" to false, submitted().last())
        assertTrue(chat.state.waiting.isEmpty())

        // Leaving the chat while a reply runs: the server's queue takes over what waits.
        replyStarts()
        write("for later", SendMode.Queue)
        onMain { chat.setActive(false) }
        waitUntil("the waiting message was handed to the server") { submitted().size == 5 }
        assertEquals("for later" to true, submitted().last())
        waitUntil("nothing waits here any more") { chat.state.waiting.isEmpty() }
    }

    @Test
    fun aLongPasteBecomesAFileThatCanBeChangedOrPutBack() {
        val chat = TranscriptViewModel(chats, SettingsApi(fixture.api) { null }, fixture.session, newHttpClient(), null, "")
        val log = "line of a log\n".repeat(400)
        onMain {
            chat.onDraftChange("See ")
            chat.onDraftChange("See $log")
        }
        assertEquals("the message keeps what was typed", "See ", chat.draft)
        val file = chat.pickedFiles.single()
        assertEquals(log, file.pastedText)
        assertTrue(file.name, me.zerot2.talaria.chat.isPastedName(file.name))
        assertEquals("text/plain", file.outgoing.mime)

        onMain { chat.editPaste(file, "shorter") }
        val edited = chat.pickedFiles.single()
        assertEquals("the same file, with the new text", file.name to "shorter", edited.name to String(edited.outgoing.bytes))
        onMain { chat.putBackPaste(edited) }
        assertTrue(chat.pickedFiles.isEmpty())
        assertEquals("See\nshorter", chat.draft)

        // Ordinary typing, and a paste when no more files fit, stay in the message.
        onMain { chat.onDraftChange("typed") }
        assertEquals("typed", chat.draft)
        onMain {
            repeat(4) { chat.onDraftChange(chat.draft + "p$it".repeat(2_000)) }
            chat.onDraftChange(chat.draft + "q".repeat(3_500))
        }
        assertEquals(4, chat.pickedFiles.size)
        assertTrue(chat.draft.endsWith("q".repeat(3_500)))
    }

    /** A chat whose transcript is read as [reads] give it, one after another; the last one stays. */
    private fun chatReadAs(vararg reads: String, resume: String = """{"session_id":"S1","session_key":"K","running":false}"""): Pair<java.util.concurrent.atomic.AtomicInteger, FakeGateway> {
        val gateway = FakeGateway().also { dashboard.gateway = it }
        val read = java.util.concurrent.atomic.AtomicInteger()
        dashboard.api["/api/sessions/K/messages"] = {
            val rows = reads[minOf(read.getAndIncrement(), reads.size - 1)]
            FakeDashboard.json(200, """{"session_id":"K","messages":[$rows]}""")
        }
        gateway.handler = { method, _ -> if (method == "session.resume") resume else "{}" }
        return read to gateway
    }

    private val asked = """{"id":2,"role":"user","content":"Original words"}"""
    private val replied = """$asked,{"id":3,"role":"assistant","content":"Original reply"}"""

    private fun aMessageFromAnotherClientAppearsWithoutLeavingTheChat(authority: Boolean) {
        val incoming = """$replied,{"id":4,"role":"user","content":"Sent from the web"}"""
        val (reads, gateway) = chatReadAs(replied, incoming)
        if (authority) gateway.readyPayload = """{"session_authority":true,"change_events":true,"replay_epoch":"E1"}"""
        val chat = TranscriptViewModel(chats, SettingsApi(fixture.api) { null }, fixture.session, newHttpClient(), "K", "Chat")
        chat.setActive(true)
        try {
            waitUntil("chat is attached") { chat.state.link == Link.Ready }
            assertEquals(1, reads.get())
            gateway.event("sessions.changed", "")
            waitUntil("new message is visible") { chat.state.items.any { it.key == "m4" } }
            assertEquals(1, chat.state.items.count { it.key == "m4" })
            assertEquals("Sent from the web", (chat.state.items.last() as UserItem).text)
            assertNull(chat.state.error)
        } finally {
            chat.setActive(false)
        }
    }

    @Test fun aWebMessageAppearsOnTheLegacyDashboard() =
        aMessageFromAnotherClientAppearsWithoutLeavingTheChat(authority = false)

    @Test fun aWebMessageAppearsOnTheSessionAuthorityGateway() =
        aMessageFromAnotherClientAppearsWithoutLeavingTheChat(authority = true)

    @Test fun aLiveReplyCoalescesStoreNoticesAndReadsAnotherClientsMessageAtTheEnd() {
        val incoming = """$replied,{"id":4,"role":"user","content":"Sent from the web"}"""
        val (reads, gateway) = chatReadAs(replied, incoming)
        val chat = TranscriptViewModel(chats, SettingsApi(fixture.api) { null }, fixture.session, newHttpClient(), "K", "Chat")
        onMain { chat.setActive(true) }
        try {
            waitUntil("chat is attached") { chat.state.link == Link.Ready }
            gateway.event("message.start", "S1")
            waitUntil("the live turn is running") { chat.state.running }
            repeat(3) {
                gateway.event("sessions.changed", "")
                Thread.sleep(200)
            }
            assertEquals(1, reads.get())
            gateway.event("message.complete", "S1", """{"text":"Done","status":"complete"}""")
            // The store watcher can publish the final change after the completion frame.
            Thread.sleep(450)
            gateway.event("sessions.changed", "")
            waitUntil("the other client's stored input is shown") { chat.state.items.any { it.key == "m4" } }
            Thread.sleep(800)
            assertEquals(2, reads.get())
            assertEquals(1, chat.state.items.count { it.key == "m4" })
        } finally {
            onMain { chat.setActive(false) }
        }
    }

    private fun anotherClientsMessageAfterReconnect(failDuringAttach: Boolean) {
        val incoming = """$replied,{"id":4,"role":"user","content":"Sent from the web"}"""
        val (reads, gateway) = chatReadAs(replied, incoming)
        if (failDuringAttach) {
            val page = dashboard.api.getValue("/api/sessions/K/messages")
            dashboard.api["/api/sessions/K/messages"] = { url ->
                if (gateway.connections.get() in 2..3 && reads.get() == gateway.connections.get() - 1) {
                    reads.incrementAndGet()
                    FakeDashboard.json(503, """{"detail":"Store temporarily unavailable"}""")
                } else {
                    page(url)
                }
            }
            val answer = gateway.handler
            gateway.handler = { method, params ->
                // The second socket learns that the reply ended and drops before publishing Ready.
                if (method == "subagent.list" && gateway.connections.get() == 2) gateway.drop()
                answer(method, params)
            }
        }
        val chat = TranscriptViewModel(chats, SettingsApi(fixture.api) { null }, fixture.session, newHttpClient(), "K", "Chat")
        onMain { chat.setActive(true) }
        try {
            waitUntil("chat is attached") { chat.state.link == Link.Ready }
            gateway.event("message.start", "S1")
            waitUntil("the live turn is running") { chat.state.running }
            gateway.event("sessions.changed", "")
            // A following frame makes sure the notice was processed before the socket is lost.
            gateway.event("message.delta", "S1", """{"text":"Still writing"}""")
            waitUntil("the frame after the notice arrived") { chat.state.items.any { it is AssistantItem && it.text == "Still writing" } }
            assertEquals(1, reads.get())
            gateway.drop()
            val connections = if (failDuringAttach) 3 else 2
            waitUntil("the chat resumes already idle") { gateway.connections.get() == connections && chat.state.link == Link.Ready && !chat.state.running }
            waitUntil("the other client's stored input is shown") { chat.state.items.any { it.key == "m4" } }
            Thread.sleep(800)
            assertEquals(if (failDuringAttach) 4 else 2, reads.get())
            assertEquals("Sent from the web", (chat.state.items.single { it.key == "m4" } as UserItem).text)
        } finally {
            onMain { chat.setActive(false) }
        }
    }

    @Test fun aHeldStoreNoticeIsCoveredByTheReconnectReadWhenTheReplyIsOver() =
        anotherClientsMessageAfterReconnect(failDuringAttach = false)

    @Test fun aHeldStoreNoticeIsReadWhenTheChatBecomesReadyAfterTheReplyEndedOffline() =
        anotherClientsMessageAfterReconnect(failDuringAttach = true)

    @Test fun aReplyThatEndedBetweenReadingTheChatAndConnectingIsReadToItsEnd() {
        // Read while the reply was being written; over by the time the chat is attached to.
        val (read, _) = chatReadAs(asked, replied)
        val model = TranscriptViewModel(chats, SettingsApi(fixture.api) { null }, fixture.session, newHttpClient(), "K", "Chat")
        model.setActive(true)
        try {
            waitUntil("the end of the reply is shown") { model.state.link == Link.Ready && model.state.items.any { it.key == "m3" } }
            assertEquals("read once more, and no more than that", 2, read.get())
        } finally {
            model.setActive(false)
        }
    }

    private val helloTurn = """$replied,{"id":4,"role":"user","content":"Hello there","timestamp":20},
        {"id":5,"role":"assistant","content":"Looking.","timestamp":21,
         "tool_calls":[{"id":"c1","function":{"name":"terminal","arguments":"{\"command\":\"sleep 1\"}"}}]},
        {"id":6,"role":"tool","tool_call_id":"c1","content":"ok"},
        {"id":7,"role":"assistant","content":"Done","timestamp":22}"""
    private val helloReceipt = ""","persisted_turn":{"row_ids":[4,5,6,7],"complete":true,"user_row_id":4,
        "user_row_ids":[4],"final_assistant_row_id":7}"""

    private fun chatOf(gateway: FakeGateway, authority: Boolean): TranscriptViewModel {
        if (authority) gateway.readyPayload = """{"session_authority":true,"change_events":true,"replay_epoch":"E1"}"""
        return TranscriptViewModel(chats, SettingsApi(fixture.api) { null }, fixture.session, newHttpClient(), "K", "Chat")
    }

    private fun TranscriptViewModel.shown(words: String) =
        state.items.count { (it is UserItem && it.text == words) || (it is AssistantItem && it.text == words) }

    /** Sends [words], then plays a reply to it: [during] happens between its start and its end. */
    private fun sendAndReply(chat: TranscriptViewModel, gateway: FakeGateway, words: String, reply: String,
                             receipt: String = "", during: () -> Unit = {}) {
        val sent = gateway.calls("prompt.submit").size
        onMain {
            chat.draft = words
            chat.send()
        }
        waitUntil("the message is sent") { gateway.calls("prompt.submit").size == sent + 1 }
        during()
        gateway.event("message.delta", "S1", """{"text":"$reply"}""")
        gateway.event("message.complete", "S1", """{"text":"$reply","status":"complete"$receipt}""")
        waitUntil("the reply ended") { !chat.state.running && chat.state.items.any { it is AssistantItem && it.text == reply } }
    }

    private fun playHello(gateway: FakeGateway, also: () -> Unit = {}) {
        gateway.event("message.start", "S1", """{"turn_id":"T"}""")
        gateway.event("message.delta", "S1", """{"text":"Looking.","turn_id":"T","segment":0,"offset":0}""")
        gateway.event("tool.start", "S1", """{"tool_id":"c1","name":"terminal","context":"sleep 1"}""")
        gateway.event("tool.complete", "S1", """{"tool_id":"c1","name":"terminal","result_text":"ok"}""")
        also()
        gateway.event("message.delta", "S1", """{"text":"Do","turn_id":"T","segment":1,"offset":0}""")
    }

    private fun aSentMessageShowsOnceAfterTheReplyIsRead(authority: Boolean, receipt: Boolean) {
        val (reads, gateway) = chatReadAs(replied, helloTurn)
        val chat = chatOf(gateway, authority)
        onMain { chat.setActive(true) }
        try {
            waitUntil("chat is attached") { chat.state.link == Link.Ready }
            sendAndReply(chat, gateway, "Hello there", "Done", if (receipt) helloReceipt else "") { playHello(gateway) }
            waitUntil("the stored turn is read") { reads.get() == 2 && chat.state.items.any { it.key == "m7" } }
            assertEquals(listOf("m2", "m3", "m4", "m5", "tc1", "m7"), chat.state.items.map { it.key })
            assertEquals(listOf(1, 1, 1), listOf("Hello there", "Looking.", "Done").map { chat.shown(it) })
            assertEquals("the stored time is shown", 20.0, (chat.state.items[2] as UserItem).time, 0.0)
        } finally {
            onMain { chat.setActive(false) }
        }
    }

    @Test fun aSentMessageShowsOnceAfterTheReplyIsReadOnTheLegacyDashboard() =
        aSentMessageShowsOnceAfterTheReplyIsRead(authority = false, receipt = true)

    @Test fun aSentMessageShowsOnceAfterTheReplyIsReadOnTheSessionAuthorityGateway() =
        aSentMessageShowsOnceAfterTheReplyIsRead(authority = true, receipt = true)

    @Test fun aSentMessageWithoutAReceiptShowsOnceAfterTheReplyIsRead() =
        aSentMessageShowsOnceAfterTheReplyIsRead(authority = false, receipt = false)

    @Test fun aSentMessageShowsOnceWhenAnIdleStoreNoticeReadsItsTurn() {
        // The read at the reply's end comes before the turn is written; a later notice reads it.
        val (reads, gateway) = chatReadAs(replied, replied, helloTurn)
        val chat = chatOf(gateway, authority = false)
        onMain { chat.setActive(true) }
        try {
            waitUntil("chat is attached") { chat.state.link == Link.Ready }
            sendAndReply(chat, gateway, "Hello there", "Done", helloReceipt) { playHello(gateway) }
            waitUntil("the reply's end was read") { reads.get() == 2 }
            Thread.sleep(200)
            assertEquals(listOf(1, 1, 1), listOf("Hello there", "Looking.", "Done").map { chat.shown(it) })
            gateway.event("sessions.changed", "")
            waitUntil("the stored turn is read") { reads.get() == 3 && chat.state.items.any { it.key == "m7" } }
            assertEquals(listOf("m2", "m3", "m4", "m5", "tc1", "m7"), chat.state.items.map { it.key })
        } finally {
            onMain { chat.setActive(false) }
        }
    }

    @Test fun aNoticeAndAnAgentsCardStayWhereTheyHappenedWhenTheTurnIsRead() {
        val (reads, gateway) = chatReadAs(replied, helloTurn)
        val chat = chatOf(gateway, authority = false)
        onMain { chat.setActive(true) }
        try {
            waitUntil("chat is attached") { chat.state.link == Link.Ready }
            sendAndReply(chat, gateway, "Hello there", "Done", helloReceipt) {
                playHello(gateway) {
                    gateway.event("notice", "S1", """{"message":"Heads up"}""")
                    gateway.event("subagent.start", "S1", """{"subagent_id":"sa-0","goal":"Find A"}""")
                }
            }
            waitUntil("the stored turn is read") { reads.get() == 2 && chat.state.items.any { it.key == "m7" } }
            val keys = chat.state.items.map { it.key }
            assertEquals(listOf("m2", "m3", "m4", "m5", "tc1"), keys.take(5))
            assertTrue(keys.toString(), chat.state.items[5] is me.zerot2.talaria.chat.NoticeItem)
            assertEquals(listOf("asa-0", "m7"), keys.drop(6))
        } finally {
            onMain { chat.setActive(false) }
        }
    }

    @Test fun theSameWordsSentTwiceStayTwo() {
        val first = """$replied,{"id":4,"role":"user","content":"ok","timestamp":20},{"id":5,"role":"assistant","content":"Fine","timestamp":21}"""
        val both = """$first,{"id":6,"role":"user","content":"ok","timestamp":30},{"id":7,"role":"assistant","content":"Fine","timestamp":31}"""
        val (reads, gateway) = chatReadAs(replied, first, first, both)
        val chat = chatOf(gateway, authority = false)
        onMain { chat.setActive(true) }
        try {
            waitUntil("chat is attached") { chat.state.link == Link.Ready }
            sendAndReply(chat, gateway, "ok", "Fine", ""","persisted_turn":{"row_ids":[4,5],"user_row_ids":[4],"final_assistant_row_id":5}""")
            waitUntil("the first turn is read") { reads.get() == 2 && chat.state.items.any { it.key == "m5" } }
            // The second has no receipt, and is not stored when the chat is read after it.
            sendAndReply(chat, gateway, "ok", "Fine")
            waitUntil("the second reply's end was read") { reads.get() == 3 }
            Thread.sleep(200)
            assertEquals(listOf(2, 2), listOf("ok", "Fine").map { chat.shown(it) })
            gateway.event("sessions.changed", "")
            waitUntil("both turns are read") { reads.get() == 4 && chat.state.items.any { it.key == "m7" } }
            assertEquals(listOf("m2", "m3", "m4", "m5", "m6", "m7"), chat.state.items.map { it.key })
        } finally {
            onMain { chat.setActive(false) }
        }
    }

    @Test fun theAdmissionOfASentMessageDoesNotEndItsTurnOnTheSessionAuthorityGateway() {
        val (reads, gateway) = chatReadAs(replied, helloTurn)
        val chat = chatOf(gateway, authority = true)
        onMain { chat.setActive(true) }
        try {
            waitUntil("chat is attached") { chat.state.link == Link.Ready }
            sendAndReply(chat, gateway, "Hello there", "Done", helloReceipt) {
                val submission = gateway.calls("prompt.submit").single().string("submission_id")
                gateway.event("session.info", "S1", """{"running":false,"queue_held":false,
                    "pending":[{"admission_id":"a1","status":"queued","input_id":"$submission","text":"Hello there"}]}""")
                // A claim that takes its time: long enough for a read at a reply's end.
                Thread.sleep(1500)
                assertTrue("still running while the message waits to be claimed", chat.state.running)
                assertEquals("nothing read before the reply started", 1, reads.get())
                playHello(gateway)
            }
            waitUntil("the stored turn is read") { reads.get() == 2 && chat.state.items.any { it.key == "m7" } }
            assertEquals(listOf(1, 1, 1), listOf("Hello there", "Looking.", "Done").map { chat.shown(it) })
        } finally {
            onMain { chat.setActive(false) }
        }
    }

    @Test fun aReasoningTurnWithAToolCallShowsItsThinkingOnce() {
        val thoughtTurn = helloTurn.replace(""""content":"Looking.","timestamp":21""", """"content":"","reasoning":"Let me check.","timestamp":21""")
        val (reads, gateway) = chatReadAs(replied, thoughtTurn)
        val chat = chatOf(gateway, authority = false)
        onMain { chat.setActive(true) }
        try {
            waitUntil("chat is attached") { chat.state.link == Link.Ready }
            // Hermes ends the turn with its latest thinking, the tool step's, in message.complete.
            sendAndReply(chat, gateway, "Hello there", "Done", ""","reasoning":"Let me check."""" + helloReceipt) {
                gateway.event("message.start", "S1", """{"turn_id":"T"}""")
                gateway.event("reasoning.delta", "S1", """{"text":"Let me check."}""")
                gateway.event("tool.start", "S1", """{"tool_id":"c1","name":"terminal","context":"sleep 1"}""")
                gateway.event("tool.complete", "S1", """{"tool_id":"c1","name":"terminal","result_text":"ok"}""")
            }
            waitUntil("the stored turn is read") { reads.get() == 2 && chat.state.items.any { it.key == "m7" } }
            assertEquals(listOf("m2", "m3", "m4", "m5", "tc1", "m7"), chat.state.items.map { it.key })
            assertEquals(1, chat.state.items.count { it is AssistantItem && it.reasoning.isNotEmpty() })
        } finally {
            onMain { chat.setActive(false) }
        }
    }

    @Test fun aFailedReplyShowsOnceAfterTheTurnIsRead() {
        val failedTurn = """$replied,{"id":4,"role":"user","content":"Hello there","timestamp":20},
            {"id":5,"role":"assistant","content":"Your request was not processed.","display_kind":"failed_turn","timestamp":21}"""
        val (reads, gateway) = chatReadAs(replied, failedTurn)
        val chat = chatOf(gateway, authority = false)
        onMain { chat.setActive(true) }
        try {
            waitUntil("chat is attached") { chat.state.link == Link.Ready }
            onMain {
                chat.draft = "Hello there"
                chat.send()
            }
            waitUntil("the message is sent") { gateway.calls("prompt.submit").size == 1 }
            gateway.event("message.start", "S1", """{"turn_id":"T"}""")
            gateway.event("message.complete", "S1", """{"text":"","status":"error","error":"Rate limited",
                "persisted_turn":{"row_ids":[4,5],"complete":false,"user_row_id":4,"user_row_ids":[4]}}""")
            waitUntil("the stored turn is read") { reads.get() == 2 && chat.state.items.any { it.key == "m5" } }
            assertEquals(listOf("m2", "m3", "m4", "m5"), chat.state.items.filter { it !is me.zerot2.talaria.chat.NoticeItem }.map { it.key })
            assertEquals(1, chat.state.items.count { it is AssistantItem && it.failed })
            assertEquals(1, chat.shown("Hello there"))
        } finally {
            onMain { chat.setActive(false) }
        }
    }

    @Test fun aChatThatEndsWithAFinishedReplyIsReadOnceWhenOpened() {
        val (read, gateway) = chatReadAs(replied)
        val model = TranscriptViewModel(chats, SettingsApi(fixture.api) { null }, fixture.session, newHttpClient(), "K", "Chat")
        model.setActive(true)
        try {
            waitUntil("the chat is ready") { model.state.link == Link.Ready && model.state.items.any { it.key == "m3" } }
            waitUntil("attaching is over") { gateway.calls("subagent.list").isNotEmpty() }
            assertEquals(1, read.get())
        } finally {
            model.setActive(false)
        }
    }

    /** Keeps what a view model writes down, and every state it wrote for a chat on the way. */
    private class RecordingUnsent : UnsentStore {
        val memory = MemoryUnsentStore()
        val kept = java.util.concurrent.CopyOnWriteArrayList<Pair<String, Unsent>>()
        override suspend fun read(scope: String, chat: String) = memory.read(scope, chat)
        override fun keep(scope: String, chat: String, unsent: Unsent) {
            kept += chat to unsent
            memory.keep(scope, chat, unsent)
        }
        override suspend fun clearAll() = memory.clearAll()
    }

    private fun chatWith(store: UnsentStore, id: String? = "K") = TranscriptViewModel(
        chats, SettingsApi(fixture.api) { null }, fixture.session, newHttpClient(), id, "Chat", scope = "me", unsent = store,
    )

    private val leftBehind = UnsentUnconfirmed(UnsentMessage("Are you there?"), "Are you there?", "sub-1", after = 3, chat = "K")

    @Test fun aMessageWhoseAnswerWasLostIsWrittenDownUntilItIsSettled() {
        val (gateway, _) = chatThatLosesTheAnswer(taken = false)
        val store = RecordingUnsent()
        val model = chatWith(store)
        model.setActive(true)
        try {
            waitUntil("the chat is ready") { model.state.link == Link.Ready && model.state.items.any { it.key == "m3" } }
            model.draft = "Are you there?"
            model.send()
            waitUntil("the words are handed back") { model.draft == "Are you there?" && model.state.actionError != null }
            // While nobody knew, the app could have been ended: the words were on storage all along.
            val waited = store.kept.mapNotNull { (chat, unsent) -> unsent.unconfirmed?.takeIf { chat == "K" } }
            assertTrue(waited.isNotEmpty())
            assertEquals(listOf("Are you there?", "K", 3L), waited.first().let { listOf(it.message.text, it.chat, it.after) })
            waitUntil("only the draft is kept now") { store.memory.entries["me\nK"] == Unsent(draft = "Are you there?") }
        } finally {
            model.setActive(false)
        }
    }

    @Test fun aMessageLeftUnansweredLastTimeIsDroppedWhenTheTranscriptHasIt() {
        chatReadAs("""$replied,{"id":4,"role":"user","content":"Are you there?"},{"id":5,"role":"assistant","content":"Yes."}""")
        val store = MemoryUnsentStore().apply { keep("me", "K", Unsent(draft = "Something new", unconfirmed = leftBehind)) }
        val model = chatWith(store)
        model.setActive(true)
        try {
            waitUntil("the chat is ready") { model.state.link == Link.Ready && model.state.items.any { it.key == "m5" } }
            waitUntil("it is settled") { store.entries["me\nK"] == Unsent(draft = "Something new") }
            assertEquals("Hermes has it: not handed back to be sent twice", "Something new", model.draft)
        } finally {
            model.setActive(false)
        }
    }

    @Test fun aMessageLeftUnansweredLastTimeComesBackToTheFieldWhenHermesNeverHadItAndGoesUnderTheSameId() {
        val (_, gateway) = chatReadAs(
            // The same words from before it was sent are not it.
            """{"id":1,"role":"user","content":"Are you there?"},$replied""",
            resume = """{"session_id":"K","stored_session_id":"K","execution_generation":4,"authority_epoch":1,"running":false}""",
        )
        gateway.readyPayload = """{"session_authority":true}"""
        val store = MemoryUnsentStore().apply { keep("me", "K", Unsent(unconfirmed = leftBehind)) }
        val model = chatWith(store)
        model.setActive(true)
        try {
            waitUntil("the words are back") { model.state.link == Link.Ready && model.draft == "Are you there?" }
            waitUntil("kept as a draft like any other") { store.entries["me\nK"] == Unsent(draft = "Are you there?") }
            model.send()
            waitUntil("it is sent") { gateway.calls("prompt.submit").isNotEmpty() }
            assertEquals("sub-1", gateway.calls("prompt.submit").single().string("submission_id"))
        } finally {
            model.setActive(false)
        }
    }

    @Test fun aChatsUnansweredFirstMessageComesBackInANewChatWhenTheChatWasNeverStored() {
        FakeGateway().also { dashboard.gateway = it }
        val store = MemoryUnsentStore().apply {
            // Kept under both: the chat it was sent in, and "a new chat" in case that one does not exist.
            keep("me", "new", Unsent(unconfirmed = leftBehind.copy(after = 0)))
            keep("me", "K", Unsent(unconfirmed = leftBehind.copy(after = 0)))
        }
        val model = chatWith(store, id = null)
        waitUntil("the words are back") { model.draft == "Are you there?" }
        waitUntil("kept as a draft like any other") { store.entries["me\nnew"] == Unsent(draft = "Are you there?") }
        assertNull("nothing is left under a chat that does not exist", store.entries["me\nK"])
    }

    @Test fun aChatsUnansweredMessageIsLeftToThatChatWhenItExists() {
        chatReadAs(replied)
        val store = MemoryUnsentStore().apply {
            keep("me", "new", Unsent(unconfirmed = leftBehind))
            keep("me", "K", Unsent(unconfirmed = leftBehind))
        }
        val model = chatWith(store, id = null)
        waitUntil("the new chat lets go of it") { store.entries["me\nnew"] == null }
        assertEquals("", model.draft)
        assertEquals("settled where its transcript is, when that chat is opened", leftBehind, store.entries["me\nK"]?.unconfirmed)
    }
}
