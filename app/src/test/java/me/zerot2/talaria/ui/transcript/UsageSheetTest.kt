package me.zerot2.talaria.ui.transcript

import org.junit.Assert.assertEquals
import org.junit.Test

class UsageSheetTest {
    @Test fun aResetIsSaidInWholeMinutesHoursOrDays() {
        val minute = 60_000L
        assertEquals(1L to SpanUnit.Minutes, resetSpan(10_000))
        assertEquals(30L to SpanUnit.Minutes, resetSpan(1_800_500))
        assertEquals(59L to SpanUnit.Minutes, resetSpan(60 * minute - 1))
        assertEquals(1L to SpanUnit.Hours, resetSpan(89 * minute))
        assertEquals(23L to SpanUnit.Hours, resetSpan(24 * 60 * minute - 1))
        assertEquals(2L to SpanUnit.Days, resetSpan(50 * 60 * minute))
    }
}
