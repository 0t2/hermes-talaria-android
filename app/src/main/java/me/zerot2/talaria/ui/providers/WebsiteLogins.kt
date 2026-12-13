package me.zerot2.talaria.ui.providers

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.providers.WebsiteLogin
import me.zerot2.talaria.providers.WebsiteVault
import me.zerot2.talaria.providers.websiteOrigin
import me.zerot2.talaria.ui.SECURE_DIALOG

@Composable
internal fun WebsiteLogins(dash: Dashboard, profile: String) = key(dash, dash.session.accountScope, profile) {
    var open by remember { mutableStateOf(false) }
    TextButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.credentials_title) + " ›") }
    if (open) WebsiteLoginDialog(dash, profile) { open = false }
}

@Composable
private fun WebsiteLoginDialog(dash: Dashboard, profile: String, close: () -> Unit) {
    val vault = remember { WebsiteVault(dash.session, dash.socketHttp, profile) }
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<WebsiteLogin>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<WebsiteLogin?>(null) }
    var site by remember { mutableStateOf("") }
    var identifier by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    fun refresh(change: suspend () -> Unit = {}) {
        if (busy) return
        busy = true
        failed = false
        scope.launch {
            try {
                change()
                adding = false
                removing = null
                items = vault.list()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed = true }
            finally { busy = false }
        }
    }
    LaunchedEffect(vault) { refresh() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { password = "" }
    val row = removing
    val origin = websiteOrigin(site.trim())
    AlertDialog(
        properties = SECURE_DIALOG, onDismissRequest = close,
        title = { Text(stringResource(R.string.credentials_title) + " · " + profile) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (busy) LinearProgressIndicator()
                if (failed) Text(stringResource(R.string.credentials_failed), color = MaterialTheme.colorScheme.error)
                if (row != null) {
                    Text(stringResource(R.string.credentials_remove))
                    Text(row.origin)
                } else if (adding) {
                    Text(stringResource(R.string.credentials_hint))
                    OutlinedTextField(site, { site = it }, singleLine = true, enabled = !busy,
                        label = { Text(stringResource(R.string.credentials_site)) }, isError = site.isNotBlank() && origin == null,
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false))
                    if (origin != null) Text(origin)
                    OutlinedTextField(identifier, { identifier = it }, singleLine = true, enabled = !busy,
                        label = { Text(stringResource(R.string.credentials_user)) }, keyboardOptions = KeyboardOptions(autoCorrectEnabled = false))
                    OutlinedTextField(password, { password = it }, singleLine = true, enabled = !busy,
                        label = { Text(stringResource(R.string.credentials_password)) }, visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false))
                    if (!busy) PrivateFill(dash) { password = it }
                } else {
                    if (items?.isEmpty() == true) Text(stringResource(R.string.credentials_empty))
                    for (item in items.orEmpty()) {
                        Text(item.origin)
                        TextButton(enabled = !busy, onClick = { removing = item }) { Text(stringResource(R.string.chat_delete)) }
                    }
                    TextButton(enabled = !busy, onClick = { refresh() }) { Text(stringResource(R.string.files_reload)) }
                }
            }
        },
        confirmButton = {
            when {
                row != null -> CredentialSubmit(stringResource(R.string.chat_delete), !busy) { refresh { vault.remove(row) } }
                adding -> CredentialSubmit(stringResource(R.string.credentials_save),
                    !busy && origin != null && identifier.isNotBlank() && password.isNotEmpty()) {
                    val value = password
                    password = ""
                    refresh { vault.add(site, identifier, value) }
                }
                else -> TextButton(enabled = !busy && items != null, onClick = { adding = true }) {
                    Text(stringResource(R.string.credentials_save))
                }
            }
        },
        dismissButton = {
            TextButton(onClick = close) { Text(stringResource(R.string.action_close)) }
        },
    )
}
