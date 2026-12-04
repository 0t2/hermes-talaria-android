package me.zerot2.talaria

import android.view.KeyEvent
import me.zerot2.talaria.integration.Shortcut
import me.zerot2.talaria.integration.shortcutFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortcutTest {
    private fun ctrl(key: Int, shift: Boolean = false) = shortcutFor(key, ctrl = true, shift = shift)

    @Test
    fun everyShortcutHasItsKeys() {
        assertEquals(Shortcut.NewChat, ctrl(KeyEvent.KEYCODE_N))
        assertEquals(Shortcut.Search, ctrl(KeyEvent.KEYCODE_F))
        assertEquals(Shortcut.Send, ctrl(KeyEvent.KEYCODE_ENTER))
        assertEquals(Shortcut.Send, ctrl(KeyEvent.KEYCODE_NUMPAD_ENTER))
        assertEquals(Shortcut.Stop, ctrl(KeyEvent.KEYCODE_PERIOD))
        assertEquals(Shortcut.Account, ctrl(KeyEvent.KEYCODE_COMMA))
        assertEquals(Shortcut.TextLarger, ctrl(KeyEvent.KEYCODE_EQUALS))
        assertEquals(Shortcut.TextSmaller, ctrl(KeyEvent.KEYCODE_MINUS))
        assertEquals(Shortcut.TextReset, ctrl(KeyEvent.KEYCODE_0))
        assertEquals(Shortcut.Help, ctrl(KeyEvent.KEYCODE_SLASH))
    }

    @Test
    fun plusAndTheQuestionMarkAreTypedWithShiftOnSomeKeyboards() {
        assertEquals(Shortcut.TextLarger, ctrl(KeyEvent.KEYCODE_EQUALS, shift = true))
        assertEquals(Shortcut.TextLarger, ctrl(KeyEvent.KEYCODE_PLUS))
        assertEquals(Shortcut.TextLarger, ctrl(KeyEvent.KEYCODE_NUMPAD_ADD))
        assertEquals(Shortcut.TextSmaller, ctrl(KeyEvent.KEYCODE_NUMPAD_SUBTRACT))
        assertEquals(Shortcut.Help, ctrl(KeyEvent.KEYCODE_SLASH, shift = true))
    }

    @Test
    fun nothingHappensWithoutCtrl() {
        // Plain Enter stays a new line, and a letter stays a letter.
        assertNull(shortcutFor(KeyEvent.KEYCODE_ENTER, ctrl = false, shift = false))
        assertNull(shortcutFor(KeyEvent.KEYCODE_ENTER, ctrl = false, shift = true))
        assertNull(shortcutFor(KeyEvent.KEYCODE_N, ctrl = false, shift = false))
        assertNull(shortcutFor(KeyEvent.KEYCODE_ESCAPE, ctrl = false, shift = false))
    }

    @Test
    fun otherCombinationsAreLeftToTheSystemAndTheTextField() {
        // Ctrl+Shift+N, Ctrl+Alt+N: somebody else's. Ctrl+C, Ctrl+V, Ctrl+A, Ctrl+Z: the text field's.
        assertNull(ctrl(KeyEvent.KEYCODE_N, shift = true))
        assertNull(shortcutFor(KeyEvent.KEYCODE_N, ctrl = true, shift = false, alt = true))
        for (key in listOf(KeyEvent.KEYCODE_C, KeyEvent.KEYCODE_V, KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_Z, KeyEvent.KEYCODE_X, KeyEvent.KEYCODE_ESCAPE)) assertNull(ctrl(key))
    }

    @Test
    fun theOnesForAChatAreToldFromTheOnesForTheApp() {
        assertTrue(listOf(Shortcut.Send, Shortcut.Stop, Shortcut.TextLarger, Shortcut.TextSmaller, Shortcut.TextReset).all { it.inChat })
        assertFalse(listOf(Shortcut.NewChat, Shortcut.Search, Shortcut.Account, Shortcut.Help).any { it.inChat })
    }
}
