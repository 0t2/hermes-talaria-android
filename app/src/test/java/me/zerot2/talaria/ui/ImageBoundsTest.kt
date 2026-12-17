package me.zerot2.talaria.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageBoundsTest {
    @Test fun backdropFollowsZoomAndPan() {
        val screen = IntSize(400, 800)
        val landscape = IntSize(1600, 800)
        val point = Offset(200f, 250f)
        assertTrue(outsidePhoto(point, screen, landscape, 1f, Offset.Zero))
        assertFalse(outsidePhoto(point, screen, landscape, 2f, Offset.Zero))
        assertTrue(outsidePhoto(point, screen, landscape, 2f, Offset(0f, 80f)))
        assertFalse(outsidePhoto(Offset(0f, 300f), screen, landscape, 1f, Offset.Zero))
        assertTrue(outsidePhoto(Offset(20f, 400f), screen, IntSize(100, 400), 1f, Offset.Zero))
        assertFalse(outsidePhoto(point, IntSize.Zero, landscape, 1f, Offset.Zero))
    }
}
