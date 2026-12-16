package me.zerot2.talaria.ui.transcript

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.widget.VideoView
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.video.FileOutputOptions
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recording
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.camera.view.video.AudioConfig
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import me.zerot2.talaria.R
import me.zerot2.talaria.ui.AttachmentPreparer
import me.zerot2.talaria.ui.PickedImage
import me.zerot2.talaria.ui.ZoomPicture
import java.io.File
import java.util.UUID

private fun Context.allowed(permission: String) =
    ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

/** Owns each capture until the user confirms it. Late callbacks only clean up their files. */
private class CaptureSession(val context: Context) {
    val camera = LifecycleCameraController(context).apply {
        videoCaptureQualitySelector = QualitySelector.from(Quality.HD, FallbackStrategy.lowerQualityOrHigherThan(Quality.HD))
    }
    val executor = ContextCompat.getMainExecutor(context)
    var busy by mutableStateOf(false)
    var recording by mutableStateOf<Recording?>(null)
    var elapsed by mutableIntStateOf(0)
    var failed by mutableStateOf(false)
    var review by mutableStateOf<File?>(null)
    var disposed = false

    fun dispose() {
        disposed = true
        recording?.stop()
        camera.unbind()
        discard()
    }

    fun discard() {
        review?.delete()
        review = null
        failed = false
    }

    private fun finish(file: File, ok: Boolean) {
        busy = false
        recording = null
        if (!disposed && ok && file.length() > 0) review = file
        else {
            file.delete()
            failed = true
        }
    }

    @SuppressLint("MissingPermission") // Both permissions are checked at the point of use.
    fun capture(video: Boolean) {
        if (busy || recording != null || review != null || disposed) return
        if (!context.allowed(Manifest.permission.CAMERA)) {
            failed = true
            return
        }
        busy = true
        elapsed = 0
        val dir = File(context.cacheDir, "camera").apply { mkdirs() }
        val file = File(dir, if (video) "video-${UUID.randomUUID()}.mp4" else "photo-${UUID.randomUUID()}.jpg")
        try {
            if (video) {
                val output = FileOutputOptions.Builder(file).setDurationLimitMillis(30_000).build()
                val audio = AudioConfig.create(context.allowed(Manifest.permission.RECORD_AUDIO))
                val handle = camera.startRecording(output, audio, executor) { event ->
                    when (event) {
                        is VideoRecordEvent.Start -> if (!disposed) busy = false
                        is VideoRecordEvent.Status -> elapsed = (event.recordingStats.recordedDurationNanos / 1_000_000_000).toInt()
                        is VideoRecordEvent.Finalize -> finish(file, !event.hasError() ||
                            event.error == VideoRecordEvent.Finalize.ERROR_DURATION_LIMIT_REACHED)
                    }
                }
                recording = handle
            } else {
                val options = ImageCapture.OutputFileOptions.Builder(file).build()
                camera.takePicture(options, executor, object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(result: ImageCapture.OutputFileResults) = finish(file, true)
                    override fun onError(exception: ImageCaptureException) = finish(file, false)
                })
            }
        } catch (_: RuntimeException) {
            finish(file, false)
        }
    }
}

