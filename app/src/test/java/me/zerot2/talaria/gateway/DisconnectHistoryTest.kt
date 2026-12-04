package me.zerot2.talaria.gateway

import org.junit.Assert.*
import org.junit.Test

class DisconnectHistoryTest {
    @Test fun onlyTenRecentFailuresRetainTheirTimeCategoryAndUptime() {
        val history = DisconnectHistory()
        repeat(13) { history.record(java.io.IOException("private host and ticket"), 3_900_000_000L, it.toLong()) }
        val snapshot = history.state.value
        assertEquals(13, snapshot.total)
        assertEquals((12L downTo 3L).toList(), snapshot.recent.map { it.atMillis })
        assertTrue(snapshot.recent.all { it.reason == "I/O" && it.uptimeSeconds == 3L })
    }
}
