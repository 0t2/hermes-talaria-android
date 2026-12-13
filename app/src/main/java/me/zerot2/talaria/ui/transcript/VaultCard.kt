package me.zerot2.talaria.ui.transcript

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import me.zerot2.talaria.providers.loginSecret
import me.zerot2.talaria.providers.websiteOrigin
import me.zerot2.talaria.ui.providers.PrivateFill
import me.zerot2.talaria.ui.providers.CredentialSubmit
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import me.zerot2.talaria.R
import me.zerot2.talaria.chat.SecretRequest
import me.zerot2.talaria.ui.SECURE_DIALOG

@Composable
internal fun VaultCard(request: SecretRequest, dashboard: me.zerot2.talaria.auth.Dashboard?, profile: String,
                       answer: (String) -> Unit) = key(request, dashboard, profile) {
    var open by remember { mutableStateOf(false) }
    val login = request.kind == "vault.save_login"
    val origin = if (login) websiteOrigin(request.subject) else null
    val label = stringResource(when (request.kind) {
        "vault.save_login" -> R.string.parity_vault_login
        "vault.unlock_prompt" -> R.string.parity_vault_unlock
        else -> R.string.parity_vault_code
    })
    TextButton(onClick = { open = true }) { Text(listOf(label, profile).filter { it.isNotBlank() }.joinToString(" · ")) }
    if (open) {
        var identifier by remember { mutableStateOf("") }
        var secret by remember { mutableStateOf("") }
        androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { secret = "" }
        AlertDialog(onDismissRequest = { open = false }, properties = SECURE_DIALOG, title = { Text(label) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                if (profile.isNotBlank()) Text(profile)
                if (login && origin == null) {
                    Text(stringResource(R.string.credentials_failed))
                    return@Column
                }
                Text(origin ?: request.subject)
                if (login) Text(stringResource(R.string.credentials_hint))
                else if (request.prompt.isNotBlank()) Text(request.prompt)
                if (login) OutlinedTextField(identifier, { identifier = it }, singleLine = true,
                    label = { Text(stringResource(R.string.parity_vault_identifier)) })
                OutlinedTextField(secret, { secret = it }, singleLine = true,
                    label = { Text(if (request.kind == "vault.code") label else stringResource(R.string.field_password)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    visualTransformation = PasswordVisualTransformation())
                if (request.kind != "vault.unlock_prompt") PrivateFill(dashboard) { secret = it }
            } }, confirmButton = { CredentialSubmit(stringResource(if (login) R.string.credentials_save else R.string.secret_submit),
                secret.isNotEmpty() && (!login || origin != null && identifier.isNotBlank())) {
                open = false
                answer(if (login) loginSecret(identifier, secret).toString() else secret)
                secret = ""
            } },
            dismissButton = { TextButton(onClick = { open = false; answer("") }) { Text(stringResource(R.string.clarify_skip)) } })
    }
}
