package me.zerot2.talaria.ui.account

import android.widget.Toast
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.SessionState
import me.zerot2.talaria.management.EnvironmentRequestFailed
import me.zerot2.talaria.management.EnvironmentVariables
import me.zerot2.talaria.ui.SECURE_DIALOG
import me.zerot2.talaria.ui.navigation.LocalWindowDashboard

/** A manual edit uses Dashboard permissions, never the gateway's secret reply. */
@Composable
internal fun ChatEnvironment(initialName: String, profile: String, close: () -> Unit) {
    val dash = LocalWindowDashboard.current ?: return
    val state by dash.session.state.collectAsState()
    val owner = state as? SessionState.SignedIn
    val original = remember { owner }
    val target = remember { dash to profile }
    if (owner == null || original == null || original.username != owner.username ||
        owner.server != original.server || owner.profile != original.profile || target != (dash to profile)) {
        LaunchedEffect(Unit) { close() }
        return
    }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { close() }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var error by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    var resolved by remember { mutableStateOf(profile) }
    var resolving by remember { mutableStateOf(profile.isBlank() && owner.server.isHttps) }
    var failed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        if (resolving) {
            try {
                resolved = dash.settings.ownProfile().takeUnless { it == "custom" }.orEmpty()
            } catch (e: HermesException) {
                failed = true
                error = environmentProblem(e)
            }
            resolving = false
        }
    }
    var overwrite by remember { mutableStateOf<Pair<String, String>?>(null) }
    val destination = stringResource(R.string.environment_destination, owner.server.value,
        resolved.ifEmpty { stringResource(R.string.native_profile_current) })

    fun run(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                action()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                error = if (e is EnvironmentRequestFailed && e.uncertain) R.string.environment_write_uncertain
                    else environmentProblem(e)
            } finally {
                busy = false
            }
        }
    }

    if (resolving) {
        AlertDialog(onDismissRequest = close, properties = SECURE_DIALOG,
            text = { LinearProgressIndicator() },
            confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.action_cancel)) } })
        return
    }
    if (!owner.server.isHttps || failed || (!owner.environmentEditor && error != null)) {
        AlertDialog(onDismissRequest = close, properties = SECURE_DIALOG,
            title = { Text(stringResource(R.string.environment_quick)) },
            text = { Text(stringResource(error ?: R.string.environment_https)) },
            confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.action_close)) } })
        return
    }
    if (!owner.environmentEditor) {
        EnvironmentConfirm(stringResource(R.string.environment_enable),
            destination + "\n\n" + stringResource(R.string.environment_risk),
            stringResource(R.string.environment_enable), close) {
            run { dash.session.setEnvironmentEditor(owner, true) }
        }
        return
    }

    suspend fun save(name: String, value: String, confirmed: Boolean) {
        val api = EnvironmentVariables(dash.dashboard, owner, resolved.ifEmpty { null })
        if (!confirmed) {
            val latest = api.list()
            if (latest[name]?.configured == true) {
                overwrite = name to value
                return
            }
            if (latest.any { it.value.configured && it.key.equals(name, ignoreCase = true) }) {
                error = R.string.environment_case_collision
                return
            }
        }
        try {
            api.save(name, value, adding = true)
        } catch (_: HermesException.Unreachable) {
            error = R.string.environment_write_uncertain
            return
        }
        Toast.makeText(context, R.string.environment_saved, Toast.LENGTH_SHORT).show()
        close()
    }

    EnvironmentForm(null, destination, close, initialName, requireValue = true, busy = busy, error = error) { name, value ->
        run { save(name, value, confirmed = false) }
    }
    overwrite?.let { (name, value) ->
        EnvironmentConfirm(stringResource(R.string.environment_overwrite, name), destination,
            stringResource(R.string.action_save), { overwrite = null }) {
            overwrite = null
            run { save(name, value, confirmed = true) }
        }
    }
}
