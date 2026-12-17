package me.zerot2.talaria.ui

import me.zerot2.talaria.ui.components.launchSafely
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.ui.files.LocalFiles
import me.zerot2.talaria.chat.RemoteFile
import me.zerot2.talaria.ui.theme.AppStyle
import me.zerot2.talaria.ui.theme.Spacing
import net.engawapg.lib.zoomable.rememberZoomState
import net.engawapg.lib.zoomable.zoomable

/**
 * The pictures of a chat on the whole screen: pinch or double-tap to zoom, drag while zoomed,
 * swipe sideways for the next one, Back to close. A picture can be shared or saved as the file
 * it is on the Hermes host, not as the reduced copy the chat shows.
 *
 * @param paths the pictures' paths on the host, in the order the chat shows them
 * @param start which of them to open on
 */
@Composable
fun ImageViewer(paths: List<String>, start: Int, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val loader = LocalMediaLoader.current
    val cache = LocalFiles.current?.cache
    val scope = rememberCoroutineScope()
    val pager = rememberPagerState(initialPage = start.coerceIn(0, (paths.size - 1).coerceAtLeast(0))) { paths.size }
    var notice by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    LaunchedEffect(notice) {
        if (notice != null) {
            delay(2_500)
            notice = null
        }
    }

    /** Reads the picture on screen as it is on the host and hands it to [use]; says so when that fails. */
    fun withOriginal(use: suspend (name: String, file: RemoteFile) -> Boolean) {
        val path = paths.getOrNull(pager.currentPage) ?: return
        if (busy || loader == null) return
        busy = true
        scope.launch {
            val done = try {
                use(path.substringAfterLast('/').ifEmpty { "picture" }, loader.file(path))
            } catch (_: HermesException) {
                false
            } catch (_: IOException) {
                false
            }
            if (!done) notice = R.string.viewer_failed
            busy = false
        }
    }
    // Before Android 10 an app cannot add to the shared pictures without a permission: the system's "save as" does it.
    var saving by remember { mutableStateOf<RemoteFile?>(null) }
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/*")) { target ->
        val file = saving
        saving = null
        if (target != null && file != null) {
            scope.launch {
                val written = withContext(Dispatchers.IO) {
                    try {
                        context.contentResolver.openOutputStream(target)?.use { it.write(file.bytes) } != null
                    } catch (_: IOException) {
                        false
                    }
                }
                notice = if (written) R.string.viewer_saved else R.string.viewer_failed
            }
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(AppStyle.mediaBackdrop)) {
            HorizontalPager(state = pager, modifier = Modifier.fillMaxSize(), key = { paths[it] }) { page ->
                ViewerPage(paths[page], onDismiss)
            }
            Row(
                modifier = Modifier.fillMaxWidth().background(AppStyle.mediaBackdrop.copy(alpha = 0.45f)).systemBarsPadding().padding(horizontal = Spacing.extraSmall),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onDismiss) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.action_close), tint = AppStyle.onMediaBackdrop) }
                Text(
                    text = if (paths.size > 1) stringResource(R.string.viewer_position, pager.currentPage + 1, paths.size) else "",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium,
                    color = AppStyle.onMediaBackdrop,
                )
                if (busy) CircularProgressIndicator(Modifier.size(20.dp), color = AppStyle.onMediaBackdrop, strokeWidth = 2.dp)
                IconButton(
                    onClick = {
                        withOriginal { name, file ->
                            val shared = cache?.share(safeName(name)) { it.writeBytes(file.bytes) } ?: return@withOriginal false
                            // A grant to read this one file, for whichever app the user picks.
                            val address = FileProvider.getUriForFile(context, "${context.packageName}.files", shared)
                            val send = Intent(Intent.ACTION_SEND)
                                .setType(file.mime.takeIf { it.startsWith("image/") } ?: "image/*")
                                .putExtra(Intent.EXTRA_STREAM, address)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                            context.startActivity(Intent.createChooser(send, null))
                            true
                        }
                    },
                ) { Icon(painterResource(R.drawable.ic_share), stringResource(R.string.action_share), tint = AppStyle.onMediaBackdrop) }
                IconButton(
                    onClick = {
                        withOriginal { name, file ->
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                val saved = withContext(Dispatchers.IO) { saveToPictures(context, safeName(name), file) }
                                if (saved) notice = R.string.viewer_saved
                                saved
                            } else {
                                saving = file
                                saveAs.launchSafely(safeName(name), context)
                                true
                            }
                        }
                    },
                ) { Icon(painterResource(R.drawable.ic_download), stringResource(R.string.action_save_picture), tint = AppStyle.onMediaBackdrop) }
            }
            notice?.let {
                Text(
                    text = stringResource(it),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .systemBarsPadding()
                        .padding(Spacing.extraLarge)
                        .background(AppStyle.mediaBackdrop.copy(alpha = 0.7f), MaterialTheme.shapes.small)
                        .padding(horizontal = 14.dp, vertical = Spacing.small),
                    color = AppStyle.onMediaBackdrop,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@Composable
private fun ViewerPage(path: String, onDismiss: () -> Unit) {
    val loader = LocalMediaLoader.current
    // The copy the chat shows, until one sharp enough to zoom into has been read. false = cannot be shown.
    val picture by key(loader, path) {
        produceState<Any?>(initialValue = loader?.cached(path)) {
            val sharp: Bitmap? = try {
                loader?.loadLarge(path)
            } catch (_: HermesException) {
                null
            }
            if (sharp != null) value = sharp.asImageBitmap() else if (value == null) value = false
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when (val shown = picture) {
            is ImageBitmap -> ZoomPicture(shown, path.substringAfterLast('/'), onDismiss)
            null -> CircularProgressIndicator(color = AppStyle.onMediaBackdrop)
            else -> Text(stringResource(R.string.viewer_failed), color = AppStyle.onMediaBackdrop)
        }
    }
}

/** A name that is only a name: what the host calls the file decides nothing about where it is written. */
private fun safeName(name: String): String = name.replace(Regex("[^A-Za-z0-9._-]"), "_").takeLast(80).trimStart('.').ifEmpty { "picture" }

/** Adds the picture to the device's own pictures, in a folder of the app's name. Android 10 and later. */
private fun saveToPictures(context: Context, name: String, file: RemoteFile): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return false
    val resolver = context.contentResolver
    val entry = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, name)
        put(MediaStore.Images.Media.MIME_TYPE, file.mime.takeIf { it.startsWith("image/") } ?: "image/jpeg")
        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Talaria")
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val address = resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), entry) ?: return false
    return try {
        resolver.openOutputStream(address)?.use { it.write(file.bytes) } ?: throw IOException("no stream")
        resolver.update(address, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        true
    } catch (_: IOException) {
        resolver.delete(address, null, null)
        false
    }
}

