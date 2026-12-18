package me.zerot2.talaria.notify

import me.zerot2.talaria.chat.AssistantItem
import me.zerot2.talaria.chat.LiveSnapshot
import me.zerot2.talaria.chat.ToolItem
import org.junit.Assert.*
import org.junit.Test

class ReplyProgressTest {
    private val agent = """{"session_key":"0011223344556677","started_at":90,"tool_calls":2,"attention":false,"status":"tool"}"""
    private fun snapshot(seq: Int, entry: String = agent, version: Int = 1, ttl: Int = 300) =
        """talaria.activity.v1.100.{"v":$version,"source":"12345678-1234-1234-1234-123456789abc","profile_key":"123456789abcdef0","seq":$seq,"ttl_seconds":$ttl,"agents":[$entry]}""".encodeToByteArray()

    @Test fun localActivityCountsCompletedToolsAndSwitchesToWriting() {
        val item = ToolItem("a", "tool", "", "private", "", null, running = true)
        val reply = AssistantItem("r", "private", "", false)
        assertNull(LiveSnapshot().progress(100))
        val live = LiveSnapshot(running = true)
        assertEquals(Phase.Thinking, live.progress(100)?.phase)
        assertEquals(Progress(Phase.Tool, 1, 100), live.copy(items = listOf(item, reply)).progress(100))
        assertEquals(Progress(Phase.Writing, 1, 100), live.copy(items = listOf(item.copy(running = false), reply)).progress(100))
    }

    @Test fun emptySnapshotsClearOnlyTheirSourceAndOlderOnesCannotReviveIt() {
        val book = ProgressBook()
        assertTrue(book.accept("a", snapshot(1), 100000))
        assertTrue(book.accept("b", snapshot(1), 100000))
        assertEquals(2, book.active(100000).first.size)
        assertTrue(book.accept("a", snapshot(3, ""), 100000))
        assertFalse(book.accept("a", snapshot(2), 100000))
        assertEquals(Progress(Phase.Tool, 2, 90000), book.active(100000).first.single())
        book.forget("b")
        assertTrue(book.active(100000).first.isEmpty())
    }

    @Test fun snapshotsExpireFromRelayTimeAndUnknownDataIsIgnored() {
        val book = ProgressBook()
        assertFalse(book.accept("a", snapshot(1, version = 2), 100000))
        assertFalse(book.accept("a", snapshot(1, ttl = 301), 100000))
        assertFalse(book.accept("a", snapshot(1, entry = "{}"), 100000))
        assertFalse(book.accept("a", snapshot(1), 400000))
        assertTrue(book.accept("a", snapshot(1, agent.replace("false","true")), 399000))
        assertEquals(Phase.Waiting, book.active(399000).first.single().phase)
        assertTrue(book.active(400000).first.isEmpty())
    }
}
