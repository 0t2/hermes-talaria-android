package me.zerot2.talaria.ui.account

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.push.DEFAULT_RELAY
import me.zerot2.talaria.push.PluginSetup
import me.zerot2.talaria.push.Push
import me.zerot2.talaria.push.PushProblem
import me.zerot2.talaria.push.PushSetup
import me.zerot2.talaria.push.isUsableRelay
import me.zerot2.talaria.ui.components.AppListItem
import me.zerot2.talaria.ui.components.SettingsRow
import me.zerot2.talaria.ui.components.SettingsSwitchRow
import me.zerot2.talaria.ui.theme.Spacing

/** What is known of the connector plugin on the dashboard's Hermes. */
private sealed interface PluginState {
    data object Checking : PluginState
    data object Missing : PluginState
    data object Unreachable : PluginState
    data class Ready(val setup: PluginSetup) : PluginState
}

/** One line for the row that leads to [PushRows]: on, off, or wanting a look. */
@Composable
internal fun pushSummary(setup: PushSetup?): String = stringResource(
    when {
        setup?.enabled != true -> R.string.push_summary_off
        setup.problem != null || setup.elsewhere.isNotEmpty() -> R.string.push_summary_problem
        else -> R.string.push_summary_on
    },
)

/**
 * Real-time notifications for [dash]: what they need, whether its Hermes has the connector, which
 * distributor app delivers them, where the relay is, and the switch. The app works without any of
 * it, and the page says so first.
 */
