package me.zerot2.talaria.ui

import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeout
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.cache.PictureCache
import me.zerot2.talaria.cache.Preview
import me.zerot2.talaria.cache.SharedReads
import me.zerot2.talaria.cache.newestPreview
import me.zerot2.talaria.cache.readPreview
import me.zerot2.talaria.chat.RemoteFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class PictureLoadingTest {
    @Test fun anUnchangedPreviewIsValidatedOnlyOnceOnTheNextScreenWithoutDecoding() = runBlocking {
        val saved = Preview(Any(), 600, "first", 1)
        val checked = requireNotNull(readPreview(saved, 300, screen = 2, revision = 3, read = {
            assertEquals(saved.tag, it)
            null
        }) { error("304 must not decode") })
        assertSame(saved.bitmap, checked.bitmap)
        assertEquals(600, checked.requested)
        for (screen in 1L..2L) {
            assertSame(checked, readPreview(checked, 600, screen, revision = 4, read = {
                error("scrolling back into view must reuse this screen's result")
            }) { error("no new bytes") })
        }
    }

    @Test fun anOverwriteReplacesEvenALargerPreviewAndALateAnswerCannotUndoIt() = runBlocking {
        val original = Preview("old", 600, "first", 1)
        val pending = CompletableDeferred<RemoteFile?>()
        val late = async(start = CoroutineStart.UNDISPATCHED) {
            readPreview(original, 600, screen = 2, revision = 3, read = { pending.await() }) { error("304") }
        }
        val updated = readPreview(original, 300, screen = 4, revision = 5, read = {
            assertEquals("first", it)
            RemoteFile("image/png", "new".toByteArray(), "second")
        }) { it.decodeToString() }
        val current = newestPreview(original, updated, 5)
        assertEquals(Preview("new", 300, "second", 5), current)
        pending.complete(null)
        assertSame(current, newestPreview(current, late.await(), 3))
        assertSame(current, newestPreview(current, null, 3))
    }

    @Test fun serversWithoutTagsRefreshOnReopenAndALargerCardAlwaysGetsBytes() = runBlocking {
        val tags = mutableListOf<String?>()
        suspend fun load(old: Preview<String>, side: Int, screen: Long, revision: Long) =
            readPreview(old, side, screen, revision, read = {
                tags += it
                RemoteFile("image/png", "fresh".toByteArray())
            }) { it.decodeToString() }!!
        val first = load(Preview("small", 100, "v1", 2), 300, 1, 3)
        assertEquals(Preview("fresh", 300, null, 3), first)
        assertSame(first, load(first, 300, 1, 4))
        assertEquals(6L, load(first, 300, 5, 6).revision)
        assertEquals(listOf(null, null), tags)
    }

    @Test fun overlappingChecksOfTheSameFileKeepTheLargerPictureAndTheLatestRevision() {
        val large = Preview("large", 600, "v1", 3)
        val small = Preview("small", 300, "v1", 5)
        val expected = large.copy(revision = 5)
        assertEquals(expected, newestPreview(large, small, 5))
        assertEquals(expected, newestPreview(small, large, 3))
    }

    @Test fun aDeletedOrInaccessibleFileNoLongerShowsTheOldPicture() = runBlocking {
        val original = Preview("old", 200, "v1", 1)
        for (status in listOf(403, 404)) {
            val result = readPreview(original, 200, 2, 3, read = { throw HermesException.Server(status, null) }) {
                error("no bytes available")
            }
            assertNull(newestPreview(original, result, 3))
        }
    }

    @Test fun theRoundedUpLongSideStaysInsideThePreviewBudget() {
        assertEquals(1, pictureSample(1568, 1568))
        assertEquals(2, pictureSample(1569, 1568))
        assertEquals(2, pictureSample(3000, 1568))
        assertEquals(4, pictureSample(3137, 1568))
        assertEquals(8, pictureSample(3000, 480))
        assertEquals(1, pictureSample(3000, 4096))
        assertEquals(2, pictureSample(8192, 4096))
    }

    @Test fun concurrentReadersShareOneLoadUntilTheLastOneLeaves() = runBlocking {
        val reads = SharedReads<PictureCache.Path, String>(this)
        val path = PictureCache.Path("work", "first", "plot.png")
        val pending = CompletableDeferred<String>()
        val first = async(start = CoroutineStart.UNDISPATCHED) { reads.get(path) { pending.await() } }
        val second = async(start = CoroutineStart.UNDISPATCHED) { reads.get(path) { error("duplicate read") } }
        first.cancelAndJoin()
        pending.complete("picture")
        assertEquals("picture", second.await())
        assertEquals("new", reads.get(path) { "new" })
    }

    @Test fun aFailedReadReachesBothCallersAndTheNextReadRetries() = runBlocking {
        supervisorScope {
            val reads = SharedReads<String, String>(this)
            val pending = CompletableDeferred<String>()
            val readers = List(2) {
                async(start = CoroutineStart.UNDISPATCHED) {
                    reads.get("plot.png") {
                        check(it == 0) { "duplicate read" }
                        pending.await()
                    }
                }
            }
            pending.completeExceptionally(IOException("offline"))
            for (reader in readers) {
                val failure = runCatching { reader.await() }.exceptionOrNull()
                assertEquals(IOException::class.java, failure?.javaClass)
            }
            assertEquals("online", reads.get("plot.png") { "online" })
        }
    }

    @Test fun profileAndSessionSeparateReadsAndCancellationReleasesTheLoad() = runBlocking {
        val reads = SharedReads<PictureCache.Path, String>(this)
        val path = PictureCache.Path("work", "first", "plot.png")
        val started = CompletableDeferred<Unit>()
        val ended = CompletableDeferred<Unit>()
        val first = async {
            reads.get(path) {
                started.complete(Unit)
                try { awaitCancellation() } finally { ended.complete(Unit) }
            }
        }
        withTimeout(5_000) {
            started.await()
            val second = async(start = CoroutineStart.UNDISPATCHED) { reads.get(path) { error("duplicate read") } }
            assertEquals("other profile", reads.get(path.copy(profile = "home")) { "other profile" })
            assertEquals("other chat", reads.get(path.copy(session = "second")) { "other chat" })
            first.cancelAndJoin()
            assertFalse(ended.isCompleted)
            second.cancelAndJoin()
            ended.await()
            assertEquals("new", reads.get(path) { "new" })
        }
    }
}
