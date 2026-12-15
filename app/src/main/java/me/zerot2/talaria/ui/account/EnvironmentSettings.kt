package me.zerot2.talaria.ui.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.SessionState
import me.zerot2.talaria.management.EnvironmentRequestFailed
import me.zerot2.talaria.management.EnvironmentVariable
import me.zerot2.talaria.management.EnvironmentVariables
import me.zerot2.talaria.management.isEnvironmentMask
import me.zerot2.talaria.management.uppercaseEnvironmentName
import me.zerot2.talaria.management.validEnvironmentValue
import me.zerot2.talaria.management.validNewEnvironmentName
import me.zerot2.talaria.net.EnvironmentAccessClosed
import me.zerot2.talaria.ui.maskedSemantics
import me.zerot2.talaria.ui.SECURE_DIALOG
import me.zerot2.talaria.ui.SecureWindow
import me.zerot2.talaria.ui.components.BackBar
import me.zerot2.talaria.ui.components.SettingsRow
import me.zerot2.talaria.ui.components.SettingsSwitchRow
import me.zerot2.talaria.ui.theme.Spacing

private sealed interface EnvironmentDialog {
    data object Enable : EnvironmentDialog
    data class Entry(val key: String) : EnvironmentDialog
    data class Edit(val key: String? = null) : EnvironmentDialog
    class Save(val key: String, val value: String, val adding: Boolean) : EnvironmentDialog
    data class Delete(val key: String) : EnvironmentDialog
    class Revealed(val key: String, val value: String) : EnvironmentDialog
}

