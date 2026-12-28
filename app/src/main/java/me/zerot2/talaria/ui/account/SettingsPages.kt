package me.zerot2.talaria.ui.account

import android.os.Build
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import me.zerot2.talaria.Preferences
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.SessionState
import me.zerot2.talaria.chat.SettingsApi
import me.zerot2.talaria.notify.CheckPace
import me.zerot2.talaria.push.PushSetup
import me.zerot2.talaria.ui.ModelSheet
import me.zerot2.talaria.ui.components.AppListItem
import me.zerot2.talaria.ui.components.BackBar
import me.zerot2.talaria.ui.components.ModelRows
import me.zerot2.talaria.ui.components.SettingsCard
import me.zerot2.talaria.ui.components.SettingsRow
import me.zerot2.talaria.ui.components.SettingsSwitchRow
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.ui.theme.AppearancePage
import me.zerot2.talaria.ui.theme.ColorModeRow
import me.zerot2.talaria.ui.theme.ThemePickerRow
import me.zerot2.talaria.ui.theme.Spacing

/** The pages the Settings tab leads to. The first three are about the dashboard and its profile, the others about this phone. */
internal enum class SettingsPage(@StringRes val title: Int, val ofProfile: Boolean = false) {
    Account(R.string.account_title),
    Profile(R.string.profile_title, ofProfile = true),
    Models(R.string.settings_models, ofProfile = true),
    Notifications(R.string.settings_notifications),

    /** Real-time notifications for the dashboard in use; opened from Notifications. */
    Push(R.string.push_title),

    /** What became of each notification on this phone; opened from Notifications. */
    NotifyTrace(R.string.notify_trace_title),
    Privacy(R.string.settings_privacy),
    Display(R.string.settings_display),
    MainMenu(R.string.main_menu),

    /** The choice of the appearance, and of the one for the night; both opened from Display. */
    Appearance(R.string.appearance_title),
    NightAppearance(R.string.appearance_night),
}

/** What a settings page opens or sets off outside itself. */
internal class SettingsPageActions(
    val onProviders: () -> Unit,
    val onHelperModels: () -> Unit,
    val onProfileInfo: () -> Unit,
    /** Opens the page that makes a new bot, which is a profile of its own. */
    val onNewBot: () -> Unit,
    /** Opens another page of settings on top of this one. */
    val onPage: (SettingsPage) -> Unit,
    /** The app lock was turned on or off. */
    val onLockChanged: () -> Unit,
    /** Called after the choice was stored, to make what is outside the app follow it. */
    val onTitlesOutside: (Boolean) -> Unit,
    val onBack: () -> Unit,
)

/**
 * One page of settings.
 *
 * @param viewModel the Settings tab's own, so that the page shows what the tab has already read
 */
