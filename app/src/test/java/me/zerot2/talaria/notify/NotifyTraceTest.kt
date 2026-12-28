package me.zerot2.talaria.notify

import java.io.File
import java.nio.file.Files
import java.time.ZoneOffset
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NotifyTraceTest {
    private val folder: File = Files.createTempDirectory("trace").toFile()
    private val file = File(folder, "trace.txt")
    private var clock = 1_000_000_000_000L
    private fun open() = NotifyTrace(file, CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined) { clock }

    @After
    fun close() {
        folder.deleteRecursively()
    }

    @Test
    fun whatIsAddedIsThereAfterARestartInOrder() {
        open().apply { add("push: one"); clock += 5; add("push: two\nlines") }
        val again = open().apply { load() }
        assertEquals(listOf(TraceLine(clock - 5, "push: one"), TraceLine(clock, "push: two lines")), again.lines.value)
        again.clear()
        assertEquals(emptyList<TraceLine>(), open().apply { load() }.lines.value)
    }

    @Test
    fun aWeekAndFourHundredLinesAreKept() {
        val week = 7L * 24 * 60 * 60 * 1000
        assertEquals(listOf(TraceLine(clock, "new")), trimmedTrace(listOf(TraceLine(clock - week, "old"), TraceLine(clock, "new")), clock))
        val many = (1..500).map { TraceLine(clock + it, "$it") }
        assertEquals((101..500).map { "$it" }, trimmedTrace(many, clock + 500).map { it.what })
    }

    @Test
    fun aBrokenLineIsLeftOut() {
        assertNull(storedTrace(""))
        assertNull(storedTrace("12"))
        assertNull(storedTrace("x push: one"))
        assertEquals(TraceLine(12, "push: one"), storedTrace("12 push: one"))
    }

    @Test
    fun aLineIsShownWithItsTime() {
        assertEquals("01-01 00:00:01  check: done", TraceLine(1_000, "check: done").shown(ZoneOffset.UTC))
    }
}
