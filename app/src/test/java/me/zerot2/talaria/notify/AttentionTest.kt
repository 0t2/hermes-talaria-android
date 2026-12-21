package me.zerot2.talaria.notify

import me.zerot2.talaria.bots.Bot
import me.zerot2.talaria.bots.BotChat
import me.zerot2.talaria.chat.SessionRow
import me.zerot2.talaria.management.InboxEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AttentionTest {
    @Test fun batchReadsPastPinsAndOmitsRequestsAndRunningReplies() = kotlinx.coroutines.runBlocking {
        val offsets = mutableListOf<Int>()
        val pin = SessionRow("pin", unread = true)
        val chats = allInboxChats { offset ->
            offsets += offset
            val page = when (offset) {
                0 -> List(100) { SessionRow("first-$it") } + pin
                100 -> List(100) { SessionRow("second-$it") } + pin
                else -> listOf(pin, SessionRow("old", unread = true), SessionRow("request", unread = true), SessionRow("running", unread = true))
            }
            me.zerot2.talaria.chat.SessionPage(page, 204)
        }
        assertEquals(listOf(0, 100, 200), offsets)
        assertEquals(1, chats.count { it.id == "pin" })
        val items = attention(emptyList(), chats, setOf("request"), emptyList(), emptyMap(), null, running = setOf("running"))
        assertEquals(setOf("pin", "old"), items.filter { it.kind == NoteKind.Reply }.map { it.target }.toSet())
    }

    @Test fun openingAChatMatchesOnlyItsProfileAndNeverARequestOrReport() {
        val shared = SessionRow("same", title = "Unread", unread = true)
        val items = attention(emptyList(), listOf(shared), setOf("same"),
            listOf(bot("alice", "other", 1.0), bot("bob", "other", 2.0)), emptyMap(), "main",
            otherChats = mapOf("alice" to listOf(shared), "bob" to listOf(shared)))
        val waiting = Attention(items + AttentionItem(NoteKind.Report, null, "run", "Report"))
        assertEquals(3, items.size)
        assertEquals(null, waiting.replyFor("same", "main", "main"))
        assertEquals(null, waiting.replyFor("run", "main", "main"))
        assertEquals("alice", waiting.replyFor("same", "alice", "main")?.profile)
        assertEquals("bob", waiting.replyFor("same", "bob", "main")?.profile)
    }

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
    fun onlyDefaultAliasesTheUnnamedOwner() {
        val pages = listOf(null, "default", "alice").map { Triple(it, "", listOf(report("same", 1.0))) }
        val items = attention(pages, emptyList(), emptySet(), emptyList(), emptyMap(), selected = "alice")
        assertEquals(listOf(null, "alice"), items.map { it.profile })
    }

    @Test
    fun identicalIdsBelongToDifferentOwners() {
        val row = SessionRow("same", unread = true)
        val items = attention(emptyList(), listOf(row), emptySet(), listOf(bot("alice", "same", 1.0)),
            emptyMap(), selected = "bob", otherChats = mapOf("alice" to listOf(row)))
        assertEquals(2, items.size)
        assertEquals(setOf("alice", "bob").map { Note(NoteKind.Reply, "d", it, "same").subject }.toSet(),
            items.map { it.subject("d", "bob") }.toSet())
    }

    @Test
    fun theBellIncludesReportsAndChatsFromEveryProfile() {
        val chats = listOf(SessionRow("unread", title = "Chat", lastActive = 1.0, unread = true), SessionRow("asks", title = "Asks", lastActive = 2.0))
        val inboxes = listOf(Triple<String?, String, List<InboxEntry>>(null, "", listOf(report("r-1", 3.0))))
        val all = Attention(attention(inboxes, chats, setOf("asks"), listOf(bot("alice", "a-chat", 9.0)), mapOf("alice" to 1.0), selected = null))
        assertEquals(4, all.items.size)
        assertEquals(setOf("r-1", "a-chat", "unread", "asks"), all.items.map { it.target }.toSet())
        assertTrue(all.items.map { it.subject("d-1") }.containsAll(listOf("d-1/report/r-1", "d-1/chat/unread")))
    }

    @Test
    fun anotherBotsChatsAreUnreadAsTheServerSaysIt() {
        val bots = listOf(bot("alice", "a-chat", 100.0), bot("bob", "b-chat", 100.0), bot("dave", "d-chat", 100.0, hidden = true))
        val others = mapOf(
            // Alice's own chat is in her list and read there, whatever this phone last saw of it.
            "alice" to listOf(
                SessionRow("a-chat", title = "Alice", lastActive = 100.0),
                SessionRow("a-side", title = "Side task", lastActive = 80.0, unread = true),
                SessionRow("a-read", title = "Read", lastActive = 90.0),
                SessionRow("a-gone", title = "Archived", lastActive = 95.0, unread = true, archived = true),
            ),
            "dave" to listOf(SessionRow("d-side", title = "Hidden bot", lastActive = 70.0, unread = true)),
        )
        val seen = mapOf("alice" to 50.0, "bob" to 50.0)
        val quiet = attention(emptyList(), emptyList(), emptySet(), bots, seen, selected = null, otherChats = others)
        // Bob's chats could not be read: his own chat goes by what this phone saw.
        assertEquals(listOf("b-chat", "a-side"), quiet.map { it.target })
        assertEquals(listOf("b-chat"), quiet.filter { it.ownChat }.map { it.target })
        // A chat of hers where the agent waits is a request, unread or not; a hidden bot's is not listed.
        val items = attention(emptyList(), emptyList(), emptySet(), bots, seen, selected = null, otherChats = others,
            otherWaiting = mapOf("alice" to setOf("a-read"), "dave" to setOf("d-side")))
        assertEquals(listOf("a-read", "b-chat", "a-side"), items.map { it.target })
        assertEquals(NoteKind.Request, items.first().kind)
        assertEquals("Alice", items.first().owner)
        val side = items.last()
        assertEquals("alice", side.profile)
        assertEquals("Side task", side.title)
        assertEquals("Alice", side.owner)
        assertEquals(3, items.count { it.profile != null })
    }
}
