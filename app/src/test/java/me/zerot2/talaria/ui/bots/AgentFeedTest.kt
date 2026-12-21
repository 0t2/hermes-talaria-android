package me.zerot2.talaria.ui.bots

import me.zerot2.talaria.bots.Bot
import me.zerot2.talaria.bots.BotChat
import me.zerot2.talaria.chat.ChatActivity
import me.zerot2.talaria.chat.SessionPage
import me.zerot2.talaria.chat.SessionRow
import me.zerot2.talaria.ui.chats.ChatFilter
import org.junit.Assert.*
import org.junit.Test

class AgentFeedTest {
    @Test fun manualRetryIgnoresDuplicateTapsPollingAndLateResults() {
        val retry = TopicRetry()
        retry.progress(0, RetryPhase.Updated)
        assertEquals(RetryPhase.Idle, retry.phase)
        retry.start()
        val first = retry.request
        retry.start()
        assertEquals(first, retry.request)
        assertEquals(RetryPhase.Loading, retry.phase)
        retry.progress(first, RetryPhase.Connecting)
        assertTrue(retry.busy)
        retry.progress(first, RetryPhase.Partial)
        assertFalse(retry.busy)
        retry.start()
        retry.progress(first, RetryPhase.Updated)
        assertTrue(retry.busy)
        retry.progress(retry.request, RetryPhase.Updated)
        retry.progress(retry.request, RetryPhase.Connecting)
        assertEquals(RetryPhase.Updated, retry.phase)
        retry.dismiss()
        assertEquals(RetryPhase.Idle, retry.phase)
    }

    private val alice = Bot("alice", "Alice", chat = BotChat("fixed"))
    private val first = SessionRow("a", title = "Design", lastActive = 5.0, unread = true)

    @Test fun rosterChangesKeepOnlyVisibleAgentsPagesAndExpansionLimits() {
        val state = AgentFeedState()
        val page = TopicPage(listOf(first), emptyMap(), false)
        state.pages.putAll(mapOf("alice" to page, "bob" to null, "carol" to page))
        state.limits.putAll(mapOf("alice" to 13, "carol" to 23))
        state.retainProfiles(setOf("alice", "dan"))
        assertEquals(mapOf("alice" to page), state.pages.toMap())
        assertEquals(mapOf("alice" to 13), state.limits.toMap())
    }

    @Test fun hidesCanonicalAndArchivedRowsWithoutHidingOtherAgentsTopics() {
        val rows = listOf(first, first, SessionRow("fixed"), SessionRow("old", title = "Bot Chat"),
            SessionRow("b", archived = true), SessionRow("new", startedAt = 8.0))
        assertEquals(listOf("new", "a"), topicRows(alice, rows).map { it.id })
        assertTrue(topicRows(Bot("bob", "Bob"), rows).any { it.id == "fixed" })
    }

    @Test fun recentTopicsMoveTheirAgentAboveOlderFixedChatsWithoutPinningTheAgent() {
        val pinned = Bot("pinned", "Pinned", pinned = true)
        val bob = Bot("bob", "Bob", chat = BotChat("fixed", lastActive = 20.0, messageCount = 1))
        val carol = Bot("carol", "Carol", chat = BotChat("empty", lastActive = 100.0, messageCount = 0))
        val agents = listOf(bob, carol, alice, pinned)
        val latest = Topic(alice, first.copy(lastActive = 50.0))
        val older = Topic(carol, first.copy(startedAt = 10.0, lastActive = null))
        val before = agentActivityTimes(agents, listOf(older, latest))
        assertEquals(mapOf("alice" to 50.0, "bob" to 20.0, "carol" to 10.0, "pinned" to 0.0), before)
        assertEquals(listOf(pinned, alice, bob, carol), agentsByActivity(agents, before))
        val updated = older.copy(row = older.row.copy(pinned = true, lastActive = 60.0))
        val after = agentActivityTimes(agents, listOf(updated, latest))
        assertEquals(60.0, after.getValue("carol"), 0.0)
        assertEquals(listOf(pinned, carol, alice, bob), agentsByActivity(agents, after))
    }

    @Test fun onlyUnpinnedChatsMoveWhenTheServerReturnsANewActivityOrder() {
        val older = Topic(alice, first.copy(pinned = true, startedAt = 1.0))
        val newer = Topic(alice, SessionRow("b", pinned = true, startedAt = 2.0, lastActive = 6.0))
        val plain = Topic(alice, SessionRow("c", startedAt = 3.0, lastActive = 7.0))
        val other = Topic(alice, SessionRow("d", startedAt = 4.0, lastActive = 8.0))
        fun order(vararg items: Topic) = items.sortedWith(topicOrder).map { it.row.id }
        assertEquals(listOf("b", "a", "d", "c"), order(other, plain, newer, older))
        val rows = topicRows(alice, listOf(older.row, plain.row, newer.row, other.row))
        assertEquals(setOf("a", "b"), rows.filter { it.pinned }.map { it.id }.toSet())
        val replied = older.copy(row = older.row.copy(lastActive = 10.0), activity = ChatActivity.Running)
        assertEquals(listOf("b", "a", "c", "d"), order(replied, plain.copy(row = plain.row.copy(lastActive = 9.0)), other, newer))
        val sameTime = newer.copy(row = newer.row.copy(startedAt = 1.0, lastActive = 11.0))
        val sameId = replied.copy(bot = Bot("bob", "Bob"))
        assertEquals(listOf(replied, sameId, sameTime), listOf(sameTime, sameId, replied).sortedWith(topicOrder))
    }

