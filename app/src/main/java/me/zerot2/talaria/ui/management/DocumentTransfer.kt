package me.zerot2.talaria.ui.management

import me.zerot2.talaria.ui.components.launchSafely
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import me.zerot2.talaria.R
import me.zerot2.talaria.management.Documents
import me.zerot2.talaria.ui.SECURE_DIALOG
import me.zerot2.talaria.ui.errorText

@Composable
internal fun DocumentTransfer(service: Documents, chats: Boolean, latest: JsonElement?, report: (JsonElement) -> Unit) = key(service) {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val scope = rememberCoroutineScope()
    var opened by remember { mutableStateOf(false) }
    var uploadId by remember { mutableStateOf("") }
    var downloadId by remember { mutableStateOf("") }
    var board by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<Uri?>(null) }
    var requestId by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Exception?>(null) }
    var saved by remember { mutableStateOf(false) }

    fun transfer(action: suspend () -> Unit) {
        if (working) return
        working = true
        error = null
        saved = false
        scope.launch {
            try { action() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e }
            finally { working = false }
        }
    }
    val uploadLabel = stringResource(if (chats) R.string.parity_import_chat else R.string.parity_add_attachment)
    val downloadLabel = stringResource(if (chats) R.string.parity_export_chat else R.string.parity_save_attachment)
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        selected = uri
        requestId = UUID.randomUUID().toString()
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(if (chats) "application/json" else "application/octet-stream")) { uri ->
        if (uri != null) transfer {
            withContext(Dispatchers.IO) {
                val temp = File.createTempFile("transfer-", ".tmp", context.cacheDir)
                try {
                    if (chats) service.exportChat(downloadId, temp) else service.downloadAttachment(downloadId, board.ifBlank { null }, temp)
                    val output = resolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot write document")
                    output.use { out -> temp.inputStream().use { it.copyTo(out) } }
                } finally { temp.delete() }
            }
            saved = true
        }
    }
    TextButton(onClick = { opened = !opened }) { Text(stringResource(R.string.parity_files)) }
    if (opened) Column {
        if (!chats) {
            OutlinedTextField(board, { board = it }, enabled = !working, label = { Text(stringResource(R.string.parity_f_board)) })
            OutlinedTextField(uploadId, { uploadId = it }, enabled = !working, label = { Text(stringResource(R.string.parity_f_task_id)) })
        }
        TextButton(enabled = !working && (chats || uploadId.isNotBlank()), onClick = { open.launchSafely(arrayOf(if (chats) "application/json" else "*/*"), context) }) {
            Text(uploadLabel)
        }
        OutlinedTextField(downloadId, { downloadId = it }, enabled = !working,
            label = { Text(stringResource(if (chats) R.string.parity_f_session_id else R.string.parity_f_attachment_id)) })
        val ids = remember(latest) { suggestedValues(latest, if (chats) "session_id" else "attachment_id") }
        for (id in ids.take(4)) TextButton(onClick = { downloadId = id }, enabled = !working) { Text(id) }
        TextButton(enabled = !working && (if (chats) downloadId.isNotBlank() else (downloadId.toLongOrNull() ?: 0) > 0),
            onClick = { save.launchSafely(if (chats) "chat.json" else "attachment", context) }) { Text(downloadLabel) }
        if (working) LinearProgressIndicator()
        if (saved) Text(stringResource(R.string.native_completed))
        error?.let { Text(errorText(it), color = MaterialTheme.colorScheme.error) }
    }
    selected?.let { uri ->
        AlertDialog(onDismissRequest = { if (!working) selected = null }, properties = SECURE_DIALOG,
            title = { Text(uploadLabel) },
            text = { Column {
                Text(uri.lastPathSegment.orEmpty())
                error?.let { Text(errorText(it), color = MaterialTheme.colorScheme.error) }
            } },
            confirmButton = { TextButton(enabled = !working, onClick = { transfer {
                val read = { resolver.openInputStream(uri) ?: throw IOException("Cannot read document") }
                val response = if (chats) service.importChat(read, requestId) else {
                    val (name, mime) = withContext(Dispatchers.IO) {
                        val fileName = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                            if (it.moveToFirst()) it.getString(0) else null
                        }
                        (fileName ?: "attachment") to (resolver.getType(uri) ?: "application/octet-stream")
                    }
                    service.uploadAttachment(uploadId, board.ifBlank { null }, name, mime, read)
                }
                report(response)
                selected = null
            } }) { Text(uploadLabel) } },
            dismissButton = { TextButton(enabled = !working, onClick = { selected = null }) { Text(stringResource(R.string.action_cancel)) } })
    }
}
