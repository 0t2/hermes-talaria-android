package me.zerot2.talaria.ui.transcript

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import me.zerot2.talaria.providers.loginSecret
import me.zerot2.talaria.providers.websiteOrigin
import me.zerot2.talaria.ui.providers.CredentialInput
import me.zerot2.talaria.ui.providers.CredentialVerification
import me.zerot2.talaria.ui.providers.CredentialField
import me.zerot2.talaria.ui.providers.CredentialSubmit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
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
        val secret = remember { CredentialInput() }
        val verification = remember { CredentialVerification() }
        androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { if (!verification.asking) secret.replace() }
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
                CredentialField(
                    secret, if (request.kind == "vault.code") label else stringResource(R.string.field_password),
                    dashboard.takeUnless { request.kind == "vault.unlock_prompt" },
                )
            } }, confirmButton = { CredentialSubmit(stringResource(if (login) R.string.credentials_save else R.string.secret_submit),
                secret.hasValue && (!login || origin != null && identifier.isNotBlank()), verification) {
                open = false
                answer(if (login) loginSecret(identifier, secret.value()).toString() else secret.value())
                secret.replace()
            } },
            dismissButton = { TextButton(onClick = { open = false; answer("") }) { Text(stringResource(R.string.clarify_skip)) } })
    }
}
