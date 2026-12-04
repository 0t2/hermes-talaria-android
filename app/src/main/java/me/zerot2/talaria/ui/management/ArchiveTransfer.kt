package me.zerot2.talaria.ui.management

import me.zerot2.talaria.ui.components.launchSafely
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import java.io.File
import java.io.IOException
import java.util.zip.ZipException
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.*
import kotlinx.serialization.json.*
import me.zerot2.talaria.R
import me.zerot2.talaria.management.Archives
import me.zerot2.talaria.ui.errorText

@Composable
internal fun ArchiveTransfer(service: Archives, latest: JsonElement?, result: (JsonElement) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var path by remember(service) { mutableStateOf("") }
    val action = latest as? JsonObject
    val jobName = (action?.get("name") as? JsonPrimitive)?.contentOrNull
    val jobPid = (action?.get("pid") as? JsonPrimitive)?.longOrNull
    var progress by remember(latest) { mutableStateOf<JsonObject?>(null) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(latest, owner) {
        (action?.get("archive") as? JsonPrimitive)?.contentOrNull?.let { path = it }
        if (jobPid != null && jobName in setOf("backup", "import", "doctor", "checkpoints-prune")) {
            owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                do {
                    val current = try { service.progress(requireNotNull(jobName), jobPid) }
                        catch (e: CancellationException) { throw e }
                        catch (_: Exception) { null }
                    progress = current
                    if (current?.get("running")?.jsonPrimitive?.booleanOrNull != true) break
                    delay(1200)
                } while (true)
            }
        }
    }
    var importUri by remember { mutableStateOf<Uri?>(null) }
    var downloadPath by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Exception?>(null) }
    fun transfer(block: suspend () -> Unit) {
        working = true
        error = null
        saved = false
        scope.launch {
            try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e }
            finally { working = false }
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val archive = downloadPath
        downloadPath = null
        if (uri != null && archive != null) transfer {
            withContext(Dispatchers.IO) {
                val temp = File.createTempFile("backup-", ".zip", context.cacheDir)
                try {
                    service.download(archive, temp)
                    val output = context.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Cannot write document")
                    output.use { out -> temp.inputStream().use { it.copyTo(out) } }
                } finally { temp.delete() }
            }
            saved = true
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> importUri = uri }
    Column {
        OutlinedTextField(path, { path = it }, label = { Text(stringResource(R.string.native_field_archive)) })
        TextButton(enabled = !working && path.isNotBlank() && !(jobName == "backup" && progress?.get("running")?.jsonPrimitive?.booleanOrNull == true), onClick = {
            downloadPath = path
            save.launchSafely(path.substringAfterLast('/').ifBlank { "backup.zip" }, context)
        }) { Text(stringResource(R.string.native_archive_save)) }
        TextButton(enabled = !working, onClick = { pick.launchSafely(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream"), context) }) {
            Text(stringResource(R.string.native_archive_import))
        }
        progress?.let { status ->
            if (status["running"]?.jsonPrimitive?.booleanOrNull == true) LinearProgressIndicator()
            else (status["exit_code"] as? JsonPrimitive)?.intOrNull?.let { Text(stringResource(R.string.native_exit_code, it)) }
        }
        if (working) LinearProgressIndicator()
        if (saved) Text(stringResource(R.string.native_archive_saved))
        error?.let { Text(if (it is ZipException) stringResource(R.string.native_archive_incomplete) else errorText(it), color = MaterialTheme.colorScheme.error) }
    }
    importUri?.let { uri ->
        AlertDialog(onDismissRequest = { importUri = null },
            title = { Text(stringResource(R.string.native_archive_import)) },
            text = { Text(stringResource(R.string.native_archive_confirm, service.profile ?: stringResource(R.string.native_profile_current))) },
            dismissButton = { TextButton(onClick = { importUri = null }) { Text(stringResource(R.string.action_cancel)) } },
            confirmButton = { TextButton(onClick = {
                importUri = null
                transfer {
                    val response = service.restore("backup.zip", -1) { context.contentResolver.openInputStream(uri) ?: throw IOException("Cannot read archive") }
                    result(response)
                }
            }) { Text(stringResource(R.string.native_import)) } })
    }
}
