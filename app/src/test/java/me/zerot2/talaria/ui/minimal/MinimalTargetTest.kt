package me.zerot2.talaria.ui.minimal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MinimalTargetTest {
    @Test
    fun aBotAndARoomComeBackAsTheyWereSaved() {
        for (target in listOf(MinimalTarget.Bot("alice"), MinimalTarget.Room("ab69", "Ops | night"), MinimalTarget.Room("r1", ""))) {
            assertEquals(target, MinimalTarget.decode(target.encode()))
        }
    }

    @Test
    fun nothingUsableIsNoTarget() {
        for (value in listOf(null, "", "bot:", "room:", "room:|name", "chat:x")) {
            assertNull(value, MinimalTarget.decode(value))
        }
    }
}
