package me.zerot2.talaria.ui.transcript

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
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
import java.util.UUID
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

@Composable
internal fun rememberVideoCapture(context: Context, dashboard: String, model: TranscriptViewModel): () -> Unit {
    val folder = remember(context) { File(context.cacheDir, "camera/videos") }
    var recording by rememberSaveable(dashboard, model.watchProfile) { mutableStateOf<String?>(null) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val name = recording
        recording = null
        if (name != null) {
            val file = File(folder, name)
            if (result.resultCode != Activity.RESULT_OK) {
                file.delete()
            } else {
                val source = if (file.length() > 0) recordingUri(context, file)
                    else result.data?.data?.takeIf { it.scheme == "content" }
                if (source == null) model.recordingUnavailable()
                model.addRecording(context, source, file)
            }
        }
    }
    fun launch() {
        if (recording != null || !model.canRecordVideo) return
        folder.mkdirs()
        val expiry = System.currentTimeMillis() - 24 * 60 * 60 * 1000L
        folder.listFiles()?.filter { it.lastModified() < expiry }?.forEach { it.delete() }
        val file = File(folder, "video-${UUID.randomUUID()}.mp4")
        val uri = recordingUri(context, file)
        recording = file.name
        val intent = Intent(MediaStore.ACTION_VIDEO_CAPTURE)
            .putExtra(MediaStore.EXTRA_OUTPUT, uri)
            .putExtra(MediaStore.EXTRA_DURATION_LIMIT, 30)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            .apply { clipData = ClipData.newRawUri("video", uri) }
        try {
            launcher.launch(intent)
        } catch (e: RuntimeException) {
            if (e !is ActivityNotFoundException && e !is SecurityException) throw e
            recording = null
            file.delete()
            model.recordingUnavailable()
        }
    }
    return ::launch
}

private fun recordingUri(context: Context, file: File): Uri =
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