@Composable
internal fun SettingsPageScreen(
    page: SettingsPage,
    account: SessionState.SignedIn,
    viewModel: AccountViewModel,
    preferences: Preferences,
    /** The profile's default project on Hermes, where new chats start; null leaves it out. */
    defaultProject: (@Composable () -> Unit)? = null,
    actions: SettingsPageActions,
    modelSettings: SettingsApi,
    target: String? = null,
    /** Where large chat files go on the host; null where the page cannot reach one. */
    hostUploads: HostUploadSettings? = null,
    /** Real-time notifications for the dashboard in use: how they stand, and the page that sets them up. */
    pushSetup: PushSetup? = null,
    push: (@Composable () -> Unit)? = null,
    trace: (@Composable () -> Unit)? = null,
) {
    if (page == SettingsPage.Appearance || page == SettingsPage.NightAppearance) {
        AppearancePage(preferences, night = page == SettingsPage.NightAppearance, onBack = actions.onBack)
        return
    }
    val profile = profileLabel(account, viewModel)
    // A page about the profile names it, as the pages it leads to do.
    val title = listOfNotNull(stringResource(page.title), profile.takeIf { page.ofProfile }).joinToString(" · ")
    Scaffold(topBar = { BackBar(title, actions.onBack) }) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState()),
        ) {
            CompositionLocalProvider(LocalSettingsSearchTarget provides settingsTargetLabel(target)) {
                if (page == SettingsPage.Display) DisplayGroups(preferences, actions) else SettingsCard(Modifier.padding(top = Spacing.small)) {
                    when (page) {
                        SettingsPage.Account -> AccountRows(account, viewModel)
                        SettingsPage.Profile -> {
                            ProfileRows(account, viewModel, actions.onProfileInfo, actions.onNewBot)
                            defaultProject?.invoke()
                            hostUploads?.let { HostUploadRows(it, preferences) }
                        }
                        SettingsPage.Models -> {
                            val model = currentProfile(account, viewModel.profiles, viewModel.ownProfile)?.model?.ifEmpty { null }
                                ?: stringResource(R.string.model_action)
                            val stale = viewModel.staleHelpers
                            // Providers, opened from here, can make a custom endpoint the default model.
                            LifecycleResumeEffect(viewModel) {
                                viewModel.reloadModels()
                                onPauseOrDispose {}
                            }
                            ModelRows(
                                defaultModel = modelLine(model, viewModel.modelSummary) + "\n" + stringResource(R.string.model_default_help),
                                providers = viewModel.modelSummary?.providers?.takeIf { it.isNotEmpty() }?.joinToString(" · "),
                                helperModels = if (stale > 0) pluralStringResource(R.plurals.aux_stale, stale, stale) else stringResource(R.string.aux_about_row),
                                onDefaultModel = { viewModel.openModelPicker(modelSettings) },
                                onProviders = actions.onProviders,
                                onHelperModels = actions.onHelperModels,
                            )
                        }
                        SettingsPage.Notifications -> NotificationRows(preferences, pushSetup.takeIf { push != null }, onPush = { actions.onPage(SettingsPage.Push) }) {
                            actions.onPage(SettingsPage.NotifyTrace)
                        }
                        SettingsPage.Push -> push?.invoke()
                        SettingsPage.NotifyTrace -> trace?.invoke()
                        SettingsPage.Privacy -> {
                            LockRows(preferences, actions.onLockChanged)
                            TitlesOutsideRow(preferences, actions.onTitlesOutside)
                            AppListItem(
                                modifier = Modifier.settingSearchTarget(R.string.trusted_domains),
                                headlineContent = { Text(stringResource(R.string.trusted_domains)) },
                                supportingContent = { Text(stringResource(R.string.trusted_domains_hint)) },
                            )
                            for (host in preferences.trustedDomains.sorted()) {
                                AppListItem(
                                    headlineContent = { Text(host) },
                                    trailingContent = {
                                        TextButton(onClick = { preferences.trustDomain(host, false) }) {
                                            Text(stringResource(R.string.action_remove))
                                        }
                                    },
                                )
                            }
                        }
                        SettingsPage.Appearance, SettingsPage.NightAppearance -> Unit
                        SettingsPage.MainMenu -> MenuEditor(preferences.homeMenu, preferences::chooseHomeMenu)
                        SettingsPage.Display -> Unit
                    }
                }
                if (page == SettingsPage.Account) {
                    OutlinedButton(
                        onClick = viewModel::signOut,
                        modifier = Modifier.settingSearchTarget(R.string.action_sign_out).padding(horizontal = Spacing.large, vertical = Spacing.extraLarge),
                    ) {
                        Text(stringResource(R.string.action_sign_out))
                    }
                }
            }
        }
    }
    viewModel.picker?.let { picker ->
        ModelSheet(
            title = stringResource(R.string.model_title_default),
            state = picker,
            onApply = viewModel::pickModel,
            onCancelConfirm = viewModel::cancelModelConfirm,
            onRetry = { viewModel.openModelPicker(modelSettings, refresh = true) },
            onDismiss = viewModel::closeModelPicker,
            onReasoning = viewModel::pickReasoning,
            onSpeed = viewModel::pickSpeed,
            // A model was refused for want of a key: the profile's providers are where one is added.
            onAddKey = {
                viewModel.closeModelPicker()
                actions.onProviders()
            },
        )
    }
}