@Composable
internal fun CaptureDialog(model: TranscriptViewModel, close: () -> Unit) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(context.allowed(Manifest.permission.CAMERA)) }
    var denied by remember { mutableStateOf(false) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        allowed = it
        denied = !it
    }
    LaunchedEffect(Unit) {
        if (!allowed) permission.launch(Manifest.permission.CAMERA)
        // A process killed by the system cannot run its disposal callbacks.
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            val expiry = System.currentTimeMillis() - 24 * 60 * 60 * 1000
            File(context.cacheDir, "camera").listFiles()?.filter { it.isFile && it.lastModified() < expiry }?.forEach { it.delete() }
        }
    }
    if (!allowed) {
        if (!denied) return
        AlertDialog(onDismissRequest = close, text = { Text(stringResource(R.string.capture_permission)) },
            confirmButton = { TextButton(onClick = { permission.launch(Manifest.permission.CAMERA) }) { Text(stringResource(R.string.action_retry)) } },
            dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.action_cancel)) } })
        return
    }
    val session = remember(model) { CaptureSession(context) }
    DisposableEffect(session) { onDispose { session.dispose() } }
    var video by remember { mutableStateOf(!model.canTakePhoto) }
    var audio by remember { mutableStateOf(context.allowed(Manifest.permission.RECORD_AUDIO)) }
    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { audio = it }
    LaunchedEffect(video) { if (video && !audio) microphone.launch(Manifest.permission.RECORD_AUDIO) }
    var photo by remember(session.review) { mutableStateOf<PickedImage?>(null) }
    val file = session.review
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
            when {
                session.failed -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stringResource(R.string.capture_unavailable), color = Color.White)
                    Button(onClick = session::discard) { Text(stringResource(R.string.action_retry)) }
                }
                file != null -> Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                        if (video) ReviewVideo(file) else {
                            LaunchedEffect(file) {
                                photo = AttachmentPreparer(context.contentResolver).prepare(recordingUri(context, file).toString())
                                if (photo == null) session.failed = true
                            }
                            photo?.let { ZoomPicture(it.preview, it.outgoing.name) } ?: CircularProgressIndicator()
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        OutlinedButton(onClick = session::discard) { Text(stringResource(R.string.capture_retake), color = Color.White) }
                        Button(enabled = if (video) model.canRecordVideo else photo != null && model.canTakePhoto,
                            onClick = {
                                if (video) {
                                    session.review = null // The view model now owns the file.
                                    model.addRecording(context.applicationContext, recordingUri(context, file), file)
                                } else photo?.let(model::addPhoto)
                                close()
                            }) { Text(stringResource(R.string.capture_use)) }
                    }
                }
                else -> CaptureView(session, video, audio, model.canTakePhoto, model.canRecordVideo) { film ->
                    video = film
                }
            }
            IconButton(onClick = close, modifier = Modifier.padding(8.dp).background(Color.Black.copy(alpha = .55f), CircleShape)) {
                Icon(painterResource(R.drawable.ic_close), stringResource(R.string.action_close), tint = Color.White)
            }
        }
    }
}

@Composable
private fun ReviewVideo(file: File) {
    val context = LocalContext.current
    var started by remember(file) { mutableStateOf(false) }
    // A platform MediaController opens a focusable window over the review dialog.
    // Keep playback and the retake/use actions in the same accessibility window.
    val view = remember(file) { VideoView(context).apply {
        setVideoPath(file.path)
        setOnPreparedListener { if (!started) seekTo(1) }
        setOnCompletionListener { started = false; seekTo(1) }
    } }
    DisposableEffect(view) { onDispose { view.stopPlayback() } }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AndroidView(factory = { view }, modifier = Modifier.fillMaxSize())
        IconButton(onClick = {
            if (started) view.pause() else view.start()
            started = !started
        }, modifier = Modifier.align(if (started) Alignment.BottomCenter else Alignment.Center)
            .padding(8.dp).size(if (started) 48.dp else 64.dp).background(Color.Black.copy(alpha = .6f), CircleShape)) {
            Icon(painterResource(if (started) R.drawable.ic_pause else R.drawable.ic_play_video),
                if (started) stringResource(R.string.read_aloud_pause) else stringResource(R.string.video_play_inline, file.name),
                tint = Color.White)
        }
    }
}

