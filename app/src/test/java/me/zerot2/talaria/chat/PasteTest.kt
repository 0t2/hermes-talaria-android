package me.zerot2.talaria.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PasteTest {
    @Test
    fun aRunLongerThanTheLimitInOneChangeIsAPaste() {
        assertNull("exactly the limit is still typed text", pastedRun("", "a".repeat(PASTE_LIMIT)))
        val pasted = pastedRun("", "a".repeat(PASTE_LIMIT + 1))!!
        assertEquals(PASTE_LIMIT + 1, pasted.text.length)
        assertEquals("", pasted.rest)
        assertNull("typing one more letter into a long message is not a paste", pastedRun("b".repeat(5_000), "b".repeat(5_001)))
        assertNull(pastedRun("short", "short and a bit more"))
        assertNull("deleting is not pasting", pastedRun("c".repeat(9_000), "c".repeat(10)))
    }

    @Test
    fun aPasteInTheMiddleOfAMessageLeavesTheMessageAroundIt() {
        val log = "x".repeat(4_000)
        val pasted = pastedRun("Look at this:  thanks", "Look at this: $log thanks")!!
        assertEquals(log, pasted.text)
        assertEquals("Look at this:  thanks", pasted.rest)
        // Pasted over a selection: what was selected is gone, as in any text field.
        val over = pastedRun("keep [replace me] keep", "keep [$log] keep")!!
        assertEquals(log, over.text)
        assertEquals("keep [] keep", over.rest)
    }

    @Test
    fun pastedTextTravelsUnderANameEveryClientKnows() {
        val name = pastedFileName(atMillis = 1_795_000_000_123, random = 0x1ABCDEF)
        assertEquals("pasted_content_2026-11-18_11-06-40-123_abcdef.txt", name)
        assertTrue(isPastedName(name))
        assertTrue("with its folder, as a stored message names it", isPastedName("attachments/$name"))
        assertTrue("renamed by the server when the name was taken", isPastedName(name.replace(".txt", "-2.txt")))
        assertFalse(isPastedName("notes.txt"))
        assertFalse(isPastedName("pasted_content_notes.txt"))
    }

    @Test
    fun theViewerPagesThroughThePicturesInTheOrderTheChatShowsThem() {
        val items = listOf(
            UserItem("m1", "look", emptyList(), images = listOf("attachments/a.png", "attachments/b.jpg")),
            AssistantItem("m2", "here", "", failed = false, media = listOf("/out/chart.png", "/out/report.pdf")),
            NoticeItem("m3", "model_switch", "x"),
            UserItem("m4", "again", emptyList(), images = listOf("attachments/a.png")),
        )
        assertEquals(listOf("attachments/a.png", "attachments/b.jpg", "/out/chart.png"), pictures(items))
    }
}
