package me.zerot2.talaria.ui

import me.zerot2.talaria.ui.components.BrandMark
import me.zerot2.talaria.ui.theme.Spacing
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.LocalActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import me.zerot2.talaria.R

/** A fingerprint or face the phone knows, or its PIN, pattern or password: the lock is as strong as the phone's own. */
private const val WAYS = BIOMETRIC_WEAK or DEVICE_CREDENTIAL

/** Whether the phone has a screen lock to ask for. Without one the app lock cannot be turned on. */
fun canLock(context: Context): Boolean = BiometricManager.from(context).canAuthenticate(WAYS) == BiometricManager.BIOMETRIC_SUCCESS

/**
 * Asks the user to prove who they are with the system's own prompt.
 *
 * @param onResult true when they did; false when they gave up or it could not be asked
 */
fun authenticate(activity: FragmentActivity, title: String, onResult: (Boolean) -> Unit) {
    val prompt = BiometricPrompt(
        activity,
        ContextCompat.getMainExecutor(activity),
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = onResult(true)

            // A finger that is not known is not the end: the prompt stays. This is: cancelled, too many tries, nothing to ask with.
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = onResult(false)
        },
    )
    prompt.authenticate(BiometricPrompt.PromptInfo.Builder().setTitle(title).setAllowedAuthenticators(WAYS).build())
}

/**
 * All that a locked app shows: its icon and a way to unlock. Nothing of any dashboard is drawn
 * or composed underneath, so a screen reader finds nothing either.
 *
 * @param onRemoveAll the phone has no screen lock any more: the one other way out, which forgets every dashboard
 */
@Composable
fun LockScreen(onUnlocked: () -> Unit, onRemoveAll: () -> Unit) {
    val activity = LocalActivity.current as? FragmentActivity
    val title = stringResource(R.string.lock_prompt)
    var possible by remember { mutableStateOf(activity != null && canLock(activity)) }
    var asking by remember { mutableStateOf(false) }
    var confirmRemove by remember { mutableStateOf(false) }
    // The user may have set a screen lock in the system settings meanwhile.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { possible = activity != null && canLock(activity) }

    fun ask() {
        if (activity == null || asking || !possible) return
        asking = true
        authenticate(activity, title) { proved ->
            asking = false
            if (proved) onUnlocked()
        }
    }
    // The prompt opens by itself; dismissed, the button brings it back.
    LaunchedEffect(possible) { ask() }

    Surface(Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.padding(Spacing.roomy),
            verticalArrangement = Arrangement.spacedBy(Spacing.sheetInset, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            BrandMark(88.dp)
            Text(stringResource(R.string.lock_title), style = MaterialTheme.typography.headlineSmall)
            if (possible) {
                Button(onClick = ::ask, enabled = !asking) { Text(stringResource(R.string.lock_unlock)) }
            } else {
                Text(stringResource(R.string.lock_no_screen_lock), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(
                    onClick = {
                        try {
                            activity?.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
                        } catch (_: ActivityNotFoundException) {
                        }
                    },
                ) { Text(stringResource(R.string.lock_set_screen_lock)) }
                OutlinedButton(onClick = { confirmRemove = true }) { Text(stringResource(R.string.lock_remove_all)) }
            }
        }
    }
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text(stringResource(R.string.lock_remove_all)) },
            text = { Text(stringResource(R.string.lock_remove_all_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmRemove = false
                        onRemoveAll()
                    },
                ) { Text(stringResource(R.string.dashboards_remove), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}
