package me.zerot2.talaria

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.integration.Incoming
import me.zerot2.talaria.integration.shareAsOriginals
import me.zerot2.talaria.ops.MAX_UPLOAD_BYTES
import me.zerot2.talaria.ui.MAX_FILE_BYTES
import me.zerot2.talaria.ui.LargeFile
import me.zerot2.talaria.ui.transcript.BatchFailures
import me.zerot2.talaria.ui.transcript.needsBatch
import me.zerot2.talaria.ui.transcript.uploadBatch
import org.junit.Assert.*
import org.junit.Test

class UploadBatchTest {
    private fun source(i: Int, mime: String, size: Long = -1) = LargeFile("content://test/$i", "item$i", mime, size)

    @Test fun inlineCapacityIsSeparateForPhotosAndFilesIncludingVideos() {
        val mixed = List(4) { source(it, "image/jpeg") } + List(4) { source(it + 4, "video/mp4") }
        assertFalse(mixed.needsBatch(4, 4))
        assertTrue(mixed.needsBatch(3, 4))
        assertTrue(mixed.needsBatch(4, 3))
        assertTrue((mixed + source(8, "image/svg+xml")).needsBatch(5, 4))
        assertTrue((mixed + source(8, "image/png")).needsBatch(4, 5))
    }

    @Test fun sharedOriginalsKeepTheInlineBoundaryAndReserveSpaceForLongText() {
        val videos = List(4) { source(it, "video/mp4", MAX_FILE_BYTES.toLong()) }
        assertFalse(videos.shareAsOriginals(0))
        assertTrue(videos.shareAsOriginals(1))
        assertTrue(listOf(source(1, "video/mp4", MAX_FILE_BYTES + 1L)).shareAsOriginals(0))
        assertTrue(List(24) { source(it, "image/jpeg") }.shareAsOriginals(0))
        assertFalse(Incoming(text = "only text").needsHost(0, 0))
        assertTrue(Incoming(originals = videos, batch = true).needsHost(4, 4))
    }

    @Test fun continuesAfterFailuresAndDoesNotOpenOversizedFiles() = runBlocking {
        val files = List(80) { source(it, "video/mp4", when (it) {
            2 -> MAX_UPLOAD_BYTES
            4 -> MAX_UPLOAD_BYTES + 1
            else -> -1
        }) }
        val done = mutableListOf<Int>()
        val errors = uploadBatch(files) { index, _ ->
            if (index == 1) throw HermesException.Server(413, null)
            if (index == 6) throw HermesException.Server(500, null)
            done += index
        }
        assertEquals(listOf("item1", "item4", "item6"), (errors as BatchFailures).names)
        assertEquals(files.indices.filterNot { it in listOf(1, 4, 6) }, done)
    }

    @Test fun cancellingStopsTheRestOfTheBatch() = runBlocking {
        var attempts = 0
        try {
            uploadBatch(List(5) { source(it, "image/png") }) { _, _ ->
                attempts++
                throw CancellationException()
            }
            fail("Cancellation was ignored")
        } catch (_: CancellationException) {
            assertEquals(1, attempts)
        }
    }
}
