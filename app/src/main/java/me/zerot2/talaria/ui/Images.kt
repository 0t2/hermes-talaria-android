package me.zerot2.talaria.ui

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.provider.OpenableColumns
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.core.net.toUri
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.cache.PictureCache
import me.zerot2.talaria.chat.MediaApi
import me.zerot2.talaria.chat.OutgoingFile
import me.zerot2.talaria.chat.OutgoingImage
import me.zerot2.talaria.chat.RemoteFile

/** Upper bound for previews and for a picture prepared for sending. */
private const val MAX_SIDE = 1568

/** BitmapFactory rounds a sample down to a power of two. Round the requested reduction up first. */
internal fun pictureSample(longest: Int, maxSide: Int): Int {
    require(maxSide > 0)
    var sample = 1
    while (longest > maxSide.toLong() * sample && sample < (1 shl 30)) sample *= 2
    return sample
}

private fun decodePicture(bytes: ByteArray, side: Int, restored: Boolean = false): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    if (restored && bounds.outMimeType !in setOf("image/jpeg", "image/png")) return null
    val options = BitmapFactory.Options().apply {
        inSampleSize = pictureSample(maxOf(bounds.outWidth, bounds.outHeight), side)
    }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
}

/** All the windows of a sign-in share its reads. The profile and chat are part of every key. */
class MediaLoader internal constructor(
    private val api: MediaApi,
    private val cache: PictureCache,
    private val profile: String?,
    private val sessionId: String? = null,
) {
    constructor(dashboard: Dashboard, profile: String?) :
        this(MediaApi(dashboard.dashboard) { profile }, dashboard.session.pictures, profile)

    private val screen = cache.newScreen()

    fun forSession(id: String) = if (id == sessionId) this else MediaLoader(api, cache, profile, id)

    fun cached(path: String, side: Int = 0): ImageBitmap? =
        cache.cached(PictureCache.Path(profile, sessionId, path), side)?.asImageBitmap()

    /** Original wire bytes for sharing, saving and previews. Only concurrent reads share the bytes. */
    suspend fun file(path: String, chat: String? = null): RemoteFile {
        val key = PictureCache.Path(profile, chat ?: sessionId, path)
        return cache.file(key, api)
    }

    /** A sharp copy for the viewer, never held in the preview cache. */
    suspend fun loadLarge(path: String, maxSide: Int = 4096): Bitmap? =
        cache.load(PictureCache.Path(profile, sessionId, path), maxSide, api, screen = null) {
            decodePicture(it, maxSide)
        }

    /** Remembers a picture the app itself just sent to [path], so it is not read back. */
    fun remember(path: String, picture: Bitmap, chat: String? = sessionId) {
        cache.remember(PictureCache.Path(profile, chat, path), picture)
    }

    suspend fun load(path: String, side: Int = MAX_SIDE): ImageBitmap? =
        cache.load(PictureCache.Path(profile, sessionId, path), side, api, screen) {
            decodePicture(it, side)
        }?.asImageBitmap()
}

/** A picture the user picked, ready to send, with what to show for it meanwhile. */
class PickedImage(val outgoing: OutgoingImage, val bitmap: Bitmap) {
    val preview: ImageBitmap = bitmap.asImageBitmap()
}

/** Keeps the wire bytes of a restored JPEG or PNG while decoding only a small preview. */
internal suspend fun restoredPicture(name: String, bytes: ByteArray): PickedImage? = withContext(Dispatchers.Default) {
    decodePicture(bytes, MAX_SIDE, restored = true)?.let { PickedImage(OutgoingImage(name, bytes), it) }
}

/** A file the user picked that is not a picture, read and ready to send. */
class PickedFile(
    val outgoing: OutgoingFile,
    /** The text itself, when the file is a long paste turned into a file: it can still be edited or put back. */
    val pastedText: String? = null,
) {
    val name: String get() = outgoing.name
}

