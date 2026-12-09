package me.zerot2.talaria.ui.files

import me.zerot2.talaria.ui.components.launchSafely
import me.zerot2.talaria.ui.theme.Spacing
import me.zerot2.talaria.ui.theme.AppStyle
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.text.format.Formatter
import android.webkit.MimeTypeMap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.chat.isImagePath
import me.zerot2.talaria.ops.Fetched
import me.zerot2.talaria.ops.FileCache
import me.zerot2.talaria.ops.FilesApi
import me.zerot2.talaria.ops.TextFile
import me.zerot2.talaria.ops.asksFirst
import me.zerot2.talaria.ops.canEdit
import me.zerot2.talaria.ops.cleanName
import me.zerot2.talaria.ui.ImageViewer
import me.zerot2.talaria.ui.LocalMediaLoader
import me.zerot2.talaria.ui.rememberSessionMedia
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.ui.transcript.MessageMarkdown

/**
 * How the screens reach files on the Hermes host: the routes, for the profile whose files are
 * on screen, and the phone's copies of what was fetched.
 *
 * @param scope whose files these are (dashboard, user, profile): what the copies are filed under
 */
class FileAccess(val api: FilesApi, val cache: FileCache, val scope: String) {
    internal val videoThumbnails = VideoThumbnails(api)
}

/** Provided wherever a file can be opened. */
val LocalFiles = staticCompositionLocalOf<FileAccess?> { null }

/** What a tap on a file path in a chat does, where it does anything: opens the file. */
val LocalOpenPath = staticCompositionLocalOf<((path: String) -> Unit)?> { null }

/** What the viewer shows for a file. */
private sealed interface Shown {
    data object Loading : Shown
    data object PdfDownload : Shown
    class Failed(val error: Throwable) : Shown
    class Text(val file: TextFile, val markdown: Boolean) : Shown
    class Pdf(val file: File) : Shown
    class Media(val address: String) : Shown

    /** A kind the app has no viewer for: offered to other apps. */
    class Other(val size: Long?, val type: String) : Shown
}

/** Something the viewer does with the phone's copy of the file. */
private enum class With { PreviewPdf, OpenWith, Share, Save }

/**
 * A file on the Hermes host, opened on the whole screen in the viewer for its kind. Every kind
 * has the same menu: open with another app, share, save to the device, copy the path, and for
 * text read whole, edit.
 *
 * @param path as the server knows it, or as a reply wrote it
 * @param sessionId the chat [path] comes from, if it comes from one: a relative path then means that chat's folder
 * @param onFolder [path] turned out to be a folder
 * @param onChanged the file was saved
 */
@Composable
fun FileViewer(path: String, sessionId: String? = null, onDismiss: () -> Unit, onFolder: ((String) -> Unit)? = null, onChanged: () -> Unit = {}) {
    if (isImagePath(path)) {
        val loader = rememberSessionMedia(sessionId)
        CompositionLocalProvider(LocalMediaLoader provides loader) {
            ImageViewer(listOf(path), start = 0, onDismiss = onDismiss)
        }
        return
    }
    val files = LocalFiles.current
    key(files, path, sessionId) {
        FileViewerContent(files, path, sessionId, onDismiss, onFolder, onChanged)
    }
}

