package me.zerot2.talaria.notify

import me.zerot2.talaria.bots.Bot
import me.zerot2.talaria.bots.BotChat
import me.zerot2.talaria.chat.SessionRow
import me.zerot2.talaria.management.InboxEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AttentionTest {
    private fun report(id: String, at: Double, unread: Boolean = true, running: Boolean? = false) =
        InboxEntry(sessionId = id, jobId = "job", title = "Brief $id", preview = "All quiet.", deliveredAt = at, running = running, unread = unread)

    private fun bot(profile: String, chat: String, active: Double, hidden: Boolean = false) =
        Bot(profile, profile.replaceFirstChar { it.uppercase() }, hidden = hidden, chat = BotChat(chat, "Hello", active, 2))

    @Test
    fun requestsComeFirstThenReportsThenRepliesEachNewestFirst() {
        val chats = listOf(
            SessionRow("read", title = "Read", lastActive = 50.0),
            SessionRow("unread-old", title = "Old", lastActive = 10.0, unread = true),
            SessionRow("unread-new", title = "New", lastActive = 40.0, unread = true),
            SessionRow("asks", title = "Deploy", lastActive = 5.0, unread = true),
            SessionRow("gone", title = "Archived", lastActive = 60.0, unread = true, archived = true),
        )
        val inboxes = listOf(
            Triple<String?, String, List<InboxEntry>>(null, "", listOf(report("r-1", 20.0), report("r-read", 99.0, unread = false), report("r-going", 98.0, running = true))),
            Triple<String?, String, List<InboxEntry>>("alice", "Alice", listOf(report("r-2", 30.0))),
        )
        val items = attention(inboxes, chats, waiting = setOf("asks"), bots = emptyList(), botsSeen = emptyMap(), selected = null)
        assertEquals(listOf("asks", "r-2", "r-1", "unread-new", "unread-old"), items.map { it.target })
        assertEquals("a chat that waits is a request, once", NoteKind.Request, items.first().kind)
        assertEquals("another bot's report says whose it is", "Alice", items[1].owner)
        assertEquals("the profile in use needs no name", "", items[2].owner)
    }

    @Test
    fun aBotsOwnChatIsUnreadAsTheBotsTabSaysIt() {
        val bots = listOf(bot("alice", "a-chat", 100.0), bot("bob", "b-chat", 100.0), bot("carol", "c-chat", 100.0), bot("dave", "d-chat", 100.0, hidden = true), bot("erin", "e-chat", 100.0))
        val seen = mapOf("alice" to 50.0, "bob" to 100.0, "dave" to 1.0, "erin" to 1.0)
        val items = attention(emptyList(), emptyList(), emptySet(), bots, seen, selected = "erin")
        assertEquals("moved on since seen; not one seen up to now, never seen, hidden, or the profile in use", listOf("a-chat"), items.map { it.target })
        assertEquals("alice", items.single().profile)
    }

    @Test
    fun theChatsTabShelfLeavesOutWhatItsOwnListShows() {
        val chats = listOf(SessionRow("unread", title = "Chat", lastActive = 1.0, unread = true), SessionRow("asks", title = "Asks", lastActive = 2.0))
        val inboxes = listOf(Triple<String?, String, List<InboxEntry>>(null, "", listOf(report("r-1", 3.0))))
        val all = Attention(attention(inboxes, chats, setOf("asks"), listOf(bot("alice", "a-chat", 9.0)), mapOf("alice" to 1.0), selected = null))
        assertEquals(4, all.items.size)
        assertEquals(listOf("r-1", "a-chat"), all.beyondChatList().map { it.target })
        assertTrue(all.items.map { it.subject("d-1") }.containsAll(listOf("d-1/report/r-1", "d-1/chat/unread")))
    }
}
