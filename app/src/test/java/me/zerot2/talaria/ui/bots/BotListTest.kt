package me.zerot2.talaria.ui.bots

import me.zerot2.talaria.bots.Bot
import me.zerot2.talaria.bots.BotChat
import me.zerot2.talaria.chat.ActiveChatSession
import me.zerot2.talaria.chat.ChatActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BotListTest {
    private val now = 1_800_000_000.0
    private fun bot(profile: String, daysAgo: Double? = null, pinned: Boolean = false, description: String = "") = Bot(
        profile, profile.replaceFirstChar { it.uppercase() }, description, pinned = pinned,
        chat = daysAgo?.let { BotChat("chat-$profile", "hi", now - it * 86_400, 3) },
    )

    @Test fun pinnedThenRecentThenTheOthers() {
        val bots = listOf(bot("a", 1.0), bot("b", 40.0, pinned = true), bot("c", 45.0), bot("d"))
        val sections = botSections(bots, now)
        assertEquals(listOf(BotSection.Pinned, BotSection.Recent, BotSection.Others), sections.map { it.first })
        assertEquals(listOf("b"), sections[0].second.map { it.profile })
        assertEquals(listOf("a"), sections[1].second.map { it.profile })
        assertEquals(listOf("c", "d"), sections[2].second.map { it.profile })
    }

    @Test fun anEmptySectionIsLeftOut() {
        assertEquals(listOf(BotSection.Recent), botSections(listOf(bot("a", 2.0)), now).map { it.first })
    }

    @Test fun searchFindsNameProfileOrDescriptionWhateverTheCase() {
        val bots = listOf(bot("writer", 1.0, description = "Drafts LETTERS"), bot("coder", 1.0))
        assertEquals(listOf("writer"), botSections(bots, now, "letters").flatMap { it.second }.map { it.profile })
        assertEquals(listOf("coder"), botSections(bots, now, " Cod ").flatMap { it.second }.map { it.profile })
        assertEquals(2, botSections(bots, now, "").flatMap { it.second }.size)
        assertTrue(botSections(bots, now, "nothing").isEmpty())
    }

    @Test fun aChatThatMovedOnSinceItWasSeenIsUnread() {
        val b = bot("a", 1.0)
        val last = b.chat!!.lastActive
        assertTrue(b.unread(mapOf("a" to last - 10)))
        assertFalse(b.unread(mapOf("a" to last)))
        // Never seen before: read, so that the first visit is not all bold.
        assertFalse(b.unread(emptyMap()))
        // The user had the last word.
        assertFalse(b.unread(mapOf("a" to last - 10), lastWasMine = true))
        assertFalse(bot("b").unread(mapOf("b" to 0.0)))
    }

    @Test fun activityComesFromTheBotsOwnChatOrAFreshWorker() {
        val b = bot("a", 1.0)
        assertEquals(ChatActivity.Running, b.activity(listOf(ActiveChatSession("chat-a", "streaming")), now))
        assertEquals(ChatActivity.NeedsApproval, b.activity(listOf(ActiveChatSession("chat-a", "waiting", requiresApproval = true)), now))
        // Idle and waiting for the user to write is not worth showing.
        assertNull(b.activity(listOf(ActiveChatSession("chat-a", "waiting")), now))
        assertNull(b.activity(listOf(ActiveChatSession("other", "streaming")), now))
        assertEquals(ChatActivity.Running, b.copy(workerActive = now - 30).activity(emptyList(), now))
        assertNull(b.copy(workerActive = now - 600).activity(emptyList(), now))
    }
}
