package me.zerot2.talaria.ui.providers

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import androidx.fragment.app.FragmentActivity
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.privateinbox.Inbox
import me.zerot2.talaria.privateinbox.InboxDialog
import me.zerot2.talaria.ui.authenticate
import me.zerot2.talaria.ui.canLock
import me.zerot2.talaria.ui.maskedSemantics

/** Inbox plaintext must never reach the editable node, keyboard or accessibility tree. */
internal class CredentialInput {
    val typed = TextFieldState()
    var picked by mutableStateOf<String?>(null)
        private set
    val hasValue get() = picked != null || typed.text.isNotEmpty()
    val hasNonBlankValue get() = !picked.isNullOrBlank() || typed.text.isNotBlank()
    fun value() = picked ?: typed.text.toString()

    fun replace(value: String? = null) {
        typed.edit { replace(0, length, "") }
        picked = value
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CredentialField(input: CredentialInput, label: String, dash: Dashboard?, enabled: Boolean = true) {
    if (input.picked == null) {
        OutlinedSecureTextField(
            state = input.typed, enabled = enabled,
            modifier = Modifier.fillMaxWidth().maskedSemantics { input.typed.text.length },
            label = { Text(label) },
            textObfuscationMode = TextObfuscationMode.Hidden,
        )
    } else {
        Row(Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.private_inbox) + "  ••••••••", Modifier.weight(1f))
            TextButton(enabled = enabled, onClick = { input.replace() }) { Text(stringResource(R.string.action_remove)) }
        }
    }
    if (enabled) PrivateFill(dash) { input.replace(it) }
}

@Composable
private fun PrivateFill(dash: Dashboard?, fill: (String) -> Unit) {
    if (dash == null) return
    val account = dash.session.accountScope
    if (account.isEmpty()) return
    var open by remember(dash, account) { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text(stringResource(R.string.environment_pick)) }
    if (open) {
        val inbox = remember(dash, account) { Inbox(dash.dashboard, { dash.session.accountScope == account }) }
        InboxDialog(account, inbox, null, pick = { if (dash.session.accountScope == account) fill(it) }) { open = false }
    }
}

/** A system PIN challenge can stop our activity. Keep only this form while it is in progress. */
internal class CredentialVerification {
    private var pending by mutableStateOf<Any?>(null)
    val asking get() = pending != null

    fun begin(onSuccess: () -> Unit): (Boolean) -> Unit {
        val token = Any()
        pending = token
        return { success ->
            if (pending === token) {
                pending = null
                if (success) onSuccess()
            }
        }
    }

    fun cancel() { pending = null }
}

/** Verify with the system lock when configured. A stale callback cannot submit after disposal. */
@Composable
internal fun CredentialSubmit(
    label: String, enabled: Boolean, verification: CredentialVerification = remember { CredentialVerification() },
    submit: () -> Unit,
) {
    val activity = LocalActivity.current as? FragmentActivity
    val title = stringResource(R.string.credentials_pending)
    val latest by rememberUpdatedState(submit)
    val allowed by rememberUpdatedState(enabled)
    DisposableEffect(activity, verification) { onDispose { verification.cancel() } }
    TextButton(enabled = enabled && !verification.asking, onClick = {
        if (activity != null && canLock(activity)) {
            authenticate(activity, title, verification.begin { if (allowed) latest() })
        } else submit()
    }) { Text(label) }
}
