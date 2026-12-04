package me.zerot2.talaria.ui.management

import me.zerot2.talaria.ui.components.launchSafely
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.zerot2.talaria.R
import me.zerot2.talaria.ui.AttachmentPreparer
import okio.buffer
import okio.source

@Composable
internal fun ProfileImagePicker(
    selected: Boolean = false,
    trigger: @Composable (choose: () -> Unit) -> Unit = { choose ->
        TextButton(onClick = choose) {
            Text(stringResource(if (selected) R.string.parity_image_ready else R.string.parity_image))
        }
    },
    set: (String) -> Unit,
) {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            try {
                val content = withContext(Dispatchers.IO) {
                    val original = resolver.openInputStream(uri)?.source()?.buffer()?.use {
                        if (it.request(2_000_001)) null else it.readByteArray()
                    }
                    val bytes = original ?: requireNotNull(AttachmentPreparer(resolver)
                        .prepare(uri.toString(), maxSide = 512)).outgoing.bytes
                    Base64.encodeToString(bytes, Base64.NO_WRAP)
                }
                set(content)
                error = false
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = true }
        }
    }
    trigger { picker.launchSafely(arrayOf("image/png", "image/jpeg", "image/webp"), context) }
    if (error) Text(stringResource(R.string.parity_image_invalid))
}

@Composable
internal fun GeneratedImagePreview(data: String, description: Int) {
    val image by produceState<android.graphics.Bitmap?>(null, data) {
        value = withContext(Dispatchers.Default) {
            if (data.length > 14 * 1024 * 1024) return@withContext null
            val bytes = try { Base64.decode(data.substringAfter(','), Base64.DEFAULT) }
                catch (_: IllegalArgumentException) { return@withContext null }
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            if (opts.outWidth <= 0 || opts.outHeight <= 0) return@withContext null
            opts.inSampleSize = Integer.highestOneBit((maxOf(opts.outWidth, opts.outHeight) / 1024).coerceAtLeast(1))
            opts.inJustDecodeBounds = false
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        }
    }
    image?.let { Image(it.asImageBitmap(), stringResource(description), Modifier.fillMaxWidth()) }
}


@Composable
internal fun SaveCompanionArchive(data: String) {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Exception?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) scope.launch {
            working = true
            saved = false
            error = null
            try {
                withContext(Dispatchers.IO) {
                    val output = resolver.openOutputStream(uri, "wt") ?: throw java.io.IOException("Cannot write document")
                    output.use { out ->
                        android.util.Base64InputStream(data.byteInputStream(Charsets.US_ASCII), Base64.DEFAULT).use { it.copyTo(out) }
                    }
                }
                saved = true
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e }
            finally { working = false }
        }
    }
    TextButton(enabled = !working, onClick = { save.launchSafely("companion.zip", context) }) { Text(stringResource(R.string.parity_save_pet)) }
    if (saved) Text(stringResource(R.string.native_completed))
    error?.let { Text(me.zerot2.talaria.ui.errorText(it)) }
}

@Composable
internal fun CompanionAnimation(sheet: kotlinx.serialization.json.JsonObject) {
    fun number(name: String): Int? = (sheet[name] as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()
    val width = number("frameW") ?: return
    val height = number("frameH") ?: return
    if (width <= 0 || height <= 0) return
    val encoded = (sheet["spritesheetBase64"] as? kotlinx.serialization.json.JsonPrimitive)?.content ?: return
    val image by produceState<android.graphics.Bitmap?>(null, encoded) {
        value = withContext(Dispatchers.Default) {
            if (encoded.length > 16 * 1024 * 1024) return@withContext null
            val bytes = try { Base64.decode(encoded, Base64.DEFAULT) } catch (_: IllegalArgumentException) { return@withContext null }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth.toLong() * bounds.outHeight !in 1..16_777_216L) return@withContext null
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }
    }
    val bitmap = image ?: return
    if (width > bitmap.width || height > bitmap.height) return
    val idle = ((sheet["stateRows"] as? kotlinx.serialization.json.JsonObject)?.get("idle") as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull() ?: 0
    val count = ((sheet["framesByState"] as? kotlinx.serialization.json.JsonObject)?.get("idle") as? kotlinx.serialization.json.JsonPrimitive)?.content?.toIntOrNull()
        ?: number("framesPerState") ?: 1
    val frames = count.coerceIn(1, bitmap.width / width)
    val loop = number("loopMs") ?: 1200
    var frame by remember(bitmap) { mutableIntStateOf(0) }
    LaunchedEffect(bitmap, frames, loop) {
        while (frames > 1) {
            kotlinx.coroutines.delay((loop.toLong() / frames).coerceAtLeast(50))
            frame = (frame + 1) % frames
        }
    }
    val source = remember(bitmap) { bitmap.asImageBitmap() }
    val row = idle.coerceIn(0, bitmap.height / height - 1)
    androidx.compose.foundation.Canvas(Modifier.fillMaxWidth().aspectRatio(width.toFloat() / height)) {
        drawImage(source, srcOffset = androidx.compose.ui.unit.IntOffset(frame * width, row * height),
            srcSize = androidx.compose.ui.unit.IntSize(width, height), dstSize = androidx.compose.ui.unit.IntSize(size.width.toInt(), size.height.toInt()))
    }
}