/** Who is signed in, to which dashboard, and whether the chat connection works. The saved dashboards are on the tab itself. */
@Composable
private fun AccountRows(account: SessionState.SignedIn, viewModel: AccountViewModel) {
    val status = viewModel.status
    AppListItem(
        modifier = Modifier.settingSearchTarget(R.string.home_signed_in_as),
        overlineContent = { Text(stringResource(R.string.home_signed_in_as)) },
        headlineContent = { Text(account.displayName) },
    )
    AppListItem(
        modifier = Modifier.settingSearchTarget(R.string.home_dashboard),
        overlineContent = { Text(stringResource(R.string.home_dashboard)) },
        headlineContent = { Text(account.server.value) },
        supportingContent = (status as? ConnectionStatus.Connected)?.let {
            { Text(stringResource(R.string.home_version, it.version)) }
        },
    )
    AppListItem(
        modifier = Modifier.settingSearchTarget(R.string.home_connection),
        overlineContent = { Text(stringResource(R.string.home_connection)) },
        headlineContent = {
            Text(
                text = when (status) {
                    ConnectionStatus.Checking -> stringResource(R.string.connection_checking)
                    is ConnectionStatus.Connected -> stringResource(R.string.connection_ready)
                    is ConnectionStatus.Failed -> stringResource(R.string.connection_failed)
                },
            )
        },
        supportingContent = when (status) {
            is ConnectionStatus.Failed -> {
                { Text(errorText(status.error), color = MaterialTheme.colorScheme.error) }
            }
            is ConnectionStatus.Connected ->
                if (status.sessionAuthority) {
                    { Text(stringResource(R.string.connection_gateway_hosted)) }
                } else {
                    null
                }
            ConnectionStatus.Checking -> null
        },
        trailingContent = if (status is ConnectionStatus.Failed) {
            { TextButton(onClick = viewModel::check) { Text(stringResource(R.string.action_retry)) } }
        } else {
            null
        },
    )
}

