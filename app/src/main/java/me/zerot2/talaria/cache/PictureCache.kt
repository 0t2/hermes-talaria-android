package me.zerot2.talaria.cache

import android.graphics.Bitmap
import android.util.LruCache
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.chat.MediaApi
import me.zerot2.talaria.chat.RemoteFile

/** One read per key. Scrolling one copy away must not cancel another visible copy's read. */
internal class SharedReads<K, V>(private val scope: CoroutineScope) {
    private class Read<V>(val result: Deferred<V>, var readers: Int = 0)
    private val pending = HashMap<K, Read<V>>()

    suspend fun get(key: K, read: suspend () -> V): V {
        val current = synchronized(pending) {
            pending.getOrPut(key) { Read(scope.async(start = CoroutineStart.LAZY) { read() }) }
                .also { it.readers++ }
        }
        try {
            return current.result.await()
        } finally {
            synchronized(pending) {
                if (--current.readers == 0) {
                    pending.remove(key)
                    current.result.cancel()
                }
            }
        }
    }
}

/** Revalidate once per screen, only when a picture comes into view. */
internal data class Preview<T : Any>(val bitmap: T, val requested: Int, val tag: String?, val revision: Long)

internal suspend fun <T : Any> readPreview(
    saved: Preview<T>?, side: Int, screen: Long, revision: Long,
    read: suspend (String?) -> RemoteFile?, decode: (ByteArray) -> T?,
): Preview<T>? {
    val usable = saved?.takeIf { it.requested >= side }
    if (usable != null && usable.revision >= screen) return usable
    // A larger card needs the bytes even when the file itself hasn't changed.
    val file = try {
        read(usable?.tag)
    } catch (e: HermesException.Server) {
        if (e.status == 403 || e.status == 404) return null
        throw e
    }
    if (file == null) return checkNotNull(usable).copy(revision = revision)
    return decode(file.bytes)?.let { Preview(it, side, file.tag, revision) }
}

/** Different sizes may finish out of order. Prefer a larger copy only of the same file. */
internal fun <T : Any> newestPreview(current: Preview<T>?, result: Preview<T>?, revision: Long): Preview<T>? {
    if (current == null) return result
    if (result != null && current.tag != null && current.tag == result.tag && current.requested != result.requested) {
        val larger = if (current.requested > result.requested) current else result
        return larger.copy(revision = maxOf(current.revision, result.revision))
    }
    return if (current.revision > revision) current else result
}

/** One sign-in. Only the byte budget and the limit on simultaneous picture loads span dashboards. */
internal class PictureCache {
    data class Path(val profile: String?, val session: String?, val path: String)
    private data class Size(val path: Path, val side: Int, val viewer: Boolean)
    private data class Key(val owner: Any, val path: Path)
    private val owner = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val clock = AtomicLong()
    private val files = SharedReads<Path, RemoteFile>(scope)
    private val checks = SharedReads<Pair<Path, String>, RemoteFile?>(scope)
    private val loads = SharedReads<Size, Bitmap?>(scope)
    private var closed = false

    fun newScreen() = clock.incrementAndGet()

    suspend fun file(path: Path, api: MediaApi) = files.get(path) { api.read(path.path, path.session) }

    fun cached(path: Path, side: Int = 0): Bitmap? =
        previews.value.get(Key(owner, path))?.takeIf { it.requested >= side }?.bitmap

    fun remember(path: Path, bitmap: Bitmap) {
        synchronized(previews) {
            if (closed) return
            previews.value.put(Key(owner, path), Preview(bitmap, Int.MAX_VALUE, null, clock.incrementAndGet()))
        }
    }

    suspend fun load(path: Path, side: Int, api: MediaApi, screen: Long?, decode: (ByteArray) -> Bitmap?): Bitmap? {
        val key = Key(owner, path)
        if (screen != null) {
            // A scroll back to a checked preview needn't queue behind downloads.
            val cached = previews.value.get(key)
            if (cached != null && cached.requested >= side && cached.revision >= screen) return cached.bitmap
        }
        return loads.get(Size(path, side, viewer = screen == null)) {
            permits.withPermit {
                if (screen == null) return@withPermit decode(file(path, api).bytes)
                val revision = clock.incrementAndGet()
                val saved = previews.value.get(key)
                val result = readPreview(saved, side, screen, revision, { tag ->
                    if (tag == null) file(path, api)
                    else checks.get(path to tag) { api.readIfChanged(path.path, path.session, tag) }
                }, decode)
                synchronized(previews) {
                    if (closed) return@synchronized null
                    val current = previews.value.get(key)
                    // Another check removed this entry or the LRU evicted it while we read.
                    if (current == null && saved != null) return@synchronized result?.bitmap
                    val chosen = newestPreview(current, result, revision)
                    if (chosen !== current) {
                        if (chosen == null) previews.value.remove(key) else previews.value.put(key, chosen)
                    }
                    chosen?.bitmap
                }
            }
        }
    }

    fun close() {
        scope.cancel()
        synchronized(previews) {
            closed = true
            if (previews.isInitialized()) {
                val cache = previews.value
                for (key in cache.snapshot().keys) if (key.owner === owner) cache.remove(key)
            }
        }
    }

    private companion object {
        // Each wire response includes a base64 copy of the file. Limit the whole load, not just decoding.
        val permits = Semaphore(2)
        val previews = lazy {
            val bytes = minOf(48L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 8).toInt()
            object : LruCache<Key, Preview<Bitmap>>(bytes) {
                override fun sizeOf(key: Key, value: Preview<Bitmap>) = value.bitmap.allocationByteCount
            }
        }
    }
}