@Composable
private fun CaptureView(session: CaptureSession, video: Boolean, audio: Boolean, canPhoto: Boolean, canVideo: Boolean,
    mode: (Boolean) -> Unit) {
    val camera = session.camera
    val owner = LocalLifecycleOwner.current
    var ready by remember { mutableStateOf(false) }
    var flip by remember { mutableStateOf(false) }
    var front by remember { mutableStateOf(camera.cameraSelector == CameraSelector.DEFAULT_FRONT_CAMERA) }
    var hasFlash by remember(video, front) { mutableStateOf(false) }
    var flash by remember(video, front) { mutableStateOf(false) }
    DisposableEffect(camera, owner, video, front) {
        var active = true
        ready = false
        val init = camera.initializationFuture
        init.addListener({
            if (active) try {
                init.get()
                val back = camera.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA)
                val selfie = camera.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA)
                flip = back && selfie
                camera.cameraSelector = if (!back || front && selfie) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                camera.setEnabledUseCases(if (video) CameraController.VIDEO_CAPTURE else CameraController.IMAGE_CAPTURE)
                camera.imageCaptureFlashMode = ImageCapture.FLASH_MODE_OFF
                camera.bindToLifecycle(owner)
                hasFlash = camera.cameraInfo?.hasFlashUnit() == true
                ready = true
            } catch (_: Exception) {
                session.failed = true
            }
        }, session.executor)
        onDispose {
            active = false
            camera.unbind()
        }
    }
    val running = session.recording != null
    val idle = ready && !session.busy && !running
    Column(Modifier.fillMaxSize().padding(bottom = 14.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.fillMaxWidth().weight(1f)) {
            AndroidView(factory = { context -> PreviewView(context).apply {
                implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                controller = camera
            } }, modifier = Modifier.fillMaxSize())
            if (hasFlash) IconToggleButton(checked = flash, enabled = idle, onCheckedChange = { enabled ->
                if (video) camera.enableTorch(enabled)
                else camera.imageCaptureFlashMode = if (enabled) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF
                flash = enabled
            }, modifier = Modifier.align(Alignment.TopEnd).padding(8.dp).background(Color.Black.copy(alpha = .55f), CircleShape)) {
                Icon(painterResource(R.drawable.ic_flash), stringResource(R.string.capture_flash),
                    tint = if (flash) Color.Yellow else Color.White)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (film in listOf(false, true)) {
                FilterChip(selected = video == film, enabled = idle && (if (film) canVideo else canPhoto),
                    leadingIcon = { Icon(painterResource(if (film) R.drawable.ic_video_camera else R.drawable.ic_camera),
                        null, Modifier.size(17.dp), tint = if (video == film && idle) MaterialTheme.colorScheme.onSecondaryContainer else Color.White) },
                    onClick = { if (film != video) { session.elapsed = 0; mode(film) } },
                    label = { Text(stringResource(if (film) R.string.attach_video_camera else R.string.attach_camera)) },
                    colors = FilterChipDefaults.filterChipColors(labelColor = Color.White, disabledLabelColor = Color.LightGray))
            }
        }
        if (video) Text((if (audio) "" else stringResource(R.string.capture_muted) + " · ") +
            "0:" + session.elapsed.toString().padStart(2, '0') + " / 0:30", color = Color.White, style = MaterialTheme.typography.labelMedium)
        Box(Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 6.dp), contentAlignment = Alignment.Center) {
            val label = stringResource(when {
                running -> R.string.capture_stop
                video -> R.string.attach_video_camera
                else -> R.string.attach_camera
            })
            IconButton(enabled = ready && !session.busy, onClick = {
                val handle = session.recording
                if (handle != null) {
                    session.busy = true
                    handle.stop()
                } else session.capture(video)
            }, modifier = Modifier.size(74.dp).border(3.dp, Color.White, CircleShape).semantics { contentDescription = label }) {
                Box(Modifier.size(if (running) 32.dp else 60.dp).background(if (video) Color.Red else Color.White,
                    if (running) RoundedCornerShape(6.dp) else CircleShape))
            }
            if (flip) IconButton(onClick = { front = !front }, enabled = idle, modifier = Modifier.align(Alignment.CenterEnd)) {
                Icon(painterResource(R.drawable.ic_flip_camera), stringResource(R.string.capture_flip), tint = Color.White)
            }
        }
    }
}
