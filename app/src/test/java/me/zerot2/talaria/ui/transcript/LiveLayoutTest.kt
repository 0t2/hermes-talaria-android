package me.zerot2.talaria.ui.transcript

import me.zerot2.talaria.chat.AgentItem
import me.zerot2.talaria.chat.AssistantItem
import me.zerot2.talaria.chat.LiveSnapshot
import me.zerot2.talaria.chat.NoticeItem
import me.zerot2.talaria.chat.Reaction
import me.zerot2.talaria.chat.StoredTrace
import me.zerot2.talaria.chat.ToolItem
import me.zerot2.talaria.chat.TranscriptItem
import me.zerot2.talaria.chat.UserItem
import me.zerot2.talaria.chat.UserTag
import org.junit.Assert.assertEquals
import org.junit.Test

class LiveLayoutTest {
    private fun user(key: String, text: String, time: Double = 0.0, tag: UserTag = UserTag.None) =
        UserItem(key, text, emptyList(), tag = tag, time = time)

    private fun reply(key: String, text: String, time: Double = 0.0, storedRow: Long? = null, failed: Boolean = false) =
        AssistantItem(key, text, "", failed, time = time, storedRow = storedRow)

    private fun tool(key: String, result: String? = "ok") = ToolItem(key, "terminal", "", "sleep 1", "", result)

    private fun layout(stored: List<TranscriptItem>, live: List<TranscriptItem>, traces: Map<String, StoredTrace>) =
        layOver(stored, LiveSnapshot(items = live, traces = traces))

    private val earlier = listOf(user("m2", "Original", 10.0), reply("m3", "Original reply", 11.0))

    @Test fun aTurnTheReceiptNamedTakesTheStoredPlacesOnce() {
        val stored = earlier + listOf(user("m4", "Hello there", 20.0), reply("m5", "Looking.", 21.0), tool("tc1"),
            reply("m7", "Done", 22.0).copy(reactions = listOf(Reaction("👍"))))
        val live = listOf(user("live0", "Hello there"), reply("live1", "Looking."), tool("tc1", result = null), reply("live2", "Done", storedRow = 7))
        val turn = setOf(4L, 5L, 6L, 7L)
        val shown = layout(stored, live, mapOf(
            "live0" to StoredTrace(row = 4, after = 3),
            "live1" to StoredTrace(rows = turn),
            "live2" to StoredTrace(row = 7, rows = turn),
        ))
        assertEquals(listOf("m2", "m3", "m4", "m5", "tc1", "m7"), shown.map { it.key })
        // The stored row's time and reactions go with the live message that stands for it.
        assertEquals(20.0, (shown[2] as UserItem).time, 0.0)
        assertEquals(listOf(Reaction("👍")), (shown[5] as AssistantItem).reactions)
        // A tool call keeps the stored result when the live one has none.
        assertEquals("ok", (shown[4] as ToolItem).result)
    }

    @Test fun aReplyNotStoredYetStaysAtTheEnd() {
        val stored = earlier + user("m4", "Hello there", 20.0)
        val live = listOf(user("live0", "Hello there"), reply("live1", "Done", storedRow = 6))
        val shown = layout(stored, live, mapOf("live0" to StoredTrace(row = 4), "live1" to StoredTrace(row = 6, rows = setOf(4L, 5L, 6L))))
        assertEquals(listOf("m2", "m3", "m4", "live1"), shown.map { it.key })
    }

    @Test fun whatIsNeverStoredStaysWhereItHappened() {
        val stored = earlier + listOf(user("m4", "first", 20.0), reply("m5", "one", 21.0), user("m6", "second", 30.0), reply("m7", "two", 31.0))
        val live = listOf(
            user("live0", "first"), reply("live1", "one", storedRow = 5),
            NoticeItem("live2", "interrupted", ""), AgentItem("asa-0", "Find A", "running"),
            reply("live3", "Provider error", failed = true), NoticeItem("live4", "turn_failure", ""),
            user("live5", "later", tag = UserTag.Dropped),
            user("live6", "second"), reply("live7", "two", storedRow = 7),
            NoticeItem("live8", "turn_outcome", "Check"),
        )
        val shown = layout(stored, live, mapOf(
            "live0" to StoredTrace(row = 4), "live1" to StoredTrace(row = 5, rows = setOf(4L, 5L)),
            "live6" to StoredTrace(row = 6), "live7" to StoredTrace(row = 7, rows = setOf(6L, 7L)),
        ))
        assertEquals(listOf("m2", "m3", "m4", "m5", "live2", "asa-0", "live3", "live4", "live5", "m6", "m7", "live8"), shown.map { it.key })
    }

    @Test fun theSameWordsSentTwiceShowTwiceUntilBothAreStored() {
        val live = listOf(user("live0", "ok"), reply("live1", "Fine"), user("live2", "ok"), reply("live3", "Fine"))
        val traces = mapOf("live0" to StoredTrace(after = 3), "live1" to StoredTrace(after = 3),
            "live2" to StoredTrace(after = 3), "live3" to StoredTrace(after = 3))
        val one = layout(earlier + listOf(user("m4", "ok", 20.0), reply("m5", "Fine", 21.0)), live, traces)
        assertEquals(listOf("m2", "m3", "m4", "m5", "live2", "live3"), one.map { it.key })
        val both = layout(earlier + listOf(user("m4", "ok", 20.0), reply("m5", "Fine", 21.0), user("m6", "ok", 30.0), reply("m7", "Fine", 31.0)), live, traces)
        assertEquals(listOf("m2", "m3", "m4", "m5", "m6", "m7"), both.map { it.key })
        assertEquals(4, both.count { it is UserItem && it.text == "ok" } + both.count { it is AssistantItem && it.text == "Fine" })
    }

    @Test fun withoutAReceiptOnlyNewerRowsWithTheSameWordsCount() {
        // The same words stored before this was sent are another message.
        val stored = listOf(user("m2", "ok", 10.0), reply("m3", "Fine", 11.0))
        val live = listOf(user("live0", "ok"), reply("live1", "Fine"))
        val shown = layout(stored, live, mapOf("live0" to StoredTrace(after = 3), "live1" to StoredTrace(after = 3)))
        assertEquals(listOf("m2", "m3", "live0", "live1"), shown.map { it.key })
        // A receipt's rows limit the reply to its own turn.
        val scoped = layout(stored + reply("m5", "Fine", 21.0), live, mapOf("live1" to StoredTrace(rows = setOf(4L, 5L))))
        assertEquals(listOf("m2", "m3", "live0", "m5"), scoped.map { it.key })
    }

    @Test fun aMessageWithNothingKnownOfItsRowIsLeftAlone() {
        val stored = earlier + user("m4", "Hello there", 20.0)
        val live = listOf(user("live0", "Hello there"), user("live1", "waiting", tag = UserTag.Queued))
        assertEquals(listOf("m2", "m3", "m4", "live0", "live1"), layout(stored, live, emptyMap()).map { it.key })
    }

    @Test fun aReplyInProgressIsShownFromTheLiveSideAfterTheMessageItAnswers() {
        val stored = earlier + listOf(user("m4", "Hello there", 20.0), reply("m5", "Look", 21.0))
        val shown = layOver(stored, LiveSnapshot(items = listOf(reply("live0", "Looking.")), coversOpenTurn = true, openPrompt = "Hello there"))
        assertEquals(listOf("m2", "m3", "m4", "live0"), shown.map { it.key })
    }
}
