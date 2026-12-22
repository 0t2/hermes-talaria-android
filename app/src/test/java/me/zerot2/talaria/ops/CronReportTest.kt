package me.zerot2.talaria.ops

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CronReportTest {
    @Test fun newestFinishedSessionMustBelongToTheJobAndProfile() {
        val match = CronRun("right", title = "Digest", source = "cron", endedAt = 10.0, profile = "writer", jobId = "daily")
        val excluded = listOf(
            match.copy(id = "other", profile = "another"), match.copy(id = "no-profile", profile = null),
            match.copy(id = "same-name", jobId = "another"), match.copy(id = "missing", jobId = null),
            match.copy(id = "script", source = "cron_output"), match.copy(id = "running", endedAt = null),
            match.copy(id = "held", schedulerOwned = true),
        )
        assertNull(excluded.latestReportRun("daily", "writer"))
        assertEquals(match, (excluded + match + match.copy(id = "older")).latestReportRun("daily", "writer"))
    }
}
