package me.zerot2.talaria.ui.management

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import me.zerot2.talaria.R
import me.zerot2.talaria.management.Management
import me.zerot2.talaria.ui.SECURE_DIALOG
import me.zerot2.talaria.ui.errorText

@Composable
internal fun DisplayInstallDialog(service: Management, close: () -> Unit, done: (JsonObject) -> Unit) {
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var prompt by remember { mutableStateOf<CompletableDeferred<String>?>(null) }
    var lines by remember { mutableStateOf(emptyList<String>()) }
    var error by remember { mutableStateOf<Exception?>(null) }
    AlertDialog(onDismissRequest = close, properties = SECURE_DIALOG,
        title = { Text(stringResource(R.string.parity_install_display_service)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(stringResource(R.string.native_profile_scope, service.profile ?: stringResource(R.string.native_profile_current)))
            if (busy) LinearProgressIndicator()
            for (line in lines) Text(line)
            error?.let { Text(errorText(it), color = MaterialTheme.colorScheme.error) }
        } }, confirmButton = { TextButton(enabled = !busy, onClick = {
            busy = true
            error = null
            scope.launch {
                try {
                    val result = service.installDisplay({ lines = lines.takeLast(79) + it }) {
                        val request = CompletableDeferred<String>()
                        prompt = request
                        try { request.await() } finally { prompt = null }
                    }
                    done(result)
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = e }
                finally { busy = false }
            }
        }) { Text(stringResource(R.string.parity_install_display_service)) } },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.action_close)) } })
    prompt?.let { request ->
        var value by remember(request) { mutableStateOf("") }
        AlertDialog(onDismissRequest = { request.complete("") }, properties = SECURE_DIALOG,
            title = { Text(stringResource(R.string.secret_title_sudo)) },
            text = { OutlinedTextField(value, { value = it }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(), label = { Text(stringResource(R.string.field_password)) }) },
            confirmButton = { TextButton(onClick = { request.complete(value) }) { Text(stringResource(R.string.clarify_submit)) } },
            dismissButton = { TextButton(onClick = { request.complete("") }) { Text(stringResource(R.string.action_cancel)) } })
    }
}
