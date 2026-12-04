package me.zerot2.talaria.ui.files

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import androidx.media3.common.MediaItem
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.effect.Presentation
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.inspector.frame.FrameExtractor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.zerot2.talaria.ops.FilesApi

/** One small, memory-only cache per dashboard/profile. Relative paths belong to their chat. */
internal class VideoThumbnails(private val api: FilesApi) {
    private val frames = object : LruCache<Pair<String?, String>, Bitmap>(6 * 1024 * 1024) {
        override fun sizeOf(key: Pair<String?, String>, value: Bitmap) = value.allocationByteCount
    }
    private val decoder = Mutex()

    fun cached(path: String, sessionId: String?): Bitmap? = frames.get(sessionId to path)

    @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
    suspend fun load(context: Context, path: String, sessionId: String?): Bitmap? = decoder.withLock {
        cached(path, sessionId)?.let { return@withLock it }
        // The inspector is thread-confined. Media3 does the network and decoding work asynchronously.
        withContext(Dispatchers.Main.immediate) {
            try {
                val address = api.streamAddress(path, sessionId)
                val source = DefaultMediaSourceFactory(OkHttpDataSource.Factory(api.player))
                val size = Presentation.createForWidthAndHeight(640, 360, Presentation.LAYOUT_SCALE_TO_FIT_WITH_CROP)
                FrameExtractor.Builder(context.applicationContext, MediaItem.fromUri(address.toString()))
                    .setMediaSourceFactory(source)
                    .setEffects(listOf(size))
                    .build().use { extractor ->
                        extractor.thumbnail.await().bitmap.also { frames.put(sessionId to path, it) }
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // A missing frame (for example an unsupported decoder) still leaves the video playable.
                null
            }
        }
    }
}