@Composable
internal fun EnvironmentSettings(
    dash: Dashboard,
    owner: SessionState.SignedIn,
    profile: String?,
    dashboardName: String,
    onBack: () -> Unit,
) {
    SecureWindow()
    val api = remember(dash, owner.server, owner.username, owner.profile, profile) {
        EnvironmentVariables(dash.dashboard, owner, profile)
    }
    val allowed = owner.server.isHttps
    val enabled = owner.environmentEditor && allowed
    val scope = rememberCoroutineScope()
    var rows by remember { mutableStateOf<Map<String, EnvironmentVariable>?>(null) }
    var filter by remember { mutableStateOf("") }
    var dialog by remember { mutableStateOf<EnvironmentDialog?>(null) }
    var notice by remember { mutableStateOf<Int?>(null) }
    var loadError by remember { mutableStateOf<Int?>(null) }
    var work by remember { mutableStateOf<Job?>(null) }
    var resumed by remember { mutableStateOf(false) }
    var writing by remember { mutableStateOf<Job?>(null) }
    var interruptedWrite by remember { mutableStateOf(false) }
    val dashboard = listOf(dashboardName.takeUnless { it in owner.server.value }, owner.server.value)
        .filterNot { it.isNullOrBlank() }.joinToString(" · ")
    val destination = stringResource(R.string.environment_destination, dashboard,
        profile ?: stringResource(R.string.native_profile_current))

    suspend fun load() {
        loadError = null
        rows = try {
            api.list()
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            loadError = environmentProblem(e)
            null
        }
    }

    fun start(action: suspend () -> Unit) {
        if (!resumed || work?.isActive == true) return
        notice = null
        // Publish the job before it runs, including when the action completes without suspending.
        val started = scope.launch(start = CoroutineStart.LAZY) {
            val job = coroutineContext[Job]
            try {
                action()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                notice = environmentProblem(e)
            } finally {
                if (work === job) work = null
            }
        }
        work = started
        started.start()
    }

    suspend fun mutate(success: Int, change: suspend () -> Unit) {
        val job = currentCoroutineContext()[Job]
        writing = job
        try {
            change()
            notice = success
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            notice = if (e is HermesException.Unreachable || (e is EnvironmentRequestFailed && e.uncertain)) {
                R.string.environment_write_uncertain
            } else environmentProblem(e)
        } finally {
            if (writing === job) writing = null
        }
        load()
    }

    LifecycleResumeEffect(api, enabled) {
        resumed = true
        if (enabled) {
            start {
                if (interruptedWrite) {
                    notice = R.string.environment_write_uncertain
                    interruptedWrite = false
                }
                load()
            }
        }
        onPauseOrDispose {
            resumed = false
            if (writing != null) interruptedWrite = true
            writing = null
            work?.cancel()
            work = null
            rows = null
            filter = ""
            dialog = null
            notice = null
            loadError = null
        }
    }

    val activeDialog = dialog
    val busy = work != null
    LaunchedEffect(activeDialog) {
        if (activeDialog is EnvironmentDialog.Revealed) {
            delay(15_000)
            if (dialog === activeDialog) dialog = null
        }
    }

    Scaffold(topBar = { BackBar(stringResource(R.string.environment_settings), onBack) }) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        ) {
            item {
                Text(destination, Modifier.padding(horizontal = Spacing.large, vertical = Spacing.small),
                    style = MaterialTheme.typography.bodyMedium)
                SettingsSwitchRow(
                    title = stringResource(R.string.environment_switch),
                    summary = stringResource(if (allowed) R.string.environment_switch_summary else R.string.environment_https),
                    checked = enabled,
                    enabled = allowed && !busy,
                ) { next ->
                    if (next) dialog = EnvironmentDialog.Enable
                    else start { dash.session.setEnvironmentEditor(owner, false) }
                }
            }
            if (enabled) {
                item {
                    Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.medium)) {
                        TextButton(enabled = rows != null && !busy, onClick = { dialog = EnvironmentDialog.Edit() }) {
                            Text(stringResource(R.string.environment_add))
                        }
                        TextButton(enabled = !busy, onClick = { start { load() } }) {
                            Text(stringResource(R.string.action_refresh))
                        }
                    }
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                }
                notice?.let { message ->
                    item {
                        Text(stringResource(message), Modifier.padding(horizontal = Spacing.large, vertical = Spacing.small))
                    }
                }
                loadError?.takeIf { it != notice }?.let { message ->
                    item {
                        Text(stringResource(message), Modifier.padding(horizontal = Spacing.large, vertical = Spacing.small),
                            color = MaterialTheme.colorScheme.error)
                    }
                }
                rows?.let { variables ->
                    item {
                        OutlinedTextField(
                            value = filter,
                            onValueChange = { filter = it.take(256) },
                            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.large),
                            label = { Text(stringResource(R.string.environment_search)) },
                            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                            singleLine = true,
                        )
                    }
                    val listed = variables.entries
                        .filter { (name, row) -> (row.configured || filter.isNotBlank()) && name.contains(filter.trim(), ignoreCase = true) }
                        .sortedWith(compareByDescending<Map.Entry<String, EnvironmentVariable>> { it.value.configured }.thenBy { it.key })
                    if (listed.isEmpty()) item {
                        Text(stringResource(R.string.environment_empty), Modifier.padding(Spacing.large),
                            style = MaterialTheme.typography.bodyMedium)
                    }
                    items(listed, key = { it.key }) { (name, row) ->
                        SettingsRow(name, enabled = !busy,
                            summary = when {
                                row.isSet -> stringResource(R.string.environment_masked)
                                row.custom -> stringResource(R.string.environment_blank)
                                else -> stringResource(R.string.environment_unset)
                            },
                            onClick = { dialog = EnvironmentDialog.Entry(name) })
                    }
                }
            }
        }
    }

    val dismiss = { dialog = null }
    when (activeDialog) {
        null -> Unit
        EnvironmentDialog.Enable -> EnvironmentConfirm(
            stringResource(R.string.environment_enable), destination + "\n\n" + stringResource(R.string.environment_risk),
            stringResource(R.string.environment_enable), dismiss,
        ) {
            dismiss()
            start { dash.session.setEnvironmentEditor(owner, true) }
        }
        is EnvironmentDialog.Entry -> AlertDialog(
            onDismissRequest = dismiss,
            properties = SECURE_DIALOG,
            title = { Text(activeDialog.key) },
            text = {
                Column {
                    Text(destination)
                    TextButton(onClick = {
                        dismiss()
                        start { dialog = EnvironmentDialog.Revealed(activeDialog.key, api.reveal(activeDialog.key)) }
                    }) { Text(stringResource(R.string.environment_reveal)) }
                    TextButton(onClick = { dialog = EnvironmentDialog.Delete(activeDialog.key) }) {
                        Text(stringResource(R.string.action_remove))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { dialog = EnvironmentDialog.Edit(activeDialog.key) }) {
                    Text(stringResource(R.string.action_edit))
                }
            },
            dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.action_close)) } },
        )
        is EnvironmentDialog.Edit -> EnvironmentForm(activeDialog.key, destination, dismiss) { name, value ->
            dismiss()
            start {
                if (activeDialog.key != null) {
                    dialog = EnvironmentDialog.Save(name, value, adding = false)
                } else {
                    // The catalog is live. Re-read it before treating a name as new.
                    load()
                    val latest = rows ?: return@start
                    val exact = latest[name]?.configured == true
                    if (!exact && latest.entries.any { it.value.configured && it.key.equals(name, ignoreCase = true) }) {
                        notice = R.string.environment_case_collision
                    } else if (exact || value.isEmpty()) {
                        dialog = EnvironmentDialog.Save(name, value, adding = true)
                    } else {
                        mutate(R.string.environment_saved) { api.save(name, value, adding = true) }
                    }
                }
            }
        }
        is EnvironmentDialog.Save -> EnvironmentConfirm(
            stringResource(R.string.environment_confirm_save, activeDialog.key),
            destination + if (activeDialog.value.isEmpty()) "\n\n" + stringResource(R.string.environment_writing_blank) else "",
            stringResource(R.string.action_save), dismiss,
        ) {
            dismiss()
            start {
                mutate(R.string.environment_saved) { api.save(activeDialog.key, activeDialog.value, activeDialog.adding) }
            }
        }
        is EnvironmentDialog.Delete -> EnvironmentConfirm(
            stringResource(R.string.environment_confirm_remove, activeDialog.key), destination,
            stringResource(R.string.action_remove), dismiss,
        ) {
            dismiss()
            start { mutate(R.string.environment_removed) { api.remove(activeDialog.key) } }
        }
        is EnvironmentDialog.Revealed -> AlertDialog(
            onDismissRequest = dismiss,
            properties = SECURE_DIALOG,
            title = { Text(activeDialog.key) },
            text = {
                Text(activeDialog.value.ifEmpty { stringResource(R.string.environment_blank) },
                    Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()))
            },
            confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.action_close)) } },
        )
    }
}

