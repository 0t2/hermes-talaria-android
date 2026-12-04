package me.zerot2.talaria.chat

import kotlinx.coroutines.runBlocking
import me.zerot2.talaria.auth.FakeDashboard
import me.zerot2.talaria.auth.SignedInFixture
import org.junit.Assert.*
import org.junit.Test

class ReportAttachmentTest {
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
