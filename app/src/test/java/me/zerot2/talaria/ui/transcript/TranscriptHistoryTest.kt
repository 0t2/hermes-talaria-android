package me.zerot2.talaria.ui.transcript

import kotlinx.coroutines.runBlocking
import me.zerot2.talaria.auth.FakeDashboard.Companion.json
import me.zerot2.talaria.auth.SignedInFixture
import me.zerot2.talaria.cache.DiskCache
import me.zerot2.talaria.chat.ChatApi
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TranscriptHistoryTest {
    @get:Rule val files = TemporaryFolder()
    private val fixture = SignedInFixture()
    private val server = fixture.dashboard
    private val api = ChatApi(fixture.api) { "alice" }
    private val messages = "/api/sessions/K/messages"
    private val page = ChatApi.MESSAGE_PAGE_SIZE

    @After fun close() = server.close()

    private fun answer(ids: IntRange, id: String = "K") = json(200, """{"session_id":"$id","messages":[${ids.joinToString(",") {
        """{"id":$it,"role":"user","content":"Message $it"}"""
    }}]}""")

    @Test fun storedPreviewSurvivesReopeningWithoutAnEventAndIsIsolatedByProfile() = runBlocking {
        val cache = DiskCache(files.newFolder())
        fun open(profile: String) = TranscriptHistory(api, "K", cache, fixture.session.dataScope(profile)) { "K" }
        server.api[messages] = { json(200, """{"session_id":"K","messages":[{"id":3,"role":"assistant",
            "tool_calls":[{"function":{"name":"desktop_preview","arguments":{"action":"open","url":"report.html"}}}]}]}""") }
        val chat = open("alice")
        chat.readOlder(1, null)
        assertEquals("report.html", chat.preview?.offer()?.file)
        val again = open("alice")
        assertTrue(again.restore())
        assertTrue(again.preview?.offer()?.replayed == true)
        assertFalse(open("bob").restore())
        server.api[messages] = { answer(1..2) }
        again.reloadNewest("K")
        assertNull(again.preview)
    }

    @Test fun missingAPageDuringAReconnectReplacesTheGapAndPagesFromTheNewSegment() = runBlocking {
        val cache = DiskCache(files.newFolder())
        fun history(id: String, profile: String = "alice") =
            TranscriptHistory(api, id, cache, fixture.session.dataScope(profile)) { "tip" }
        val chat = history("K")
        server.api[messages] = { answer(1..2) }
        assertTrue(chat.readOlder(1, null).updated)
        assertFalse(chat.hasOlder)
        server.api[messages] = { answer(301..300 + page, "tip") }
        chat.reloadNewest("K")
        assertTrue(chat.hasOlder)
        assertEquals(301L, chat.oldestRow)
        assertFalse(1L in chat)
        server.api["/api/sessions/tip/messages"] = { answer(300..301, "tip") }
        assertTrue(chat.readOlder(1, null).updated)
        assertEquals(page.toString(), server.seen.last().url.queryParameter("offset"))
        assertEquals(page + 1, chat.size)
        assertFalse(chat.hasOlder)
        for (id in listOf("K", "tip")) {
            val preview = history(id)
            assertTrue(preview.restore())
            assertEquals(chat.items.drop(1), preview.items)
            assertFalse(history(id, "bob").restore())
        }
    }

    @Test fun aLaterFailedPagePublishesTheRowsReadAndResumesAtTheirOffset() = runBlocking {
        val chat = TranscriptHistory(api, "K", null, "") { "K" }
        server.api[messages] = { url ->
            if (url.queryParameter("offset") == "0") answer(2..page + 1) else json(503, "{}")
        }
        val partial = chat.readOlder(3) { true }
        assertTrue(partial.updated)
        assertNotNull(partial.error)
        assertEquals(page, chat.items.size)
        server.api[messages] = { answer(1..1) }
        assertNull(chat.readOlder(3) { true }.error)
        assertEquals(page + 1, chat.items.size)
        assertEquals(listOf("0", "$page", "$page"),
            server.seen.filter { it.path == messages }.map { it.url.queryParameter("offset") })
    }

    @Test fun olderPagesMovePastNewToolRowsEvenAfterAWholePageArrives() = runBlocking {
        for (added in listOf(30, page, page + 5, 2 * page)) {
            val chat = TranscriptHistory(api, "K", null, "") { "K" }
            var total = 3 * page
            val offsets = mutableListOf<Int>()
            server.api[messages] = { url ->
                val offset = url.queryParameter("offset")!!.toInt()
                offsets.add(offset)
                val end = total - offset
                answer(maxOf(1, end - page + 1)..end)
            }
            chat.readOlder(1, null)
            total += added
            chat.readOlder(1, null)
            assertTrue("expected an earlier row after $added new rows", chat.oldestRow!! <= 2 * page)
            chat.readOlder(10) { true }
            assertFalse(chat.hasOlder)
            assertEquals(1L, chat.oldestRow)
            assertEquals(3 * page, chat.size)
            assertEquals(offsets.distinct(), offsets)
        }
    }

    @Test fun aServerIgnoringOffsetsCannotLoopForever() = runBlocking {
        val chat = TranscriptHistory(api, "K", null, "") { "K" }
        server.api[messages] = { answer(1..page) }
        chat.readOlder(1, null)
        chat.readOlder(1, null)
        assertFalse(chat.hasOlder)
        assertEquals(page, chat.size)
        assertEquals(3, server.seen.count { it.path == messages })
    }
}
