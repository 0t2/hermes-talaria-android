package me.zerot2.talaria.notify

import org.junit.Assert.assertNull
import me.zerot2.talaria.groups.parseEvent
import me.zerot2.talaria.groups.Room
import me.zerot2.talaria.groups.Member
import me.zerot2.talaria.chat.SessionRow
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import me.zerot2.talaria.cache.DiskCache
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ActivityTest {
    private fun chat(id: String, active: Double, source: String = "desktop") = SessionRow(id = id, source = source, lastActive = active)

    @Test
    fun onlyActivityTheUserHasNotSeenIsAnnouncedAndOnlyOnce() {
        val seen = Seen(since = 1_000.0, chats = mapOf("a" to 1_500.0))
        val rows = listOf(
            chat("a", 1_500.0),            // seen up to here
            chat("b", 900.0),              // older than when watching began
            chat("c", 1_800.0, "cron"),    // new: a scheduled task ran
            chat("d", 1_400.0),            // new: a reply in a chat not opened since
        )
        val (news, after) = unseenActivity(seen, rows, now = 2_000.0)
        assertEquals(listOf("c", "d"), news.map { it.id })
        assertEquals(mapOf("a" to 1_500.0, "c" to 1_800.0, "d" to 1_400.0), after.chats)

        // The next check finds nothing, until a chat moves again.
        assertTrue(unseenActivity(after, rows, now = 2_900.0).first.isEmpty())
        assertEquals(listOf("a"), unseenActivity(after, rows + chat("a", 2_500.0), now = 2_900.0).first.map { it.id }.distinct())
    }

    @Test
    fun aReplyStillComingInIsLeftForTheNextCheck() {
        val seen = Seen(since = 1_000.0)
        val running = listOf(chat("a", 1_995.0))
        val (news, after) = unseenActivity(seen, running, now = 2_000.0)
        assertTrue(news.isEmpty())
        assertEquals("nothing is recorded, so it is found once it has settled", seen, after)
        assertEquals(listOf("a"), unseenActivity(after, running, now = 2_100.0).first.map { it.id })
        // A check that can look again soon is told there is something to come back for, and only then.
        assertTrue(unsettledActivity(seen, running, now = 2_000.0))
        assertTrue(!unsettledActivity(seen, running, now = 2_100.0))
        assertTrue(!unsettledActivity(Seen(since = 1_000.0, chats = mapOf("a" to 1_995.0)), running, now = 2_000.0))
    }

    @Test
    fun whatWasOnScreenIsNotAnnounced() {
        var seen = Seen(since = 1_000.0)
        // The chat list was shown.
        seen = seen.withSeen(listOf(chat("a", 1_800.0), chat("b", 1_200.0)))
        assertTrue(unseenActivity(seen, listOf(chat("a", 1_800.0), chat("b", 1_200.0)), now = 5_000.0).first.isEmpty())

        // A chat was open while a reply ended; the server stamps it a little later than this device's clock.
        seen = seen.withSeenNow("b", now = 3_000.0)
        assertTrue(unseenActivity(seen, listOf(chat("b", 3_030.0)), now = 5_000.0).first.isEmpty())
        assertEquals(listOf("b"), unseenActivity(seen, listOf(chat("b", 4_000.0)), now = 5_000.0).first.map { it.id })

        // Showing the list again never moves a chat's mark backwards.
        assertEquals(3_120.0, seen.withSeen(listOf(chat("b", 3_030.0))).chats["b"]!!, 0.0)
    }

    @Test
    fun manyChatsSeenAtTheSameMomentAreAllKept() = kotlinx.coroutines.runBlocking {
        val folder = java.nio.file.Files.createTempDirectory("seen").toFile()
        try {
            val store = SeenStore(me.zerot2.talaria.cache.DiskCache(folder)) { 2_000.0 }
            store.update("scope") { Seen(since = 1_000.0) }
            // The chat screen, a notification's button and a pushed reply each mark a chat on their own thread.
            kotlinx.coroutines.coroutineScope {
                repeat(40) { n -> launch(kotlinx.coroutines.Dispatchers.Default) { store.sawChat("scope", "c-$n") } }
            }
            assertEquals((0 until 40).map { "c-$it" }.toSet(), store.read("scope").chats.keys)
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test
    fun whatACheckRecordsLeavesAChatSeenMeanwhileAsItIs() = kotlinx.coroutines.runBlocking {
        val folder = java.nio.file.Files.createTempDirectory("seen").toFile()
        try {
            var clock = 2_000.0
            val store = SeenStore(me.zerot2.talaria.cache.DiskCache(folder)) { clock }
            // Nothing kept yet: the check begins to watch now.
            val known = store.read("scope")
            val (news, told) = unseenActivity(known.copy(since = 1_000.0), listOf(chat("a", 1_500.0), chat("b", 1_700.0)), now = 2_000.0)
            assertEquals(listOf("a", "b"), news.map { it.id })
            // While the check was reading, a reply in "b" was pushed and announced.
            clock = 2_050.0
            store.sawChat("scope", "b")
            store.update("scope") { it.withTold(told) }
            val kept = store.read("scope")
            assertEquals(mapOf("a" to 1_500.0, "b" to 2_170.0), kept.chats)
            assertEquals("watching began when the check first looked", 1_000.0, kept.since, 0.0)
        } finally {
            folder.deleteRecursively()
        }
    }

    private fun room(id: String, seq: Long, epoch: Long = 1, gone: Boolean = false) =
        Room(id = id, name = id, epoch = epoch, latestSeq = seq, disbandedAt = if (gone) 5.0 else null, members = listOf(Member("alice", "alice", "alice", "Alice")))

    @Test
    fun aGroupChatIsAnnouncedWhenItsLogHasGrownSinceItWasSeen() {
        // First sight of the rooms: nothing is news, and watching begins where their logs stand.
        val (none, first) = movedRooms(emptyMap(), listOf(room("a", 10), room("b", 4)))
        assertTrue(none.isEmpty())
        assertEquals(mapOf("a" to RoomMark(1, 10), "b" to RoomMark(1, 4)), first)

        val (moved, second) = movedRooms(first, listOf(room("a", 13), room("b", 4), room("c", 2)))
        assertEquals(listOf("a"), moved.map { it.id })
        assertEquals(RoomMark(1, 13), second["a"])
        assertTrue("told once", movedRooms(second, listOf(room("a", 13), room("b", 4), room("c", 2))).first.isEmpty())

        // Taken over by another gateway: the count starts again, which is a change too. A room that ended is forgotten.
        val (again, third) = movedRooms(second, listOf(room("a", 2, epoch = 2), room("b", 9, gone = true)))
        assertEquals(listOf("a"), again.map { it.id })
        assertEquals(setOf("a"), third.keys)
    }

    @Test
    fun aRoomCheckKeepsMarksSeenSinceTheRoomListWasRequested() = runTest {
        val folder = kotlin.io.path.createTempDirectory().toFile()
        try {
            val store = RoomSeenStore(DiskCache(folder, StandardTestDispatcher(testScheduler)))
            val scope = "account"
            store.checked(scope, listOf(room("a", 10), room("b", 4), room("c", 8)), emptyMap())
            val before = store.read(scope)

            store.saw(scope, "new", epoch = 1, seq = 1)
            val saw = launch { store.saw(scope, "a", epoch = 1, seq = 13) }
            val checked = async {
                store.checked(scope, listOf(room("a", 12), room("b", 5)), before)
            }
            saw.join()
            val news = checked.await()

            store.saw(scope, "b", epoch = 1, seq = 4)
            assertEquals(
                mapOf("a" to RoomMark(1, 13), "b" to RoomMark(1, 5), "new" to RoomMark(1, 1)),
                store.read(scope),
            )
            assertEquals(listOf(room("b", 5) to 4L), news)
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test
    fun aDifferentRoomEpochStartsAgainFromZero() = runTest {
        val folder = kotlin.io.path.createTempDirectory().toFile()
        try {
            val store = RoomSeenStore(DiskCache(folder, StandardTestDispatcher(testScheduler)))
            val scope = "account"
            store.saw(scope, "a", epoch = 3, seq = 20)
            val before = store.read(scope)

            val listed = room("a", 10, epoch = 2)
            assertEquals(listOf(listed to 0L), store.checked(scope, listOf(listed), before))
            assertEquals(mapOf("a" to RoomMark(2, 10)), store.read(scope))
            assertTrue(store.checked(scope, listOf(listed), store.read(scope)).isEmpty())

            store.saw(scope, "a", epoch = 1, seq = 2)
            assertEquals(mapOf("a" to RoomMark(1, 2)), store.read(scope))
        } finally {
            folder.deleteRecursively()
        }
    }

    @Test
    fun aGroupChatNotificationSaysWhatAMemberSaidLast() {
        fun event(seq: Long, kind: String, actor: String, payload: String) = parseEvent(
            me.zerot2.talaria.net.HermesJson.decodeFromString<kotlinx.serialization.json.JsonObject>(
                """{"seq":$seq,"event_id":"e$seq","kind":"$kind","actor":{"kind":"x","id":"$actor"},"payload":$payload}""",
            ),
        )!!
        val said = listOf(
            event(1, "message.member", "alice", """{"text":"first","member_id":"alice"}"""),
            event(2, "message.user", "desktop", """{"text":"mine"}"""),
            event(3, "message.member", "alice", """{"text":"the answer","member_id":"alice"}"""),
            event(4, "turn.settled", "g", """{"member_id":"alice"}"""),
        )
        assertEquals("Alice: the answer", lastMemberWords(room("a", 4), said))
        assertNull("the user's own message is not news", lastMemberWords(room("a", 2), said.subList(1, 2)))
    }
}
