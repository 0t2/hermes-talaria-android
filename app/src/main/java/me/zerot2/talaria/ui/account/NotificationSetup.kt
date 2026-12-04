package me.zerot2.talaria.ui.account

import android.Manifest
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import me.zerot2.talaria.Preferences
import me.zerot2.talaria.R
import me.zerot2.talaria.notify.ChatNotifications

/** Offers Android's notification permission once on a signed-in home screen. */
@Composable
internal fun NotificationSetup(preferences: Preferences, show: Boolean) {
    val context = LocalContext.current
    var offerBatterySettings by rememberSaveable { mutableStateOf(false) }
    val requestPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        offerBatterySettings = granted && !isBatteryUnrestricted(context)
    }

    if (!show) return
    if (offerBatterySettings) {
        NotificationOffer(
            title = R.string.notification_battery_settings,
            description = R.string.account_battery_restricted_help,
            action = R.string.notification_open_battery_settings,
            onLater = { offerBatterySettings = false },
            onConfirm = {
                offerBatterySettings = false
                openBatterySettings(context)
            },
        )
    } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !preferences.notificationOfferSeen &&
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) {
        NotificationOffer(
            title = R.string.settings_notifications,
            description = R.string.notification_enable_messages_help,
            action = R.string.notification_enable_messages,
            onLater = preferences::markNotificationOfferSeen,
            onConfirm = {
                preferences.markNotificationOfferSeen()
                requestPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            },
        )
    }
}

@Composable
private fun NotificationOffer(
    @StringRes title: Int,
    @StringRes description: Int,
    @StringRes action: Int,
    onLater: () -> Unit,
    onConfirm: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onLater,
        title = { Text(stringResource(title)) },
        text = { Text(stringResource(description)) },
        dismissButton = { TextButton(onClick = onLater) { Text(stringResource(R.string.notification_later)) } },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(action)) } },
    )
}

@Composable
internal fun rememberReplyNotificationsEnabled(): Boolean {
    val context = LocalContext.current
    fun readEnabled(): Boolean =
        NotificationManagerCompat.from(context).areNotificationsEnabled() &&
            context.getSystemService(NotificationManager::class.java)
                .let { manager ->
                    // Either channel on is enough: someone may want only what waits for them.
                    listOf(ChatNotifications.CHANNEL_REPLIES, ChatNotifications.CHANNEL_REQUESTS)
                        .any { manager.getNotificationChannel(it)?.importance != NotificationManager.IMPORTANCE_NONE }
                }

    var enabled by remember(context) { mutableStateOf(readEnabled()) }
    LifecycleResumeEffect(context) {
        enabled = readEnabled()
        onPauseOrDispose {}
    }
    return enabled
}

@Composable
internal fun rememberBatteryUnrestricted(): Boolean {
    val context = LocalContext.current
    var unrestricted by remember(context) { mutableStateOf(isBatteryUnrestricted(context)) }
    LifecycleResumeEffect(context) {
        unrestricted = isBatteryUnrestricted(context)
        onPauseOrDispose {}
    }
    return unrestricted
}

private fun isBatteryUnrestricted(context: Context): Boolean =
    context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)

/**
 * Asks Android, in its own dialog, to let Talaria run in the background, so that the user need not
 * look for the app in a list. Once it may, the app's own page is shown instead, where that can be
 * taken back.
 */
internal fun openBatterySettings(context: Context) {
    if (isBatteryUnrestricted(context)) {
        openSystemSettings(context, Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()))
    } else {
        openSystemSettings(context, Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, "package:${context.packageName}".toUri()))
    }
}

internal fun openReplyNotificationSettings(context: Context) = openSystemSettings(
    context,
    Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
)

private fun openSystemSettings(context: Context, intent: Intent) {
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${context.packageName}".toUri()))
    }
}
