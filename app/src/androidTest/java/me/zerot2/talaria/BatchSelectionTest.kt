package me.zerot2.talaria

import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import me.zerot2.talaria.integration.shareGrants
import me.zerot2.talaria.ui.AttachmentPreparer
import me.zerot2.talaria.ui.transcript.needsBatch
import org.junit.Assert.*
import org.junit.Test

class BatchSelectionTest {
    @Test fun mixedOriginalsAreDescribedInOrderWithoutDecodingOrTruncation() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preparer = AttachmentPreparer(context.contentResolver)
        val folder = File(context.cacheDir, "shared-snapshots").apply { mkdirs() }
        val files = List(24) { index ->
            val ext = listOf("jpg", "mp4", "txt")[index % 3]
            File.createTempFile("mixed-", ".$ext", folder).apply { writeText("fixture $index") }
        }
        try {
            val uris = files.map { FileProvider.getUriForFile(context, "${context.packageName}.files", it).toString() }
            val items = preparer.describeDocuments(uris + uris.first())
            assertEquals(files.map { it.name }, items.map { it.name })
            assertEquals(files.map { it.length() }, items.map { it.size })
            assertTrue(items.needsBatch(4, 4))
            val clip = requireNotNull(shareGrants(items))
            assertEquals(items.size, clip.itemCount)
            items.forEachIndexed { index, original ->
                val item = clip.getItemAt(index)
                assertEquals(original.uri, item.uri.toString())
                assertNull(item.intent)
                assertNull(item.text)
            }
            items.forEachIndexed { index, item ->
                assertEquals("fixture $index", preparer.open(item.uri).bufferedReader().use { it.readText() })
            }
        } finally {
            files.forEach { it.delete() }
        }
    }
}
