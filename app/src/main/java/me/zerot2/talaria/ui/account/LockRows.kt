package me.zerot2.talaria.ui.account

import androidx.compose.material3.ListItemDefaults
import androidx.compose.ui.graphics.Color
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import me.zerot2.talaria.ui.components.AppListItem
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.fragment.app.FragmentActivity
import me.zerot2.talaria.Preferences
import me.zerot2.talaria.R
import me.zerot2.talaria.security.LOCK_AFTER_CHOICES
import me.zerot2.talaria.ui.authenticate
import me.zerot2.talaria.ui.canLock

@Composable
private fun lockAfterText(seconds: Int): String =
    if (seconds == 0) stringResource(R.string.lock_after_at_once) else pluralStringResource(R.plurals.lock_after_minutes, seconds / 60, seconds / 60)

/**
 * The app lock: on or off, after how long, and whether notifications still say what they are
 * about while it is on.
 *
 * @param onChanged the lock was turned on or off
 */
@Composable
fun LockRows(preferences: Preferences, onChanged: () -> Unit) {
    val activity = LocalActivity.current as? FragmentActivity
    val possible = activity != null && canLock(activity)
    val prompt = stringResource(R.string.lock_prompt)
    var choosing by remember { mutableStateOf(false) }
    AppListItem(
        modifier = Modifier.settingSearchTarget(R.string.lock_setting).toggleable(
            value = preferences.appLock,
            enabled = possible || preferences.appLock,
            role = Role.Switch,
            onValueChange = { on ->
                // Either way the phone's lock is asked once: turning it on proves it works, turning it off is not for a passer-by.
                if (activity != null && possible) {
                    authenticate(activity, prompt) { proved ->
                        if (proved) {
                            preferences.useAppLock(on)
                            onChanged()
                        }
                    }
                }
            },
        ),
        headlineContent = { Text(stringResource(R.string.lock_setting)) },
        supportingContent = { Text(stringResource(if (possible || preferences.appLock) R.string.lock_setting_help else R.string.lock_setting_unavailable)) },
        trailingContent = { Switch(checked = preferences.appLock, onCheckedChange = null, enabled = possible || preferences.appLock) },
    )
    if (preferences.appLock) {
        AppListItem(
            modifier = Modifier.settingSearchTarget(R.string.lock_after).clickable { choosing = true },
            headlineContent = { Text(stringResource(R.string.lock_after)) },
            supportingContent = { Text(lockAfterText(preferences.lockAfterSeconds)) },
        )
        // Notifications are only shortened while the lock is on: without it the choice is not offered.
        AppListItem(
            modifier = Modifier.settingSearchTarget(R.string.lock_hide_notifications)
                .toggleable(value = preferences.hideNotificationText, role = Role.Switch, onValueChange = preferences::hideNotifications),
            headlineContent = { Text(stringResource(R.string.lock_hide_notifications)) },
            supportingContent = { Text(stringResource(R.string.lock_hide_notifications_help)) },
            trailingContent = { Switch(checked = preferences.hideNotificationText, onCheckedChange = null) },
        )
    }
    if (choosing) {
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text(stringResource(R.string.lock_after)) },
            text = {
                Column {
                    for (seconds in LOCK_AFTER_CHOICES) {
                        AppListItem(
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier.clickable {
                                preferences.lockAfter(seconds)
                                choosing = false
                            },
                            leadingContent = { RadioButton(selected = preferences.lockAfterSeconds == seconds, onClick = null) },
                            headlineContent = { Text(lockAfterText(seconds)) },
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choosing = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}
