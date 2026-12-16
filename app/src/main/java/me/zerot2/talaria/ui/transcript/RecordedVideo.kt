package me.zerot2.talaria.ui.transcript

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.Presentation
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import me.zerot2.talaria.ui.AttachmentPreparer
import me.zerot2.talaria.ui.MAX_FILE_BYTES
import me.zerot2.talaria.ui.Picked

internal class RecordingUnreadable : IOException()
internal class RecordingSlotsFull : IOException()

internal fun recordingUri(context: Context, file: File): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.files", file)

@androidx.annotation.OptIn(UnstableApi::class)
internal suspend fun prepareRecording(context: Context, preparer: AttachmentPreparer, source: Uri, capture: File, maxBytes: Int = MAX_FILE_BYTES): Picked {
    return try {
        val picked = preparer.prepareDocument(source.toString(), maxBytes)
        if (picked is Picked.Document && picked.file.outgoing.bytes.isNotEmpty() &&
            picked.file.outgoing.mime.startsWith("video/")) return picked
        if (picked !is Picked.Document && picked !is Picked.TooLarge) return picked

        val video = withContext(Dispatchers.IO) {
            val reader = MediaMetadataRetriever()
            try {
                reader.setDataSource(context, source)
                val duration = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
                    ?.takeIf { it > 0 } ?: return@withContext null
                val width = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: return@withContext null
                val height = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: return@withContext null
                val rotation = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                if (width <= 0 || height <= 0) return@withContext null
                VideoShape(duration, if (rotation % 180 == 0) height else width, maxOf(width, height))
            } finally {
                reader.release()
            }
        } ?: return Picked.Unreadable
        val output = File(capture.parentFile, "${capture.nameWithoutExtension}-compressed.mp4")
        try {
            for ((longest, budget) in listOf(1280 to 0.84, 854 to 0.58)) {
                val height = minOf(video.height, (video.height.toLong() * longest / video.longest).toInt()).coerceAtLeast(2)
                val bitrate = ((maxBytes * 8000.0 * budget / video.durationMs) - 160_000)
                    .toInt().coerceIn(110_000, 6_000_000)
                if (export(context, source, output, height - height % 2, bitrate)) {
                    val exported = preparer.prepareDocument(recordingUri(context, output).toString(), maxBytes)
                    if (exported is Picked.Document && exported.file.outgoing.bytes.isNotEmpty()) return exported
                }
                output.delete()
            }
            Picked.TooLarge(capture.name)
        } finally {
            output.delete()
        }
    } catch (e: Exception) {
        if (e is CancellationException) throw e
        Picked.Unreadable
    }
}

private data class VideoShape(val durationMs: Long, val height: Int, val longest: Int)

@androidx.annotation.OptIn(UnstableApi::class)
private suspend fun export(context: Context, source: Uri, output: File, height: Int, bitrate: Int): Boolean =
    withContext(Dispatchers.Main.immediate) {
        suspendCancellableCoroutine { result ->
            val video = VideoEncoderSettings.Builder().setBitrate(bitrate).build()
            val transformer = Transformer.Builder(context)
                .setVideoMimeType(MimeTypes.VIDEO_H264)
                .setAudioMimeType(MimeTypes.AUDIO_AAC)
                .setEncoderFactory(DefaultEncoderFactory.Builder(context).setRequestedVideoEncoderSettings(video).build())
                .addListener(object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                        if (result.isActive) result.resume(true)
                    }

                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                        if (result.isActive) result.resume(false)
                    }
                }).build()
            val item = EditedMediaItem.Builder(MediaItem.fromUri(source))
                .setEffects(Effects(emptyList(), listOf(Presentation.createForHeight(height))))
                .build()
            try {
                transformer.start(item, output.absolutePath)
                result.invokeOnCancellation {
                    val main = android.os.Looper.getMainLooper()
                    if (android.os.Looper.myLooper() == main) transformer.cancel()
                    else android.os.Handler(main).post { transformer.cancel() }
                }
            } catch (_: IllegalArgumentException) {
                if (result.isActive) result.resume(false)
            } catch (_: IllegalStateException) {
                if (result.isActive) result.resume(false)
            }
        }
    }
