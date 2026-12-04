package me.zerot2.talaria.ui.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.launch
import me.zerot2.talaria.Preferences
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.ops.HostUploads
import me.zerot2.talaria.ui.components.SettingsRow
import me.zerot2.talaria.ui.components.SettingsSwitchRow
import me.zerot2.talaria.ui.theme.Spacing

/**
 * Where a chat sends a file too large for a message, for the profile the page was opened for.
 *
 * @param account `Session.accountScope`: the folder is chosen per dashboard and user
 * @param onOpenFolder opens a folder of the host in Files, to clean it up
 */
internal class HostUploadSettings(val uploads: HostUploads, val account: String, val onOpenFolder: (String) -> Unit)

/** The folder large files go to, a way to open it in Files, and whether to ask before each upload. */
@Composable
internal fun HostUploadRows(settings: HostUploadSettings, preferences: Preferences) {
    val chosen = preferences.hostUploadFolder(settings.account)
    var plan by remember { mutableStateOf<HostUploads.Plan?>(null) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(settings.uploads, chosen) {
        plan = null
        failed = false
        plan = try {
            settings.uploads.plan(chosen)
        } catch (_: HermesException) {
            failed = true
            null
        }
    }
    var editing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val ready = plan as? HostUploads.Plan.Ready
    SettingsRow(
        title = stringResource(R.string.host_upload_folder),
        summary = when (val now = plan) {
            is HostUploads.Plan.Ready ->
                if (now.agentFolder == now.hostFolder) now.hostFolder
                else stringResource(R.string.host_upload_folder_mounted, now.hostFolder, now.agentFolder)
            HostUploads.Plan.NeedsVolume -> stringResource(R.string.host_upload_folder_needs_volume)
            HostUploads.Plan.Unsupported -> stringResource(R.string.host_upload_folder_unsupported)
            null -> if (failed) stringResource(R.string.error_unreachable) else stringResource(R.string.host_upload_folder_reading)
        },
        onClick = { editing = true },
    )
    if (ready != null) {
        SettingsRow(
            title = stringResource(R.string.host_upload_open),
            summary = stringResource(R.string.host_upload_open_help, ready.hostFolder),
            onClick = {
                scope.launch {
                    // A folder nothing was uploaded to yet is made, so that Files has something to open.
                    try {
                        settings.uploads.prepare(ready)
                    } catch (_: HermesException) {
                    }
                    settings.onOpenFolder(ready.hostFolder)
                }
            },
        )
    }
    SettingsSwitchRow(
        title = stringResource(R.string.host_upload_ask),
        summary = stringResource(R.string.host_upload_ask_help),
        checked = preferences.askBeforeHostUpload,
        onCheckedChange = preferences::chooseAskBeforeHostUpload,
    )
    if (editing) {
        var text by remember { mutableStateOf(chosen ?: ready?.hostFolder.orEmpty()) }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text(stringResource(R.string.host_upload_folder)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    Text(stringResource(R.string.host_upload_folder_help), style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    preferences.chooseHostUploadFolder(settings.account, text)
                    editing = false
                }) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    preferences.chooseHostUploadFolder(settings.account, null)
                    editing = false
                }) { Text(stringResource(R.string.host_upload_folder_default)) }
            },
        )
    }
}
