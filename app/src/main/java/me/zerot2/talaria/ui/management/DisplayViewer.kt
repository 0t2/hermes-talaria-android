package me.zerot2.talaria.ui.management

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.*
import me.zerot2.talaria.R
import me.zerot2.talaria.display.BotDisplay
import me.zerot2.talaria.ui.SECURE_DIALOG
import me.zerot2.talaria.ui.errorText

@Composable
internal fun DisplayViewer(display: BotDisplay, dismiss: () -> Unit) {
    val scope = rememberCoroutineScope()
    var viewer by remember { mutableStateOf<BotDisplay.Viewer?>(null) }
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var error by remember { mutableStateOf<Exception?>(null) }
    var retry by remember { mutableIntStateOf(0) }
    var switching by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(owner, display, retry) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            error = null
            try {
                withContext(Dispatchers.Default) {
                    display.observe(ready = { viewer = it }) { frame ->
                        bitmap = Bitmap.createBitmap(frame.pixels, frame.width, frame.height, Bitmap.Config.ARGB_8888)
                    }
                }
            } catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e }
            finally { bitmap = null; viewer = null; text = "" }
        }
    }
    val live = viewer
    val held = live?.holding?.collectAsState()?.value == true
    AlertDialog(onDismissRequest = dismiss, properties = SECURE_DIALOG,
        title = { Text(stringResource(R.string.native_display)) },
        text = { Column {
            val image = bitmap
            if (image != null) Image(image.asImageBitmap(), stringResource(R.string.native_display),
                Modifier.fillMaxWidth().aspectRatio(image.width.toFloat() / image.height)
                    .pointerInput(live, held, image.width, image.height) {
                        if (held) detectTapGestures { p ->
                            try { live.click((p.x / size.width * image.width).toInt(), (p.y / size.height * image.height).toInt()) }
                            catch (e: Exception) { error = e }
                        }
                    })
            else if (error == null) CircularProgressIndicator()
            error?.let { Text(errorText(it), color = MaterialTheme.colorScheme.error) }
            if (live == null && error != null) TextButton(onClick = { retry++ }) { Text(stringResource(R.string.action_retry)) }
            if (live != null && image != null) {
                TextButton(enabled = !switching, onClick = {
                    switching = true
                    scope.launch {
                        try { live.control(!held) }
                        catch (e: CancellationException) { throw e }
                        catch (e: Exception) { error = e }
                        finally { switching = false }
                    }
                }) { Text(stringResource(if (held) R.string.display_release else R.string.display_take)) }
                if (held) {
                    OutlinedTextField(text, { text = it.take(256) }, label = { Text(stringResource(R.string.display_text)) }, singleLine = true)
                    Row {
                        TextButton(enabled = text.isNotEmpty(), onClick = {
                            try {
                                text.codePoints().forEach { live.key(if (it <= 255) it else 0x01000000 or it) }
                                text = ""
                            } catch (e: Exception) { error = e }
                        }) { Text(stringResource(R.string.action_send)) }
                        TextButton(onClick = { try { live.key(0xff0d) } catch (e: Exception) { error = e } }) { Text("↵") }
                        TextButton(onClick = { try { live.key(0xff08) } catch (e: Exception) { error = e } }) { Text("⌫") }
                    }
                }
            }
        } },
        confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.action_close)) } })
}
