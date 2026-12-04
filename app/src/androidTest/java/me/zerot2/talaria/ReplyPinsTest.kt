package me.zerot2.talaria

import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import me.zerot2.talaria.ui.transcript.ReplyPin
import me.zerot2.talaria.ui.transcript.ReplyPins
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReplyPinsTest {
    @Test fun keepsWholeRepliesAndExcerptsInTheirOwnConversation() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val dashboard = UUID.randomUUID().toString()
        val whole = ReplyPin("m2", "A reply with an excerpt.")
        val excerpt = ReplyPin("m2", "an excerpt", excerpt = true)
        instrumentation.runOnMainSync {
            val original = ReplyPins(context, dashboard, "alice", "main", "chat")
            val reader = ReplyPins(context, dashboard, "alice", "main", "chat")
            val unwatch = reader.watch()
            try {
                original.add(whole)
                original.add(excerpt)
                original.add(excerpt)
                assertEquals(listOf(excerpt, whole), reader.entries)
                assertEquals(reader.entries, ReplyPins(context, dashboard, "alice", "main", "chat").entries)
                assertTrue(ReplyPins(context, "another", "alice", "main", "chat").entries.isEmpty())
                assertTrue(ReplyPins(context, dashboard, "bob", "main", "chat").entries.isEmpty())
                assertTrue(ReplyPins(context, dashboard, "alice", "elsewhere", "chat").entries.isEmpty())
                assertTrue(ReplyPins(context, dashboard, "alice", "main", "other").entries.isEmpty())
                reader.remove(excerpt)
                assertEquals(listOf(whole), ReplyPins(context, dashboard, "alice", "main", "chat").entries)
            } finally {
                unwatch()
                original.remove(excerpt)
                original.remove(whole)
            }
        }
    }

    @Test fun groupsExistingPinsAcrossChatsButNeverAcrossAccounts() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val dashboard = UUID.randomUUID().toString()
        val pin = ReplyPin("m2", "Same message ID across different conversations.")
        instrumentation.runOnMainSync {
            val overview = ReplyPins(context, dashboard, "alice")
            val legacy = ReplyPins(context, dashboard, "alice", "main", "old")
            val named = ReplyPins(context, dashboard, "alice", "notes", "new")
            val other = ReplyPins(context, dashboard, "bob", "notes", "new")
            val unwatch = overview.watch()
            try {
                legacy.add(pin)
                named.add(pin, "Notebook")
                other.add(pin, "Other user's notebook")
                assertEquals(listOf("old", "new"), overview.conversations.map { it.chat })
                assertEquals(listOf("", "Notebook"), overview.conversations.map { it.title })
                overview.remove("notes", "new", pin)
                assertEquals(listOf("old"), overview.conversations.map { it.chat })
                assertEquals(listOf(pin), other.entries)
            } finally {
                unwatch()
                legacy.remove(pin)
                named.remove(pin)
                other.remove(pin)
            }
        }
    }

    @Test fun promotingAPendingPinPreservesTheExcerptAndNeverRestoresADeletedPin() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val dashboard = UUID.randomUUID().toString()
        instrumentation.runOnMainSync {
            val pins = ReplyPins(instrumentation.targetContext, dashboard, "alice", "main", "chat")
            val interim = ReplyPin("live1", "Selected text", excerpt = true)
            val stored = interim.copy(message = "m10c0")
            pins.add(interim, "Notebook")
            assertTrue(pins.associate(interim, stored.message))
            assertEquals(listOf(stored), pins.entries)
            assertEquals("Notebook", pins.conversations.single().title)
            pins.remove(stored)
            assertFalse(pins.associate(interim, stored.message))
            assertTrue(pins.entries.isEmpty())
        }
    }
}
