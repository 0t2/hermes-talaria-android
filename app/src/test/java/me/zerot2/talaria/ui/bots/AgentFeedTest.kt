package me.zerot2.talaria.ui.bots

import me.zerot2.talaria.bots.Bot
import me.zerot2.talaria.bots.BotChat
import me.zerot2.talaria.chat.ChatActivity
import me.zerot2.talaria.chat.SessionRow
import me.zerot2.talaria.ui.chats.ChatFilter
import org.junit.Assert.*
import org.junit.Test

class AgentFeedTest {
    private val alice = Bot("alice", "Alice", chat = BotChat("fixed"))
    private val first = SessionRow("a", title = "Design", lastActive = 5.0, unread = true)

    @Test fun hidesCanonicalAndArchivedRowsWithoutHidingOtherAgentsTopics() {
        val rows = listOf(first, first, SessionRow("fixed"), SessionRow("old", title = "Bot Chat"),
            SessionRow("b", archived = true), SessionRow("new", startedAt = 8.0))
        assertEquals(listOf("new", "a"), topicRows(alice, rows).map { it.id })
        assertTrue(topicRows(Bot("bob", "Bob"), rows).any { it.id == "fixed" })
    }

    @Test fun filtersCombineWithProfileAndTopicSearch() {
        val row = Topic(alice, first, ChatActivity.Waiting)
        assertTrue(row.matches(ChatFilter.NeedsYou, "design"))
        assertTrue(row.matches(ChatFilter.Unread, "ALICE"))
        assertFalse(row.matches(ChatFilter.Running, ""))
        assertFalse(row.matches(null, "Other"))
        assertFalse(row.copy(activity = null).matches(ChatFilter.NeedsYou, ""))
        assertTrue(row.copy(activity = ChatActivity.NeedsApproval).matches(ChatFilter.NeedsYou, ""))
    }
}