internal fun environmentProblem(error: Exception): Int = when {
    error is EnvironmentAccessClosed -> R.string.environment_switch_summary
    error is EnvironmentRequestFailed && error.status == 429 -> R.string.error_rate_limited
    error is EnvironmentRequestFailed && error.status == 404 -> R.string.environment_missing
    else -> R.string.environment_failed
}

@Composable
internal fun EnvironmentConfirm(title: String, text: String, action: String, dismiss: () -> Unit, confirm: () -> Unit) {
    AlertDialog(onDismissRequest = dismiss, properties = SECURE_DIALOG,
        title = { Text(title) },
        text = { Text(text, Modifier.verticalScroll(rememberScrollState())) },
        confirmButton = { TextButton(onClick = confirm) { Text(action) } },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EnvironmentForm(
    existing: String?, destination: String, dismiss: () -> Unit,
    initialName: String = "", requireValue: Boolean = false, busy: Boolean = false,
    action: Int = R.string.action_save, error: Int? = null,
    save: (String, String) -> Unit,
) {
    var name by remember(existing) { mutableStateOf(existing ?: initialName) }
    val value = remember(existing) { TextFieldState() }
    val verification = remember(existing) { me.zerot2.talaria.ui.providers.CredentialVerification() }
    if (action == R.string.secret_submit) {
        androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) {
            if (!verification.asking) dismiss()
        }
    }
    // Inbox plaintext never enters the editable node, IME or accessibility tree.
    var chosen by remember(existing) { mutableStateOf<String?>(null) }
    var picking by remember { mutableStateOf(false) }
    val dash = me.zerot2.talaria.ui.navigation.LocalWindowDashboard.current
    val account = dash?.session?.accountScope.orEmpty()
    if (picking && dash != null && account.isNotEmpty()) {
        val inbox = remember(dash, account) {
            me.zerot2.talaria.privateinbox.Inbox(dash.dashboard, { dash.session.accountScope == account })
        }
        me.zerot2.talaria.privateinbox.InboxDialog(account, inbox, null, pick = { candidate ->
            if (dash.session.accountScope == account) {
                value.edit { replace(0, length, "") }
                chosen = candidate
            }
        }) { picking = false }
    }
    val invalidName = existing == null && name.isNotEmpty() && !validNewEnvironmentName(name)
    val valueProblem = when {
        !validEnvironmentValue(value.text) -> R.string.environment_value_invalid
        isEnvironmentMask(value.text) -> R.string.environment_value_mask
        else -> null
    }
    AlertDialog(
        onDismissRequest = dismiss,
        properties = SECURE_DIALOG,
        title = { Text(existing ?: stringResource(R.string.environment_add)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Spacing.small),
            ) {
                Text(destination)
                if (existing == null) {
                    OutlinedTextField(name, { name = uppercaseEnvironmentName(it) }, Modifier.fillMaxWidth(), enabled = !busy,
                        label = { Text(stringResource(R.string.environment_name)) }, singleLine = true, isError = invalidName,
                        supportingText = { Text(stringResource(R.string.environment_name_help)) },
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false))
                }
                if (chosen != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                        Text(stringResource(R.string.private_inbox) + "  ••••••••", Modifier.weight(1f))
                        TextButton(enabled = !busy, onClick = { chosen = null }) { Text(stringResource(R.string.action_remove)) }
                    }
                } else OutlinedSecureTextField(
                    state = value, enabled = !busy,
                    modifier = Modifier.fillMaxWidth().maskedSemantics { value.text.length },
                    label = { Text(stringResource(R.string.environment_value)) },
                    textObfuscationMode = TextObfuscationMode.Hidden,
                    isError = valueProblem != null,
                    supportingText = valueProblem?.let { problem -> { Text(stringResource(problem)) } },
                )
                if (account.isNotEmpty()) TextButton(enabled = !busy, onClick = { picking = true }) {
                    Text(stringResource(R.string.environment_pick))
                }
                if (busy) LinearProgressIndicator()
                if (error != null) Text(stringResource(error), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            val enabled = !busy && (!requireValue || chosen != null || value.text.isNotEmpty()) &&
                (existing != null || validNewEnvironmentName(name)) && valueProblem == null
            val submit = { save(name, chosen ?: value.text.toString()) }
            if (action == R.string.secret_submit) {
                me.zerot2.talaria.ui.providers.CredentialSubmit(stringResource(action), enabled, verification, submit)
            } else TextButton(enabled = enabled, onClick = submit) { Text(stringResource(action)) }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
