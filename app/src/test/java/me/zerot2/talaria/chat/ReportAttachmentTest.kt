package me.zerot2.talaria.chat

import kotlinx.coroutines.runBlocking
import me.zerot2.talaria.auth.FakeDashboard
import me.zerot2.talaria.auth.SignedInFixture
import mockwebserver3.MockResponse
import org.junit.Assert.*
import org.junit.Test

class ReportAttachmentTest {
    @Test fun aPreviewCanAskForChangesButOpeningTheOriginalAlwaysGetsTheWholeFile() = runBlocking {
        val fixture = SignedInFixture()
        fixture.dashboard.use { server ->
            val route = "/api/fs/read-data-url"
            val media = MediaApi(fixture.api) { "work" }
            val tag = "\"v1\""
            server.routes[route] = { request ->
                if (request.headers["If-None-Match"] == tag) MockResponse.Builder().code(304).build()
                else MockResponse.Builder().addHeader("ETag", tag)
                    .body("""{"dataUrl":"data:image/png;base64,AQ=="}""").build()
            }
            val first = media.read("plot.png", "chat")
            assertEquals(tag, first.tag)
            assertNull(media.readIfChanged("plot.png", "chat", first.tag))
            assertArrayEquals(byteArrayOf(1), media.read("plot.png", "chat").bytes)
            // A server without validators can still return a changed picture in full.
            server.routes[route] = { FakeDashboard.json(200, """{"dataUrl":"data:image/png;base64,Ag=="}""") }
            val changed = requireNotNull(media.readIfChanged("plot.png", "chat", first.tag))
            assertNull(changed.tag)
            assertArrayEquals(byteArrayOf(2), changed.bytes)
            val calls = server.seen.filter { it.path == route }
            assertEquals(listOf(null, tag, null, tag), calls.map { it.headers["If-None-Match"] })
            assertTrue(calls.all { it.url.queryParameter("session_id") == "chat" && it.url.queryParameter("profile") == "work" })
        }
    }

    @Test fun onlyStandaloneDeliverablesOutsideLiteralBlocksBecomeFiles() {
        val literal = listOf("~~~~text", "@file:/code", "~~~", "@image:/still-code", "~~~~",
            "$$", "@file:/math", "$$", "\\[", "@file:/math2", "\\]", "> @file:/quote",
            "See @file:/inline", "@file:\"a b\" @image:c").joinToString("\n")
        val text = "$literal\n- @file:\"dir/a b.md\"\n2. @image:~/chart.png\nMEDIA:/old/note.txt"
        assertEquals(listOf("dir/a b.md", "~/chart.png", "/old/note.txt"), reportParts(text).mapNotNull { it.path })
        assertEquals("$literal\na b.md\nchart.png\nnote.txt", reportPreview(text))
    }

    @Test fun sameChatAndRelativeImageStayOnTheOriginatingDashboardAndProfile() = runBlocking {
        val first = SignedInFixture()
        val second = SignedInFixture()
        try {
            for ((owner, profile) in listOf(first to "research", second to "work")) {
                owner.dashboard.routes["/api/fs/read-data-url"] = { req ->
                    assertEquals("same-chat", req.url.queryParameter("session_id"))
                    assertEquals(profile, req.url.queryParameter("profile"))
                    assertEquals("plot.png", req.url.queryParameter("path"))
                    FakeDashboard.json(200, """{"dataUrl":"data:image/png;base64,AQ=="}""")
                }
                MediaApi(owner.api) { profile }.read("plot.png", "same-chat")
            }
            assertEquals(1, first.dashboard.count("/api/fs/read-data-url"))
            assertEquals(1, second.dashboard.count("/api/fs/read-data-url"))
        } finally { first.dashboard.close(); second.dashboard.close() }
    }
}