@Composable
private fun FileViewerContent(
    files: FileAccess?,
    path: String,
    sessionId: String?,
    onDismiss: () -> Unit,
    onFolder: ((String) -> Unit)?,
    onChanged: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val name = path.trimEnd('/').substringAfterLast('/').ifEmpty { path }
    val extension = name.substringAfterLast('.', "").lowercase()
    var reads by remember { mutableIntStateOf(0) }
    var shown by remember { mutableStateOf<Shown>(Shown.Loading) }
    var menu by remember { mutableStateOf(false) }
    var source by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    var failure by remember { mutableStateOf<Throwable?>(null) }
    var transfer by remember { mutableStateOf<State<Pair<Long, Long?>>?>(null) }
    val progress = transfer?.value
    var work by remember { mutableStateOf<Job?>(null) }
    var asking by remember { mutableStateOf<Pair<With, Long?>?>(null) }
    var saving by remember { mutableStateOf<Fetched?>(null) }
    val noApp = stringResource(R.string.files_no_app)
    val savedText = stringResource(R.string.files_saved_to_device)
    val saveAs = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { target ->
        val fetched = saving
        saving = null
        if (target != null && fetched != null) {
            scope.launch {
                val written = withContext(Dispatchers.IO) {
                    try {
                        context.contentResolver.openOutputStream(target)?.use { out -> fetched.file.inputStream().use { it.copyTo(out) } } != null
                    } catch (_: IOException) {
                        false
                    }
                }
                if (written) notice = savedText else failure = IOException()
            }
        }
    }

    /** Fetches the file, if the phone does not hold it as it is now, and does [what] with the copy. */
    fun with(what: With, asked: Boolean = false) {
        val access = files ?: return
        if (work?.isCompleted == false || asking != null) return
        val preview = what == With.PreviewPdf
        if (preview) shown = Shown.Loading
        work = scope.launch {
            try {
                val size = if (!asked) access.api.info(path, sessionId).size else null
                if (!asked && asksFirst(size, context.isMetered(), upload = false)) {
                    if (preview) shown = Shown.PdfDownload
                    asking = what to size
                    return@launch
                }
                val progress = mutableStateOf(0L to size)
                transfer = progress
                val fetched = access.cache.fetch(access.api, access.scope, path, sessionId, snapshot = !preview) { have, total ->
                    progress.value = have to total
                }
                transfer = null
                when (what) {
                    With.PreviewPdf -> shown = Shown.Pdf(fetched.file)
                    With.Save -> {
                        saving = fetched
                        saveAs.launchSafely(cleanName(name), context)
                    }
                    With.OpenWith, With.Share -> {
                        val address = FileProvider.getUriForFile(context, "${context.packageName}.files", fetched.file)
                        val type = fetched.type.ifEmpty { MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream" }
                        val intent = if (what == With.Share) {
                            Intent.createChooser(Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, address).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)
                        } else {
                            Intent(Intent.ACTION_VIEW).setDataAndType(address, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        try {
                            context.startActivity(intent)
                        } catch (_: ActivityNotFoundException) {
                            notice = noApp
                        }
                    }
                }
            } catch (e: HermesException) {
                when {
                    !preview -> failure = e
                    onFolder != null && e is HermesException.Server && e.status == 400 -> onFolder(path)
                    else -> shown = Shown.Failed(e)
                }
            } catch (e: IOException) {
                if (preview) shown = Shown.Failed(e) else failure = e
            } catch (e: CancellationException) {
                if (preview) shown = Shown.PdfDownload
                throw e
            } finally {
                transfer = null
            }
        }
    }

    LaunchedEffect(reads) {
        if (extension == "pdf" && files != null) {
            with(With.PreviewPdf)
            return@LaunchedEffect
        }
        shown = Shown.Loading
        shown = try {
            when {
                files == null -> Shown.Failed(HermesException.NotHermes())
                extension in FilesApi.STREAMED -> Shown.Media(files.api.streamAddress(path, sessionId).toString())
                else -> {
                    val text = files.api.readText(path, sessionId)
                    if (text.binary) {
                        val info = files.api.info(path, sessionId)
                        Shown.Other(info.size ?: text.byteSize, info.type)
                    } else {
                        Shown.Text(text, markdown = extension in setOf("md", "markdown"))
                    }
                }
            }
        } catch (e: HermesException) {
            // The server says a folder is not a file in two ways, depending on which route was asked.
            if (onFolder != null && e is HermesException.Server && e.status == 400) {
                onFolder(path)
                Shown.Loading
            } else {
                Shown.Failed(e)
            }
        }
    }

    // Text being edited, or null. Leaving with changes asks first.
    var draft by remember(path, reads) { mutableStateOf<String?>(null) }
    var leaving by remember { mutableStateOf(false) }
    var stale by remember { mutableStateOf(false) }
    var storing by remember { mutableStateOf(false) }
    val opened = (shown as? Shown.Text)?.file
    val changed = draft != null && draft != opened?.text

    fun close() {
        if (changed) leaving = true else if (draft != null) draft = null else onDismiss()
    }

    /** Saves the edited text; unless [anyway], only when the file is still what was opened. */
    fun save(anyway: Boolean = false) {
        val access = files ?: return
        val text = draft ?: return
        val before = opened ?: return
        if (storing) return
        storing = true
        scope.launch {
            try {
                if (!anyway) {
                    val now = access.api.readText(path, sessionId)
                    if (now.text != before.text || now.byteSize != before.byteSize) {
                        stale = true
                        return@launch
                    }
                }
                val written = access.api.saveText(path, text, sessionId)
                // What the server wrote must be what was sent, to the byte.
                if (written != text.toByteArray().size.toLong()) failure = IOException("incomplete")
                draft = null
                reads++
                onChanged()
            } catch (e: HermesException) {
                failure = e
            } finally {
                storing = false
            }
        }
    }

    Dialog(onDismissRequest = ::close, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        BackHandler(onBack = ::close)
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.systemBarsPadding().imePadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.extraSmall), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = ::close) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.action_close)) }
                    Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                    when {
                        draft != null -> TextButton(onClick = { save() }, enabled = changed && !storing) { Text(stringResource(R.string.action_save)) }
                        opened != null && canEdit(opened) -> TextButton(onClick = { draft = opened.text }) { Text(stringResource(R.string.action_edit)) }
                    }
                    if (draft == null) {
                        Box {
                            IconButton(onClick = { menu = true }) { Icon(painterResource(R.drawable.ic_more), stringResource(R.string.action_more)) }
                            val clipboard = LocalClipboardManager.current
                            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                @Composable
                                fun item(label: Int, action: () -> Unit) = DropdownMenuItem(
                                    text = { Text(stringResource(label)) },
                                    onClick = {
                                        menu = false
                                        action()
                                    },
                                )
                                if ((shown as? Shown.Text)?.markdown == true) {
                                    item(if (source) R.string.files_show_rendered else R.string.files_show_source) { source = !source }
                                }
                                item(R.string.files_open_with) { with(With.OpenWith) }
                                item(R.string.action_share) { with(With.Share) }
                                item(R.string.action_save_picture) { with(With.Save) }
                                item(R.string.files_copy_path) { clipboard.setText(AnnotatedString(path)) }
                            }
                        }
                    }
                }
                progress?.let { (have, total) ->
                    Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.large), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            if (total != null && total > 0) {
                                LinearProgressIndicator(progress = { (have.toFloat() / total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                            } else {
                                LinearProgressIndicator(Modifier.fillMaxWidth())
                            }
                            Text(Formatter.formatShortFileSize(context, have), style = MaterialTheme.typography.labelSmall)
                        }
                        TextButton(onClick = { work?.cancel() }) { Text(stringResource(R.string.action_cancel)) }
                    }
                }
                notice?.let { Text(it, Modifier.padding(horizontal = Spacing.large, vertical = Spacing.extraSmall), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                Box(Modifier.fillMaxSize()) {
                    val edited = draft
                    when (val file = shown) {
                        Shown.Loading -> if (progress == null) CircularProgressIndicator(Modifier.align(Alignment.Center)) else Unit
                        Shown.PdfDownload -> TextButton(
                            onClick = { with(With.PreviewPdf) },
                            modifier = Modifier.align(Alignment.Center),
                        ) { Text(stringResource(R.string.files_download)) }
                        is Shown.Failed -> Text(
                            text = if ((file.error as? HermesException.Server)?.status == 404) stringResource(R.string.files_not_on_server) else errorText(file.error),
                            modifier = Modifier.align(Alignment.Center).padding(Spacing.roomy),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        is Shown.Text -> when {
                            edited != null -> OutlinedTextField(
                                value = edited,
                                onValueChange = { draft = it },
                                modifier = Modifier.fillMaxSize().padding(Spacing.small),
                                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = AppStyle.codeFont),
                            )
                            file.markdown && !source -> Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.large)) {
                                SelectionContainer { MessageMarkdown(file.file.text, Modifier.fillMaxWidth()) }
                            }
                            else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.large), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                                if (file.file.truncated) {
                                    Text(stringResource(R.string.files_truncated), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                SelectionContainer {
                                    Text(
                                        text = file.file.text,
                                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                                        style = MaterialTheme.typography.bodySmall,
                                        fontFamily = AppStyle.codeFont,
                                    )
                                }
                            }
                        }
                        is Shown.Pdf -> PdfPages(file.file)
                        is Shown.Media -> StreamingPlayer(file.address, files?.api, Modifier.fillMaxSize())
                        is Shown.Other -> Column(
                            modifier = Modifier.align(Alignment.Center).padding(Spacing.roomy),
                            verticalArrangement = Arrangement.spacedBy(Spacing.small),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(painterResource(R.drawable.ic_file), null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(name, style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = listOfNotNull(file.type.ifEmpty { null }, file.size?.let { Formatter.formatShortFileSize(context, it) }).joinToString(" · "),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Text(stringResource(R.string.files_no_viewer), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            TextButton(onClick = { with(With.OpenWith) }) { Text(stringResource(R.string.files_open_with)) }
                        }
                    }
                }
            }
        }
        asking?.let { (what, size) ->
            AlertDialog(
                onDismissRequest = { asking = null },
                text = {
                    Text(
                        if (size != null) stringResource(R.string.files_ask_download, Formatter.formatShortFileSize(context, size))
                        else stringResource(R.string.files_ask_download_unknown),
                    )
                },
                confirmButton = {
                    TextButton(onClick = { asking = null; with(what, asked = true) }) { Text(stringResource(R.string.files_download)) }
                },
                dismissButton = { TextButton(onClick = { asking = null }) { Text(stringResource(R.string.action_cancel)) } },
            )
        }
        if (leaving) {
            AlertDialog(
                onDismissRequest = { leaving = false },
                text = { Text(stringResource(R.string.files_discard_changes)) },
                confirmButton = { TextButton(onClick = { leaving = false; draft = null }) { Text(stringResource(R.string.files_discard)) } },
                dismissButton = { TextButton(onClick = { leaving = false }) { Text(stringResource(R.string.files_keep_editing)) } },
            )
        }
        if (stale) {
            AlertDialog(
                onDismissRequest = { stale = false },
                text = { Text(stringResource(R.string.files_changed_meanwhile)) },
                confirmButton = { TextButton(onClick = { stale = false; save(anyway = true) }) { Text(stringResource(R.string.files_overwrite)) } },
                dismissButton = {
                    Row {
                        TextButton(onClick = { stale = false }) { Text(stringResource(R.string.action_cancel)) }
                        TextButton(onClick = { stale = false; draft = null; reads++ }) { Text(stringResource(R.string.files_reload)) }
                    }
                },
            )
        }
        failure?.let { error ->
            AlertDialog(
                onDismissRequest = { failure = null },
                text = { Text(if (error is HermesException) errorText(error) else stringResource(R.string.files_action_failed)) },
                confirmButton = { TextButton(onClick = { failure = null }) { Text(stringResource(R.string.action_ok)) } },
            )
        }
    }
}

/** Whether the connection in use is one that is paid for by the megabyte. */
internal fun Context.isMetered(): Boolean = getSystemService(ConnectivityManager::class.java)?.isActiveNetworkMetered == true
