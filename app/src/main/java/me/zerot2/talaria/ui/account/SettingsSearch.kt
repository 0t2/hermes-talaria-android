package me.zerot2.talaria.ui.account

import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import me.zerot2.talaria.Preferences
import me.zerot2.talaria.R

internal data class SettingsSearchRow(val page: SettingsPage, @StringRes val label: Int, @StringRes val hint: Int? = null)

internal val LocalSettingsSearchTarget = compositionLocalOf<String?> { null }

@Composable
internal fun Modifier.settingSearchTarget(@StringRes label: Int): Modifier = settingSearchTarget(stringResource(label))

@Composable
internal fun Modifier.settingSearchTarget(label: String): Modifier {
    if (LocalSettingsSearchTarget.current != label) return this
    val requester = remember { BringIntoViewRequester() }
    LaunchedEffect(requester) {
        withFrameNanos {}
        requester.bringIntoView()
    }
    return bringIntoViewRequester(requester).background(MaterialTheme.colorScheme.primary.copy(alpha = 0.12f))
}

@Composable
internal fun settingsTargetLabel(target: String?): String? {
    val resources = LocalResources.current
    val row = settingsSearchRows.firstOrNull { resources.getResourceEntryName(it.label) == target }
    return row?.let { stringResource(it.label) }
}

internal fun SettingsSearchRow.isVisible(preferences: Preferences): Boolean = when (label) {
    R.string.lock_after, R.string.lock_hide_notifications -> preferences.appLock
    R.string.home_opens_on -> !preferences.minimal
    R.string.appearance_night -> preferences.nightSwitch
    R.string.account_language, R.string.account_add_tile -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
    else -> true
}

internal val settingsSearchRows = listOf(
    SettingsSearchRow(SettingsPage.Account, R.string.home_signed_in_as),
    SettingsSearchRow(SettingsPage.Account, R.string.home_dashboard),
    SettingsSearchRow(SettingsPage.Account, R.string.home_connection),
    SettingsSearchRow(SettingsPage.Account, R.string.action_sign_out),
    SettingsSearchRow(SettingsPage.Profile, R.string.profile_in_use, R.string.profile_change),
    SettingsSearchRow(SettingsPage.Profile, R.string.about_profile_title, R.string.about_profile_row),
    SettingsSearchRow(SettingsPage.Profile, R.string.bot_new),
    SettingsSearchRow(SettingsPage.Profile, R.string.project_default, R.string.project_default_hint),
    SettingsSearchRow(SettingsPage.Models, R.string.model_title_default, R.string.model_default_help),
    SettingsSearchRow(SettingsPage.Models, R.string.providers_title, R.string.providers_about),
    SettingsSearchRow(SettingsPage.Models, R.string.aux_title, R.string.aux_about_row),
    SettingsSearchRow(SettingsPage.Notifications, R.string.notification_system_settings),
    SettingsSearchRow(SettingsPage.Notifications, R.string.account_background_checks, R.string.account_background_checks_help),
    SettingsSearchRow(SettingsPage.Notifications, R.string.account_battery_unrestricted),
    SettingsSearchRow(SettingsPage.Notifications, R.string.account_battery_restricted),
    SettingsSearchRow(SettingsPage.Notifications, R.string.notify_trace_title, R.string.notify_trace_row),
    SettingsSearchRow(SettingsPage.Push, R.string.push_distributor),
    SettingsSearchRow(SettingsPage.Push, R.string.push_plugin),
    SettingsSearchRow(SettingsPage.Privacy, R.string.lock_setting, R.string.lock_setting_help),
    SettingsSearchRow(SettingsPage.Privacy, R.string.lock_after),
    SettingsSearchRow(SettingsPage.Privacy, R.string.lock_hide_notifications, R.string.lock_hide_notifications_help),
    SettingsSearchRow(SettingsPage.Privacy, R.string.trusted_domains, R.string.trusted_domains_hint),
    SettingsSearchRow(SettingsPage.Privacy, R.string.account_titles_outside, R.string.account_titles_outside_help),
    SettingsSearchRow(SettingsPage.Display, R.string.appearance_title),
    SettingsSearchRow(SettingsPage.Display, R.string.theme_title),
    SettingsSearchRow(SettingsPage.Display, R.string.color_mode_title),
    SettingsSearchRow(SettingsPage.Display, R.string.appearance_night_switch, R.string.appearance_night_switch_help),
    SettingsSearchRow(SettingsPage.Display, R.string.appearance_night),
    SettingsSearchRow(SettingsPage.Display, R.string.minimal_mode, R.string.minimal_mode_help),
    SettingsSearchRow(SettingsPage.Display, R.string.home_opens_on),
    SettingsSearchRow(SettingsPage.Display, R.string.read_aloud_auto, R.string.read_aloud_auto_help),
    SettingsSearchRow(SettingsPage.Display, R.string.account_text_size),
    SettingsSearchRow(SettingsPage.Display, R.string.account_language, R.string.account_language_help),
    SettingsSearchRow(SettingsPage.Display, R.string.account_add_tile, R.string.account_add_tile_help),
)
