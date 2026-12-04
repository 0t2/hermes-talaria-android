package me.zerot2.talaria.ui.transcript

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TableColumnsTest {
    private fun assertShares(expected: List<Float>, actual: List<Float>) {
        assertEquals(expected.size, actual.size)
        expected.zip(actual).forEach { (e, a) -> assertEquals(e, a, 0.001f) }
        assertEquals(1f, actual.sum(), 0.001f)
    }

    @Test fun aTimeColumnGetsRoomForItsWholeRangeFromTheWiderColumns() {
        // "9:30–11:00" needs 30% of the width; the sample gave it 24%.
        val fitted = fitColumns(listOf(0.24f, 0.38f, 0.38f), listOf(0.30f, 0.20f, 0.22f))
        assertEquals(0.30f, fitted[0], 0.001f)
        assertTrue(fitted[1] >= 0.20f && fitted[2] >= 0.22f)
        assertEquals(1f, fitted.sum(), 0.001f)
    }

    @Test fun columnsWithRoomEnoughKeepTheirShares() {
        assertShares(listOf(0.3f, 0.3f, 0.4f), fitColumns(listOf(0.3f, 0.3f, 0.4f), listOf(0.1f, 0.1f, 0.1f)))
    }

    @Test fun oneVeryLongWordTakesAtMostFortyPercent() {
        val fitted = fitColumns(listOf(0.2f, 0.4f, 0.4f), listOf(0.9f, 0.1f, 0.1f))
        assertEquals(0.4f, fitted[0], 0.001f)
        assertEquals(1f, fitted.sum(), 0.001f)
    }

    @Test fun wordsTooWideForTheTableShareItInProportion() {
        val third = 1f / 3
        assertShares(listOf(third, third, third), fitColumns(listOf(0.2f, 0.3f, 0.5f), listOf(0.4f, 0.4f, 0.4f)))
        // Two that fit keep their minimum; the rest goes to the column with room to spare.
        assertShares(listOf(0.4f, 0.6f), fitColumns(listOf(0.3f, 0.7f), listOf(0.4f, 0.4f)))
    }
}