/** The profile in use and the way to another, and what the profile is. */
@Composable
private fun ProfileRows(account: SessionState.SignedIn, viewModel: AccountViewModel, onProfileInfo: () -> Unit, onNewBot: () -> Unit) {
    var choosing by rememberSaveable { mutableStateOf(false) }
    val several = viewModel.profiles.size > 1
    val current = currentProfile(account, viewModel.profiles, viewModel.ownProfile)
    AppListItem(
        modifier = Modifier.settingSearchTarget(R.string.profile_in_use).clickable(enabled = several) { choosing = true },
        overlineContent = { Text(stringResource(R.string.profile_in_use)) },
        headlineContent = { Text(profileLabel(account, viewModel)) },
        supportingContent = if (several) {
            { Text(stringResource(R.string.profile_change)) }
        } else {
            null
        },
    )
    SettingsRow(stringResource(R.string.about_profile_title), summary = stringResource(R.string.about_profile_row), onClick = onProfileInfo)
    SettingsRow(stringResource(R.string.bot_new), Modifier.settingSearchTarget(R.string.bot_new), icon = R.drawable.ic_add, onClick = onNewBot)
    // A bot made from here is a new profile to choose.
    LifecycleResumeEffect(viewModel) {
        viewModel.reloadProfileList()
        onPauseOrDispose {}
    }
    if (choosing) {
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text(stringResource(R.string.profile_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    for (profile in viewModel.profiles) {
                        AppListItem(
                            modifier = Modifier.clickable {
                                viewModel.chooseProfile(profile)
                                choosing = false
                            },
                            headlineContent = { Text(profile.label) },
                            supportingContent = profile.model.takeIf { it.isNotEmpty() }?.let { { Text(it) } },
                            leadingContent = { RadioButton(selected = profile.name == current?.name, onClick = null) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { choosing = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

/** Whether new replies are announced while the app is closed, how reliably, and how much a notification says. */
@Composable
private fun NotificationRows(preferences: Preferences, pushSetup: PushSetup?, onPush: () -> Unit, onTrace: () -> Unit) {
    val context = LocalContext.current
    val notificationsEnabled = rememberReplyNotificationsEnabled()
    val unrestricted = rememberBatteryUnrestricted()
    SettingsRow(
        title = stringResource(R.string.notification_system_settings),
        summary = stringResource(if (notificationsEnabled) R.string.settings_notifications_on else R.string.settings_off),
        onClick = { openReplyNotificationSettings(context) },
    )
    var leaving by rememberSaveable { mutableStateOf(false) }
    SettingsSwitchRow(
        title = stringResource(R.string.account_background_checks),
        summary = stringResource(
            if (preferences.checkPace == CheckPace.Daily) R.string.account_background_checks_push else R.string.account_background_checks_help,
        ),
        checked = preferences.backgroundChecks,
    ) { on ->
        // Without real-time notifications on every dashboard, the checks are all that brings news.
        if (!on && !preferences.pushCovers) leaving = true else preferences.setBackgroundChecks(context.applicationContext, on)
    }
    if (leaving) {
        AlertDialog(
            onDismissRequest = { leaving = false },
            title = { Text(stringResource(R.string.background_checks_off_title)) },
            text = { Text(stringResource(R.string.background_checks_off_text)) },
            dismissButton = { TextButton(onClick = { leaving = false }) { Text(stringResource(R.string.action_cancel)) } },
            confirmButton = {
                TextButton(onClick = {
                    leaving = false
                    preferences.setBackgroundChecks(context.applicationContext, false)
                }) { Text(stringResource(R.string.background_checks_off_action)) }
            },
        )
    }
    SettingsRow(stringResource(R.string.push_title), summary = pushSummary(pushSetup), onClick = onPush)
    SettingsRow(
        title = stringResource(if (unrestricted) R.string.account_battery_unrestricted else R.string.account_battery_restricted),
        summary = stringResource(if (unrestricted) R.string.account_battery_unrestricted_help else R.string.account_battery_restricted_help),
        onClick = { openBatterySettings(context) },
    )
    SettingsRow(stringResource(R.string.notify_trace_title), summary = stringResource(R.string.notify_trace_row), onClick = onTrace)
}

/**
 * The General page, in cards without headings: how the app looks, how it is laid out, how a chat
 * reads, and what Android keeps for it.
 */
@Composable
private fun DisplayGroups(preferences: Preferences, actions: SettingsPageActions) {
    val context = LocalContext.current
    SettingsCard(Modifier.padding(top = Spacing.medium)) {
        SettingsRow(stringResource(R.string.appearance_title), summary = stringResource(preferences.appearance.label)) {
            actions.onPage(SettingsPage.Appearance)
        }
        ThemePickerRow(preferences)
        ColorModeRow(preferences)
        SettingsSwitchRow(
            title = stringResource(R.string.appearance_night_switch),
            summary = stringResource(R.string.appearance_night_switch_help),
            checked = preferences.nightSwitch,
        ) { preferences.chooseNightSwitch(context.applicationContext, it) }
        if (preferences.nightSwitch) {
            SettingsRow(stringResource(R.string.appearance_night), summary = stringResource(preferences.nightAppearance.label)) {
                actions.onPage(SettingsPage.NightAppearance)
            }
        }
    }
    SettingsCard(Modifier.padding(top = Spacing.medium)) {
        InterfaceRow(preferences)
        // The tab the app opens on: there are no tabs in the minimal interface.
        if (!preferences.minimal) HomeRow(preferences)
        SettingsRow(stringResource(R.string.main_menu), summary = stringResource(R.string.menu_hint)) {
            actions.onPage(SettingsPage.MainMenu)
        }
    }
    SettingsCard(Modifier.padding(top = Spacing.medium)) {
        TextSizeRow(preferences)
        SettingsSwitchRow(
            title = stringResource(R.string.read_aloud_auto),
            summary = stringResource(R.string.read_aloud_auto_help),
            checked = preferences.autoReadReplies,
            onCheckedChange = preferences::chooseAutoReadReplies,
        )
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        SettingsCard(Modifier.padding(top = Spacing.medium)) {
            LanguageRow()
            TileRow()
        }
    }
    Spacer(Modifier.height(Spacing.extraLarge))
}
