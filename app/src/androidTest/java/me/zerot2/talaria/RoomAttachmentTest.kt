package me.zerot2.talaria

import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.RandomAccessFile
import me.zerot2.talaria.groups.MAX_ROOM_FILE_BYTES
import me.zerot2.talaria.ui.groups.RoomFileTooLarge
import me.zerot2.talaria.ui.groups.roomFile
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class RoomAttachmentTest {
    @Test fun sharesThePickerAndDropReadPathAndRejectsOversizedOrMissingFiles() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val folder = File(context.cacheDir, "shared-snapshots").apply { mkdirs() }
        val sample = File.createTempFile("room-drag-fixture-", ".txt", folder)
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", sample)
        try {
            val text = "Room attachment".toByteArray()
            sample.writeBytes(text)
            val file = checkNotNull(roomFile(context.contentResolver, uri))
            assertEquals(sample.name, file.name)
            assertEquals("text/plain", file.mime)
            assertArrayEquals(text, file.bytes)

            RandomAccessFile(sample, "rw").use { it.setLength(MAX_ROOM_FILE_BYTES + 1) }
            val error = assertThrows(RoomFileTooLarge::class.java) { roomFile(context.contentResolver, uri) }
            assertEquals(sample.name, error.name)
            sample.delete()
            assertNull(roomFile(context.contentResolver, uri))
        } finally {
            sample.delete()
        }
    }
}
