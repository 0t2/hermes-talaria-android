package me.zerot2.talaria.ui.groups

import me.zerot2.talaria.groups.RoomMessage
import me.zerot2.talaria.groups.RoomNotice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RoomMessageGroupingTest {
    private val first = RoomMessage(
        key = "1", eventId = "e1", mine = false, memberId = "member-a",
        author = "Atlas", profile = "atlas", scheduled = false, text = "First",
        threadId = "thread-a", attachments = emptyList(), continues = "", at = 1000.0,
    )
    private val next = first.copy(key = "2", eventId = "e2", text = "Second", at = 1020.0)

    @Test fun consecutiveMessagesJoinForTheSameMemberOrTheUser() {
        assertTrue(next.joinsAfter(first))
        val user = first.copy(mine = true, memberId = "", author = "", profile = "")
        assertTrue(next.copy(mine = true, memberId = "", author = "", profile = "").joinsAfter(user))
    }

    @Test fun aDifferentSenderOrThreadStartsAnotherGroup() {
        assertFalse(next.copy(memberId = "member-b").joinsAfter(first))
        assertFalse(next.copy(memberId = "").joinsAfter(first.copy(memberId = "")))
        assertFalse(next.copy(mine = true).joinsAfter(first))
        assertFalse(next.joinsAfter(first.copy(mine = true)))
        assertFalse(next.copy(threadId = "thread-b").joinsAfter(first))
        assertFalse(next.copy(threadId = "").joinsAfter(first.copy(threadId = "")))
        assertFalse(next.copy(continues = "Older message").joinsAfter(first))
    }

    @Test fun noticesAndScheduledMessagesKeepTheirOwnPlace() {
        assertFalse(next.joinsAfter(null))
        assertFalse(next.joinsAfter(RoomNotice("notice", RoomNotice.Kind.Renamed, "", "", "")))
        assertFalse(next.copy(scheduled = true).joinsAfter(first))
        assertFalse(next.joinsAfter(first.copy(scheduled = true)))
    }

    @Test fun threadSheetKeepsSpeakerHeadingsAfterHiddenRoomEvents() {
        val notice = RoomNotice("notice", RoomNotice.Kind.Renamed, "", "", "")
        val otherThread = next.copy(threadId = "other")
        val items = listOf(first, notice, next, otherThread, next.copy(key = "3"), next.copy(key = "4"))
        val visible = messagesInThread(items, first.threadId)
        assertEquals(listOf(0, 2, 4, 5), visible.map { it.index })
        assertEquals(listOf(false, false, false, true), visible.map { (index, message) ->
            message.joinsAfter(items.getOrNull(index - 1))
        })
    }

    @Test fun findsOnlyRoomMessagesBeforeTheQuoteAndKeepsTheirExactKeys() {
        val earlier = first.copy(text = "An earlier answer")
        val quoted = next.copy(text = "> An earlier answer\n\nWhat about it?", mine = true)
        val later = earlier.copy(key = "later", eventId = "e3")
        val items = listOf(earlier, quoted, later)

        assertEquals(listOf(earlier), roomMessageMatches(items, "", quoted))
        assertEquals(listOf(later, quoted, earlier), roomMessageMatches(items, "EARLIER", null))
        assertEquals(emptyList<RoomMessage>(), roomMessageMatches(items, " ", null))
    }

    @Test fun onlyKnownTimestampsWithinFiveMinutesJoinInOrder() {
        assertTrue(next.copy(at = first.at).joinsAfter(first))
        assertTrue(next.copy(at = first.at + 300).joinsAfter(first))
        assertFalse(next.copy(at = first.at + 300.01).joinsAfter(first))
        assertFalse(next.copy(at = first.at - 1).joinsAfter(first))
        assertFalse(next.copy(at = 0.0).joinsAfter(first.copy(at = 0.0)))
        assertFalse(next.copy(at = 5.0).joinsAfter(first.copy(at = 0.0)))
    }
}
