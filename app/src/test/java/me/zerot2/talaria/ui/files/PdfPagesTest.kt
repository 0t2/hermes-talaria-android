package me.zerot2.talaria.ui.files

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfPagesTest {
    @Test fun ordinaryPagesKeepTheRequestedWidth() {
        assertEquals(1200 to 1600, pdfBitmapSize(600, 800, 1200))
    }

    @Test fun aTallPageFitsWithoutChangingItsAspectRatio() {
        val (width, height) = pdfBitmapSize(600, 12000, 1600)!!
        assertTrue(height <= 4096)
        assertEquals(20.0, height.toDouble() / width, 0.1)
    }

    @Test fun thePixelBudgetAppliesEvenBelowTheHeightLimit() {
        val (width, height) = pdfBitmapSize(600, 1500, 1600)!!
        assertTrue(width < 1600)
        assertTrue(width * height <= 4 * 1024 * 1024)
        assertEquals(2.5, height.toDouble() / width, 0.01)
    }

    @Test fun extremePageSizesAndAnUnmeasuredViewportAreHandled() {
        assertEquals(1 to 4096, pdfBitmapSize(1, Int.MAX_VALUE, 1600))
        assertNull(pdfBitmapSize(600, 800, 0))
        assertNull(pdfBitmapSize(0, 800, 1600))
    }
}