/** A picked document for a streaming upload, left where it is until it is sent to the host. */
class LargeFile(val uri: String, val name: String, val mime: String, /** -1 when the provider does not say */ val size: Long)

/** What became of a document the user picked. */
sealed interface Picked {
    class Picture(val image: PickedImage) : Picked
    class Document(val file: PickedFile) : Picked

    /** Larger than can be sent. [source] is set for a document, which can still go to the host. */
    class TooLarge(val name: String, val source: LargeFile? = null) : Picked
    data object Unreadable : Picked
}

/** A picked file is larger than can be sent with a message. */
class FileTooLarge(val name: String, val maxBytes: Int = MAX_FILE_BYTES) : Exception()

/**
 * The largest file sent with a message. A file travels base64-encoded in one WebSocket frame,
 * and OkHttp refuses to queue more than 16 MiB on a socket.
 */
const val MAX_FILE_BYTES = me.zerot2.talaria.chat.INLINE_ATTACHMENT_BYTES

/**
 * Turns what the user picked into what is sent. Pictures are scaled down, turned upright and
 * re-encoded as JPEG; other files are read as they are.
 */
class AttachmentPreparer(private val resolver: ContentResolver) {
    private val counter = AtomicInteger()

    /** Reads a picked document as it is, for sending it elsewhere. @throws IOException */
    fun open(uri: String): java.io.InputStream =
        try {
            resolver.openInputStream(uri.toUri()) ?: throw IOException("Cannot open $uri")
        } catch (e: SecurityException) {
            throw IOException(e)
        }

