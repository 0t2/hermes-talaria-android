package me.zerot2.talaria.ui.chats

import kotlinx.coroutines.runBlocking
import me.zerot2.talaria.R
import me.zerot2.talaria.chat.ChatActivity
import me.zerot2.talaria.chat.MemoryUnsentStore
import me.zerot2.talaria.chat.SessionRow
import me.zerot2.talaria.chat.Unsent
import me.zerot2.talaria.ui.more.lastRunLabel
import org.junit.Assert.*
import org.junit.Test

class ChatFilterTest {
    private val rows = listOf(SessionRow("a"), SessionRow("b", unread = true), SessionRow("c"), SessionRow("d"))
    private val state = ChatListState(activityAvailable = true, activity = mapOf(
        "a" to ChatActivity.Waiting, "b" to ChatActivity.NeedsApproval, "c" to ChatActivity.Running,
    ))

    @Test fun filterUsesBothKindsOfWaitingAndNeverInventsIdle() {
        fun ids(filter: ChatFilter, available: Boolean = true) =
            rows.filter { state.copy(activityFilter = filter, activityAvailable = available).matches(it, emptySet()) }.map { it.id }
        assertEquals(listOf("a", "b"), ids(ChatFilter.NeedsYou))
        assertEquals(listOf("b"), ids(ChatFilter.Approvals))
        assertEquals(listOf("b"), ids(ChatFilter.Unread, false))
        assertEquals(listOf("c"), ids(ChatFilter.Running))
        assertEquals(listOf("d"), ids(ChatFilter.Idle))
        assertTrue(ids(ChatFilter.Idle, false).isEmpty())
    }

    @Test fun draftsAreScopedAndNeverSent() = runBlocking {
        val store = MemoryUnsentStore()
        store.keep("one", "a", Unsent(draft = "notes"))
        store.keep("two", "b", Unsent(draft = "other"))
        assertEquals(setOf("a"), store.draftsIn("one", rows))
        assertEquals("notes", store.read("one", "a")?.draft)
    }

    @Test fun searchMatchesAliasesWithoutRunningAnything() {
        val target = SearchDestination("Tasks", "Go to", "cron") { fail() }
        assertTrue(target.matches(" CRON "))
        assertTrue(target.matches("ask"))
        assertFalse(target.matches(" "))
    }

    @Test fun distinguishDeliveryFromExecutionAndKeepUnknownValues() {
        assertEquals(R.string.work_success, lastRunLabel("ok"))
        assertEquals(R.string.cron_delivery_failed, lastRunLabel("delivery_failed"))
        assertEquals(R.string.cron_last_failed, lastRunLabel("error"))
        assertNull(lastRunLabel("new-state"))
    }
}
