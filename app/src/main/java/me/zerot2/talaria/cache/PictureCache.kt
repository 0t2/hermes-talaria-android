package me.zerot2.talaria.cache

import android.graphics.Bitmap
import android.util.LruCache
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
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

/** One sign-in. Only the byte budget and the limit on simultaneous picture loads span dashboards. */
internal class PictureCache {
    data class Path(val profile: String?, val session: String?, val path: String)
    private data class Size(val path: Path, val side: Int, val viewer: Boolean)
    private data class Key(val owner: Any, val path: Path)
    private class Preview(val bitmap: Bitmap, val requested: Int)

    private val owner = Any()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val files = SharedReads<Path, RemoteFile>(scope)
    private val loads = SharedReads<Size, Bitmap?>(scope)
    private var closed = false

    fun cached(path: Path, side: Int = 0): Bitmap? =
        previews.value.get(Key(owner, path))?.takeIf { it.requested >= side }?.bitmap

    fun remember(path: Path, bitmap: Bitmap, side: Int = Int.MAX_VALUE) {
        synchronized(previews) {
            if (closed) return
            val key = Key(owner, path)
            if ((previews.value.get(key)?.requested ?: 0) <= side) previews.value.put(key, Preview(bitmap, side))
        }
    }

    suspend fun load(path: Path, side: Int, viewer: Boolean, decode: suspend () -> Bitmap?): Bitmap? =
        loads.get(Size(path, side, viewer)) {
            permits.withPermit {
                if (!viewer) cached(path, side)?.let { return@withPermit it }
                decode()?.also { if (!viewer) remember(path, it, side) }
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
            object : LruCache<Key, Preview>(bytes) {
                override fun sizeOf(key: Key, value: Preview) = value.bitmap.allocationByteCount
            }
        }
    }
}
