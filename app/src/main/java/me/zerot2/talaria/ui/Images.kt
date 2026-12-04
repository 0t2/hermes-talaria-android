package me.zerot2.talaria.ui

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.provider.OpenableColumns
import android.util.LruCache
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.chat.MediaApi
import me.zerot2.talaria.chat.OutgoingFile
import me.zerot2.talaria.chat.OutgoingImage
import me.zerot2.talaria.chat.RemoteFile

/** Longest side, in pixels, a picture is shown or sent with. Larger ones are scaled down. */
private const val MAX_SIDE = 1568

/** Pictures from the Hermes host, decoded and kept in memory for as long as there is room. */
class MediaLoader private constructor(
    private val api: MediaApi,
    private val sessionId: String?,
    private val cache: LruCache<ImagePath, Bitmap>,
) {
    private data class ImagePath(val sessionId: String?, val path: String)

    constructor(api: MediaApi, sessionId: String? = null) : this(api, sessionId, object : LruCache<ImagePath, Bitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: ImagePath, value: Bitmap) = value.byteCount
    })

    fun forSession(id: String) = if (id == sessionId) this else MediaLoader(api, id, cache)

    fun cached(path: String): ImageBitmap? = cache.get(ImagePath(sessionId, path))?.asImageBitmap()

    /**
     * A file as it is on the host, not decoded and not kept: for sharing a picture as it was
     * made, and for pages the agent wrote.
     *
     * @throws HermesException
     */
    suspend fun file(path: String, chat: String? = null): RemoteFile = api.read(path, chat ?: sessionId)

    /**
     * A picture for looking at closely: up to [maxSide] pixels on its long side, and not kept
     * with the ones the chat shows.
     *
     * @return null when the file is not a picture the device can decode
     * @throws HermesException
     */
    suspend fun loadLarge(path: String, maxSide: Int = 4096): Bitmap? {
        val file = api.read(path, sessionId)
        return withContext(Dispatchers.Default) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(file.bytes, 0, file.bytes.size, bounds)
            val options = BitmapFactory.Options().apply {
                // Round up, so the long side ends at or under maxSide: a 48 MP photo decoded at
                // full size is too large for a canvas to draw.
                var sample = 1
                while (maxOf(bounds.outWidth, bounds.outHeight) / sample > maxSide) sample *= 2
                inSampleSize = sample
            }
            BitmapFactory.decodeByteArray(file.bytes, 0, file.bytes.size, options)
        }
    }

    /** Remembers a picture the app itself just sent to [path], so it is not read back. */
    fun remember(path: String, picture: Bitmap, chat: String? = sessionId) {
        cache.put(ImagePath(chat, path), picture)
    }

    /**
     * @return null when the file is not a picture the device can decode
     * @throws HermesException
     */
    suspend fun load(path: String): ImageBitmap? {
        cached(path)?.let { return it }
        val file = api.read(path, sessionId)
        val bitmap = withContext(Dispatchers.Default) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(file.bytes, 0, file.bytes.size, bounds)
            val options = BitmapFactory.Options().apply {
                // Powers of two: the largest reduction that keeps the long side at or above the limit.
                inSampleSize = Integer.highestOneBit(maxOf(1, maxOf(bounds.outWidth, bounds.outHeight) / MAX_SIDE))
            }
            BitmapFactory.decodeByteArray(file.bytes, 0, file.bytes.size, options)
        } ?: return null
        remember(path, bitmap)
        return bitmap.asImageBitmap()
    }
}

/** A picture the user picked, ready to send, with what to show for it meanwhile. */
class PickedImage(val outgoing: OutgoingImage, val bitmap: Bitmap) {
    val preview: ImageBitmap = bitmap.asImageBitmap()
}

/** Keeps the wire bytes of a restored JPEG or PNG while decoding only a small preview. */
internal suspend fun restoredPicture(name: String, bytes: ByteArray): PickedImage? = withContext(Dispatchers.Default) {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outMimeType !in setOf("image/jpeg", "image/png")) return@withContext null
    val options = BitmapFactory.Options().apply {
        inSampleSize = Integer.highestOneBit(maxOf(1, maxOf(bounds.outWidth, bounds.outHeight) / MAX_SIDE))
    }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.let { PickedImage(OutgoingImage(name, bytes), it) }
}

/** A file the user picked that is not a picture, read and ready to send. */
class PickedFile(
    val outgoing: OutgoingFile,
    /** The text itself, when the file is a long paste turned into a file: it can still be edited or put back. */
    val pastedText: String? = null,
) {
    val name: String get() = outgoing.name
}

/**
 * [name] is too large for a message, and the agent works in Docker with no host folder mounted
 * (`terminal.docker_volumes`), so it cannot be sent to the host for it either.
 */
class HostUploadNeedsVolume(val name: String, val maxBytes: Int) : Exception()

/** A picked document too large for a message, left where it is until it is sent to the host. */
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
            var name = address.lastPathSegment?.substringAfterLast('/').orEmpty()
            var size = -1L
            resolver.query(address, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { row ->
                if (row.moveToFirst()) {
                    row.getString(0)?.takeIf { it.isNotBlank() }?.let { name = it }
                    if (!row.isNull(1)) size = row.getLong(1)
                }
            }
            if (name.isEmpty()) name = "file-${counter.incrementAndGet()}"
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
    onClick: (() -> Unit)? = LocalOpenPicture.current?.let { open -> { open(path) } },
) {
    val loader = LocalMediaLoader.current
    val result by key(loader, path) {
        produceState<Any?>(initialValue = loader?.cached(path)) {
            if (value == null) value = try {
                loader?.load(path) ?: false
            } catch (_: HermesException) {
                false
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