@Composable
internal fun ZoomPicture(image: ImageBitmap, name: String, onBackdrop: (() -> Unit)? = null) {
    val zoom = rememberZoomState(maxScale = 6f)
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    Image(image, name, Modifier.fillMaxSize().onSizeChanged { viewport = it }.zoomable(zoom, onTap = { tap ->
        if (onBackdrop != null && outsidePhoto(tap, viewport, IntSize(image.width, image.height),
                zoom.scale, Offset(zoom.offsetX, zoom.offsetY))) onBackdrop()
    }), contentScale = ContentScale.Fit)
}

// Image fills the pager page, but only its centered, scaled bitmap is part of the photo.
internal fun outsidePhoto(tap: Offset, viewport: IntSize, image: IntSize, scale: Float, pan: Offset): Boolean {
    if (viewport.width <= 0 || viewport.height <= 0) return false
    val fit = minOf(viewport.width.toFloat() / image.width, viewport.height.toFloat() / image.height)
    val center = Offset(viewport.width / 2f, viewport.height / 2f) + pan
    return kotlin.math.abs(tap.x - center.x) > image.width * fit * scale / 2 ||
        kotlin.math.abs(tap.y - center.y) > image.height * fit * scale / 2
}

/** Draft images are already on the device. Never look them up by filename on the host. */
@Composable
internal fun DraftGallery(images: List<PickedImage>, start: Int, close: () -> Unit) {
    val pager = rememberPagerState(initialPage = start) { images.size }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(AppStyle.mediaBackdrop)) {
            HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { index ->
                ZoomPicture(images[index].preview, images[index].outgoing.name, close)
            }
            Row(Modifier.fillMaxWidth().background(AppStyle.mediaBackdrop.copy(alpha = .55f)).systemBarsPadding()
                .padding(horizontal = Spacing.medium), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.viewer_position, pager.currentPage + 1, images.size),
                    Modifier.weight(1f), color = AppStyle.onMediaBackdrop)
                IconButton(onClick = close) {
                    Icon(painterResource(R.drawable.ic_close), stringResource(R.string.action_close), tint = AppStyle.onMediaBackdrop)
                }
            }
        }
    }
}
