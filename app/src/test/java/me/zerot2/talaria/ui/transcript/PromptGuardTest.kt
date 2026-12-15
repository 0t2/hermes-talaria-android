package me.zerot2.talaria.ui.transcript

import me.zerot2.talaria.chat.ClarifyRequest
import me.zerot2.talaria.chat.Link
import org.junit.Assert.*
import org.junit.Test

class PromptGuardTest {
    @Test fun aPendingPromptRequiresConfirmationForThatSpecificRequest() {
        val running = TranscriptState(running = true, link = Link.Ready)
        val ask = running.copy(pending = listOf(ClarifyRequest("one", emptyList())))
        assertTrue(ask.composerPaused)
        assertFalse(ask.canStop())
        assertFalse(ask.canStop("two"))
        assertTrue(ask.canStop("one"))
        assertFalse(ask.copy(link = Link.Connecting).canStop("one"))
        val settling = running.copy(answerSettling = true)
        assertTrue(settling.composerPaused)
        assertFalse(settling.canStop())
        assertFalse(running.canStop("one"))
        assertTrue(running.canStop())
        assertFalse(running.copy(compressing = true).canStop())
        assertFalse(running.copy(running = false).canStop())
    }

    @Test fun growingBelowTheViewportDoesNotCountAsScrollingUp() {
        val bottom = ReadingAnchor(4, 240, 6, atBottom = true, moving = false)
        val growing = bottom.copy(atBottom = false)
        assertFalse(growing.leftBottom(bottom))
        assertFalse(growing.copy(count = 7).leftBottom(bottom))
        assertFalse(growing.copy(count = 5, index = 3).leftBottom(bottom))
        assertTrue(growing.copy(offset = 239).leftBottom(bottom))
        assertTrue(growing.copy(index = 3).leftBottom(bottom))
        assertTrue(growing.copy(moving = true).leftBottom(null))
        assertFalse(bottom.copy(moving = true).leftBottom(growing))
    }

    @Test fun onlyASeparateTrailingMarkerBecomesABadge() {
        assertEquals("Blue", choiceLabel("Blue (Recommended)"))
        assertEquals("藍色", choiceLabel("藍色（推薦）"))
        assertEquals("(Recommended)", choiceLabel("(Recommended)"))
        assertEquals("A (recommended) or B", choiceLabel("A (recommended) or B"))
    }
}