@Composable
internal fun PushRows(push: Push, dash: Dashboard) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val setup = push.state.collectAsStateWithLifecycle().value?.dashboards?.get(dash.id) ?: PushSetup()
    val busy = dash.id in push.busy.collectAsStateWithLifecycle().value
    var plugin by remember(dash) { mutableStateOf<PluginState>(PluginState.Checking) }
    var attempt by remember(dash) { mutableIntStateOf(0) }
    LaunchedEffect(dash, attempt) {
        plugin = PluginState.Checking
        plugin = try {
            push.plugin(dash)?.let { PluginState.Ready(it) } ?: PluginState.Missing
        } catch (_: HermesException) {
            PluginState.Unreachable
        }
        // Another phone, or the Hermes Mobile app, may have been paired since: asked while the page is open.
        if (plugin is PluginState.Ready) push.sync(dash.id, verify = true)
    }
    // A distributor installed while the app was away is offered on coming back.
    var installed by remember { mutableStateOf(push.distributors()) }
    LifecycleResumeEffect(push) {
        installed = push.distributors()
        onPauseOrDispose {}
    }
    var picked by rememberSaveable(dash.id) { mutableStateOf<String?>(null) }
    val distributor = picked?.takeIf { it in installed } ?: push.distributor()?.takeIf { it in installed } ?: installed.singleOrNull()
    var relay by rememberSaveable(dash.id, setup.relay) { mutableStateOf(setup.relay) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var confirming by rememberSaveable { mutableStateOf(false) }

    fun turnOn(with: String?, at: String) {
        if (with != null) scope.launch { push.turnOn(dash.id, with, at) }
    }

    Text(
        stringResource(R.string.push_about),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = Spacing.large, vertical = Spacing.medium),
    )
    SettingsRow(
        title = stringResource(R.string.push_plugin),
        summary = when (val known = plugin) {
            PluginState.Checking -> stringResource(R.string.connection_checking)
            PluginState.Missing -> stringResource(R.string.push_plugin_missing)
            PluginState.Unreachable -> stringResource(R.string.push_plugin_unreachable)
            is PluginState.Ready -> stringResource(R.string.push_plugin_ready, known.setup.version)
        },
        trailing = if (plugin is PluginState.Unreachable) {
            { TextButton(onClick = { attempt++ }) { Text(stringResource(R.string.action_retry)) } }
        } else {
            null
        },
    )
    SettingsRow(
        title = stringResource(R.string.push_distributor),
        summary = when {
            installed.isEmpty() -> stringResource(R.string.push_distributor_none)
            distributor == null -> stringResource(R.string.push_distributor_choose)
            else -> appLabel(context, distributor)
        },
        enabled = installed.isNotEmpty(),
    ) { choosing = true }
    SettingsRow(
        title = stringResource(R.string.push_relay),
        summary = relay + "\n" + stringResource(R.string.push_relay_help),
    ) { editing = true }
    SettingsSwitchRow(
        title = stringResource(R.string.push_title),
        summary = when {
            !setup.enabled -> stringResource(R.string.settings_off)
            setup.problem != null -> problemText(setup.problem)
            setup.endpoint == null -> stringResource(R.string.push_state_connecting)
            busy && setup.pairings.isEmpty() -> stringResource(R.string.push_state_pairing)
            else -> stringResource(R.string.push_state_on, setup.pairings.size)
        },
        checked = setup.enabled,
        // Off is always possible; on needs a Hermes that can push and an app to deliver it.
        enabled = setup.enabled || (plugin is PluginState.Ready && distributor != null && isUsableRelay(relay)),
    ) { on ->
        if (on) confirming = true else scope.launch { push.turnOff(dash.id) }
    }
    if (setup.enabled && (setup.problem != null || setup.elsewhere.isNotEmpty())) {
        SettingsRow(
            title = stringResource(R.string.push_pair_again),
            summary = setup.elsewhere.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.push_elsewhere, it.sorted().joinToString(", ")) },
            enabled = distributor != null && !busy,
        ) { turnOn(distributor, relay) }
    }
    Text(
        stringResource(R.string.push_relay_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = Spacing.large, vertical = Spacing.medium),
    )

    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.push_confirm_title)) },
            text = { Text(stringResource(R.string.push_confirm_text)) },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.action_cancel)) } },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    turnOn(distributor, relay)
                }) { Text(stringResource(R.string.push_confirm_action)) }
            },
        )
    }
    if (choosing) {
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text(stringResource(R.string.push_distributor)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    for (app in installed) {
                        AppListItem(
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier.clickable {
                                choosing = false
                                picked = app
                                // Already on: the registrations move to the app picked.
                                if (setup.enabled && app != push.distributor()) turnOn(app, relay)
                            },
                            leadingContent = { RadioButton(selected = app == distributor, onClick = null) },
                            headlineContent = { Text(appLabel(context, app)) },
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choosing = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (editing) {
        var draft by rememberSaveable { mutableStateOf(relay) }
        val usable = isUsableRelay(draft.ifBlank { DEFAULT_RELAY })
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text(stringResource(R.string.push_relay)) },
            text = {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it.trim() },
                    singleLine = true,
                    isError = !usable,
                    placeholder = { Text(DEFAULT_RELAY) },
                    supportingText = { Text(stringResource(if (usable) R.string.push_relay_help else R.string.push_problem_relay_address)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
                )
            },
            dismissButton = { TextButton(onClick = { editing = false }) { Text(stringResource(R.string.action_cancel)) } },
            confirmButton = {
                TextButton(enabled = usable, onClick = {
                    editing = false
                    val next = draft.ifBlank { DEFAULT_RELAY }
                    val changed = next != setup.relay
                    relay = next
                    // Already on: every profile is paired again, with the relay at its new address.
                    if (setup.enabled && changed) turnOn(distributor, next)
                }) { Text(stringResource(R.string.action_save)) }
            },
        )
    }
}

@Composable
private fun problemText(problem: PushProblem): String = stringResource(
    when (problem) {
        PushProblem.NoDistributor -> R.string.push_problem_no_distributor
        PushProblem.RegistrationFailed -> R.string.push_problem_registration
        PushProblem.DistributorNeedsUser -> R.string.push_problem_distributor_user
        PushProblem.NoKeys -> R.string.push_problem_no_keys
        PushProblem.PluginMissing -> R.string.push_plugin_missing
        PushProblem.Unreachable -> R.string.push_plugin_unreachable
        PushProblem.RelayAddress -> R.string.push_problem_relay_address
        PushProblem.PairingFailed -> R.string.push_problem_pairing
    },
)

/** What the user knows the distributor app as; its package name when Android will not say. */
private fun appLabel(context: Context, packageName: String): String =
    try {
        val manager = context.packageManager
        manager.getApplicationLabel(manager.getApplicationInfo(packageName, 0)).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        packageName
    }
