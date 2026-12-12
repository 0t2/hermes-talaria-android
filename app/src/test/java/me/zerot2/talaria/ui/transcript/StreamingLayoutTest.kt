package me.zerot2.talaria.ui.transcript

import java.lang.management.ManagementFactory
import me.zerot2.talaria.chat.AssistantItem
import me.zerot2.talaria.chat.LiveSnapshot
import me.zerot2.talaria.chat.NoticeItem
import me.zerot2.talaria.chat.Reaction
import me.zerot2.talaria.chat.StoredTrace
import me.zerot2.talaria.chat.TranscriptItem
import me.zerot2.talaria.chat.UserItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamingLayoutTest {
    private class CountedHistory(private val rows: List<TranscriptItem>) : AbstractList<TranscriptItem>(), RandomAccess {
        var reads = 0
        override val size get() = rows.size
        override fun get(index: Int): TranscriptItem {
            reads++
            return rows[index]
        }
    }

    private fun rows(size: Int) = CountedHistory((1..size).map { id ->
        if (id % 2 == 1) UserItem("m$id", "Question", emptyList())
        else AssistantItem("m$id", "Reply", "", false)
    })

    @Test fun streamingANewTurnBeforeAnyReceiptSkipsTheStoredPrefix() = newTurn(emptyMap())

    @Test fun aReactionOnAnOldMessageKeepsTheSameReadBudget() = newTurn(mapOf("m2" to listOf(Reaction("👍"))))

    private fun newTurn(reactions: Map<String, List<Reaction>>) {
        for (size in listOf(100, 1_000, 5_000)) {
            val rows = rows(size)
            val history = StoredHistory(rows)
            val question = UserItem("new", "More", emptyList())
            val trace = StoredTrace(after = history.newestRow)
            var previous: List<TranscriptItem>? = null
            var prefix: List<TranscriptItem>? = null
            rows.reads = 0
            for (length in 1..32) {
                val answer = AssistantItem("stream", "x".repeat(length), "", false)
                val shown = layOver(history, LiveSnapshot(items = listOf(question, answer),
                    traces = mapOf("new" to trace, "stream" to trace), running = true), reactions)
                assertEquals(size + 2, shown.size)
                assertEquals(listOf(question, answer), shown.takeLast(2))
                val earlierTurns = shown.subList(0, latestTurnStart(shown))
                assertEquals(size, earlierTurns.size)
                assertNotEquals(previous, shown)
                if (prefix != null) assertEquals(prefix, earlierTurns)
                previous = shown
                prefix = earlierTurns
            }
            println("rows=$size frames=32 reactions=${reactions.size} noReceiptStoredReads=${rows.reads}")
            assertTrue("Read ${rows.reads} stored items for $size rows", rows.reads <= 2 * 32)
        }
    }

    @Test fun aStreamingReplyWithMatchesAtBothEndsReusesTheHistoryBetweenThem() {
        for (size in listOf(100, 1_000, 5_000)) {
            val rows = rows(size)
            val history = StoredHistory(rows)
            val earlier = listOf(
                AssistantItem("first", "First", "", false, storedRow = 2),
                UserItem("asked", "Question", emptyList()),
                NoticeItem("notice", "notice", "Heads up"),
                AssistantItem("done", "Done", "", false, storedRow = size.toLong()),
                UserItem("next", "More", emptyList()),
            )
            val frames = (1..32).map { length ->
                LiveSnapshot(items = earlier + AssistantItem("stream", "x".repeat(length), "", false),
                    traces = mapOf("asked" to StoredTrace(row = size - 1L)), running = true)
            }
            rows.reads = 0
            var previous: List<TranscriptItem>? = null
            var prefix: List<TranscriptItem>? = null
            for (frame in frames) {
                val shown = layOver(history, frame)
                assertEquals(size + 3, shown.size)
                assertEquals("First", (shown[1] as AssistantItem).text)
                assertEquals("m${size / 2}", shown[size / 2 - 1].key)
                assertEquals("notice", shown[size - 1].key)
                assertEquals("Done", (shown[size] as AssistantItem).text)
                assertEquals(frame.items.last(), shown.last())
                // Compose compares the whole state, then the prefix remembered by Messages.
                val earlierTurns = shown.subList(0, latestTurnStart(shown))
                assertNotEquals(previous, shown)
                if (prefix != null) assertEquals(prefix, earlierTurns)
                previous = shown
                prefix = earlierTurns
            }
            println("rows=$size frames=${frames.size} storedReads=${rows.reads}")
            // Three direct matches and a few indexed checks per frame, independent of the prefix.
            assertTrue("Read ${rows.reads} stored items for $size rows", rows.reads <= 12 * frames.size)
            if (System.getenv("TALARIA_STREAM_BENCHMARK") == "1") measure(history, frames)
        }
    }

    /** Only local runs opt into timings. Each sample replays the same ready-made snapshots. */
    private fun measure(history: StoredHistory, frames: List<LiveSnapshot>) {
        val bean = (ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean)
            ?.takeIf { it.isThreadAllocatedMemoryEnabled }
        fun replay() = frames.sumOf {
            val shown = layOver(history, it)
            shown.size + (shown.last() as AssistantItem).text.length
        }
        val expected = replay()
        repeat(8) { check(replay() == expected) }
        val timings = ArrayList<Long>()
        val allocations = ArrayList<Long>()
        repeat(9) {
            val before = bean?.currentThreadAllocatedBytes
            val start = System.nanoTime()
            val result = replay()
            val elapsed = System.nanoTime() - start
            if (bean != null && before != null) allocations += (bean.currentThreadAllocatedBytes - before) / frames.size
            timings += elapsed / frames.size
            check(result == expected)
        }
        println("rows=${history.items.size} medianNanosPerFrame=${timings.sorted()[4]} medianBytesPerFrame=${allocations.sorted().getOrNull(4)}")
    }
}
