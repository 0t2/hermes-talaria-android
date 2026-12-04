package me.zerot2.talaria

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.runBlocking
import me.zerot2.talaria.ui.restoredPicture
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HistoryAttachmentsTest {
    @Test fun buildsAPreviewWithoutReencodingTheRestoredPhoto() = runBlocking {
        val original = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)
        val bytes = ByteArrayOutputStream().use { stream ->
            original.compress(Bitmap.CompressFormat.PNG, 100, stream)
            stream.toByteArray()
        }
        original.recycle()
        val picture = checkNotNull(restoredPicture("original.png", bytes))
        try {
            assertEquals("original.png", picture.outgoing.name)
            assertArrayEquals(bytes, picture.outgoing.bytes)
            assertEquals(24, picture.bitmap.width)
            assertNull(restoredPicture("corrupt.png", byteArrayOf(1, 2, 3)))
        } finally {
            picture.bitmap.recycle()
        }
    }
}
