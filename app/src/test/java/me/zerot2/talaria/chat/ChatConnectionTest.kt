package me.zerot2.talaria.chat

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.zerot2.talaria.auth.FakeDashboard
import me.zerot2.talaria.auth.SignedInFixture
import me.zerot2.talaria.gateway.RpcException
import me.zerot2.talaria.net.newHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ChatConnectionTest {
    private val fixture = SignedInFixture()
    private val gateway = FakeGateway().also { fixture.dashboard.gateway = it }
    private val reloads = ArrayList<String>()
    private var reloadWorks = true

    private fun connection(storedId: String?, reloadOnAttach: Boolean = false, cwd: String? = null) = ChatConnection(
        fixture.session, newHttpClient(), storedId,
        reload = { reloads += it; reloadWorks },
        reloadOnAttach = reloadOnAttach,
        retryDelaysMillis = listOf(20),
        initialCwd = cwd,
    )

    @After
    fun tearDown() = fixture.dashboard.close()

    private suspend fun ChatConnection.await(what: String, condition: (LiveState) -> Boolean): LiveState =
        try {
            withTimeout(5_000) { state.first(condition) }
        } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
            throw AssertionError("Timed out waiting until $what. State: ${state.value}; frames: ${gateway.received}", e)
        }

    private fun waitUntil(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) throw AssertionError("Timed out waiting until $what; frames: ${gateway.received}")
            Thread.sleep(10)
        }
    }

    /** Runs [body] with the connection's loop going, then stops the loop. */
    private fun connected(chat: ChatConnection, body: suspend CoroutineScope.() -> Unit) = runBlocking {
        val loop = launch { chat.run() }
        try {
            body()
        } finally {
            loop.cancelAndJoin()
        }
    }

    private val resumeIdle = """{"session_id":"S1","resumed":"K","session_key":"K","running":false,"info":{"title":"Old chat"},"open_requests":[]}"""

    @Test fun aRestoredNetworkAndAnExplicitRetryInterruptTheBackoff() {
        val restored = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1)
        fixture.session.networkAvailable = restored
        gateway.handler = { method, _ -> if (method == "session.resume") resumeIdle else "{}" }
        val chat = ChatConnection(fixture.session, newHttpClient(), "K", reload = { true }, retryDelaysMillis = listOf(30_000))
        connected(chat) {
            chat.await("the socket is ready") { it.link == Link.Ready }
            gateway.drop()
            chat.await("the socket is retrying") { it.link is Link.Offline }
            restored.emit(Unit)
            chat.await("network return reattaches at once") { it.link == Link.Ready }

            gateway.drop()
            chat.await("the socket is retrying again") { it.link is Link.Offline }
            chat.retryNow()
            chat.await("manual retry reattaches at once") { it.link == Link.Ready }
            assertEquals(3, gateway.connections.get())
        }
        assertEquals(0, restored.subscriptionCount.value)
    }

    @Test fun readsTheCurrentContinuationAndWebappUploadBudgetForTheBoundProfile() = runBlocking {
        val api = ChatApi(fixture.api) { "work" }
        fixture.dashboard.routes["/api/sessions/old/latest-descendant"] = { req ->
            assertEquals("work", req.url.queryParameter("profile"))
            FakeDashboard.json(200, """{"session_id":"continued","path":["old","continued"],"changed":true}""")
        }
        fixture.dashboard.routes["/api/chat/file-upload"] = { req ->
            assertEquals("work", req.url.queryParameter("profile"))
            assertEquals("{}", req.body.utf8())
            FakeDashboard.json(422, """{"detail":[{"type":"missing","loc":["body","file"]}]}""")
        }
        assertEquals("continued", api.latestDescendant("old"))
        assertEquals("unavailable", api.latestDescendant("unavailable"))
        assertEquals(WEBAPP_ATTACHMENT_BYTES, api.attachmentLimit())
        fixture.dashboard.routes.remove("/api/chat/file-upload")
        assertEquals(INLINE_ATTACHMENT_BYTES, api.attachmentLimit())
    }

    @Test fun largeWebappAttachmentsUseTheStagedReceiptInsteadOfAnInlineFrame() {
        fixture.dashboard.routes["/api/chat/file-upload"] = { req ->
            assertEquals("POST", req.method)
            assertTrue(req.headers["Content-Type"].orEmpty().startsWith("multipart/form-data;"))
            assertTrue(req.body.size > INLINE_ATTACHMENT_BYTES)
            FakeDashboard.json(200, """{"ok":true,"path":"/qa/uploads/clip.mp4","staged_upload":{"path":"/qa/uploads/clip.mp4","install_id":"qa","profile_home":"/qa"}}""")
        }
        gateway.handler = { method, _ -> when (method) {
            "session.resume" -> resumeIdle
            "file.attach" -> """{"ref_text":"@file:/qa/uploads/clip.mp4"}"""
            "prompt.submit" -> """{"status":"streaming"}"""
            else -> "{}"
        } }
        val chat = connection("K")
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            chat.send("See clip", files = listOf(OutgoingFile("clip.mp4", "video/mp4", ByteArray(INLINE_ATTACHMENT_BYTES + 1))))
            val call = gateway.calls("file.attach").single()
            assertEquals("/qa/uploads/clip.mp4", call.string("path"))
            assertNull(call["data_url"])
            assertEquals("qa", (call["staged_upload"] as JsonObject).string("install_id"))
            assertEquals(1, fixture.dashboard.count("/api/chat/file-upload"))
        }
    }

    @Test fun failedNegotiationCountsFromSocketOpen() {
        gateway.handler = { method, _ ->
            if (method == "client.capabilities") throw FakeRpcError(-32000, "negotiation failed")
            "{}"
        }
        connected(connection("K")) {
            val drops = withTimeout(5000) { fixture.session.disconnects.state.first { it.total > 0 } }
            assertEquals("RPC -32000", drops.recent.first().reason)
            assertTrue(gateway.calls("session.resume").isEmpty())
        }
    }

    @Test fun aSpokenMessageSaysItWasHeardAndATypedOneSaysNothingOfTheKind() {
        gateway.handler = { method, _ -> when (method) {
            "session.resume" -> """{"session_id":"S1","session_key":"K","running":false}"""
            "prompt.submit" -> """{"status":"streaming"}"""
            else -> "{}"
        } }
        val chat = connection("K")
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            chat.send("lights on", spoken = SpokenTurn("User: hi\nAssistant: hello", interrupted = true))
            chat.send("lights off", spoken = SpokenTurn())
            chat.send("typed")
            val (cut, plain, typed) = gateway.calls("prompt.submit")
            assertEquals("lights on", cut.string("text"))
            assertEquals("voice-live", cut.string("surface"))
            assertEquals("User: hi\nAssistant: hello", cut.string("voice_context"))
            assertEquals("true", cut["interrupted"].toString())
            // Nothing is claimed that is not so: no context, and no interruption.
            assertEquals("voice-live", plain.string("surface"))
            assertNull(plain["voice_context"])
            assertNull(plain["interrupted"])
            assertNull(typed["surface"])
            assertNull(typed["voice_context"])
        }
    }

    @Test fun notificationReplyChecksTheLockAfterAttachAndSubmitsOnce() {
        gateway.handler = { method, _ -> when (method) {
            "session.resume" -> """{"session_id":"S1","session_key":"K","running":false}"""
            else -> "{}"
        } }
        val chat = connection("K")
        connected(chat) {
            assertFalse(me.zerot2.talaria.notify.sendNotificationReply(chat, "locked", 5000) { false })
            assertTrue(me.zerot2.talaria.notify.sendNotificationReply(chat, "From the notification", 5000) { true })
            assertEquals("S1", gateway.calls("prompt.submit").single().string("session_id"))
        }
    }

    @Test fun overflowReattachesOnTheSameSocketAndTruncatedReplayRestoresSnapshotOnce() {
        val resumes = java.util.concurrent.atomic.AtomicInteger()
        gateway.handler = { method, _ -> when (method) {
            "session.resume" -> when (resumes.incrementAndGet()) {
                1 -> resumeIdle
                2 -> """{"session_id":"S1","running":true,"replay_epoch":"new","last_sequence":2}"""
                else -> """{"session_id":"S1","running":false,"replay_epoch":"new","last_sequence":4,
                    "open_requests":[{"id":"restored","method":"clarify","params":{"questions":[{"qid":"q"}]}}]}"""
            }
            "session.events.since" -> """{"snapshot_required":true,"events":[]}"""
            else -> "{}"
        } }
        val chat = connection("K")
        connected(chat) {
            chat.await("attached") { it.link == Link.Ready }
            gateway.event("session.replay_gap", "other")
            gateway.event("session.title", "S1", """{"title":"before"}""", seq = 100)
            chat.await("ignored foreign gap") { it.live.title == "before" }
            assertEquals(1, resumes.get())
            gateway.event("session.replay_gap", "S1")
            chat.await("restored open question") { it.live.pending.singleOrNull()?.id == "restored" }
            gateway.event("session.title", "S1", """{"title":"late"}""", seq = 3)
            gateway.event("session.title", "S1", """{"title":"old stream"}""", seq = 100, epoch = "old")
            gateway.event("session.title", "S1", """{"title":"after"}""", seq = 5, epoch = "new")
            chat.await("new sequence accepted") { it.live.title == "after" }
            assertFalse(chat.state.value.live.running)
            assertEquals(1, gateway.connections.get())
            assertEquals(3, resumes.get())
            assertEquals(1, gateway.calls("session.events.since").size)
            assertEquals(listOf("K", "K"), reloads)
        }
    }

    @Test fun failedOverflowHistoryReadRetriesBeforeReturningToReady() {
        gateway.handler = { method, _ -> if (method == "session.resume") resumeIdle else "{}" }
        val attempts = java.util.concurrent.atomic.AtomicInteger()
        val chat = ChatConnection(fixture.session, newHttpClient(), "K",
            reload = { attempts.incrementAndGet() > 1 }, retryDelaysMillis = listOf(5))
        connected(chat) {
            chat.await("first attach") { it.link == Link.Ready }
            gateway.event("session.replay_gap", "S1")
            chat.await("new socket with recovered history") {
                it.link == Link.Ready && attempts.get() >= 2
            }
            assertEquals(2, gateway.connections.get())
            assertEquals(3, gateway.calls("session.resume").size)
        }
    }

    @Test fun resumedClarifyLocksCanBeEditedWithoutOverwritingAnotherViewersAnswers() {
        val batch = """{"id":"batch","method":"clarify","params":{"questions":[{"qid":"q1"},{"qid":"q2"},{"qid":"q3"}],
            "answers":{"q1":"previous","q2":null}}}"""
        gateway.handler = { method, _ -> when (method) {
            "session.resume" -> """{"session_id":"S1","open_requests":[$batch]}"""
            "clarify.lock" -> """{"status":"ok","remaining":["q3"]}"""
            else -> "{}"
        } }
        val chat = connection("K")
        connected(chat) {
            val request = chat.await("batch restored") { it.link == Link.Ready }.live.pending.single() as ClarifyRequest
            assertEquals(mapOf("q1" to "previous", "q2" to null), request.answers)
            chat.lockAnswer(request, "q1", "revised")
            val edited = chat.state.value.live.pending.single() as ClarifyRequest
            assertEquals("revised", edited.answers["q1"])
            chat.answer(edited, mapOf("q3" to "new"))
            waitUntil("batch response") { gateway.answers().isNotEmpty() }
            assertEquals("""{"answers":{"q3":"new"},"outcome":"submitted"}""", gateway.answers().single()["result"].toString())
            gateway.request("skipped", "clarify", """{"session_id":"S1","questions":[{"qid":"q"}],"answers":{"q":"saved"}}""")
            val skipped = chat.await("skippable batch") { it.live.pending.isNotEmpty() }.live.pending.single() as ClarifyRequest
            chat.answer(skipped, emptyMap(), cancelled = true)
            waitUntil("skip response") { gateway.answers().size == 2 }
            assertEquals("""{"answers":{},"outcome":"cancelled"}""", gateway.answers().last()["result"].toString())
            for (response in listOf("""{"status":"ok","remaining":[]}""", """{"status":"expired"}""")) {
                gateway.request("another", "clarify", """{"session_id":"S1","questions":[{"qid":"q"}]}""")
                val next = chat.await("new batch") { it.live.pending.isNotEmpty() }.live.pending.single() as ClarifyRequest
                gateway.handler = { _, _ -> response }
                chat.lockAnswer(next, "q", null)
                assertTrue(chat.state.value.live.pending.isEmpty())
                assertEquals("null", gateway.calls("clarify.lock").last().getValue("answer").toString())
            }
        }
    }

    @Test fun onlyTheCommandViewerGetsThePluginQuestion() {
        gateway.readyPayload = """{"session_authority":true}"""
        gateway.deferOwnedCommands = true
        val questions = """"questions":[{"qid":"q0","question":"Pick a color","choices":["Red","Blue"]}]"""
        gateway.handler = { method, _ -> if (method == "session.resume")
            """{"session_id":"S1","open_requests":[{"id":"stale","method":"clarify","params":{"session_id":"S1","owner":"old-token",$questions}}]}"""
            else "{}" }
        val first = connection("K")
        val second = connection("K")
        connected(first) {
            val otherLoop = launch { second.run() }
            try {
                first.await("first viewer attached") { it.link == Link.Ready }
                second.await("second viewer attached") { it.link == Link.Ready }
                assertTrue(first.state.value.live.pending.isEmpty())
                assertTrue(second.state.value.live.pending.isEmpty())
                val command = async { first.runCommand("/choose") }
                val owner = withTimeout(5_000) {
                    while (gateway.calls("slash.exec").isEmpty()) delay(10)
                    gateway.calls("slash.exec").single().string("ask_owner")!!
                }
                gateway.broadcastRequest("owned", "clarify", """{"session_id":"S1","owner":"$owner",$questions}""")
                gateway.broadcastRequest("ordinary", "clarify", """{"session_id":"S1",$questions}""")
                val active = first.await("both prompts in owner") { it.live.pending.size == 2 }
                val peer = second.await("ordinary prompt in peer") { it.live.pending.any { r -> r.id == "ordinary" } }
                val owned = active.live.pending.filterIsInstance<ClarifyRequest>().single { it.owner == owner }
                assertEquals(listOf("ordinary"), peer.live.pending.map { it.id })
                second.answer(owned, mapOf("q0" to "Red"))
                assertTrue(gateway.answers().isEmpty())
                first.answer(owned, mapOf("q0" to "Blue"))
                waitUntil("only the owner answered") { gateway.answers().size == 1 }
                assertEquals("owned", gateway.answers().single().string("id"))
                assertTrue(gateway.answers().single()["result"].toString().contains("Blue"))
                gateway.broadcastRequest("late", "clarify", """{"session_id":"S1","owner":"$owner",$questions}""")
                first.await("second question for the command") { it.live.pending.any { r -> r.id == "late" } }
                gateway.finishCommand(owner)
                command.await()
                assertEquals(listOf("ordinary"), first.state.value.live.pending.map { it.id })
                assertEquals(1, gateway.answers().size)
            } finally { otherLoop.cancelAndJoin() }
        }
    }

    @Test fun onlyPreDispatchParameterRejectionRetriesWithoutOwner() {
        gateway.readyPayload = """{"session_authority":true}"""
        gateway.handler = { method, params -> when {
            method == "session.resume" -> resumeIdle
            method == "slash.exec" && params.string("command") == "/fail" -> throw FakeRpcError(500, "command failed")
            method == "slash.exec" && "ask_owner" in params -> throw FakeRpcError(-32602, "invalid_params")
            else -> "{}"
        } }
        val chat = connection("K")
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            chat.runCommand("/legacy")
            try { chat.runCommand("/fail"); fail("Expected command failure") } catch (_: RpcException) {}
            assertEquals(listOf(true, false, true), gateway.calls("slash.exec").map { "ask_owner" in it })
        }
    }

    @Test fun accountWithdrawalUpdatesBothChatPanelsFromEitherSocket() {
        gateway.handler = { method, params -> if (method == "session.resume") {
            val id = params.string("session_id")
            """{"session_id":"$id","session_key":"$id","running":false}"""
        } else "{}" }
        val first = connection("A")
        val second = connection("B")
        connected(first) {
            first.await("first chat attached") { it.link == Link.Ready }
            gateway.event("notification.show", "A", """{"key":"credits","text":"Near limit"}""", 1)
            withTimeout(5_000) { first.notices.first { it.size == 1 } }
            val loop = launch { second.run() }
            try {
                second.await("second chat attached") { it.link == Link.Ready }
                assertEquals("Near limit", second.notices.first().single().text)
                gateway.event("notification.show", "B", """{"key":"credits","text":"At limit"}""", 1)
                gateway.event("notification.clear", "B", """{"key":"credits","scope":"session"}""", 2)
                gateway.event("session.info", "B", """{"title":"Ready"}""", 3)
                second.await("session withdrawal processed") { it.live.title == "Ready" }
                assertEquals("At limit", first.notices.first().single().text)
                gateway.event("notification.clear", "B", """{"key":"credits","scope":"account"}""", 4)
                withTimeout(5_000) { first.notices.first { it.isEmpty() } }
                assertTrue(second.notices.first().isEmpty())
            } finally { loop.cancelAndJoin() }
        }
    }

    @Test fun reattachingAnIdleChatAppliesTheMissedNoticeWithdrawal() {
        gateway.handler = { method, _ -> when (method) {
            "session.resume" -> resumeIdle
            "session.events.since" -> """{"events":[{"type":"notification.clear","session_id":"S1","seq":3,"payload":{"key":"credits","scope":"account"}}]}"""
            else -> "{}"
        } }
        val chat = connection("K")
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            gateway.event("notification.show", "S1", """{"key":"credits","text":"Low balance"}""", 2)
            withTimeout(5_000) { chat.notices.first { it.isNotEmpty() } }
            gateway.drop()
            withTimeout(5_000) { chat.notices.first { it.isEmpty() } }
            assertEquals("2", gateway.calls("session.events.since").single()["last_seen"].toString())
        }
    }

    @Test fun legacyChatActionsUseTheAttachedRuntimeAndHideAuthorityQueue() {
        gateway.handler = { method, _ -> if (method == "session.resume") resumeIdle else "{}" }
        val chat = connection("K")
        connected(chat) {
            chat.await("connected") { it.link == Link.Ready }
            assertTrue(chat.chatActions.none { it.route == "prompt.cancel" })
            val op = chat.chatActions.single { it.route == "rollback.diff" }
            chat.chatAction(op, mapOf("hash" to "abc", "session_id" to "other", "profile" to "other"))
            val call = gateway.calls("rollback.diff").single()
            assertEquals("S1", call["session_id"]?.toString()?.trim('"'))
            assertEquals("abc", call["hash"]?.toString()?.trim('"'))
        }
    }

    @Test fun restoredConnectorCardIsSessionScopedAndIgnoresEarlierOrForeignUpdates() {
        gateway.handler = { method, _ -> when (method) {
            "session.resume" -> """{"session_id":"S1","session_key":"K","running":false,"pending_connection":{
                "op_id":"connect-7","seq":4,"targets":[{"name":"calendar","state":"pending","required_env":[]}]}}"""
            "connection.respond" -> """{"status":"ok","settled":true}"""
            else -> "{}"
        } }
        val chat = connection("K")
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            val snapshot = requireNotNull(chat.connectorCard.value)
            gateway.event("connection.update", "Other", """{"op_id":"connect-7","seq":5,"settled":true}""")
            gateway.event("connection.update", "S1", """{"op_id":"connect-7","seq":2,"settled":true}""")
            gateway.event("session.control.update", "S1", """{"control":{"goal":"active"}}""")
            withTimeout(5000) { chat.sessionControls.first { it != null } }
            assertEquals(snapshot, chat.connectorCard.value)
            chat.answerConnector(snapshot, "calendar", true, emptyMap())
            assertEquals("""{"type":"session","session_id":"S1"}""", gateway.calls("connection.respond").single()["owner"].toString())
            assertNull(chat.connectorCard.value)
        }
    }

    @Test fun connectorBrowserLinksRequireHttpsAndNoEmbeddedCredentials() {
        val url = "https://login.example.invalid/signin?state=a%2Fb&redirect_uri=https%3A%2F%2Fexample.invalid"
        assertEquals(url, me.zerot2.talaria.ui.transcript.connectorLoginUrl(url).toString())
        for (invalid in listOf(null, "", "http://example.invalid", "javascript:alert(1)", "intent://example.invalid",
            "https://user:password@example.invalid", "https://@example.invalid", "https://example.invalid\\bad",
            "https://example.invalid/start\u0000", "https://bad host")) {
            assertNull(me.zerot2.talaria.ui.transcript.connectorLoginUrl(invalid))
        }
    }

    @Test fun browserSignInRefreshesOnlyTheAttachedOperationWithoutApprovingIt() {
        val card = """{"op_id":"login","seq":1,"targets":[{"name":"qa","action":"authorize","state":"initiated","connect_url":"https://login.invalid/start?state=demo"}]}"""
        var finished = false
        gateway.handler = { method, _ -> when (method) {
            "session.resume" -> """{"session_id":"S1","session_key":"K","running":false,"pending_connection":$card}"""
            "connectors.operation.status" -> if (finished) """{"op_id":"login","seq":2,"settled":true}""" else card
            else -> "{}"
        } }
        val chat = connection("K")
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            val request = requireNotNull(chat.connectorCard.value)
            chat.refreshConnector(request)
            assertEquals(request, chat.connectorCard.value)
            for (method in listOf("connectors.operation.wake", "connectors.operation.status")) {
                val call = gateway.calls(method).single()
                assertEquals("login", call.string("op_id"))
                assertEquals("S1", (call["owner"] as JsonObject).string("session_id"))
                assertFalse(call.toString().contains("state=demo"))
            }
            finished = true
            chat.refreshConnector(request)
            assertNull(chat.connectorCard.value)
            chat.refreshConnector(request)
            assertEquals(2, gateway.calls("connectors.operation.wake").size)
            assertTrue(gateway.calls("connection.respond").isEmpty())
        }
    }

    @Test fun skippingAnExpiredConnectorDismissesOnlyAnUnknownOperation() {
        var reason = "UNKNOWN_TARGET"
        gateway.handler = { method, _ -> when (method) {
            "session.resume" -> """{"session_id":"S1","session_key":"K","running":false,"pending_connection":{
                "op_id":"expired","seq":1,"targets":[{"name":"qa","action":"authorize"}]}}"""
            "connection.respond" -> throw FakeRpcError(4004, "missing", """{"reason":"$reason"}""")
            else -> "{}"
        } }
        val chat = connection("K")
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            val request = requireNotNull(chat.connectorCard.value)
            try {
                chat.answerConnector(request, "qa", false, emptyMap())
                fail("A missing target is not a closed operation")
            } catch (_: RpcException) { }
            assertEquals(request, chat.connectorCard.value)
            reason = "UNKNOWN_OPERATION"
            chat.answerConnector(request, "qa", false, emptyMap())
            assertNull(chat.connectorCard.value)
        }
    }

    @Test fun reclaimedRuntimeRebindsToStoredHistoryAndOwnsTheNextRequest() {
        val resumes = java.util.concurrent.atomic.AtomicInteger()
        gateway.handler = { method, _ -> if (method == "session.resume")
            """{"session_id":"S${resumes.incrementAndGet()}","session_key":"K","running":false}""" else "{}" }
        val chat = connection("K")
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            gateway.event("session.reclaimed", "", """{"session_id":"Other","stored_session_id":"elsewhere"}""")
            gateway.event("session.reclaimed", "", """{"session_id":"S1","stored_session_id":"K","reason":"idle"}""")
            withTimeout(5000) { while (resumes.get() != 2 || reloads.isEmpty()) delay(10) }
            gateway.event("connection.request", "S2", """{"op_id":"new","seq":1,"targets":[]}""")
            assertEquals("new", withTimeout(5000) { chat.connectorCard.first { it != null } }?.string("op_id"))
            assertEquals(listOf("K"), reloads)
        }
    }

    @Test fun setupAndVaultRequestsReturnOnlyToTheirOriginatingIds() {
        gateway.handler = { method, _ -> if (method == "session.resume") resumeIdle else "{}" }
        val chat = connection("K")
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            for ((method, params, value) in listOf(
                Triple("vault.unlock_prompt", """{"session_id":"S1","display_name":"Test vault"}""", "fixture"),
                Triple("vault.save_login", """{"session_id":"S1","origin":"fixture.test","site":"test"}""", """{"identifier":"test","password":"fixture"}"""),
                Triple("setup_beat", """{"session_id":"S1","beat":"name","question":"Name?","card":{}}""", "test"),
            )) {
                gateway.request(method, method, params)
                val request = chat.await(method) { it.live.pending.any { req -> req.id == method } }.live.pending.single()
                if (request is SetupRequest) chat.answerSetup(request, kotlinx.serialization.json.buildJsonObject {
                    put("said", kotlinx.serialization.json.JsonPrimitive(value))
                }) else chat.answer(request as SecretRequest, value)
                waitUntil("reply to $method") { gateway.answers().any { it.string("id") == method } }
                val reply = gateway.answers().single { it.string("id") == method }["result"] as kotlinx.serialization.json.JsonObject
                assertEquals(value, reply.string(if (method == "setup_beat") "said" else "value"))
            }
        }
    }

    @Test fun failedSubmissionReleasesStagedImageAndSettingsUseThisRuntime() {
        gateway.handler = { method, _ -> when (method) {
            "session.resume" -> resumeIdle
            "image.attach_bytes" -> """{"path":"/staged/test.png"}"""
            "prompt.submit" -> throw FakeRpcError(4100, "refused")
            else -> "{}"
        } }
        val chat = connection("K")
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            gateway.event("session.info", "S1", """{"model":"fixture"}""")
            chat.setReasoning("low")
            val change = gateway.calls("config.set").single()
            assertEquals("S1", change.string("session_id"))
            assertEquals("low", change.string("value"))
            try { chat.send("picture", images = listOf(OutgoingImage("test.png", byteArrayOf(1)))) }
            catch (_: RpcException) { }
            val detach = gateway.calls("image.detach").single()
            assertEquals("S1", detach.string("session_id"))
            assertEquals("/staged/test.png", detach.string("path"))
        }
    }

    @Test fun speedIsSetForThisChatAndFollowsTheServer() {
        gateway.handler = { method, _ -> when (method) {
            "session.resume" -> resumeIdle
            "config.set" -> """{"key":"fast","value":"fast"}"""
            else -> "{}"
        } }
        val chat = connection("K")
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            gateway.event("session.info", "S1", """{"model":"fixture","service_tier":null}""")
            chat.await("normal speed") { it.live.speed == "normal" }
            chat.setSpeed("fast")
            val change = gateway.calls("config.set").single()
            assertEquals("fast", change.string("key"))
            assertEquals("S1", change.string("session_id"))
            assertEquals("fast", change.string("value"))
            assertEquals("fast", chat.state.value.live.speed)
            gateway.event("session.info", "S1", """{"service_tier":"priority"}""")
            chat.await("priority read as fast") { it.live.speed == "fast" }
        }
    }

    @Test fun queueEditsKeepTheirIdentityAndRewindUsesTheDisplayedRevision() {
        gateway.readyPayload = """{"session_authority":true}"""
        var firstEdit = true
        gateway.handler = { method, _ -> when (method) {
            "session.resume" -> """{"session_id":"S1","stored_session_id":"K","revision":19,"execution_generation":4,
                "pending":[{"admission_id":"q7"}],"messages":[{"row_id":2,"role":"user","content":"Hello"},
                {"row_id":3,"role":"assistant","content":"Hi"},{"row_id":4,"role":"user","archived":true}]}"""
            "prompt.replace_queued" -> if (firstEdit) {
                firstEdit = false
                throw FakeRpcError(500, "Try again")
            } else """{"status":"queued"}"""
            else -> "{}"
        } }
        val chat = connection("K")
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            assertTrue(chat.serverQueue().toString().contains("q7"))
            val edit = chat.chatActions.single { it.route == "prompt.replace_queued" }
            val values = mapOf("admission_id" to "q7", "text" to "edited")
            try { chat.chatAction(edit, values); fail("First edit should fail") } catch (_: RpcException) {}
            chat.chatAction(edit, values)
            val attempts = gateway.calls("prompt.replace_queued")
            assertEquals(2, attempts.size)
            assertTrue(attempts.first().string("submission_id").orEmpty().isNotBlank())
            assertEquals(attempts.first(), attempts.last())
            val read = chat.rewindSnapshot()
            assertEquals(listOf(2L), read.turns.map { it.id })
            chat.rewind(read, 2)
            val mutation = gateway.calls("session.mutate").single()
            assertEquals("19", mutation["expected_revision"].toString())
            assertEquals("4", mutation["expected_generation"].toString())
            assertEquals("""{"target_message_id":2}""", mutation["payload"].toString())
        }
    }

    @Test fun sessionDiagnosticsUseRuntimeAndProcessIds() {
        gateway.handler = { method, _ -> when (method) {
            "session.resume" -> resumeIdle
            "session.context_breakdown" -> """{"categories":[{"label":"Tools","tokens":9}],"context_files":[{"path":"/notes","label":"Notes","est_tokens":4,"status":"loaded"}]}"""
            "process.list" -> """{"processes":[{"session_id":"job-3","command":"build","status":"running"}]}"""
            "process.kill" -> """{"status":"already_exited"}"""
            else -> "{}"
        } }
        val chat = connection("K")
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            val data = chat.contextBreakdown()
            assertEquals(9, data.categories.single().tokens)
            assertEquals("/notes", data.files.single().path)
            chat.killProcess(chat.processes().single().id)
            for (method in listOf("session.context_breakdown", "process.list", "process.kill"))
                assertEquals("S1", gateway.calls(method).single().string("session_id"))
            assertEquals("job-3", gateway.calls("process.kill").single().string("process_id"))
        }
    }

    @Test
    fun anExistingChatIsResumedAndAnnouncesItsCapabilitiesFirst() {
        gateway.handler = { method, _ -> if (method == "session.resume") resumeIdle else """{"declines_not_shown":true}""" }
        val chat = connection("K")
        connected(chat) {
            val state = chat.await("ready") { it.link == Link.Ready }
            assertEquals("Old chat", state.live.title)
            assertFalse(state.live.running)
        }
        assertEquals(listOf("client.capabilities", "session.resume", "subagent.list"), gateway.received.map { it["method"].toString().trim('"') })
        assertEquals("""{"server_requests":true}""", gateway.calls("client.capabilities").single().toString())
        assertEquals("""{"session_id":"K","cols":80,"omit_messages":true}""", gateway.calls("session.resume").single().toString())
        assertTrue("the caller had just read the transcript itself", reloads.isEmpty())
    }

    @Test
    fun aNewChatIsCreatedByItsFirstMessageAndStreamsTheReply() {
        gateway.handler = { method, params ->
            when (method) {
                "session.create" -> """{"session_id":"S1","stored_session_id":"K1","info":{"lazy":true}}"""
                "prompt.submit" -> {
                    assertEquals("S1", params.string("session_id"))
                    """{"status":"streaming"}"""
                }
                else -> "{}"
            }
        }
        val chat = connection(null)
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            assertTrue("nothing is created before the first message", gateway.calls("session.create").isEmpty())
            chat.send("hello")
            assertEquals("K1", chat.storedId)
            assertTrue(gateway.calls("session.create").single().string("idempotency_key")!!.length >= 32)
            assertEquals("the server is told what kind of reader the model writes for", "desktop", gateway.calls("session.create").single().string("source"))

            gateway.event("message.start", "S1", """{"turn_id":"T"}""")
            gateway.event("message.delta", "S9", """{"text":"for another chat","turn_id":"X","segment":0,"offset":0}""")
            gateway.event("message.delta", "S1", """{"text":"Hi there","turn_id":"T","segment":0,"offset":0}""")
            gateway.event("message.complete", "S1", """{"text":"Hi there","status":"complete"}""")
            gateway.event("session.info", "S1", """{"running":false,"title":"Greeting","stored_session_id":"K2"}""")
            val state = chat.await("the reply is complete") { !it.live.running && it.live.title == "Greeting" }
            assertEquals(
                listOf(UserItem("live0", "hello", emptyList()), AssistantItem("live1", "Hi there", "", failed = false)),
                state.live.items,
            )
            assertEquals("the server renamed the stored chat", "K2", chat.storedId)
        }
        assertTrue(reloads.isEmpty())
    }

    @Test fun newTopicUsesTheLastChoiceOnTheSameConnectionIncludingDefaultFolder() {
        for (folder in listOf("/projects/New topic", null)) {
            gateway.handler = { method, _ -> when (method) {
                "session.create" -> """{"session_id":"S1","stored_session_id":"K"}"""
                "prompt.submit" -> """{"status":"started"}"""
                else -> "{}"
            } }
            val chat = ChatConnection(fixture.session, newHttpClient(), null, reload = { true },
                profile = { "writer" }, initialCwd = "/old")
            connected(chat) {
                chat.await("ready") { it.link == Link.Ready }
                chat.startFolder = folder
                chat.send("hello")
                val create = gateway.calls("session.create").last()
                assertEquals("writer", create.string("profile"))
                assertEquals(folder, create.string("cwd"))
                assertEquals(folder != null, "cwd_explicit" in create)
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun streamedTextWaitsForOneBatchButInterruptAndDisconnectFlushItImmediately() {
        gateway.handler = { method, _ -> if (method == "session.resume") resumeIdle else "{}" }
        val clock = TestCoroutineScheduler()
        var reacted = false
        val chat = ChatConnection(fixture.session, newHttpClient(), "K", reload = { true },
            reacted = { _, _, _ -> reacted = true })
        val loop = CoroutineScope(StandardTestDispatcher(clock)).launch { chat.run() }
        // Let the real socket deliver frames without advancing the clock used to publish text.
        fun drainUntil(what: String, ready: () -> Boolean) = waitUntil(what) {
            clock.runCurrent()
            ready()
        }
        fun replies() = chat.state.value.live.items.filterIsInstance<AssistantItem>()
        try {
            drainUntil("ready") { chat.state.value.link == Link.Ready }
            gateway.event("message.start", "S1", """{"turn_id":"T"}""")
            gateway.event("message.delta", "S1", """{"text":"Hel","turn_id":"T","segment":0,"offset":0}""", seq = 1)
            gateway.event("message.delta", "S1", """{"text":"llo","turn_id":"T","segment":0,"offset":2}""", seq = 2)
            // A reaction reaches the caller in wire order without publishing the transcript.
            gateway.event("message.reaction", "S1", """{"row_id":7,"reactions":[]}""")
            drainUntil("both deltas were read") { reacted }
            assertTrue(replies().isEmpty())
            clock.advanceTimeBy(50)
            val first = replies().single()
            assertEquals("Hello", first.text)

            gateway.event("message.delta", "S1", """{"text":"!","turn_id":"T","segment":0,"offset":5}""", seq = 3)
            gateway.event("message.complete", "S1", """{"text":"","status":"interrupted"}""")
            drainUntil("interrupted") { !chat.state.value.live.running }
            assertEquals("Hello!", replies().single().text)
            assertEquals("Hello", first.text)

            gateway.event("message.start", "S1", """{"turn_id":"U"}""")
            gateway.event("reasoning.delta", "S1", """{"text":"Checking"}""")
            gateway.event("message.delta", "S1", """{"text":"Next","turn_id":"U","segment":0,"offset":0}""")
            gateway.drop()
            drainUntil("offline") { chat.state.value.link is Link.Offline }
            assertEquals(listOf("Hello!", "Next"), replies().map { it.text })
            assertEquals("Checking", replies().last().reasoning)
        } finally {
            loop.cancel()
            drainUntil("connection stopped") { loop.isCompleted }
        }
    }

    @Test fun firstMessageUsesTheExplicitWorkspaceOnBothGateways() {
        for (authority in listOf(false, true)) {
            gateway.readyPayload = """{"session_authority":$authority}"""
            gateway.handler = { method, _ -> when (method) {
                "session.create" -> """{"session_id":"S1","stored_session_id":"K","execution_generation":0,"authority_epoch":1}"""
                "prompt.submit" -> """{"status":"started","execution_generation":1}"""
                else -> "{}"
            } }
            val cwd = "/work/Project A"
            val chat = connection(null, cwd = cwd)
            connected(chat) {
                chat.await("ready") { it.link == Link.Ready }
                chat.send("hello")
                val create = gateway.calls("session.create").last()
                assertEquals(cwd, create.string("cwd"))
                assertEquals("true", create["cwd_explicit"].toString())
            }
        }
    }

    @Test
    fun aMessageTheServerRefusesIsTakenBack() {
        gateway.handler = { method, _ ->
            when (method) {
                "session.create" -> """{"session_id":"S1","stored_session_id":"K1"}"""
                "prompt.submit" -> throw FakeRpcError(4090, "another owner holds the chat")
                else -> "{}"
            }
        }
        val chat = connection(null)
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            try {
                chat.send("hello")
                fail("Expected the refusal")
            } catch (e: RpcException) {
                assertEquals(4090, e.code)
            }
            assertTrue(chat.state.value.live.items.isEmpty())
            assertFalse(chat.state.value.live.running)
        }
    }

    /** A server that takes or loses the first message and drops the connection without answering it. */
    private fun dropsTheFirstAnswer(afterwards: String) {
        gateway.handler = { method, _ ->
            when (method) {
                "session.resume" -> if (gateway.connections.get() == 1) resumeIdle else afterwards
                "prompt.submit" -> {
                    if (gateway.calls("prompt.submit").size == 1) gateway.drop()
                    """{"status":"streaming"}"""
                }
                else -> "{}"
            }
        }
    }

    @Test
    fun aMessageWhoseAnswerWasLostIsKeptWhenTheServerTurnsOutToBeAnsweringIt() {
        dropsTheFirstAnswer("""{"session_id":"S1","session_key":"K","running":true,"inflight":{"user":"hello","assistant":"","streaming":true}}""")
        val chat = connection("K")
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            // Returns once the chat was attached to again: the server has the message, so it was sent.
            chat.send("hello")
            assertEquals(2, gateway.connections.get())
            assertEquals("sent once, and not again by itself", 1, gateway.calls("prompt.submit").size)
            assertEquals(Link.Ready, chat.state.value.link)
            assertTrue(chat.state.value.live.running)
        }
    }

    @Test
    fun aMessageWhoseAnswerWasLostIsKeptWhenTheTranscriptReadAgainHasIt() {
        dropsTheFirstAnswer(resumeIdle)
        // The reply is over by the time the chat is attached to again: only the stored rows tell.
        val asked = ArrayList<Pair<Long, String>>()
        val chat = ChatConnection(
            fixture.session, newHttpClient(), "K", reload = { reloads += it; true }, retryDelaysMillis = listOf(20),
            newestRow = { 7 }, sentSince = { row, text -> asked += row to text; true },
        )
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            chat.send("hello")
            assertEquals(listOf(7L to "hello"), asked)
            assertEquals("the transcript was read before it was asked", listOf("K"), reloads)
            assertEquals(1, gateway.calls("prompt.submit").size)
            assertFalse(chat.state.value.live.running)
        }
    }

    @Test
    fun aMessageWhoseAnswerWasLostWaitsUntilTheTranscriptCanBeReadAgain() {
        dropsTheFirstAnswer(resumeIdle)
        // The reply is over by the time the chat is attached to again, and the transcript cannot be read just then:
        // nothing says whether the server has the message, so it is neither kept as sent nor handed back.
        var reads = 0
        val asked = ArrayList<Int>()
        val chat = ChatConnection(
            fixture.session, newHttpClient(), "K", reload = { ++reads > 2 }, retryDelaysMillis = listOf(20),
            newestRow = { 7 }, sentSince = { _, _ -> asked += reads; true },
        )
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            chat.send("hello")
            assertEquals("asked only of a transcript that was read", listOf(3), asked)
            assertEquals("attached to again until the transcript could be read", 4, gateway.connections.get())
            assertEquals("sent once, and not again by itself", 1, gateway.calls("prompt.submit").size)
            assertEquals(Link.Ready, chat.state.value.link)
        }
    }

    @Test
    fun aMessageTheServerNeverHadIsHandedBackOnlyOnceTheTranscriptWasReadAgain() {
        dropsTheFirstAnswer(resumeIdle)
        var reads = 0
        val chat = ChatConnection(
            fixture.session, newHttpClient(), "K", reload = { ++reads > 1 }, retryDelaysMillis = listOf(20),
            newestRow = { 7 }, sentSince = { _, _ -> false },
        )
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            try {
                chat.send("hello")
                fail("Expected the lost answer to be reported")
            } catch (_: me.zerot2.talaria.auth.HermesException) {
            }
            assertEquals(2, reads)
            assertEquals(3, gateway.connections.get())
            assertTrue(chat.state.value.live.items.isEmpty())
        }
    }

    @Test
    fun aMessageTheServerIsAnsweringNeedsNoTranscriptToBeKept() {
        dropsTheFirstAnswer("""{"session_id":"S1","session_key":"K","running":true,"inflight":{"user":"hello","assistant":"","streaming":true}}""")
        reloadWorks = false
        val chat = connection("K")
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            chat.send("hello")
            assertEquals(2, gateway.connections.get())
            assertEquals(1, gateway.calls("prompt.submit").size)
            assertTrue(chat.state.value.live.running)
        }
    }

    @Test
    fun aMessageTheServerNeverHadIsHandedBackAndGoesUnderTheSameIdWhenSentAgain() {
        gateway.readyPayload = """{"session_authority":true}"""
        val idle = """{"session_id":"K","stored_session_id":"K","execution_generation":4,"authority_epoch":1,"running":false}"""
        gateway.handler = { method, _ ->
            when (method) {
                "session.resume" -> idle
                "prompt.submit" -> {
                    if (gateway.calls("prompt.submit").size == 1) gateway.drop()
                    """{"status":"started","execution_generation":5}"""
                }
                else -> "{}"
            }
        }
        val chat = connection("K")
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            try {
                chat.send("hello")
                fail("Expected the lost answer to be reported")
            } catch (_: me.zerot2.talaria.auth.HermesException) {
            }
            // Only now, with the chat attached to again and no trace of the message, is it taken back.
            assertEquals(2, gateway.connections.get())
            assertEquals(Link.Ready, chat.state.value.link)
            assertTrue(chat.state.value.live.items.isEmpty())
            assertFalse(chat.state.value.live.running)

            chat.send("hello")
            chat.send("hello")
            chat.send("something else")
            val ids = gateway.calls("prompt.submit").map { it.string("submission_id") }
            assertEquals("the same message, sent again by the user", ids[0], ids[1])
            assertTrue("once answered, the same words are a new message", ids[2] != ids[1])
            assertEquals(3, ids.toSet().size)
        }
    }

    @Test
    fun aLostAnswerIsNotWaitedForOnceTheConnectionIsGivenUp() {
        gateway.handler = { method, _ ->
            when (method) {
                "session.resume" -> if (gateway.connections.get() == 1) resumeIdle else throw FakeRpcError(4007, "session not found")
                "prompt.submit" -> """{"status":"streaming"}""".also { gateway.drop() }
                else -> "{}"
            }
        }
        val chat = connection("K")
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            try {
                chat.send("hello")
                fail("Expected the lost answer to be reported")
            } catch (_: me.zerot2.talaria.auth.HermesException) {
            }
            assertTrue((chat.state.value.link as Link.Offline).final)
            assertTrue(chat.state.value.live.items.isEmpty())
            assertFalse(chat.state.value.live.running)
        }
    }

    @Test
    fun theTranscriptIsReadAfterSubscribingSoAReplyThatEndedMeanwhileIsNotCutShort() {
        gateway.handler = { method, _ ->
            when (method) {
                // Running when the connection dropped, over when the chat is attached to again.
                "session.resume" -> """{"session_id":"S${gateway.connections.get()}","session_key":"K","running":false}"""
                else -> "{}"
            }
        }
        val subscribedAtRead = ArrayList<Int>()
        val chat = ChatConnection(
            fixture.session, newHttpClient(), "K",
            reload = { subscribedAtRead += gateway.calls("session.resume").size; true }, retryDelaysMillis = listOf(20),
        )
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            gateway.event("message.start", "S1", """{"turn_id":"T"}""")
            gateway.event("message.delta", "S1", """{"text":"Half a rep","turn_id":"T","segment":0,"offset":0}""")
            chat.await("the reply has started") { it.live.running && it.live.items.isNotEmpty() }

            gateway.drop()
            chat.await("the drop is noticed") { it.link is Link.Offline }
            val state = chat.await("ready again") { it.link == Link.Ready }
            // Read first, the transcript could end in the middle of the reply, and an idle snapshot
            // would have nothing read again: the reply's end would be missing until the chat is reopened.
            assertEquals("the one read came after the second subscription", listOf(2), subscribedAtRead)
            assertFalse(state.live.running)
            assertTrue("what was seen live gave way to the transcript", state.live.items.isEmpty())
        }
    }

    @Test
    fun anAnswerToAQuestionThatNoLongerWaitsIsDroppedWithoutACall() {
        gateway.handler = { method, _ -> if (method == "session.resume") resumeIdle else "{}" }
        val chat = connection("K")
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            // Settled a moment ago, with its card still on screen.
            val gone = ClarifyRequest("srq-gone", listOf(ClarifyQuestion("q", "Where?", emptyList(), multiSelect = false)))
            assertNull(chat.lockAnswer(gone, "q", "Here"))
            assertTrue(gateway.calls("clarify.lock").isEmpty())
        }
    }

    @Test
    fun somethingUnexpectedWhileConnectedEndsTheConnectionAndNotTheLoop() {
        gateway.handler = { method, _ -> if (method == "session.resume") resumeIdle else "{}" }
        val reads = java.util.concurrent.atomic.AtomicInteger()
        val chat = ChatConnection(
            fixture.session, newHttpClient(), "K",
            reload = { if (reads.incrementAndGet() == 1) error("not a failure the connection knows") else true },
            retryDelaysMillis = listOf(20),
        )
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            gateway.drop()
            chat.await("ready again, a connection later") { it.link == Link.Ready && gateway.connections.get() == 3 }
            assertEquals(2, reads.get())
        }
    }

    @Test
    fun aForgottenLiveSessionIsResumedOnceAndTheMessageSentAgain() {
        var submits = 0
        gateway.handler = { method, params ->
            when (method) {
                "session.resume" -> """{"session_id":"S${gateway.calls("session.resume").size}","session_key":"K","running":false}"""
                "prompt.submit" -> if (++submits == 1) throw FakeRpcError(4001, "session not found") else """{"status":"streaming"}"""
                else -> "{}"
            }.also { if (method == "prompt.submit" && submits == 2) assertEquals("S2", params.string("session_id")) }
        }
        val chat = connection("K")
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            chat.send("still there?")
            assertEquals(2, gateway.calls("session.resume").size)
            assertEquals(2, gateway.calls("prompt.submit").size)
            assertEquals("the message stays on screen", 1, chat.state.value.live.items.size)
        }
    }

    @Test
    fun approvalsAndQuestionsAreAnsweredAndOtherRequestsDeclined() {
        gateway.handler = { method, _ ->
            when (method) {
                "client.capabilities" -> """{"declines_not_shown":true}"""
                "session.resume" -> """{"session_id":"S1","session_key":"K","running":true,"open_requests":[
                    {"id":"srq-old","method":"approval","params":{"session_id":"S1","request_id":"Q0","command":"ls","choices":["once","deny"]}},
                    {"id":"srq-vault","method":"vault.code","params":{"session_id":"S1","site":"example.com"}}]}"""
                "approval.respond" -> """{"resolved":1}"""
                else -> "{}"
            }
        }
        val chat = connection("K")
        connected(chat) {
            var state = chat.await("ready") { it.link == Link.Ready }
            assertEquals(listOf("srq-old", "srq-vault"), state.live.pending.map { it.id })
            chat.answer(state.live.pending.single { it.id == "srq-vault" } as SecretRequest, "fixture-code")
            assertTrue(state.live.running)

            gateway.request("srq-q", "clarify", """{"session_id":"S1","questions":[{"qid":"q1","question":"Which?","choices":["a","b"],"multi_select":false},{"qid":"q2","question":"Why?","choices":null,"multi_select":false}]}""")
            gateway.request("srq-win", "terminal.read", """{"session_id":"S1"}""")
            gateway.request("srq-theme", "theme.pick", """{"session_id":"S1"}""")
            state = chat.await("the question is shown") { it.live.pending.size == 2 }

            chat.answer(state.live.pending[0] as ApprovalRequest, "once")
            chat.answer(state.live.pending[1] as ClarifyRequest, mapOf("q1" to "b"))
            assertTrue(chat.state.value.live.pending.isEmpty())
            waitUntil("every answer has arrived") { gateway.answers().size == 4 }
        }
        assertEquals("""{"session_id":"S1","request_id":"Q0","choice":"once"}""", gateway.calls("approval.respond").single().toString())
        val answers = gateway.answers().associate { it["id"].toString().trim('"') to it.toString() }
        assertTrue(answers["srq-vault"]!!, """"value":"fixture-code"""" in answers["srq-vault"]!!)
        assertTrue(answers["srq-theme"]!!, """"code":-32601""" in answers["srq-theme"]!!)
        // Left open for a desktop window on the same chat.
        assertTrue(answers["srq-win"]!!, """"code":4404""" in answers["srq-win"]!!)
        assertTrue(answers["srq-q"]!!, """"result":{"answers":{"q1":"b"},"outcome":"submitted"}""" in answers["srq-q"]!!)
    }

    @Test
    fun windowRequestsUseOnlyTheMountedChatAndKeepTheStringValuedWireResult() {
        gateway.handler = { method, _ ->
            when (method) {
                "client.capabilities" -> """{"declines_not_shown":true}"""
                "session.resume" -> """{"session_id":"S1","session_key":"K","running":false}"""
                else -> "{}"
            }
        }
        val chat = connection("K")
        val revealed = mutableListOf<String>()
        chat.revealPane = { revealed += it }
        chat.windowRequest = { method, params ->
            if (method == "preview.read" && params.string("session_id") == "S1") {
                buildJsonObject { put("text", "owned preview") }
            } else null
        }
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            gateway.request("srq-owned", "preview.read", """{"session_id":"S1"}""")
            gateway.request("srq-other", "preview.read", """{"session_id":"another"}""")
            gateway.request("srq-missing", "terminal.read", """{"session_id":"S1"}""")
            gateway.event("pane.reveal", "another", """{"pane":"terminal"}""")
            gateway.event("pane.reveal", "S1", """{"pane":"files"}""")
            withTimeout(5_000) {
                while (gateway.answers().size < 3 || revealed.isEmpty()) {
                    delay(10)
                }
            }
        }
        val answers = gateway.answers().associateBy { it.string("id") }
        assertEquals("""{"text":"owned preview"}""", (answers["srq-owned"]?.get("result") as? JsonObject)?.string("value"))
        assertTrue(answers["srq-other"].toString().contains(""""code":4404"""))
        assertTrue(answers["srq-missing"].toString().contains(""""code":4404"""))
        assertEquals(listOf("files"), revealed)
    }

    @Test
    fun aDroppedConnectionIsReplacedAndTheTranscriptReadAgain() {
        gateway.handler = { method, _ ->
            when (method) {
                "session.resume" -> """{"session_id":"S${gateway.connections.get()}","session_key":"K","running":${gateway.connections.get() == 2}}"""
                else -> "{}"
            }
        }
        val chat = connection("K")
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            gateway.event("message.start", "S1", """{"turn_id":"T"}""")
            gateway.event("message.delta", "S1", """{"text":"Half a rep","turn_id":"T","segment":0,"offset":0}""")
            chat.await("the reply has started") { it.live.items.isNotEmpty() }

            gateway.drop()
            chat.await("the drop is noticed") { it.link is Link.Offline }
            var state = chat.await("ready again") { it.link == Link.Ready }
            assertEquals("WebSocket 1011", fixture.session.disconnects.state.value.recent.single().reason)
            assertEquals(2, gateway.connections.get())
            assertEquals(listOf("K"), reloads)
            assertTrue("what was seen live gave way to the re-read transcript", state.live.items.isEmpty())
            assertTrue("the turn is still running on the server", state.live.running)

            // With no replay or snapshot, only the next matching turn and segment can
            // confirm that the disconnected prefix belongs here.
            gateway.event("message.delta", "S2", """{"text":"ly","turn_id":"T","segment":0,"offset":10}""")
            state = chat.await("the tail is shown") { it.live.items.isNotEmpty() }
            assertEquals("Half a reply", (state.live.items.single() as AssistantItem).text)
            gateway.event("message.complete", "S2", """{"text":"","status":"complete"}""")
            state = chat.await("the turn is over and re-read") { !it.live.running && it.live.items.isEmpty() }
            assertEquals(listOf("K", "K"), reloads)
        }
        assertEquals("a ticket per connection", 2, fixture.dashboard.count("/api/auth/ws-ticket"))
    }

    @Test fun aNewViewerContinuesTheSameSegmentAfterLeavingTheChat() {
        gateway.readyPayload = """{"session_authority":true,"replay_epoch":"E"}"""
        gateway.handler = { method, params -> when (method) {
            "session.create" -> """{"session_id":"K","stored_session_id":"K","authority_epoch":1}"""
            "prompt.submit" -> """{"status":"started","execution_generation":1}"""
            "session.resume" -> """{"session_id":"K","running":true,"replay_epoch":"E"}"""
            "session.events.since" -> if (params["last_seen"].toString() == "101") {
                """{"events":[{"type":"message.delta","session_id":"K","seq":102,"payload":{"text":"🌱 continues","turn_id":"T","segment":2,"offset":5}}]}"""
            } else """{"snapshot_required":true}"""
            else -> "{}"
        } }
        val first = connection(null)
        connected(first) {
            first.await("ready") { it.link == Link.Ready }
            first.send("hello")
            gateway.event("message.delta", "K", """{"text":"Start🌱","turn_id":"T","segment":2,"offset":0}""", seq = 101)
            first.await("prefix") { it.live.items.lastOrNull() is AssistantItem }
        }
        val second = connection("K")
        connected(second) {
            val state = second.await("restored") { it.link == Link.Ready }
            val reply = state.live.items.single() as AssistantItem
            assertEquals("Start🌱 continues", reply.text)
            assertFalse(reply.incomplete)
            gateway.event("message.delta", "K", """{"text":"!","turn_id":"T","segment":2,"offset":17}""", seq = 103)
            second.await("single bubble") { it.live.items.single() == reply.copy(text = "Start🌱 continues!") }
        }
    }

    @Test fun aNewDeviceFetchesRecentTextAndWaitsForAMatchingLiveSegment() {
        gateway.readyPayload = """{"session_authority":true}"""
        gateway.handler = { method, params -> when (method) {
            "session.resume" -> """{"session_id":"K","running":true,"replay_epoch":"E","last_sequence":500}"""
            "session.events.since" -> if (params["last_seen"].toString() == "372") {
                """{"events":[
                    {"type":"message.delta","session_id":"K","seq":499,"payload":{"text":"world","turn_id":"T","segment":0,"offset":6}},
                    {"type":"message.delta","session_id":"K","seq":501,"payload":{"text":"ignored","turn_id":"T","segment":0,"offset":11}}
                ]}"""
            } else """{"snapshot_required":true}"""
            else -> "{}"
        } }
        val chat = connection("K")
        connected(chat) {
            assertTrue(chat.await("ready") { it.link == Link.Ready }.live.items.isEmpty())
            gateway.event("message.delta", "K", """{"text":"!","turn_id":"T","segment":0,"offset":11}""", seq = 501)
            val reply = chat.await("partial") { it.live.items.isNotEmpty() }.live.items.single() as AssistantItem
            assertEquals("world!", reply.text)
            assertTrue(reply.incomplete)
            gateway.event("message.complete", "K", """{"text":"Hello world!","status":"complete"}""", seq = 502)
            chat.await("stored transcript takes over") { !it.live.running && it.live.items.isEmpty() }
            assertEquals(listOf("K", "K"), reloads)
        }
    }

    @Test fun anEvictedTurnStartCanStillReplayFromTheDisconnectedCursor() {
        gateway.readyPayload = """{"session_authority":true}"""
        gateway.handler = { method, params -> when (method) {
            "session.resume" -> """{"session_id":"K","running":${gateway.connections.get() > 1},"replay_epoch":"E"}"""
            "session.events.since" -> if (params["last_seen"].toString() == "101") {
                """{"events":[{"type":"message.delta","session_id":"K","seq":102,"payload":{"text":"🌱 continues","turn_id":"T","segment":2,"offset":5}}]}"""
            } else """{"snapshot_required":true}"""
            else -> "{}"
        } }
        val chat = connection("K")
        connected(chat) {
            chat.await("first attach") { it.link == Link.Ready }
            gateway.event("message.delta", "K", """{"text":"Start🌱","turn_id":"T","segment":2,"offset":0}""", seq = 101)
            val original = chat.await("prefix") { it.live.items.isNotEmpty() }.live.items.single() as AssistantItem
            gateway.drop()
            chat.await("disconnected") { it.link is Link.Offline }
            val resumed = chat.await("resumed") { it.link == Link.Ready }
            assertEquals(original.copy(text = "Start🌱 continues"), resumed.live.items.single())
            gateway.event("message.delta", "K", """{"text":"!","turn_id":"T","segment":2,"offset":17}""", seq = 103)
            chat.await("live again") { (it.live.items.single() as AssistantItem).text == "Start🌱 continues!" }
        }
    }

    @Test
    fun aRunningSnapshotWithoutReplayContinuesInOneBubble() {
        gateway.readyPayload = """{"session_authority":true}"""
        gateway.handler = { method, _ -> when (method) {
            "session.resume" -> """{"session_id":"K","running":true,"last_sequence":70,"inflight":{"assistant":"開頭🌱第一段"}}"""
            "session.events.since" -> """{"snapshot_required":true}"""
            else -> "{}"
        } }
        val chat = connection("K")
        connected(chat) {
            val first = chat.await("snapshot") { it.link == Link.Ready }.live.items.single() as AssistantItem
            assertEquals("開頭🌱第一段", first.text)
            gateway.event("message.delta", "K", """{"text":"duplicate","turn_id":"T","segment":0,"offset":7}""", seq = 70)
            gateway.event("message.delta", "K", """{"text":"段接續","turn_id":"T","segment":0,"offset":6}""", seq = 71)
            val state = chat.await("continued") { it.live.items.filterIsInstance<AssistantItem>().any { row -> row.text.endsWith("接續") } }
            assertEquals(first.copy(text = "開頭🌱第一段接續"), state.live.items.single())
        }
    }

    @Test
    fun anEmptyReplayDoesNotDiscardTheInflightAnswer() {
        gateway.handler = { method, _ -> when (method) {
            "session.resume" -> """{"session_id":"S1","running":true,"inflight":{"assistant":"Opening"}}"""
            "session.events.since" -> """{"events":[]}"""
            else -> "{}"
        } }
        val chat = connection("K")
        connected(chat) {
            chat.await("snapshot") { it.link == Link.Ready }
            gateway.event("message.delta", "S1", """{"text":" words","turn_id":"T","segment":0,"offset":7}""")
            val state = chat.await("continued") { it.live.items.filterIsInstance<AssistantItem>().any { row -> row.text.endsWith("words") } }
            assertEquals("Opening words", (state.live.items.single() as AssistantItem).text)
        }
    }

    @Test
    fun aReplyJoinedPartWayIsShownFromItsBeginning() {
        // The server kept the events of the chat's last two replies. Only the one in progress is
        // wanted: the earlier one is in the stored transcript.
        var number = 0
        fun kept(type: String, payload: String) = """{"type":"$type","session_id":"S1","payload":$payload,"seq":${++number}}"""
        val events = listOf(
            kept("message.start", """{"turn_id":"T1"}"""),
            kept("message.delta", """{"text":"An earlier reply","turn_id":"T1","segment":0,"offset":0}"""),
            kept("message.complete", """{"text":"An earlier reply","status":"complete"}"""),
            kept("message.start", """{"turn_id":"T2"}"""),
            // A real server can send the earlier reply's closing status after the next reply has
            // started. It must not be taken for the end of this one.
            kept("session.info", """{"running":false}"""),
            kept("reasoning.delta", """{"text":"Look first."}"""),
            kept("message.delta", """{"text":"Looking. ","turn_id":"T2","segment":0,"offset":0}"""),
            kept("tool.start", """{"tool_id":"c1","name":"terminal","context":"ls"}"""),
            kept("tool.complete", """{"tool_id":"c1","name":"terminal","summary":"2 files"}"""),
            kept("message.delta", """{"text":"Two fi","turn_id":"T2","segment":1,"offset":0}"""),
        )
        gateway.handler = { method, _ ->
            when (method) {
                "session.resume" -> """{"session_id":"S1","session_key":"K","running":true}"""
                "session.events.since" -> """{"events":[${events.joinToString(",")}],"latest_seq":10,"truncated":false}"""
                else -> "{}"
            }
        }
        val chat = connection("K", reloadOnAttach = true)
        connected(chat) {
            var state = chat.await("ready") { it.link == Link.Ready }
            assertEquals("""{"session_id":"S1","last_seen":0}""", gateway.calls("session.events.since").single().toString())
            assertTrue(state.live.running)
            assertTrue("the stored part of this reply must give way to the live one", state.live.coversOpenTurn)
            assertEquals(
                listOf(
                    AssistantItem("live0", "Looking. ", "Look first.", failed = false),
                    ToolItem("tc1", "terminal", "", "ls", "", "2 files"),
                    AssistantItem("live1", "Two fi", "", failed = false),
                ),
                state.live.items,
            )

            // Events numbered up to the replay's last one were applied already; later ones go on from there.
            gateway.event("reasoning.delta", "S1", """{"text":"Look first."}""", seq = 6)
            gateway.event("message.delta", "S1", """{"text":"Two fi","turn_id":"T2","segment":1,"offset":0}""", seq = 10)
            gateway.event("message.delta", "S1", """{"text":"les.","turn_id":"T2","segment":1,"offset":6}""", seq = 11)
            state = chat.await("the reply goes on") { (it.live.items.last() as AssistantItem).text == "Two files." }
            assertEquals("Look first.", (state.live.items.first() as AssistantItem).reasoning)

            // At its end the stored transcript is read again and takes over.
            gateway.event("message.complete", "S1", """{"text":"Two files.","status":"complete"}""", seq = 12)
            state = chat.await("the turn is over and re-read") { !it.live.running && it.live.items.isEmpty() }
            assertFalse(state.live.coversOpenTurn)
            assertEquals(listOf("K", "K"), reloads)
        }
    }

    @Test
    fun aChatCreatedHereIsReadFromTheServerWhenTheConnectionComesBack() {
        gateway.handler = { method, _ ->
            when (method) {
                "session.create" -> """{"session_id":"S1","stored_session_id":"K1"}"""
                "session.resume" -> """{"session_id":"S2","session_key":"K1","running":false}"""
                else -> "{}"
            }
        }
        val chat = connection(null)
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            chat.send("hello")
            gateway.event("message.delta", "S1", """{"text":"Hi","turn_id":"T","segment":0,"offset":0}""")
            gateway.event("message.complete", "S1", """{"text":"Hi","status":"complete"}""")
            chat.await("the reply is complete") { it.live.items.size == 2 && !it.live.running }
            assertTrue(reloads.isEmpty())

            gateway.drop()
            chat.await("the drop is noticed") { it.link is Link.Offline }
            val state = chat.await("ready again") { it.link == Link.Ready }
            // Nobody has read this chat's stored transcript yet: without reading it now, giving
            // up what was seen live would leave the screen empty.
            assertEquals(listOf("K1"), reloads)
            assertTrue(state.live.items.isEmpty())
        }
    }

    @Test
    fun aReplyWhoseBeginningIsNoLongerKeptHasItsOpenTextCompletedFromTheSnapshot() {
        // A fast model: the kept events no longer reach back to the reply's start. They begin in
        // the middle of the second piece of text, 20 characters in.
        val before = "A canal is a channel"            // 20 characters the client never saw
        val keptText = " dug by people. It"            // offsets 20..37, still kept
        fun delta(seq: Int, text: String, offset: Int) =
            """{"type":"message.delta","session_id":"S1","payload":{"text":"$text","turn_id":"T","segment":1,"offset":$offset},"seq":$seq}"""
        val events = listOf(delta(700, " dug by", 20), delta(701, " people.", 27), delta(702, " It", 35))
        // The snapshot was taken a moment before the events were asked for: it ends inside the kept text.
        val snapshot = "I will look.\\n\\n" + before + " dug by people."
        gateway.handler = { method, _ ->
            when (method) {
                "session.resume" -> """{"session_id":"S1","session_key":"K","running":true,"inflight":{"user":"canals?","assistant":"$snapshot","streaming":true}}"""
                "session.events.since" -> """{"events":[${events.joinToString(",")}],"latest_seq":702,"truncated":true}"""
                else -> "{}"
            }
        }
        val chat = connection("K", reloadOnAttach = true)
        connected(chat) {
            var state = chat.await("ready") { it.link == Link.Ready }
            assertEquals(before + keptText, (state.live.items.single() as AssistantItem).text)
            assertFalse("the earlier steps of the reply come from the stored transcript", state.live.coversOpenTurn)
            assertTrue(state.live.running)

            gateway.event("message.delta", "S1", """{"text":" It","turn_id":"T","segment":1,"offset":35}""", seq = 702)
            gateway.event("message.delta", "S1", """{"text":" carries boats.","turn_id":"T","segment":1,"offset":38}""", seq = 703)
            state = chat.await("the reply goes on") { (it.live.items.single() as AssistantItem).text.endsWith("boats.") }
            assertEquals("A canal is a channel dug by people. It carries boats.", (state.live.items.single() as AssistantItem).text)
        }
    }

    @Test
    fun aReplyThatCannotBeLinedUpWithTheSnapshotGoesOnFromWhereTheClientCameIn() {
        gateway.handler = { method, _ ->
            when (method) {
                // The snapshot does not end with anything the kept events hold.
                "session.resume" -> """{"session_id":"S1","session_key":"K","running":true,"inflight":{"assistant":"Something else entirely"}}"""
                "session.events.since" ->
                    """{"events":[{"type":"message.delta","session_id":"S1","payload":{"text":"tail","turn_id":"T","segment":0,"offset":900},"seq":700}],"latest_seq":700,"truncated":true}"""
                else -> "{}"
            }
        }
        val chat = connection("K", reloadOnAttach = true)
        connected(chat) {
            val state = chat.await("ready") { it.link == Link.Ready }
            assertTrue(state.live.items.isEmpty())
            assertFalse(state.live.coversOpenTurn)
            gateway.event("message.delta", "S1", """{"text":" end","turn_id":"T","segment":0,"offset":904}""", seq = 701)
            val tail = chat.await("the tail is shown") { it.live.items.isNotEmpty() }.live.items.single() as AssistantItem
            assertEquals(" end", tail.text)
            assertTrue(tail.incomplete)
        }
    }

    @Test
    fun filesAreStagedFirstAndNamedInTheMessage() {
        gateway.handler = { method, _ ->
            when (method) {
                "session.create" -> """{"session_id":"S1","stored_session_id":"K1"}"""
                "file.attach" -> """{"attached":true,"name":"my notes.txt","path":"/data/attachments/my notes.txt","ref_text":"@file:`attachments/my notes.txt`","uploaded":true}"""
                else -> "{}"
            }
        }
        val chat = connection(null)
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            chat.send("Summarise this", files = listOf(OutgoingFile("my notes.txt", "text/plain", "hi".toByteArray())))
            assertEquals(
                """{"session_id":"S1","data_url":"data:text/plain;base64,aGk=","name":"my notes.txt"}""",
                gateway.calls("file.attach").single().toString(),
            )
            // The reference in the text is the only thing that tells the agent about the file.
            assertEquals("Summarise this\n@file:`attachments/my notes.txt`", gateway.calls("prompt.submit").single().string("text"))
            assertEquals(UserItem("live0", "Summarise this", listOf("my notes.txt"), attachmentPaths = listOf("attachments/my notes.txt")), chat.state.value.live.items.single())

            // A file alone is a message too.
            chat.send("", files = listOf(OutgoingFile("my notes.txt", "text/plain", "hi".toByteArray())))
            assertEquals("@file:`attachments/my notes.txt`", gateway.calls("prompt.submit").last().string("text"))
        }
    }

    @Test
    fun aPasswordTheAgentAsksForIsPassedOnOrDeclined() {
        gateway.handler = { method, _ -> if (method == "session.resume") resumeIdle else "{}" }
        val chat = connection("K")
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            gateway.request("srq-s", "sudo", """{"session_id":"S1","command":"sudo apt install jq"}""")
            var state = chat.await("the password is asked for") { it.live.pending.isNotEmpty() }
            val sudo = state.live.pending.single() as SecretRequest
            assertEquals(SecretRequest("srq-s", "sudo", "sudo apt install jq", ""), sudo)
            chat.answer(sudo, "hunter2")
            assertTrue(chat.state.value.live.pending.isEmpty())

            gateway.request("srq-k", "secret", """{"session_id":"S1","env_var":"WEATHER_API_KEY","prompt":"Key for the weather skill"}""")
            state = chat.await("the key is asked for") { it.live.pending.isNotEmpty() }
            val key = state.live.pending.single() as SecretRequest
            assertEquals(SecretRequest("srq-k", "secret", "WEATHER_API_KEY", "Key for the weather skill"), key)
            chat.answer(key, "")
            waitUntil("both answers arrived") { gateway.answers().size == 2 }
        }
        val answers = gateway.answers().associate { it["id"].toString().trim('"') to it.toString() }
        assertTrue(answers["srq-s"]!!, """"result":{"value":"hunter2"}""" in answers["srq-s"]!!)
        assertTrue("an empty value declines", """"result":{"value":""}""" in answers["srq-k"]!!)
    }

    @Test
    fun compressingReadsTheTranscriptAgainAndSaysWhatBecameOfIt() {
        var reply = """{"status":"compressed","summary":{"noop":false,"headline":"Compressed 14 messages","token_line":"21k -> 6k tokens"},"info":{"stored_session_id":"K"}}"""
        gateway.handler = { method, _ ->
            when (method) {
                "session.resume" -> """{"session_id":"S1","session_key":"K","running":false,"todo_state":{"revision":3,"todos":[{"id":"a","content":"Kept task","status":"pending"}]}}"""
                "session.compress" -> if (reply == "busy") throw FakeRpcError(4009, "session busy") else reply
                "session.usage" -> """{"input":10,"output":5,"total":15,"calls":1,"context_used":900,"context_max":1000,"credits_lines":["Plan: 40% left","  "]}"""
                else -> "{}"
            }
        }
        val chat = connection("K")
        connected(chat) {
            val state = chat.await("ready") { it.link == Link.Ready }
            assertEquals("the task list comes with attaching", "Kept task", state.live.todos!!.items.single().content)

            assertEquals(CompressOutcome.Compressed("Compressed 14 messages", "21k -> 6k tokens"), chat.compress("  the budget  "))
            assertEquals("""{"session_id":"S1","focus_topic":"the budget"}""", gateway.calls("session.compress").single().toString())
            assertEquals("what is shown comes from the stored transcript again", listOf("K"), reloads)
            assertFalse(chat.state.value.live.compressing)

            reply = """{"status":"compressed","summary":{"noop":true}}"""
            assertEquals(CompressOutcome.NothingToDo, chat.compress(""))
            assertEquals("""{"session_id":"S1"}""", gateway.calls("session.compress").last().toString())
            reply = """{"status":"aborted","summary":{"aborted":true}}"""
            assertEquals(CompressOutcome.Aborted, chat.compress(""))
            reply = """{"compressed":false,"lock_held":true,"message":"Another compression is running"}"""
            assertEquals(CompressOutcome.Busy("Another compression is running"), chat.compress(""))
            // A reply is running: the server refuses with a code of its own, which is an outcome, not a failure.
            reply = "busy"
            assertEquals(CompressOutcome.Busy("session busy"), chat.compress(""))

            val details = chat.usage()
            assertEquals(90, details.contextPercent)
            assertEquals(15L, details.total)
        }
    }

    @Test
    fun aMessageSentDuringAReplyGoesTheWayTheUserChoseAndFallsBackWhenTheServerCannot() {
        var steer = """{"status":"queued"}"""
        var redirect = """{"status":"redirected"}"""
        var submit = """{"status":"queued"}"""
        gateway.handler = { method, _ ->
            when (method) {
                "session.resume" -> resumeIdle
                "session.steer" -> if (steer == "4010") throw FakeRpcError(4010, "agent cannot be steered") else steer
                "session.redirect" -> redirect
                "prompt.submit" -> submit
                "file.attach" -> """{"attached":true,"ref_text":"@file:`attachments/a.txt`"}"""
                else -> "{}"
            }
        }
        val chat = connection("K")
        fun lastUser() = chat.state.value.live.items.filterIsInstance<UserItem>().last()
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            // No reply is running: every way of sending just sends.
            submit = """{"status":"streaming"}"""
            chat.send("first", mode = SendMode.Queue)
            assertNull("an ordinary send does not ask for queuing", gateway.calls("prompt.submit").single()["queued"])
            assertEquals(UserTag.None, lastUser().tag)
            gateway.event("message.start", "S1", """{"turn_id":"T"}""")
            chat.await("the reply runs") { it.live.running }

            // Queue: an ordinary submit, marked so that it can only wait.
            submit = """{"status":"queued"}"""
            chat.send("later", mode = SendMode.Queue)
            assertEquals("true", gateway.calls("prompt.submit").last()["queued"].toString())
            assertEquals(UserTag.Queued, lastUser().tag)

            // Steer: its "queued" answer means it was accepted.
            chat.send("mind the tests", mode = SendMode.Steer)
            assertEquals("""{"session_id":"S1","text":"mind the tests"}""", gateway.calls("session.steer").single().toString())
            assertEquals(UserTag.Steered, chat.state.value.live.items.filterIsInstance<UserItem>().first { it.text == "mind the tests" }.tag)

            // Redirect, taken as such; and held for the next turn when the agent is not ready for it.
            chat.send("do it in Rust", mode = SendMode.Redirect)
            assertEquals(UserTag.Redirected, chat.state.value.live.items.filterIsInstance<UserItem>().first { it.text == "do it in Rust" }.tag)
            redirect = """{"status":"queued"}"""
            chat.send("or Go", mode = SendMode.Redirect)
            assertEquals(UserTag.Queued, lastUser().tag)

            // The agent cannot take a steer just now: the words wait as an ordinary message instead.
            val submitsBefore = gateway.calls("prompt.submit").size
            steer = """{"status":"rejected"}"""
            assertTrue(runCatching { chat.steerWaiting("still local") }.exceptionOrNull() is HistoryChanged)
            assertEquals(submitsBefore, gateway.calls("prompt.submit").size)
            assertFalse(chat.state.value.live.items.filterIsInstance<UserItem>().any { it.text == "still local" })
            chat.send("steer refused", mode = SendMode.Steer)
            steer = "4010"
            chat.send("steer impossible", mode = SendMode.Steer)
            val fallbacks = gateway.calls("prompt.submit").drop(submitsBefore)
            assertEquals(listOf("steer refused", "steer impossible"), fallbacks.map { it.string("text") })
            assertTrue(fallbacks.all { it["queued"].toString() == "true" })

            // A file cannot steer: it waits its turn, whatever was asked.
            chat.send("read this", files = listOf(OutgoingFile("a.txt", "text/plain", "x".toByteArray())), mode = SendMode.Redirect)
            assertEquals(2, gateway.calls("session.redirect").size)
            assertEquals("true", gateway.calls("prompt.submit").last()["queued"].toString())

            // Left to the server, which redirects by default and says so.
            submit = """{"status":"redirected"}"""
            chat.send("server decides")
            assertNull(gateway.calls("prompt.submit").last()["queued"])
            assertEquals(UserTag.Redirected, chat.state.value.live.items.filterIsInstance<UserItem>().first { it.text == "server decides" }.tag)
        }
    }

    @Test
    fun aCommandGoesToTheRightEntryPointAndASecondRefusalIsFinal() {
        gateway.handler = { method, params ->
            when (method) {
                "session.create" -> """{"session_id":"S1","stored_session_id":"K1"}"""
                "slash.exec" -> when (params.string("command")!!.substringBefore(' ')) {
                    "/usage" -> """{"output":"Session Token Usage"}"""
                    "/plan" -> throw FakeRpcError(4018, "skill command: use command.dispatch for /plan")
                    "/u" -> """{"type":"alias","target":"/usage"}"""
                    "/loop" -> """{"type":"alias","target":"/loop"}"""
                    else -> throw FakeRpcError(4018, "skill command: use command.dispatch for /nope")
                }
                "command.dispatch" -> when (params.string("name")) {
                    "pdf" -> """{"type":"skill","name":"pdf","message":"SKILL PROMPT","display":"Merge"}"""
                    "plan" -> """{"type":"send","message":"Make a plan for: the trip"}"""
                    else -> throw FakeRpcError(4018, "not a quick/plugin/bundle/skill command: ${params.string("name")}")
                }
                else -> "{}"
            }
        }
        val chat = connection(null)
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            // A command needs the chat to exist on the server, also in a chat nothing was said in yet.
            assertEquals(CommandResult.Output("Session Token Usage"), chat.runCommand("/usage"))
            assertEquals(1, gateway.calls("session.create").size)
            assertEquals("""{"session_id":"S1","command":"/usage"}""", gateway.calls("slash.exec").single().toString())

            // A skill is known from the catalogue and goes straight to the second entry point.
            assertEquals(CommandResult.Send("SKILL PROMPT", "Merge"), chat.runCommand("/pdf merge a b") { it == "/pdf" })
            assertEquals(1, gateway.calls("slash.exec").size)
            assertEquals("""{"name":"pdf","arg":"merge a b","session_id":"S1"}""", gateway.calls("command.dispatch").single().toString())

            // The first entry point says "not mine": the second is tried, once.
            assertEquals(CommandResult.Send("Make a plan for: the trip", "Make a plan for: the trip"), chat.runCommand("/plan the trip"))
            // When the second refuses too, that is the answer.
            try {
                chat.runCommand("/nope")
                fail("Neither entry point knows it")
            } catch (e: RpcException) {
                assertEquals(4018, e.code)
            }
            assertEquals("no going back and forth", 3, gateway.calls("command.dispatch").size)

            // An alias is followed, but not for ever.
            assertEquals(CommandResult.Output("Session Token Usage"), chat.runCommand("/u"))
            try {
                chat.runCommand("/loop")
                fail("An alias of itself never ends")
            } catch (e: RpcException) {
                assertEquals(3, gateway.calls("slash.exec").count { it.string("command") == "/loop" })
            }
        }
    }

    @Test
    fun whatWasSeenLiveStaysWhenTheTranscriptCannotBeReadAgain() {
        gateway.handler = { method, _ -> if (method == "session.resume") """{"session_id":"S${gateway.connections.get()}","session_key":"K","running":false}""" else "{}" }
        val chat = connection("K")
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            gateway.event("message.delta", "S1", """{"text":"Kept","turn_id":"T","segment":0,"offset":0}""")
            gateway.event("message.complete", "S1", """{"text":"Kept","status":"complete"}""")
            chat.await("the reply is complete") { it.live.items.size == 1 && !it.live.running }

            reloadWorks = false
            gateway.drop()
            chat.await("the drop is noticed") { it.link is Link.Offline }
            val state = chat.await("ready again") { it.link == Link.Ready }
            assertEquals("Kept", (state.live.items.single() as AssistantItem).text)
        }
    }

    @Test
    fun onlyTheChosenServerPromptChangesAndAStartedReceiptCannotBeCancelled() {
        gateway.readyPayload = """{"session_authority":true}"""
        val pair = """[{"admission_id":"one","status":"queued","text":"same","controls":["replace"]},
            {"admission_id":"two","status":"queued","text":"same","controls":[]},
            {"admission_id":"private","status":"queued","text":"hidden","display_kind":"hidden"}]"""
        var started = true
        gateway.handler = { method, _ ->
            when (method) {
                "session.resume" -> """{"session_id":"K","stored_session_id":"K","running":true,"pending":$pair}"""
                "prompt.receipt" -> if (started) """{"status":"started"}""" else """{"status":"queued"}"""
                else -> "{}"
            }
        }
        connection("K").let { chat -> connected(chat) {
            val ready = chat.await("queued") { it.link == Link.Ready }
            val (one, two) = ready.live.queueByKey.values.toList()
            assertTrue(one.editable && !two.editable)
            assertEquals(2, ready.live.items.filterIsInstance<UserItem>().size)
            assertTrue(runCatching { chat.changeQueued(two, "unsupported") }.exceptionOrNull() is HistoryChanged)
            chat.changeQueued(one, "edited")
            val edit = gateway.calls("prompt.replace_queued").single()
            assertEquals("one", edit.string("admission_id"))
            assertEquals("edited", edit.string("text"))
            assertTrue(!edit.string("submission_id").isNullOrEmpty())
            assertTrue(runCatching { chat.changeQueued(two, null) }.exceptionOrNull() is HistoryChanged)
            assertTrue(gateway.calls("prompt.cancel").isEmpty())
            started = false
            chat.changeQueued(two, null)
            assertEquals("two", gateway.calls("prompt.cancel").single().string("admission_id"))
            assertTrue(gateway.calls("session.interrupt").isEmpty())
            gateway.event("session.info", "K", """{"running":true,"pending":[{"admission_id":"three","status":"queued","text":"edited","controls":["replace"]}]}""")
            val after = chat.await("replacement") { it.live.queueByKey.values.singleOrNull()?.id == "three" }
            assertEquals("edited", after.live.items.filterIsInstance<UserItem>().single().text)
            assertTrue(runCatching { chat.changeQueued(one, null) }.exceptionOrNull() is HistoryChanged)
            gateway.event("message.complete", "K", """{"admission_id":"two","outcome":"cancelled","text":"","content":""}""")
            gateway.event("session.info", "K", """{"pending":[]}""")
            val withdrawn = chat.await("withdrawn") { it.live.queueByKey.isEmpty() }.live
            assertTrue(withdrawn.items.none { it is UserItem })
            assertTrue(withdrawn.running)
        } }
    }

    @Test
    fun authorityStopOnlyEndsTheReplyAndAQueueHeldElsewhereIsResumedByHand() {
        gateway.readyPayload = """{"session_authority":true}"""
        var snapshot = """{"session_id":"K","stored_session_id":"K","execution_generation":4,"authority_epoch":1,"running":true,"pending":[]}"""
        gateway.handler = { method, _ ->
            when (method) {
                "session.resume" -> snapshot
                "prompt.submit" -> """{"status":"queued"}"""
                else -> "{}"
            }
        }
        // A gateway from before the hold never says whether its queue is held.
        connection("K").let { chat -> connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            chat.interrupt()
            assertEquals(setOf("session_id", "execution_generation"), gateway.calls("session.interrupt").single().keys)
        } }
        snapshot = """{"session_id":"K","stored_session_id":"K","execution_generation":4,"authority_epoch":1,"running":true,"pending":[],"queue_held":false}"""
        connection("K").let { chat -> connected(chat) {
            chat.await("ready") { it.link == Link.Ready && it.live.running }
            chat.send("later", mode = SendMode.Queue)
            // Stop ends the reply and nothing else: what is queued is not asked to wait, even where it could be.
            chat.interrupt()
            assertEquals(setOf("session_id", "execution_generation"), gateway.calls("session.interrupt").last().keys)
            gateway.event("message.complete", "K", """{"status":"interrupted"}""")
            gateway.event("session.info", "K", """{"running":true,"queue_held":false,"pending":[{"admission_id":"a1","status":"running","execution_generation":5,"text":"later"}]}""")
            val next = chat.await("the queued message runs next") { it.live.running }
            assertFalse(next.live.queueHeld)

            // Another client stopped with the hold: the app says so and can let the queue go on.
            gateway.event("message.complete", "K", """{"status":"interrupted"}""")
            gateway.event("session.info", "K", """{"running":false,"queue_held":true,"pending":[{"admission_id":"a2","status":"queued","execution_generation":null,"text":"held elsewhere"}]}""")
            chat.await("the queue is held") { it.live.queueHeld && !it.live.running }
            chat.resumeQueue()
            assertEquals("""{"session_id":"K"}""", gateway.calls("prompt.resume_queue").single().toString())
            gateway.event("session.info", "K", """{"running":true,"queue_held":false,"pending":[]}""")
            chat.await("the queue runs again") { !it.live.queueHeld }

            // A hold is read from the snapshot on reconnecting too.
            snapshot = """{"session_id":"K","stored_session_id":"K","execution_generation":5,"authority_epoch":2,"running":false,"pending":[],"queue_held":true}"""
            gateway.drop()
            chat.await("the drop is noticed") { it.link is Link.Offline }
            chat.await("ready again, with the queue held") { it.link == Link.Ready && it.live.queueHeld }
            snapshot = """{"session_id":"K","stored_session_id":"K","execution_generation":6,"authority_epoch":3,"running":true,"pending":[],"queue_held":false}"""
            gateway.drop()
            chat.await("the drop is noticed") { it.link is Link.Offline }
            chat.await("ready again") { it.link == Link.Ready && it.live.running && !it.live.queueHeld }
            chat.interrupt()
            assertEquals(setOf("session_id", "execution_generation"), gateway.calls("session.interrupt").last().keys)
            assertTrue("hold_queue is never sent", gateway.calls("session.interrupt").none { "hold_queue" in it })
        } }
    }

    @Test
    fun authorityShowsARepliesLostToARestartAndDiscardsThemSoTheQueueRunsAgain() {
        gateway.readyPayload = """{"session_authority":true}"""
        gateway.handler = { method, _ ->
            when (method) {
                "session.resume" -> """{"session_id":"K","stored_session_id":"K","execution_generation":7,"authority_epoch":1,"running":false,"queue_held":false,
                    "pending":[{"admission_id":"lost1","status":"unknown","execution_generation":6,"text":"write an essay"},
                               {"admission_id":"next","status":"queued","execution_generation":null,"text":"still here"}]}"""
                else -> "{}"
            }
        }
        connection("K").let { chat -> connected(chat) {
            val state = chat.await("ready") { it.link == Link.Ready }
            assertEquals(listOf(LostTurn("lost1", 6)), state.live.lost)
            chat.discardLost()
            assertEquals("""{"session_id":"K","admission_id":"lost1","execution_generation":6}""", gateway.calls("prompt.resolve_unknown").single().toString())
            gateway.event("session.info", "K", """{"running":true,"pending":[{"admission_id":"next","status":"started","execution_generation":8,"text":"still here"}]}""")
            chat.await("nothing is lost any more") { it.live.lost.isEmpty() }
        } }
    }

    @Test
    fun authorityHasNoUsageMethodSoTheCountersTheEventsBroughtAreTheReading() {
        gateway.readyPayload = """{"session_authority":true}"""
        gateway.handler = { method, _ ->
            when (method) {
                "session.resume" -> """{"session_id":"K","stored_session_id":"K","execution_generation":4,"authority_epoch":1,"running":false}"""
                else -> "{}"
            }
        }
        val chat = connection("K")
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            assertEquals("nothing was counted yet", 0L, chat.usage().calls)
            gateway.event("session.usage", "K", """{"usage":{"input":4,"output":2,"calls":1,"context_used":30,"context_max":100}}""")
            chat.await("the counters arrived") { it.live.usage?.calls == 1L }
            val details = chat.usage()
            assertEquals(1L, details.calls)
            assertEquals(100L, details.contextMax)
            assertTrue("the method a gateway does not have was not called", gateway.calls("session.usage").isEmpty())
        }
    }

    @Test
    fun authorityCreatesAndSubmitsWithDurableIdsAndExplicitImageReferences() {
        gateway.readyPayload = """{"session_authority":true}"""
        gateway.handler = { method, _ -> when (method) {
            "session.create" -> """{"session_id":"S1","stored_session_id":"K","execution_generation":0,"authority_epoch":1}"""
            "image.attach_bytes" -> """{"path":"/images/a.png"}"""
            "prompt.submit" -> """{"status":"started","execution_generation":4}"""
            else -> "{}"
        } }
        val chat = connection(null)
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            chat.send("look", listOf(OutgoingImage("a.png", byteArrayOf(0x89.toByte(), 0x50))))
            val create = gateway.calls("session.create").single()
            assertEquals(setOf("request_id", "source"), create.keys)
            assertEquals("gui", create.string("source"))
            val submit = gateway.calls("prompt.submit").single()
            assertTrue(submit.string("submission_id").orEmpty().isNotEmpty())
            assertEquals("""[{"path":"/images/a.png","mime":"image/png"}]""", submit["attachments"].toString())
            assertEquals("K", chat.storedId)
            chat.interrupt()
            assertEquals("4", gateway.calls("session.interrupt").single()["execution_generation"].toString())
        }
    }

    @Test
    fun authorityRestoresPendingQuestionsAndApprovalsAndAnswersTheGenerationThatAsked() {
        gateway.readyPayload = """{"session_authority":true}"""
        gateway.handler = { method, _ -> if (method == "session.resume")
            """{"session_id":"S1","stored_session_id":"K","execution_generation":4,"authority_epoch":1,"running":false,
               "prompts":[{"kind":"clarify","prompt_id":"q","execution_generation":3,"question":"Where?","choices":["Here"]}]}"""
        else "{}" }
        val chat = connection("K")
        connected(chat) {
            val ready = chat.await("restored question") { it.link == Link.Ready && it.live.pending.isNotEmpty() }
            chat.answer(ready.live.pending.single() as ClarifyRequest, mapOf("q" to "Here"))
            val answered = gateway.calls("clarify.respond").single()
            assertEquals("3", answered["execution_generation"].toString())
            assertEquals("Here", answered.string("answer"))
            gateway.event("approval.request", "S1", """{"kind":"approval","prompt_id":"p","execution_generation":4,"command":"date","choices":["once","deny"]}""")
            val approval = chat.await("approval") { it.live.pending.any { request -> request.id == "p" } }
            chat.answer(approval.live.pending.single() as ApprovalRequest, "deny")
            val response = gateway.calls("approval.respond").single()
            assertEquals("p", response.string("prompt_id"))
            assertEquals("4", response["execution_generation"].toString())
            assertTrue("request_id" !in response)
        }
    }

    @Test
    fun aSteeringSnapshotDoesNotRequeueTheOpeningPromptOnResume() {
        gateway.readyPayload = """{"session_authority":true}"""
        val started = """{"admission_id":"a","status":"started","text":"First","steering":true}"""
        gateway.handler = { method, _ -> when (method) {
            "session.resume" -> """{"session_id":"K","stored_session_id":"K","running":true,"pending":[$started]}"""
            "session.events.since" -> """{"events":[
                {"type":"message.start","session_id":"K","seq":1,"payload":{"turn_id":"T"}},
                {"type":"session.info","seq":2,"payload":{"running":true,"pending":[{"admission_id":"a","status":"queued","text":"First"}]}},
                {"type":"session.info","seq":3,"payload":{"running":true,"pending":[$started]}}
            ]}"""
            else -> "{}"
        } }
        val chat = connection("K")
        connected(chat) {
            val live = chat.await("resumed") { it.link == Link.Ready }.live
            assertTrue(live.running)
            assertTrue(live.queueByKey.isEmpty())
            assertEquals("First", live.resumedInputs.single().text)
            assertEquals(UserTag.Steered, live.resumedInputs.single().tag)
            assertTrue(live.items.none { it is UserItem })
        }
    }

    @Test
    fun authorityReconnectReplaysTheOpenReplyOnceAndRestoresQueuedAdmissions() {
        gateway.readyPayload = """{"session_authority":true}"""
        gateway.handler = { method, _ -> when (method) {
            "session.resume" -> """{"session_id":"K","stored_session_id":"K","execution_generation":4,"running":true,"replay_epoch":"E2","pending":[{"text":"next","status":"queued"}]}"""
            "session.events.since" -> """{"events":[{"type":"message.start","session_id":"K","seq":4,"payload":{"turn_id":"T"}},{"type":"message.delta","session_id":"K","seq":5,"payload":{"text":"One","turn_id":"T","segment":0,"offset":0}}]}"""
            else -> "{}"
        } }
        val chat = connection("K")
        connected(chat) {
            chat.await("first snapshot") { it.link == Link.Ready }
            gateway.drop()
            chat.await("disconnected") { it.link is Link.Offline }
            chat.await("resumed") { it.link == Link.Ready }
            gateway.event("message.delta", "K", """{"text":"One","turn_id":"T","segment":0,"offset":0}""", seq = 5)
            gateway.event("message.delta", "K", """{"text":" two","turn_id":"T","segment":0,"offset":3}""", seq = 6)
            val state = chat.await("tail") { it.live.items.filterIsInstance<AssistantItem>().any { item -> item.text.endsWith("two") } }
            assertEquals("One two", state.live.items.filterIsInstance<AssistantItem>().single().text)
            assertEquals("next", state.live.items.filterIsInstance<UserItem>().single().text)
            assertEquals(listOf("E2", "E2"), gateway.calls("session.events.since").map { it.string("replay_epoch") })
        }
    }

    @Test
    fun authorityModelConfirmationAndBranchUseTheSelectedModelAndStoredRow() {
        gateway.readyPayload = """{"session_authority":true}"""
        gateway.handler = { method, params -> when (method) {
            "session.resume" -> """{"session_id":"K","stored_session_id":"K","revision":7,"execution_generation":2,"authority_epoch":1}"""
            "session.mutate" -> when (params.string("operation")) {
                "branch" -> """{"branched_session_id":"B"}"""
                "model" -> if ("confirm" in params.getValue("payload").toString()) """{"deferred":true}""" else """{"confirm_required":true,"confirm":"model-token"}"""
                else -> """{"summary":{"noop":true}}"""
            }
            else -> "{}"
        } }
        val chat = connection("K")
        connected(chat) {
            chat.await("connected") { it.link == Link.Ready }
            assertTrue(chat.setModel("local", "large").confirmRequired)
            val applied = chat.setModel("local", "large", true)
            assertFalse(applied.confirmRequired)
            assertTrue(applied.deferred)
            assertTrue(chat.compress("focus") is CompressOutcome.NothingToDo)
            assertEquals("B", chat.branch(listOf("assistant" to "chosen reply"), throughRow = 42))
            val mutations = gateway.calls("session.mutate")
            assertEquals(listOf("model", "model", "compress", "branch"), mutations.map { it.string("operation") })
            assertEquals("""{"provider":"local","model":"large","confirm":"model-token"}""", mutations[1]["payload"].toString())
            assertEquals("""{"focus":"focus"}""", mutations[2]["payload"].toString())
            assertEquals("""{"through_message_id":42}""", mutations[3]["payload"].toString())
            assertTrue(mutations.all { it["expected_revision"].toString() == "7" && it["expected_generation"].toString() == "2" })
        }
    }

    @Test
    fun authorityReasoningFallsBackToASessionMutationWhenConfigSetIsUnsupported() {
        gateway.readyPayload = """{"session_authority":true}"""
        gateway.handler = { method, _ -> when (method) {
            "session.resume" -> """{"session_id":"K","stored_session_id":"K","revision":7,"execution_generation":2,"authority_epoch":1}"""
            "config.set" -> throw FakeRpcError(-32602, "invalid_params")
            else -> "{}"
        } }
        val chat = connection("K")
        connected(chat) {
            chat.await("connected") { it.link == Link.Ready }
            chat.setReasoning("high")
            val mutation = gateway.calls("session.mutate").single()
            assertEquals("K", mutation.string("session_id"))
            assertEquals("reasoning", mutation.string("operation"))
            assertEquals("""{"effort":"high"}""", mutation["payload"].toString())
            assertEquals("7", mutation["expected_revision"].toString())
            assertEquals("2", mutation["expected_generation"].toString())
            assertEquals("high", chat.state.value.live.reasoningEffort)
        }
    }

    @Test
    fun profileCurrentModelUsesTheAdvertisedCustomProviderSlug() = runBlocking {
        fixture.dashboard.routes["/api/model/options"] = {
            FakeDashboard.json(200, """{"provider":"custom:local","model":"qa-model","providers":[{"slug":"local","models":["qa-model"]}]}""")
        }
        val options = SettingsApi(fixture.api) { "work" }.modelOptions()
        assertEquals("local", options.provider)
        assertEquals("custom:local", options.pickerProvider("custom:local", "another-model"))
        val withExactProvider = options.copy(providers = options.providers + ModelProvider("custom:local"))
        assertEquals("custom:local", withExactProvider.pickerProvider("custom:local", "qa-model"))
    }

    @Test
    fun profileReasoningReadsAndWritesOnlyTheBoundProfile() = runBlocking {
        val api = SettingsApi(fixture.api) { "work" }
        fixture.dashboard.routes["/api/config"] = { request ->
            when (request.method) {
                "GET" -> {
                    assertEquals("work", request.url.queryParameter("profile"))
                    FakeDashboard.json(200, """{"agent":{"reasoning_effort":false}}""")
                }
                else -> {
                    assertEquals("PUT", request.method)
                    assertEquals("true", request.url.queryParameter("preserve_language"))
                    assertEquals("""{"profile":"work","config":{"agent":{"reasoning_effort":"high"}}}""", request.body.utf8())
                    FakeDashboard.json(200, """{"ok":true}""")
                }
            }
        }
        assertEquals("none", api.defaultReasoning())
        api.setDefaultReasoning("high")
    }

    @Test
    fun profileSpeedReadsAndWritesOnlyTheBoundProfile() = runBlocking {
        val api = SettingsApi(fixture.api) { "work" }
        fixture.dashboard.routes["/api/config"] = { request ->
            when (request.method) {
                "GET" -> {
                    assertEquals("work", request.url.queryParameter("profile"))
                    FakeDashboard.json(200, """{"agent":{"service_tier":"priority"}}""")
                }
                else -> {
                    assertEquals("PUT", request.method)
                    assertEquals("true", request.url.queryParameter("preserve_language"))
                    assertEquals("""{"profile":"work","config":{"agent":{"service_tier":"normal"}}}""", request.body.utf8())
                    FakeDashboard.json(200, """{"ok":true}""")
                }
            }
        }
        assertEquals("fast", api.defaultSpeed())
        api.setDefaultSpeed("normal")
    }

    @Test
    fun replySpeedWordsMatchTheServer() {
        assertEquals("normal", replySpeedWord(null))
        assertEquals("normal", replySpeedWord(""))
        assertEquals("normal", replySpeedWord("off"))
        assertEquals("fast", replySpeedWord("priority"))
        assertEquals("ultrafast", replySpeedWord("ultra"))
        assertEquals("auto", replySpeedWord("auto"))
    }

    @Test
    fun controlsOnlyTheSelectedDelegateAndReadsItsTail() {
        gateway.handler = { method, _ -> when (method) {
            "session.resume" -> resumeIdle
            "subagent.tail" -> """{"available":true,"text":"working","truncated":true}"""
            "subagent.interrupt" -> """{"found":false}"""
            "subagent.steer" -> """{"status":"queued"}"""
            else -> "{}"
        } }
        val chat = connection("K")
        connected(chat) {
            chat.await("connected") { it.link == Link.Ready }
            assertEquals(AgentResponse(true, "working", true), chat.controlAgent("child-2", AgentAction.Tail))
            assertTrue(chat.controlAgent("child-2", AgentAction.Steer, "check docs").available)
            assertFalse(chat.controlAgent("child-2", AgentAction.Stop).available)
            for (action in AgentAction.entries) {
                val params = gateway.calls(action.method).single()
                assertEquals("S1", params.string("session_id"))
                assertEquals("child-2", params.string("subagent_id"))
            }
            assertTrue(gateway.calls("session.interrupt").isEmpty())
        }
    }

    @Test
    fun aChatThatNoLongerExistsStopsRetrying() {
        gateway.handler = { method, _ -> if (method == "session.resume") throw FakeRpcError(4007, "session not found") else "{}" }
        val chat = connection("gone")
        runBlocking {
            withTimeout(5_000) { chat.run() }
            val link = chat.state.value.link as Link.Offline
            assertTrue(link.final)
            assertEquals(4007, (link.error as RpcException).code)
            assertNull(chat.state.value.live.title)
        }
        assertEquals(1, gateway.connections.get())
    }

    @Test
    fun notificationStopReportsMissingDisconnectedAndRejectedRequests() {
        var result = """{"status":"not_interrupted","interrupted":false}"""
        gateway.handler = { method, _ -> when (method) {
            "session.resume" -> resumeIdle
            "session.interrupt" -> if (result.isEmpty()) throw FakeRpcError(4010, "stale") else result
            else -> "{}"
        } }
        val chat = connection("K")
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            assertFalse(me.zerot2.talaria.notify.stopWatchedReply(null))
            assertFalse(me.zerot2.talaria.notify.stopWatchedReply(chat))
            assertTrue(gateway.calls("session.interrupt").isEmpty())
            gateway.event("message.start", "S1", """{"turn_id":"T"}""")
            chat.await("running") { it.live.running }
            assertFalse(me.zerot2.talaria.notify.stopWatchedReply(chat))
            result = ""
            assertFalse(me.zerot2.talaria.notify.stopWatchedReply(chat))
            result = """{"status":"interrupted"}"""
            assertTrue(me.zerot2.talaria.notify.stopWatchedReply(chat))
        }
    }

    @Test
    fun stopAsksTheServerToInterrupt() {
        gateway.handler = { method, _ -> if (method == "session.resume") resumeIdle else """{"status":"interrupted"}""" }
        val chat = connection("K")
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            chat.interrupt()
        }
        assertEquals("""{"session_id":"S1"}""", gateway.calls("session.interrupt").single().toString())
    }

    @Test
    fun aReactionNamesTheStoredRowOrElseTheNewestReply() {
        gateway.handler = { method, params ->
            when (method) {
                "session.resume" -> resumeIdle
                "message.react" -> """{"row_id":${params["row_id"] ?: 41},"reactions":[{"emoji":"👍","author":"user","at":1.0}]}"""
                else -> "{}"
            }
        }
        val elsewhere = ArrayList<Triple<Long, String?, List<Reaction>>>()
        val chat = ChatConnection(
            fixture.session, newHttpClient(), "K",
            reload = { true }, reacted = { row, role, list -> elsewhere += Triple(row, role, list) }, retryDelaysMillis = listOf(20),
        )
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            val stored = chat.react(12, null, "👍")
            assertEquals(12L to listOf(Reaction("👍")), stored.rowId to stored.reactions)
            val newest = chat.react(null, "assistant", null)
            assertEquals("the server says which row the newest reply was", 41L, newest.rowId)

            // The agent, or another device, reacted: passed on, and nothing on screen changes by itself.
            gateway.event("message.reaction", "S1", """{"row_id":12,"role":"assistant","reactions":[{"emoji":"🎉","author":"agent"}]}""")
            withTimeout(5_000) { while (elsewhere.isEmpty()) delay(10) }
            assertEquals(Triple(12L, "assistant", listOf(Reaction("🎉", "agent"))), elsewhere.single())
            assertTrue(chat.state.value.live.items.isEmpty())
        }
        assertEquals(
            listOf("""{"session_id":"S1","row_id":12,"emoji":"👍"}""", """{"session_id":"S1","newest_role":"assistant","emoji":null}"""),
            gateway.calls("message.react").map { it.toString() },
        )
    }

    @Test
    fun aBranchIsMadeOnAConnectionOfItsOwnAndLeavesThisChatAttached() {
        gateway.handler = { method, params ->
            when (method) {
                "session.resume" -> resumeIdle
                "session.create" -> """{"session_id":"S2","stored_session_id":"K2","info":{}}"""
                "prompt.submit" -> {
                    assertEquals("the old chat still talks to its own session", "S1", params.string("session_id"))
                    """{"status":"streaming"}"""
                }
                else -> "{}"
            }
        }
        val chat = connection("K")
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            assertEquals("K2", chat.branch(listOf("user" to "first", "assistant" to "First answer.")))
            assertEquals(2, gateway.connections.get())
            assertEquals("K", chat.storedId)
            chat.send("still here")
        }
        val create = gateway.calls("session.create").single()
        assertEquals("K", create.string("parent_session_id"))
        assertEquals("""[{"role":"user","content":"first"},{"role":"assistant","content":"First answer."}]""", create["messages"].toString())
        assertTrue("a repeat must not make a second branch", !create.string("idempotency_key").isNullOrEmpty())
        assertEquals(1, gateway.calls("prompt.submit").size)
    }

    @Test
    fun aServerThatDoesNotKnowTheClientKindGetsAChatWithoutIt() {
        gateway.handler = { method, params ->
            when (method) {
                "session.create" ->
                    if (params["source"] != null) throw FakeRpcError(4000, "invalid params for session.create: source: Extra inputs are not permitted")
                    else """{"session_id":"S1","stored_session_id":"K1"}"""
                "prompt.submit" -> """{"status":"streaming"}"""
                else -> "{}"
            }
        }
        val chat = connection(null)
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            chat.send("hello")
            assertEquals("K1", chat.storedId)
        }
        val creates = gateway.calls("session.create")
        assertEquals(listOf("desktop", null), creates.map { it.string("source") })
        assertEquals("one chat, asked for twice", 1, creates.map { it.string("idempotency_key") }.distinct().size)
    }

    @Test
    fun aTranscriptThatStoppedInsideATurnIsReadAgainWhenTheSessionIsIdleByTheFirstAttach() {
        gateway.handler = { method, _ -> if (method == "session.resume") resumeIdle else "{}" }
        // The caller read it while the reply was being written; the reply ended before the chat was attached to.
        val chat = ChatConnection(
            fixture.session, newHttpClient(), "K", reload = { reloads += it; true }, retryDelaysMillis = listOf(20),
            cutShort = { true },
        )
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            assertEquals("read once more, for the end of the reply", listOf("K"), reloads)
        }
    }

    @Test
    fun aTranscriptThatEndsWithAFinishedReplyIsNotReadAgainOnTheFirstAttach() {
        gateway.handler = { method, _ -> if (method == "session.resume") resumeIdle else "{}" }
        var asked = 0
        val chat = ChatConnection(
            fixture.session, newHttpClient(), "K", reload = { reloads += it; true }, retryDelaysMillis = listOf(20),
            cutShort = { asked++; false },
        )
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            assertEquals(1, asked)
            assertTrue("what the caller read is whole: no second request", reloads.isEmpty())

            gateway.drop()
            chat.await("the drop is noticed") { it.link is Link.Offline }
            chat.await("ready again") { it.link == Link.Ready }
            assertEquals("every later attach reads it anyway, without asking", 1, asked)
            assertEquals(listOf("K"), reloads)
        }
    }

    @Test
    fun aMessageWhoseAnswerWasLostIsNamedToTheCallerUntilItIsSettled() {
        dropsTheFirstAnswer(resumeIdle)
        val told = ArrayList<UnconfirmedSend?>()
        val chat = ChatConnection(
            fixture.session, newHttpClient(), "K", reload = { reloads += it; true }, retryDelaysMillis = listOf(20),
            newestRow = { 7 }, awaiting = { told += it },
        )
        connected(chat) {
            chat.await("ready") { it.link == Link.Ready }
            try {
                chat.send("hello")
                fail("Expected the lost answer to be reported")
            } catch (_: me.zerot2.talaria.auth.HermesException) {
            }
            assertEquals("named, then settled", 2, told.size)
            val sent = told[0]!!
            assertEquals(listOf("hello", "hello", "K", 7L), listOf(sent.text, sent.prompt, sent.chat, sent.after))
            assertNull(told[1])

            // Kept by the caller and settled in a later run of the app: the words go under the id they left with.
            gateway.readyPayload = """{"session_authority":true}"""
            chat.sendAgainAs("again", "kept-id")
            gateway.drop()
            chat.await("the drop is noticed") { it.link is Link.Offline }
            chat.await("ready again") { it.link == Link.Ready }
            chat.send("again")
            assertEquals("kept-id", gateway.calls("prompt.submit").last().string("submission_id"))
            assertEquals("an answered send is not named", 2, told.size)
        }
    }
}
