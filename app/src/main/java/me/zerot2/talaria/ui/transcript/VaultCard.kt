package me.zerot2.talaria.ui.transcript

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.zerot2.talaria.R
import me.zerot2.talaria.chat.SecretRequest
import me.zerot2.talaria.ui.SECURE_DIALOG

@Composable
internal fun VaultCard(request: SecretRequest, answer: (String) -> Unit) = key(request.id) {
    var open by remember { mutableStateOf(false) }
    val login = request.kind == "vault.save_login"
    val label = stringResource(when (request.kind) {
        "vault.save_login" -> R.string.parity_vault_login
        "vault.unlock_prompt" -> R.string.parity_vault_unlock
        else -> R.string.parity_vault_code
    })
    TextButton(onClick = { open = true }) { Text(label) }
    if (open) {
        var identifier by remember { mutableStateOf("") }
        var secret by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { open = false }, properties = SECURE_DIALOG, title = { Text(label) },
            text = { Column {
                Text(request.subject)
                if (request.prompt.isNotBlank()) Text(request.prompt)
                if (login) OutlinedTextField(identifier, { identifier = it }, singleLine = true,
                    label = { Text(stringResource(R.string.parity_vault_identifier)) })
                OutlinedTextField(secret, { secret = it }, singleLine = true,
                    label = { Text(if (request.kind == "vault.code") label else stringResource(R.string.field_password)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
                    visualTransformation = PasswordVisualTransformation())
            } }, confirmButton = { TextButton(enabled = secret.isNotEmpty() && (!login || identifier.isNotBlank()), onClick = {
                open = false
                answer(if (login) buildJsonObject { put("identifier", identifier); put("password", secret) }.toString() else secret)
            }) { Text(stringResource(R.string.secret_submit)) } },
            dismissButton = { TextButton(onClick = { open = false; answer("") }) { Text(stringResource(R.string.clarify_skip)) } })
    }
}
