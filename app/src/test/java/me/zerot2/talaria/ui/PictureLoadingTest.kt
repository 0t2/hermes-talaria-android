package me.zerot2.talaria.ui

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.zerot2.talaria.cache.PictureCache
import me.zerot2.talaria.cache.SharedReads
import org.junit.Assert.assertEquals
import org.junit.Test

class PictureLoadingTest {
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
            assertEquals("other profile", reads.get(path.copy(profile = "home")) { "other profile" })
            assertEquals("other chat", reads.get(path.copy(session = "second")) { "other chat" })
            first.cancelAndJoin()
            ended.await()
        }
    }
}