    /**
     * Keeps the right to read a picked document past the screen that picked it, while it waits
     * to be sent. Not every provider grants that; then the screen's grant is what there is.
     */
    fun hold(uri: String) {
        try {
            resolver.takePersistableUriPermission(uri.toUri(), android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
        }
    }

    fun release(uri: String) {
        try {
            resolver.releasePersistableUriPermission(uri.toUri(), android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (_: SecurityException) {
        }
    }

    /** Metadata only. Batch imports never decode the originals or hold their contents in memory. */
    internal suspend fun describeDocuments(uris: List<String>): List<LargeFile> = withContext(Dispatchers.IO) {
        uris.distinct().map { uri ->
            currentCoroutineContext().ensureActive()
            try {
                describeDocument(uri, resolver.getType(uri.toUri()) ?: "application/octet-stream")
            } catch (e: CancellationException) {
                throw e
            } catch (_: RuntimeException) {
                LargeFile(uri, "file-${counter.incrementAndGet()}", "application/octet-stream", -1)
            }
        }
    }

    private fun describeDocument(uri: String, mime: String): LargeFile {
        val address = uri.toUri()
        var name = address.lastPathSegment?.substringAfterLast('/').orEmpty()
        var size = -1L
        resolver.query(address, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { row ->
            if (row.moveToFirst()) {
                row.getString(0)?.takeIf { it.isNotBlank() }?.let { name = it }
                if (!row.isNull(1)) size = row.getLong(1)
            }
        }
        if (name.isEmpty()) name = "file-${counter.incrementAndGet()}"
        return LargeFile(uri, name, mime, size.coerceAtLeast(-1))
    }

    /** Reads a document of any kind. A picture among them is prepared as one. */
    suspend fun prepareDocument(uri: String, maxBytes: Int = MAX_FILE_BYTES): Picked = withContext(Dispatchers.IO) {
        try {
            val address = uri.toUri()
            val mime = resolver.getType(address) ?: "application/octet-stream"
            if (mime.startsWith("image/") && mime != "image/svg+xml") {
                val picture = prepare(uri) ?: return@withContext Picked.Unreadable
                return@withContext if (picture.outgoing.bytes.size > minOf(maxBytes, MAX_FILE_BYTES)) {
                    Picked.TooLarge(picture.outgoing.name)
                } else Picked.Picture(picture)
            }
            val source = describeDocument(uri, mime)
            val name = source.name
            val size = source.size
            if (size > maxBytes) return@withContext Picked.TooLarge(name, LargeFile(uri, name, mime, size))
            // The size a provider reports can be missing or wrong: stop reading at the limit.
            val read = ByteArrayOutputStream()
            val input = resolver.openInputStream(address) ?: return@withContext Picked.Unreadable
            input.use {
                val buffer = ByteArray(64 * 1024)
                while (read.size() <= maxBytes) {
                    val count = it.read(buffer)
                    if (count < 0) break
                    read.write(buffer, 0, count)
                }
            }
            if (read.size() > maxBytes) return@withContext Picked.TooLarge(name, LargeFile(uri, name, mime, size))
            Picked.Document(PickedFile(OutgoingFile(name, mime, read.toByteArray())))
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            Picked.Unreadable
        } catch (_: RuntimeException) {
            // A provider may throw anything: a revoked grant, an unsupported operation, a cursor
            // without the columns asked for.
            Picked.Unreadable
        }
    }

    /** @return null when the picture cannot be read or decoded */
    suspend fun prepare(uri: String, maxSide: Int = MAX_SIDE): PickedImage? = withContext(Dispatchers.IO) {
        try {
            // ImageDecoder applies the photo's stored rotation, which BitmapFactory does not.
            val bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(resolver, uri.toUri())) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val longest = maxOf(info.size.width, info.size.height)
                if (longest > maxSide) {
                    val scale = maxSide.toFloat() / longest
                    decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
                }
            }
            val bytes = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
            PickedImage(OutgoingImage("photo-${counter.incrementAndGet()}.jpg", bytes), bitmap)
        } catch (e: CancellationException) {
            throw e
        } catch (_: IOException) {
            null
        } catch (_: RuntimeException) {
            null
        }
    }
}

/** What a tap on a picture in a chat does, where it does anything: opens the picture on the whole screen. */
val LocalOpenPicture = staticCompositionLocalOf<((path: String) -> Unit)?> { null }

/** How pictures on the Hermes host are loaded; provided at the root of the UI. */
val LocalMediaLoader = staticCompositionLocalOf<MediaLoader?> { null }

@Composable
internal fun rememberSessionMedia(sessionId: String?, parent: MediaLoader? = LocalMediaLoader.current): MediaLoader? =
    remember(parent, sessionId) { if (sessionId == null) parent else parent?.forSession(sessionId) }

/** A picture stored on the Hermes host at [path], loaded when it comes on screen. */
@Composable
fun RemoteImage(
    path: String, modifier: Modifier = Modifier, contentScale: ContentScale = ContentScale.Fit,
    previewSide: Dp = 320.dp,
    onClick: (() -> Unit)? = LocalOpenPicture.current?.let { open -> { open(path) } },
) {
    val loader = LocalMediaLoader.current
    val side = with(LocalDensity.current) { previewSide.roundToPx().coerceIn(1, MAX_SIDE) }
    val result by key(loader, path, side) {
        produceState<Any?>(initialValue = loader?.cached(path, side)) {
            value = try {
                loader?.load(path, side) ?: false
            } catch (_: HermesException) {
                value ?: false
            }
        }
    }
    when (val shown = result) {
        is ImageBitmap -> Image(
            bitmap = shown,
            contentDescription = path.substringAfterLast('/'),
            modifier = modifier
                .widthIn(max = 280.dp)
                .heightIn(max = 320.dp)
                .clip(MaterialTheme.shapes.medium)
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
            contentScale = contentScale,
        )
        null -> Box(modifier.size(96.dp), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
        }
        else -> Text(
            text = stringResource(R.string.transcript_attachment, path.substringAfterLast('/')),
            modifier = modifier.padding(vertical = 2.dp),
            style = MaterialTheme.typography.labelMedium,
        )
    }
}