    @Test fun filtersCombineWithProfileAndTopicSearch() {
        val row = Topic(alice, first, ChatActivity.Waiting)
        assertTrue(row.matches(ChatFilter.NeedsYou, "design"))
        assertFalse(row.matches(ChatFilter.Unread, "ALICE"))
        assertTrue(row.waiting)
        assertFalse(row.copy(activity = ChatActivity.Running).unreadReply)
        assertTrue(row.copy(activity = null).matches(ChatFilter.Unread, "ALICE"))
        assertFalse(row.matches(ChatFilter.Running, ""))
        assertFalse(row.matches(null, "Other"))
        assertFalse(row.copy(activity = null).matches(ChatFilter.NeedsYou, ""))
        assertTrue(row.copy(activity = ChatActivity.NeedsApproval).matches(ChatFilter.NeedsYou, ""))
    }

    @Test fun foldingCountsOnlyHiddenUnreadReplies() {
        val rows = listOf(Topic(alice, first), Topic(alice, first.copy(id = "b")),
            Topic(alice, first.copy(id = "c"), ChatActivity.NeedsApproval),
            Topic(alice, first.copy(id = "d"), ChatActivity.Running),
            Topic(alice, first.copy(id = "e", unread = false)))
        assertEquals(2, hiddenReplies(rows, 0))
        assertEquals(1, hiddenReplies(rows, 1))
        assertEquals(0, hiddenReplies(rows, rows.size))
    }

    @Test fun olderRepliesSkipRepeatedPinsAndCountEachUnreadIdOnce() = kotlinx.coroutines.runBlocking {
        val pin = first.copy(id = "pin", pinned = true)
        val page = TopicPage(List(100) { SessionRow("first$it") } + pin, emptyMap(), true, total = 207)
        val offsets = mutableListOf<Int>()
        val unread = olderUnread(page) { offset ->
            offsets.add(offset)
            val rows = if (offset == 100) List(99) { SessionRow("read$it") } + first
                else listOf(first, first.copy(id = "other"))
            SessionPage(rows + pin, 207)
        }
        assertEquals(listOf(100, 200), offsets)
        assertEquals(listOf("a", "other"), unread.map { it.id })
    }

    @Test fun previewUsesTheLastHourOrThreeOlderTopicsOnlyWhenNoneAreRecent() {
        val rows = listOf(4100.0, 3900.0, 3500.0, 1000.0, 800.0).map {
            Topic(alice, SessionRow(it.toString(), startedAt = it))
        }
        assertEquals(4, topicPreviewSize(rows, 4600.0))
        assertEquals(2, topicPreviewSize(rows, 7200.0))
        assertEquals(1, topicPreviewSize(rows, 7600.0))
        assertEquals(3, topicPreviewSize(rows, 7800.0))
        assertEquals(2, topicPreviewSize(rows.take(2), 7800.0))
        assertEquals(0, topicPreviewSize(emptyList(), 7800.0))
        val updated = Topic(alice, first.copy(lastActive = 7799.0, startedAt = 5.0))
        assertEquals(1, topicPreviewSize(listOf(updated) + rows, 7800.0))
    }

    @Test fun previewReadsPastAFullRecentPageAndIgnoresRepeatedPins() = kotlinx.coroutines.runBlocking {
        val offsets = mutableListOf<Int>()
        val page = readTopicRows(8000.0) { offset ->
            offsets.add(offset)
            val rows = List(100) { i ->
                val id = offset + i
                SessionRow(id.toString(), lastActive = if (id < 101) 7000.0 else 10.0)
            }
            SessionPage(rows + SessionRow("pin", pinned = true, lastActive = 1.0), 250)
        }
        assertEquals(listOf(0, 100), offsets)
        assertEquals(201, page.sessions.size)
        assertEquals(101, topicPreviewSize(page.sessions.map { Topic(alice, it) }, 8000.0))
    }

    @Test fun projectTagsPreserveTimeOrderWithAndWithoutAProject() {
        val tags = projectTags(listOf(FeedFolder("p", "Design", sessionIds = listOf("a", "b")),
            FeedFolder("other", "Other", isNoProject = true, sessionIds = listOf("loose"))))
        val rows = topicRows(alice, listOf(first, SessionRow("loose", startedAt = 6.0), SessionRow("b", startedAt = 7.0)))
        assertEquals(listOf("b", "loose", "a"), rows.map { it.id })
        assertEquals(listOf("Design", null, "Design"), rows.map { tags[it.id] })
        assertTrue(Topic(alice, first, project = "Workspace").matches(null, "workspace"))
    }
}
