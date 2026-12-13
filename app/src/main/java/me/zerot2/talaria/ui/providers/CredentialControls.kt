package me.zerot2.talaria.ui.providers

import androidx.activity.compose.LocalActivity
import androidx.compose.material3.Text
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

@Composable
internal fun PrivateFill(dash: Dashboard?, fill: (String) -> Unit) {
    if (dash == null) return
    val account = dash.session.accountScope
    if (account.isEmpty()) return
    var open by remember(dash, account) { mutableStateOf(false) }
    TextButton(onClick = { open = true }) { Text("🔒 " + stringResource(R.string.private_inbox)) }
    if (open) {
        val inbox = remember(dash, account) { Inbox(dash.dashboard, { dash.session.accountScope == account }) }
        InboxDialog(account, inbox, null, pick = { if (dash.session.accountScope == account) fill(it) }) { open = false }
    }
}

/** Verify with the system lock when configured. A stale callback cannot submit after disposal. */
@Composable
internal fun CredentialSubmit(label: String, enabled: Boolean, submit: () -> Unit) {
    val activity = LocalActivity.current as? FragmentActivity
    val title = stringResource(R.string.credentials_pending)
    var asking by remember { mutableStateOf(false) }
    val latest by rememberUpdatedState(submit)
    val allowed by rememberUpdatedState(enabled)
    DisposableEffect(activity) { onDispose { asking = false } }
    TextButton(enabled = enabled && !asking, onClick = {
        if (activity != null && canLock(activity)) {
            asking = true
            authenticate(activity, title) { success ->
                val valid = asking && allowed
                asking = false
                if (valid && success) latest()
            }
        } else submit()
    }) { Text(label) }
}
