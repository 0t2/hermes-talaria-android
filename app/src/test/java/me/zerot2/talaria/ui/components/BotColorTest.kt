package me.zerot2.talaria.ui.components

import androidx.compose.ui.graphics.Color
import me.zerot2.talaria.bots.BOT_COLORS
import me.zerot2.talaria.bots.isAutomaticColor
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BotColorTest {
    @Test fun aChosenColourIsReadInTheFormsTalariaWebReads() {
        assertEquals(Color(0xFFDD4B4B), chosenColor("#dd4b4b"))
        assertEquals(Color(0xFFDD4B4B), chosenColor(" #DD4B4B "))
        assertEquals(Color(0xFFAABBCC), chosenColor("#abc"))
        // An alpha is dropped: an avatar is drawn opaque.
        assertEquals(Color(0xFFAABBCC), chosenColor("#abcd"))
        assertEquals(Color(0xFF112233), chosenColor("#11223380"))
        for (other in listOf("", "dd4b4b", "#12345", "#1234567", "hsl(0 68% 58%)", "red")) assertNull(other, chosenColor(other))
    }

    @Test fun aBotWithoutAChosenColourGetsTheOneMadeFromItsName() {
        assertEquals(Color(0xFF4B94DD), botColor("alice", BOT_COLORS[7]))
        assertEquals(botColor("alice", ""), botColor("alice", "hsl(210 68% 58%)"))
        assertNotEquals(botColor("alice", ""), botColor("alice", BOT_COLORS[0]))
    }

    @Test fun anyStoredColourCountsAsChosenSoThatAutomaticCanTakeItAway() {
        assertTrue(isAutomaticColor(""))
        assertTrue(isAutomaticColor("  "))
        // Hermes Desktop's own pick is drawn with the name's colour here, but it is still a choice.
        assertFalse(isAutomaticColor("hsl(210 68% 58%)"))
        assertFalse(isAutomaticColor(BOT_COLORS[3]))
    }
}
