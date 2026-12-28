package me.zerot2.talaria.ui.account

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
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
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.push.Push
import me.zerot2.talaria.push.PushHost
import me.zerot2.talaria.push.PushProblem
import me.zerot2.talaria.push.PushSetup
import me.zerot2.talaria.ui.components.AppListItem
import me.zerot2.talaria.ui.components.SettingsRow
import me.zerot2.talaria.ui.components.SettingsSwitchRow
import me.zerot2.talaria.ui.theme.Spacing

/** What is known of the plugins on the dashboard's Hermes. */
private sealed interface PluginState {
    data object Checking : PluginState
    data object Unreachable : PluginState
    data class Known(val host: PushHost) : PluginState
}

/** One line for the row that leads to [PushRows]: not paired, how many profiles are, or wanting a look. */
@Composable
internal fun pushSummary(setup: PushSetup?): String = when {
    setup?.enabled != true -> stringResource(R.string.push_summary_off)
    setup.partlyPaired -> stringResource(R.string.push_state_partly, setup.pairings.size)
    setup.problem != null || setup.elsewhere.isNotEmpty() -> stringResource(R.string.push_summary_problem)
    setup.endpoint == null -> stringResource(R.string.push_state_connecting)
    setup.pairings.isEmpty() -> stringResource(R.string.push_state_pairing)
    else -> stringResource(R.string.push_state_on, setup.pairings.size)
}

/** Some profiles send here, and Hermes refused the others. */
private val PushSetup.partlyPaired: Boolean get() = problem == PushProblem.PairingFailed && pairings.isNotEmpty()

