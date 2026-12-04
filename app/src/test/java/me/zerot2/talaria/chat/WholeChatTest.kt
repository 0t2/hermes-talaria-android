package me.zerot2.talaria.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WholeChatTest {
    private val words = ExportWords(you = "You", assistant = "Hermes", untitled = "New chat", attachment = "Attachment", tool = "Tool", partial = "The beginning is missing.")

    private val items = listOf(
        UserItem("m1", "Where is the Report?", attachments = listOf("notes.pdf")),
        AssistantItem("m2", "", reasoning = "the report is mentioned in my thinking", failed = false),
        ToolItem("m2c1", "terminal", label = "", summary = "ls reports\nsecond line", arguments = """{"command":"ls reports"}""", result = "report.md"),
        ToolItem("m2c2", "mcp_drive_search", label = "Drive: search", summary = "", arguments = "{}", result = null),
        AssistantItem("m3", "The **report** is in `reports/`.", reasoning = "", failed = false, media = listOf("/work/out/chart.png")),
        NoticeItem("m4", "model_switch", "report-model"),
        UserItem("m5", "Thanks", attachments = emptyList()),
    )

    @Test
    fun findLooksThroughWhatWasSaidAndNothingElse() {
        assertEquals("both sides, whatever the letter case, oldest first", listOf("m1", "m3"), findInChat(items, "REPORT"))
        assertEquals("spaces around what was typed are not part of it", listOf("m5"), findInChat(items, "  thanks "))
        assertEquals("not tool results, thinking or notices", emptyList<String>(), findInChat(items, "report.md"))
        assertEquals(emptyList<String>(), findInChat(items, "report-model"))
        assertEquals("nothing typed finds nothing", emptyList<String>(), findInChat(items, "  "))
        assertEquals(listOf("m3"), findInChat(items, "`reports/`"))
    }

    @Test
    fun theChatReadsAsADocument() {
        val expected = """
            # Looking for a file

            ## You

            Where is the Report?

            - Attachment: notes.pdf

            - Tool: `terminal` — ls reports
            - Tool: `Drive: search`

            ## Hermes

            The **report** is in `reports/`.

            - Attachment: chart.png

            ## You

            Thanks

        """.trimIndent()
        assertEquals(expected, chatAsMarkdown("Looking for a file", items, words))
    }

    @Test
    fun aChatWithoutATitleOrABeginningSaysSo() {
        val text = chatAsMarkdown("  ", listOf(UserItem("m9", "hi", attachments = emptyList())), words, partial = true)
        assertEquals("# New chat\n\n_The beginning is missing._\n\n## You\n\nhi\n", text)
        assertTrue("a title is one line", chatAsMarkdown("two\nlines", emptyList(), words).startsWith("# two lines\n"))
    }

    @Test
    fun theFileNameIsOneAnyAppCanTake() {
        assertEquals("Fix the build (v2).md", exportFileName("Fix the build (v2)", "Chat"))
        assertEquals("a b c d.md", exportFileName("a/b\\c:d?", "Chat"))
        assertEquals("整理 報告.md", exportFileName("整理：報告", "Chat"))
        assertEquals("Chat.md", exportFileName(" /// ", "Chat"))
        assertEquals("hidden.md", exportFileName("..hidden..", "Chat"))
        assertEquals(63, exportFileName("x".repeat(200), "Chat").length)
    }
}
