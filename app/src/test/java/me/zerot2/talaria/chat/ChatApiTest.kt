package me.zerot2.talaria.chat

import java.util.Base64
import kotlinx.coroutines.runBlocking
import me.zerot2.talaria.auth.FakeDashboard
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.SignedInFixture
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ChatApiTest {
    private val fixture = SignedInFixture()
    private val dashboard = fixture.dashboard
    private val chats = ChatApi(fixture.api)

    @After
    fun tearDown() = dashboard.close()

    @Test
    fun listsChatsWithTheFiltersForAChatList() = runBlocking {
        dashboard.api["/api/sessions"] = {
            FakeDashboard.json(
                200,
                """{"sessions":[
                  {"id":"a","source":"tui","title":"Reply with pong","preview":"Reply with exactly: pong","last_active":1795941629.59,"started_at":1795941614.83,"message_count":6,"unread":false,"pinned":true,"hidden":0,"cwd":null},
                  {"id":"b","source":"telegram","title":null,"preview":"hi","last_active":null,"started_at":1.5,"unread":1,"pinned":0}
                ],"total":2,"limit":100,"offset":0,"storage":{}}""",
            )
        }
        val page = chats.sessions(offset = 200)

        assertEquals(2, page.total)
        assertEquals(SessionRow("a", "tui", "Reply with pong", "Reply with exactly: pong", 1795941629.59, 1795941614.83, 6, unread = false, pinned = true), page.sessions[0])
        // A title-less chat, and flags sent as 1/0 as some routes do.
        assertEquals(SessionRow("b", "telegram", null, "hi", null, 1.5, 0, unread = true, pinned = false), page.sessions[1])

        val url = dashboard.seen.single().url
        assertEquals(
            mapOf(
                "limit" to "100", "offset" to "200", "min_messages" to "1", "archived" to "exclude",
                "order" to "recent", "exclude_sources" to "cron,kanban,oneshot,tool",
            ),
            url.queryParameterNames.associateWith { url.queryParameter(it) },
        )
    }

    @Test
    fun anUnchangedChatListIsAnsweredWithA304AndThePageReadBeforeIsUsed() = runBlocking {
        val tag = "\"abc123\""
        var body = """{"sessions":[{"id":"a","source":"tui","title":"First","started_at":1.0}],"total":1,"storage":{}}"""
        dashboard.routes["/api/sessions"] = { asked ->
            if (asked.headers["If-None-Match"] == tag) {
                mockwebserver3.MockResponse.Builder().code(304).addHeader("ETag", tag).build()
            } else {
                mockwebserver3.MockResponse.Builder().code(200).addHeader("Content-Type", "application/json").addHeader("ETag", tag).body(body).build()
            }
        }
        val first = chats.sessions(offset = 0)
        val second = chats.sessions(offset = 0)

        assertSame("a 304 hands back the page decoded before", first, second)
        assertEquals(listOf(null, tag), dashboard.seen.map { it.headers["If-None-Match"] })

        // Another query is another page, with no tag of its own yet.
        chats.sessions(offset = 100)
        assertNull(dashboard.seen.last().headers["If-None-Match"])

        // A changed list comes with a new tag, and replaces the page kept.
        body = """{"sessions":[{"id":"b","source":"tui","title":"Second","started_at":2.0}],"total":1,"storage":{}}"""
        dashboard.routes["/api/sessions"] = { asked ->
            assertEquals(tag, asked.headers["If-None-Match"])
            mockwebserver3.MockResponse.Builder().code(200).addHeader("Content-Type", "application/json").addHeader("ETag", "\"def456\"").body(body).build()
        }
        assertEquals("b", chats.sessions(offset = 0).sessions.single().id)
    }

    @Test
    fun aChatListWithoutATagIsReadEachTimeAndSendsNoValidator() = runBlocking {
        // Hermes 0.23.6 tags nothing.
        dashboard.api["/api/sessions"] = { FakeDashboard.json(200, """{"sessions":[{"id":"a","source":"tui","started_at":1.0}],"total":1}""") }
        val first = chats.sessions(offset = 0)
        val second = chats.sessions(offset = 0)

        assertEquals(first.sessions, second.sessions)
        assertTrue(first !== second)
        assertTrue(dashboard.seen.all { it.headers["If-None-Match"] == null })
    }

    @Test fun latestListPreviewReadsOnlyAScopedTailAndSkipsToolOutput() = runBlocking {
        dashboard.api["/api/sessions/chat/messages"] = { url ->
            assertEquals("writing", url.queryParameter("profile"))
            assertEquals("12", url.queryParameter("limit"))
            assertEquals("latest", url.queryParameter("order"))
            assertEquals("false", url.queryParameter("inline_images"))
            FakeDashboard.json(200, """{"session_id":"chat","messages":[
                {"id":1,"role":"assistant","content":"Earlier reply"},
                {"id":2,"role":"user","content":"Internal context","display_content":"My latest prompt"},
                {"id":3,"role":"tool","content":"Private tool output"}]}""")
        }
        assertEquals(VisibleChatPreview("My latest prompt", true), ChatApi(fixture.api) { "writing" }.latestPreview("chat"))
    }

    @Test fun anOversizedHistoryTailIsRejectedForAPreview() = runBlocking {
        val context = "x".repeat(512 * 1024)
        dashboard.api["/api/sessions/chat/messages"] = {
            FakeDashboard.json(200, """{"session_id":"chat","messages":[{"id":1,"role":"user","content":"Read this\n@file:notes.txt\n\n--- Attached Context ---\n$context"}]}""")
        }
        val failure = runCatching { chats.latestPreview("chat") }.exceptionOrNull()
        assertTrue(failure is HermesException.NotHermes)
    }

    @Test fun aLongAttachedTextDoesNotCutOffTheStoredMessagePage() = runBlocking {
        val context = "x".repeat(5 * 1024 * 1024)
        dashboard.api["/api/sessions/chat/messages"] = { url ->
            assertEquals("false", url.queryParameter("inline_images"))
            FakeDashboard.json(200, """{"session_id":"chat","messages":[{"id":1,"role":"user","content":"Read this\n@file:notes.txt\n\n--- Attached Context ---\n$context"}]}""")
        }
        val page = chats.messages("chat", 0)
        val message = buildTranscript(page.messages).single() as UserItem
        assertEquals("Read this", message.text)
        assertEquals(listOf("notes.txt"), message.attachments)
    }

    @Test fun aLargeMediaBodyKeepsTheDecodedBytesAndRequestScope() = runBlocking {
        val bytes = ByteArray(4 * 1024 * 1024) { it.toByte() }
        val encoded = Base64.getEncoder().encodeToString(bytes)
        dashboard.api["/api/fs/read-data-url"] = { url ->
            assertEquals("writing", url.queryParameter("profile"))
            assertEquals("drawing", url.queryParameter("session_id"))
            assertEquals("chart.png", url.queryParameter("path"))
            FakeDashboard.json(200, """{"unrelated":{"nested":true},"dataUrl":"data:image/png;base64,$encoded"}""")
        }
        val file = MediaApi(fixture.api) { "writing" }.read("chart.png", "drawing")
        assertEquals("image/png", file.mime)
        assertArrayEquals(bytes, file.bytes)
    }

    @Test fun mediaReadRejectsInvalidBase64() = runBlocking {
        dashboard.api["/api/fs/read-data-url"] = {
            FakeDashboard.json(200, """{"dataUrl":"data:image/png;base64,%%%"}""")
        }
        val failed = runCatching { MediaApi(fixture.api) { null }.read("chart.png") }.exceptionOrNull()
        assertTrue(failed is HermesException.NotHermes)
    }

    @Test fun registryActivityRequiresTheStoredConversationAndLeavesIdleRowsUnmarked() {
        val active = listOf(
            ActiveChatSession("one", "waiting", 100.0),
            ActiveChatSession("one", "working", 500.0),
            ActiveChatSession("two", "idle", 200.0),
        )
        assertEquals(ChatActivity.Waiting, active.activity(SessionRow("one", startedAt = 100.1)))
        assertEquals(ChatActivity.Running, active.activity(SessionRow("one", startedAt = 500.0)))
        assertNull(active.activity(SessionRow("one", startedAt = 600.0)))
        assertNull(active.activity(SessionRow("two", startedAt = 200.0)))
    }

    @Test fun aChatReopenedLaterIsMatchedByItsOnlyLiveHandle() {
        // The legacy registry reports when the handle was opened, an hour after the chat began.
        val active = listOf(ActiveChatSession("reopened", "waiting", 7_300.0))
        assertEquals(ChatActivity.Waiting, active.activity(SessionRow("reopened", startedAt = 3_700.0)))
    }

    @Test fun waitingRowsOnlyShowApprovalWhenTheMatchingRuntimeReportsOne() = runBlocking {
        val gateway = FakeGateway().also { dashboard.gateway = it }
        gateway.handler = { method, params ->
            when (method) {
                "session.active_list" -> """{"sessions":[
                    {"session_key":"a","id":"runtime-a","status":"waiting","started_at":10},
                    {"session_key":"b","id":"runtime-b","status":"waiting","started_at":20},
                    {"session_key":"unrelated","id":"runtime-x","status":"waiting","started_at":30}]}"""
                "approval.pending" -> if (params.string("session_id") == "runtime-a")
                    """{"approvals":[{"request_id":"approval-a"}]}""" else """{"approvals":[]}"""
                else -> "{}"
            }
        }
        val rows = listOf(SessionRow("a", startedAt = 10.0), SessionRow("b", startedAt = 20.0))
        val entries = activeChats(fixture.session, me.zerot2.talaria.net.newHttpClient(), "project", rows)
        assertEquals(ChatActivity.NeedsApproval, entries.activity(rows[0]))
        assertEquals(ChatActivity.Waiting, entries.activity(rows[1]))
        assertEquals("project", gateway.calls("session.active_list").single().string("profile"))
        assertEquals(setOf("runtime-a", "runtime-b"), gateway.calls("approval.pending").mapNotNull { it.string("session_id") }.toSet())
        assertTrue(gateway.calls("session.resume").isEmpty())
        assertTrue(gateway.calls("approval.received").isEmpty())
    }

    @Test fun aGatewayScopedRegistryCanIdentifyStoredChatsWithMissingStartTimes() = runBlocking {
        val gateway = FakeGateway().also { dashboard.gateway = it }
        gateway.readyPayload = """{"session_authority":true}"""
        gateway.handler = { method, _ ->
            if (method == "session.active_list") """{"sessions":[
                {"session_key":"stored","id":"stored","status":"working"},
                {"session_key":"legacy","id":"runtime-legacy","status":"working"}]}"""
            else "{}"
        }
        val chats = listOf(SessionRow("stored"), SessionRow("legacy"))
        val entries = activeChats(fixture.session, me.zerot2.talaria.net.newHttpClient(), "project", chats)
        assertEquals(ChatActivity.Running, entries.activity(chats[0]))
        assertNull(entries.activity(chats[1]))
    }

    @Test fun historyScanRoutesReadAStableOrderAndIncludeArchivedChats() = runBlocking {
        dashboard.api["/api/sessions"] = { url ->
            assertEquals("research", url.queryParameter("profile"))
            assertEquals("include", url.queryParameter("archived"))
            assertEquals("0", url.queryParameter("min_messages"))
            assertEquals("created", url.queryParameter("order"))
            assertEquals("desktop", url.queryParameter("sources"))
            assertEquals("80", url.queryParameter("offset"))
            FakeDashboard.json(200, """{"sessions":[{"id":"old","archived":true}],"total":81}""")
        }
        dashboard.api["/api/sessions/old/messages"] = { url ->
            assertEquals("research", url.queryParameter("profile"))
            assertEquals("oldest", url.queryParameter("order"))
            assertEquals("50", url.queryParameter("offset"))
            assertEquals("true", url.queryParameter("include_compacted"))
            FakeDashboard.json(200, """{"session_id":"old","messages":[{"id":51,"role":"user","content":"old text"}]}""")
        }
        val scoped = ChatApi(fixture.api) { "research" }
        assertTrue(scoped.historySearchSessions(80, "desktop", 40).sessions.single().archived)
        assertEquals(51L, scoped.historySearchMessages("old", 50, 50).messages.single().id)
    }

    @Test fun searchJumpUsesMarkedWordsWhenHermesMatchesSeparateTerms() {
        assertEquals("project", searchJumpText("...>>>project<<< status...", "latest project"))
        assertEquals("project status", searchJumpText(">>>project<<< >>>status<<<", "project status"))
        assertEquals("new project", searchJumpText("A result without markers", "new project"))
    }

    @Test fun promptTimelineKeepsTheChatProfileAndCursorOnTheWire() = runBlocking {
        dashboard.api["/api/sessions/chat/timeline"] = { url ->
            assertEquals("project", url.queryParameter("profile"))
            assertEquals("100", url.queryParameter("limit"))
            assertEquals("12", url.queryParameter("after_row_id"))
            FakeDashboard.json(200, """{"session_id":"chat","entries":[{"row_id":15,"preview":"Check the logs","timestamp":2.5}],
                "pagination":{"has_more":true,"next_cursor":15}}""")
        }
        val api = ChatApi(fixture.api) { "project" }
        val page = checkNotNull(api.promptTimeline("chat", 12))
        assertEquals(listOf(PromptTimelineEntry(15, "Check the logs", 2.5)), page.entries)
        assertEquals(PromptTimelinePagination(true, 15), page.pagination)
    }

    @Test fun retrievesOriginalPhotoBytesByPromptAndProfileRatherThanFromThePath() = runBlocking {
        dashboard.api["/api/sessions/chat/messages/around"] = { url ->
            assertEquals("research", url.queryParameter("profile"))
            assertEquals("15", url.queryParameter("row_id"))
            assertEquals("1", url.queryParameter("limit"))
            FakeDashboard.json(200, """{"session_id":"chat","messages":[{"id":15,"role":"user","content":[
                {"type":"text","text":"Look here\n@image:/images/changed.png"},
                {"type":"image_url","image_url":{"url":"data:image/png;base64,b3JpZ2luYWw="}}]}]}""")
        }
        val api = ChatApi(fixture.api) { "research" }
        val row = checkNotNull(api.originalPrompt("chat", 15))
        val target = checkNotNull(rewindInput(kotlinx.serialization.json.JsonPrimitive("Look here\n@image:/images/changed.png\n[image]")))
        val data = checkNotNull(originalImageUrls(row, target)).single()
        assertEquals("original", java.util.Base64.getDecoder().decode(data.substringAfter(',')).decodeToString())
        org.junit.Assert.assertThrows(HistoryChanged::class.java) { originalImageUrls(row, target.copy(text = "Another prompt")) }
        assertTrue(dashboard.seen.none { it.url.encodedPath == "/api/fs/read-data-url" })
    }

    @Test fun inlineOnlyPhotoKeepsItsCountAndAStockServerCanLeaveTheRouteUnavailable() = runBlocking {
        dashboard.api["/api/sessions/chat/messages/around"] = { FakeDashboard.json(404, """{"detail":"Route unavailable"}""") }
        assertNull(chats.originalPrompt("chat", 15))
        val projected = checkNotNull(rewindInput(kotlinx.serialization.json.JsonPrimitive("Look here\n[image]")))
        assertEquals(listOf(RewindAttachment(null, "image", image = true)), projected.attachments)
        val content = kotlinx.serialization.json.Json.parseToJsonElement("""[
            {"type":"text","text":"Look here"},
            {"type":"image_url","image_url":{"url":"data:image/jpeg;base64,YQ=="}}]""")
        assertEquals(listOf("data:image/jpeg;base64,YQ=="), originalImageUrls(MessageRow(15, role = "user", content = content), projected))
    }

    @Test fun searchesOnlyTheChosenProfileAndSourcesWhenScoped() = runBlocking {
        dashboard.api["/api/sessions/search"] = { url ->
            assertEquals("notes", url.queryParameter("profile"))
            assertEquals("tui,desktop", url.queryParameter("sources"))
            assertEquals("query", url.queryParameter("q"))
            assertEquals("100", url.queryParameter("limit"))
            FakeDashboard.json(200, """{"results":[{"session_id":"A","snippet":"query hit"}]}""")
        }
        val scoped = ChatApi(fixture.api) { "notes" }
        assertEquals("A", scoped.search("query", sources = "tui,desktop", limit = 500).single().sessionId)
    }

    @Test
    fun aDamagedStoreIsNotAnEmptyList() = runBlocking {
        dashboard.api["/api/sessions"] = {
            FakeDashboard.json(200, """{"sessions":[],"total":0,"limit":100,"offset":0,"storage":{"default":"corrupt"}}""")
        }
        try {
            chats.sessions(0)
            fail("Expected ChatStoreUnavailable")
        } catch (_: ChatStoreUnavailable) {
        }
    }

    @Test
    fun aBusyStoreIsAnErrorWithTheServersReason() = runBlocking {
        dashboard.api["/api/sessions"] = {
            FakeDashboard.json(503, """{"detail":"Session store is busy (disk I/O or lock). Retry; the list was not cleared."}""")
        }
        try {
            chats.sessions(0)
            fail("Expected an error")
        } catch (e: HermesException.Server) {
            assertEquals(503, e.status)
            assertTrue(e.detail!!.startsWith("Session store is busy"))
        }
    }

    @Test
    fun readsMessagesNewestPageFirstIncludingCompactedOnes() = runBlocking {
        dashboard.api["/api/sessions/20261129_08%20fc/messages"] = {
            FakeDashboard.json(
                200,
                """{"session_id":"tip","profile":"default","messages":[{"id":7,"role":"user","content":"hi","timestamp":1.0}],
                   "pagination":{"limit":120,"offset":120,"order":"latest","returned":1}}""",
            )
        }
        val page = chats.messages("20261129_08 fc", offset = 120)

        assertEquals("tip", page.sessionId)
        assertEquals(7L, page.messages.single().id)
        val url = dashboard.seen.single().url
        assertEquals("/api/sessions/20261129_08%20fc/messages", url.encodedPath)
        assertEquals(
            mapOf("limit" to "120", "offset" to "120", "order" to "latest", "include_compacted" to "true", "inline_images" to "false"),
            url.queryParameterNames.associateWith { url.queryParameter(it) },
        )
    }

    @Test
    fun anIdCannotReachAnotherRoute() = runBlocking {
        try {
            chats.messages("x/../../auth/logout?a=", offset = 0)
            fail("Expected 404")
        } catch (e: HermesException.Server) {
            assertEquals(404, e.status)
        }
        val url = dashboard.seen.single().url
        assertEquals(listOf("api", "sessions", "x%2F..%2F..%2Fauth%2Flogout%3Fa=", "messages"), url.encodedPathSegments)
        assertNull(url.queryParameter("a"))
    }

    @Test
    fun anExpiredTokenIsRenewedWithoutTheCallerNoticing() = runBlocking {
        dashboard.api["/api/sessions"] = { FakeDashboard.json(200, """{"sessions":[],"total":0}""") }
        dashboard.rejectAccessTokens()

        assertEquals(0, chats.sessions(0).total)
        assertEquals(listOf("/api/sessions", "/auth/native/refresh", "/api/sessions"), dashboard.seen.map { it.path })
    }
}