/**
 * Real-time notifications for [dash]: what they need, whether its Hermes has the plugin that
 * sends them and what it lacks if not, which distributor app delivers them, and the switch. The
 * app works without any of it, and the page says so first.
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
            PluginState.Known(push.host(dash))
        } catch (_: HermesException) {
            PluginState.Unreachable
        }
        // The Hermes Mobile app may have been paired since, or the plugin installed: asked while the page is open.
        push.sync(dash.id, verify = true)
    }
    // A distributor installed while the app was away is offered on coming back.
    var installed by remember { mutableStateOf(push.distributors()) }
    LifecycleResumeEffect(push) {
        installed = push.distributors()
        onPauseOrDispose {}
    }
    var picked by rememberSaveable(dash.id) { mutableStateOf<String?>(null) }
    val distributor = picked?.takeIf { it in installed } ?: push.distributor()?.takeIf { it in installed } ?: installed.singleOrNull()
    var choosing by rememberSaveable { mutableStateOf(false) }
    var confirming by rememberSaveable { mutableStateOf(false) }

    fun turnOn(with: String?) {
        if (with != null) scope.launch { push.turnOn(dash.id, with) }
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
            PluginState.Unreachable -> stringResource(R.string.push_plugin_unreachable)
            is PluginState.Known -> when (val host = known.host) {
                PushHost.NoConnector -> stringResource(R.string.push_plugin_missing)
                PushHost.NoNotify -> stringResource(R.string.push_notify_missing, INSTALL_COMMAND)
                is PushHost.Mismatch -> if (host.newer) stringResource(R.string.push_app_outdated) else stringResource(R.string.push_notify_outdated, UPDATE_COMMAND)
                is PushHost.Ready -> when {
                    !host.listening -> stringResource(R.string.push_relay_down)
                    host.restartNeeded -> stringResource(R.string.push_plugin_restart, host.version)
                    else -> stringResource(R.string.push_plugin_ready, host.version)
                }
            }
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
    SettingsSwitchRow(
        title = stringResource(R.string.push_title),
        summary = when {
            !setup.enabled -> stringResource(R.string.settings_off)
            setup.partlyPaired -> stringResource(R.string.push_state_partly, setup.pairings.size)
            setup.problem != null -> problemText(setup.problem)
            setup.endpoint == null -> stringResource(R.string.push_state_connecting)
            busy && setup.pairings.isEmpty() -> stringResource(R.string.push_state_pairing)
            else -> stringResource(R.string.push_state_on, setup.pairings.size)
        },
        checked = setup.enabled,
        // Off is always possible; on needs a Hermes that can push and an app to deliver it.
        enabled = setup.enabled || ((plugin as? PluginState.Known)?.host is PushHost.Ready && distributor != null),
    ) { on ->
        if (on) confirming = true else scope.launch { push.turnOff(dash.id) }
    }
    val supportsActivity = ((plugin as? PluginState.Known)?.host as? PushHost.Ready)?.activity == true
    if (setup.enabled && (supportsActivity || setup.activity)) {
        SettingsSwitchRow(
            title = stringResource(R.string.progress_title),
            summary = stringResource(R.string.progress_hint),
            checked = setup.activity,
            enabled = !busy,
        ) { on -> scope.launch { push.setActivity(dash.id, on) } }
    }
    if (setup.enabled && (setup.problem != null || setup.elsewhere.isNotEmpty())) {
        SettingsRow(
            title = stringResource(R.string.push_pair_again),
            summary = setup.elsewhere.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.push_elsewhere, it.sorted().joinToString(", ")) },
            enabled = distributor != null && !busy,
        ) { turnOn(distributor) }
    }
    // The command is the plugin's own: nothing to run where it is not installed.
    if ((plugin as? PluginState.Known)?.host is PushHost.Ready) {
        Text(
            stringResource(R.string.push_doctor_note, DOCTOR_COMMAND),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = Spacing.large, vertical = Spacing.medium),
        )
    }

    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.push_confirm_title)) },
            text = { Text(stringResource(R.string.push_confirm_text)) },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.action_cancel)) } },
            confirmButton = {
                TextButton(onClick = {
                    confirming = false
                    turnOn(distributor)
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
                                if (setup.enabled && app != push.distributor()) turnOn(app)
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
}

@Composable
private fun problemText(problem: PushProblem): String = when (problem) {
    PushProblem.NotifyMissing -> stringResource(R.string.push_notify_missing, INSTALL_COMMAND)
    PushProblem.NotifyOutdated -> stringResource(R.string.push_notify_outdated, UPDATE_COMMAND)
    else -> stringResource(problemLine(problem))
}

/** What is typed on the Hermes host. The same in every language, so not in the string resources. */
private const val INSTALL_COMMAND = "hermes plugins install 0t2/hermes-talaria-notify --enable"
private const val UPDATE_COMMAND = "hermes plugins update talaria-notify"
private const val DOCTOR_COMMAND = "hermes talaria-notify doctor"

private fun problemLine(problem: PushProblem): Int =
    when (problem) {
        PushProblem.NoDistributor -> R.string.push_problem_no_distributor
        PushProblem.RegistrationFailed -> R.string.push_problem_registration
        PushProblem.DistributorNeedsUser -> R.string.push_problem_distributor_user
        PushProblem.NoKeys -> R.string.push_problem_no_keys
        PushProblem.PluginMissing -> R.string.push_plugin_missing
        PushProblem.Unreachable -> R.string.push_plugin_unreachable
        PushProblem.RelayDown -> R.string.push_relay_down
        PushProblem.AppOutdated -> R.string.push_app_outdated
        PushProblem.InsecureEndpoint -> R.string.push_problem_insecure_endpoint
        PushProblem.PairingFailed -> R.string.push_problem_pairing
        PushProblem.NotifyMissing, PushProblem.NotifyOutdated -> R.string.push_plugin_unreachable
    }

/** What the user knows the distributor app as; its package name when Android will not say. */
private fun appLabel(context: Context, packageName: String): String =
    try {
        val manager = context.packageManager
        manager.getApplicationLabel(manager.getApplicationInfo(packageName, 0)).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        packageName
    }
