package me.zerot2.talaria.ui.account

import me.zerot2.talaria.ui.theme.LocalAppearance
import me.zerot2.talaria.ui.theme.look
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalResources
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import me.zerot2.talaria.Preferences
import me.zerot2.talaria.R
import me.zerot2.talaria.ui.reasoningLabel
import me.zerot2.talaria.ui.speedLabel
import me.zerot2.talaria.auth.SessionState
import me.zerot2.talaria.chat.Profile
import me.zerot2.talaria.ui.components.SettingsCard
import me.zerot2.talaria.ui.components.SettingsGroup
import me.zerot2.talaria.ui.components.SettingsSection
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.launch
import me.zerot2.talaria.ui.components.TabBar
import me.zerot2.talaria.ui.components.SettingsRow
import me.zerot2.talaria.ui.more.FeatureRow
import me.zerot2.talaria.ui.more.MoreFeature
import me.zerot2.talaria.ui.theme.Spacing
import me.zerot2.talaria.ui.theme.TalariaTheme

/** The profile in use: the one picked, else the one the dashboard itself runs as ([own]). */
/** The default model followed by its provider, thinking level and reply speed, where they are known and not plain. */
@Composable
internal fun modelLine(model: String, summary: ModelSummary?): String = listOfNotNull(
    model,
    summary?.provider?.ifBlank { null },
    summary?.reasoning?.ifBlank { null }?.let { stringResource(R.string.settings_reasoning_summary, reasoningLabel(it)) },
    summary?.speed?.takeUnless { it == "normal" }?.let { speedLabel(it) },
).joinToString(" · ")

internal fun currentProfile(account: SessionState.SignedIn, profiles: List<Profile>, own: String): Profile? =
    profiles.firstOrNull { it.name == account.profile.ifEmpty { own } } ?: profiles.singleOrNull()

/** The name shown for the profile in use, also before the dashboard's profiles have been read. */
@Composable
internal fun profileLabel(account: SessionState.SignedIn, viewModel: AccountViewModel): String =
    currentProfile(account, viewModel.profiles, viewModel.ownProfile)?.label
        ?: account.profile.ifEmpty { stringResource(R.string.profile_default) }

/**
 * The Settings tab. Settings are grouped by how far they reach: this phone, first since it is
 * what is changed most; then, under the dashboard's card, the agent's profile, kept on Hermes and
 * shared by every device, and the host Hermes runs on. Each row says
 * how things stand, and leads to the page where they are changed.
 */
@Composable
internal fun SettingsScreen(
    account: SessionState.SignedIn,
    viewModel: AccountViewModel,
    preferences: Preferences,
    /** The name this dashboard was saved under; may be blank. */
    dashboardName: String,
    onPage: (SettingsPage) -> Unit,
    onFeature: (MoreFeature) -> Unit,
    onEnvironment: () -> Unit = {},
    onSearchResult: (SettingsPage, String) -> Unit = { page, _ -> onPage(page) },
    onLicences: () -> Unit = {},
    /** Opens the choice of another saved dashboard; null when this is the only one. */
    onSwitchDashboard: (() -> Unit)? = null,
    onDashboards: () -> Unit = {},
    onAddDashboard: () -> Unit = {},
) {
    val notificationsEnabled = rememberReplyNotificationsEnabled()
    val unrestricted = rememberBatteryUnrestricted()
    val profile = currentProfile(account, viewModel.profiles, viewModel.ownProfile)
    val model = profile?.model?.ifEmpty { null } ?: stringResource(R.string.model_action)
    val stale = viewModel.staleHelpers
    val locale = LocalConfiguration.current.locales[0]
    SettingsContent(
        name = account.displayName,
        // A dashboard saved under its own host name is told by its address alone.
        dashboard = listOf(dashboardName.takeUnless { it in account.server.value }, account.server.value).filterNot { it.isNullOrBlank() }.joinToString(" · "),
        status = viewModel.status,
        profile = profileLabel(account, viewModel),
        models = modelLine(model, viewModel.modelSummary).let { line ->
            if (stale > 0) line + " · " + pluralStringResource(R.plurals.aux_stale, stale, stale) else line
        },
        notifications = stringResource(
            when {
                !notificationsEnabled -> R.string.settings_off
                !preferences.backgroundChecks || unrestricted -> R.string.settings_notifications_on
                else -> R.string.settings_notifications_delayed
            },
        ),
        privacy = listOf(
            stringResource(if (preferences.appLock) R.string.settings_lock_on else R.string.settings_lock_off),
            stringResource(if (preferences.titlesOutside) R.string.settings_titles_shown else R.string.settings_titles_hidden),
        ).joinToString(" · "),
        display = listOf(
            if (preferences.minimal) stringResource(R.string.interface_minimal) else "",
            stringResource(preferences.appearance.label),
            stringResource(R.string.settings_text_scale, (preferences.transcriptScale * 100).roundToInt()),
            locale.getDisplayName(locale),
        ).filter { it.isNotBlank() }.joinToString(" · "),
        onPage = onPage,
        onFeature = onFeature,
        onEnvironment = onEnvironment,
        preferences = preferences,
        onSearchResult = onSearchResult,
        unrestricted = unrestricted,
        version = LocalContext.current.let { context -> remember(context) { appVersion(context) } },
        onLicences = onLicences,
        onSwitchDashboard = onSwitchDashboard,
        onDashboards = onDashboards,
        onAddDashboard = onAddDashboard,
    )
}

@Composable
private fun SettingsContent(
    name: String,
    dashboard: String,
    status: ConnectionStatus,
    profile: String,
    models: String,
    notifications: String,
    privacy: String,
    display: String,
    onPage: (SettingsPage) -> Unit,
    onFeature: (MoreFeature) -> Unit,
    onEnvironment: () -> Unit = {},
    preferences: Preferences? = null,
    onSearchResult: (SettingsPage, String) -> Unit = { page, _ -> onPage(page) },
    unrestricted: Boolean = false,
    version: String = "",
    onLicences: () -> Unit = {},
    onSwitchDashboard: (() -> Unit)? = null,
    onDashboards: () -> Unit = {},
    onAddDashboard: () -> Unit = {},
) {
    var query by rememberSaveable { mutableStateOf("") }
    val resources = LocalResources.current
    Scaffold(topBar = { TabBar(stringResource(R.string.tab_settings)) }) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState()),
        ) {
            if (preferences != null) SettingsSearchField(query) { query = it }
            if (preferences != null && query.isNotBlank()) {
                var found = false
                fun matches(vararg text: String) = query.trim().split(Regex("\\s+")).all { term -> text.any { it.contains(term, ignoreCase = true) } }
                for (page in SettingsPage.entries) {
                    val title = stringResource(page.title)
                    if (page == SettingsPage.Appearance || page == SettingsPage.NightAppearance) continue
                    if (matches(title)) {
                        found = true
                        SettingsRow(title) { onPage(page) }
                    }
                }
                for (row in settingsSearchRows) {
                    if (!row.isVisible(preferences)) continue
                    if ((row.label == R.string.account_battery_unrestricted && !unrestricted) ||
                        (row.label == R.string.account_battery_restricted && unrestricted)) continue
                    val label = stringResource(row.label)
                    val page = stringResource(row.page.title)
                    val hint = row.hint?.let { stringResource(it) }.orEmpty()
                    if (!matches(label, hint)) continue
                    found = true
                    SettingsRow(label, summary = page) { onSearchResult(row.page, resources.getResourceEntryName(row.label)) }
                }
                for (feature in MoreFeature.entries) {
                    if (matches(stringResource(feature.title), stringResource(feature.summary))) {
                        found = true
                        FeatureRow(feature, onFeature)
                    }
                }
                if (matches(stringResource(R.string.dashboards_title), stringResource(R.string.dashboards_saved))) {
                    found = true
                    SettingsRow(stringResource(R.string.dashboards_title), onClick = onDashboards)
                }
                if (matches(stringResource(R.string.dashboards_add))) {
                    found = true
                    SettingsRow(stringResource(R.string.dashboards_add), onClick = onAddDashboard)
                }
                if (matches(stringResource(R.string.environment_settings))) {
                    found = true
                    SettingsRow(stringResource(R.string.environment_settings), onClick = onEnvironment)
                }
                if (matches(stringResource(R.string.settings_about_talaria), stringResource(R.string.licenses_title), stringResource(R.string.settings_about))) {
                    found = true
                    SettingsRow(stringResource(R.string.settings_about_talaria), summary = stringResource(R.string.licenses_title), onClick = onLicences)
                }
                if (!found) Text(stringResource(R.string.settings_search_empty), Modifier.padding(Spacing.large))
                return@Column
            }
            // Two parts, each under its own heading: what this phone keeps, then the dashboard in use and
            // everything kept on it. Nothing moves when the connection fails: a line at the top says so and
            // leads to the dashboard's card, which turns red where it always is.
            val failed = status is ConnectionStatus.Failed
            val dashboardCard = remember { BringIntoViewRequester() }
            val scope = rememberCoroutineScope()
            if (failed) ConnectionBanner { scope.launch { dashboardCard.bringIntoView() } }
            SettingsGroup(stringResource(R.string.feed_manage)) {
                FeatureRow(MoreFeature.Agents, onFeature)
                FeatureRow(MoreFeature.NewBot, onFeature)
            }
            SettingsGroup(stringResource(R.string.settings_this_phone)) {
                SettingsRow(stringResource(R.string.settings_display), icon = R.drawable.ic_settings_outline, summary = display) { onPage(SettingsPage.Display) }
                SettingsRow(stringResource(R.string.settings_notifications), icon = R.drawable.ic_bell_outline, summary = notifications) { onPage(SettingsPage.Notifications) }
                SettingsRow(stringResource(R.string.settings_privacy), icon = R.drawable.ic_shield_outline, summary = privacy) { onPage(SettingsPage.Privacy) }
            }
            SettingsSection(stringResource(R.string.settings_dashboard_section))
            Box(Modifier.bringIntoViewRequester(dashboardCard)) {
                DashboardSection(name, dashboard, status, onAccount = { onPage(SettingsPage.Account) }, onSwitchDashboard, onAddDashboard)
            }
            SettingsGroup(stringResource(R.string.settings_agent), caption = stringResource(R.string.work_scope) + " · " + profile) {
                SettingsRow(stringResource(R.string.profile_title), icon = R.drawable.ic_person_outline, summary = profile) { onPage(SettingsPage.Profile) }
                SettingsRow(stringResource(R.string.settings_models), icon = R.drawable.ic_model, summary = models) { onPage(SettingsPage.Models) }
                FeatureRow(MoreFeature.Capabilities, onFeature)
                FeatureRow(MoreFeature.Usage, onFeature)
            }
            SettingsGroup(stringResource(R.string.settings_host)) {
                FeatureRow(MoreFeature.HostStatus, onFeature)
                FeatureRow(MoreFeature.Management, onFeature)
                FeatureRow(MoreFeature.Schedules, onFeature)
                FeatureRow(MoreFeature.Files, onFeature)
                SettingsRow(stringResource(R.string.environment_settings), icon = R.drawable.ic_key_outline, onClick = onEnvironment)
            }
            // Untitled and last, as the line about the app itself is in a phone's own settings.
            SettingsCard(Modifier.padding(top = Spacing.extraLarge)) {
                SettingsRow(
                    stringResource(R.string.settings_about_talaria), icon = R.drawable.ic_info_outline,
                    summary = listOfNotNull(
                        version.ifBlank { null }?.let { stringResource(R.string.settings_about_version, it) },
                        stringResource(R.string.licenses_title),
                    ).joinToString(" · "),
                    onClick = onLicences,
                )
            }
            Spacer(Modifier.height(Spacing.extraLarge))
        }
    }
}

/**
 * The dashboard in use, as the heading of everything under it that belongs to that dashboard:
 * its card switches to another saved one, or adds one when it is the only one.
 */
@Composable
private fun DashboardSection(
    name: String,
    dashboard: String,
    status: ConnectionStatus,
    onAccount: () -> Unit,
    onSwitch: (() -> Unit)?,
    onAdd: () -> Unit,
) {
    StatusCard(name, dashboard, status, onAccount) {
        val switching = onSwitch != null
        OutlinedButton(
            onClick = onSwitch ?: onAdd,
            modifier = Modifier.padding(start = Spacing.small).height(32.dp),
            contentPadding = PaddingValues(start = Spacing.medium, end = Spacing.small),
        ) {
            Text(stringResource(if (switching) R.string.dashboards_switch else R.string.dashboards_add_short), style = MaterialTheme.typography.labelLarge)
            Icon(
                painterResource(if (switching) R.drawable.ic_expand else R.drawable.ic_add), null,
                Modifier.padding(start = Spacing.extraSmall).size(18.dp),
            )
        }
    }
}

/** Says, above everything, that the dashboard cannot be reached; tapped, it scrolls to the dashboard's card. */
@Composable
private fun ConnectionBanner(onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.large, vertical = Spacing.small),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
    ) {
        Row(
            Modifier.padding(horizontal = Spacing.large, vertical = Spacing.medium),
            horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_error_outline), null, Modifier.size(20.dp))
            Text(stringResource(R.string.settings_connection_banner), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        }
    }
}

/** The search over every setting, drawn as the app's search fields are: a rounded field with a magnifier. */
@Composable
private fun SettingsSearchField(query: String, onQuery: (String) -> Unit) {
    val look = LocalAppearance.current.look
    val filled = look?.filledField == true
    OutlinedTextField(
        value = query,
        onValueChange = onQuery,
        modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.large, vertical = Spacing.small),
        singleLine = true,
        shape = look?.field ?: CircleShape,
        leadingIcon = { Icon(painterResource(R.drawable.ic_search), null, Modifier.size(20.dp)) },
        placeholder = { Text(stringResource(R.string.settings_search)) },
        colors = OutlinedTextFieldDefaults.colors(
            unfocusedContainerColor = if (filled) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surfaceContainerLow,
            focusedContainerColor = if (filled) MaterialTheme.colorScheme.surfaceContainerHighest else MaterialTheme.colorScheme.surfaceContainerLow,
            unfocusedBorderColor = if (filled) Color.Transparent else MaterialTheme.colorScheme.outlineVariant,
        ),
    )
}

/** Who is signed in to which dashboard, and whether the chat connection works. Leads to the account page. */
@Composable
private fun StatusCard(name: String, dashboard: String, status: ConnectionStatus, onClick: () -> Unit, action: @Composable () -> Unit) {
    val failed = status is ConnectionStatus.Failed
    Surface(
        onClick = onClick,
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = Spacing.large, vertical = Spacing.small),
        shape = MaterialTheme.shapes.extraLarge,
        color = if (failed) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        border = LocalAppearance.current.look?.stroke(MaterialTheme.colorScheme),
    ) {
        Row(
            modifier = Modifier.padding(Spacing.large),
            horizontalArrangement = Arrangement.spacedBy(Spacing.large),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .background(MaterialTheme.colorScheme.primary, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = name.trim().take(1).uppercase(),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onPrimary,
                )
            }
            Column(Modifier.weight(1f)) {
                // The action sits beside the name, so that the address and the connection keep the width of the card.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    action()
                }
                Text(
                    text = dashboard,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(8.dp)
                            .background(
                                when (status) {
                                    ConnectionStatus.Checking -> MaterialTheme.colorScheme.outline
                                    is ConnectionStatus.Connected -> MaterialTheme.colorScheme.primary
                                    is ConnectionStatus.Failed -> MaterialTheme.colorScheme.error
                                },
                                CircleShape,
                            ),
                    )
                    Text(
                        text = when (status) {
                            ConnectionStatus.Checking -> stringResource(R.string.connection_checking)
                            is ConnectionStatus.Connected ->
                                stringResource(R.string.connection_ready) + " · " + stringResource(R.string.home_version, status.version)
                            is ConnectionStatus.Failed -> stringResource(R.string.connection_failed)
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (failed) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun SettingsPreview() {
    TalariaTheme {
        SettingsContent(
            name = "jesse",
            dashboard = "Home · http://100.64.0.1:9119",
            status = ConnectionStatus.Connected("0.23.5", sessionAuthority = false),
            profile = "Work",
            models = "claude-fable-5-2",
            notifications = "On · battery saving may delay them",
            privacy = "App lock off · Titles shown outside the app",
            display = "Text 100% · English",
            onPage = {},
            onFeature = {},
            onSwitchDashboard = {},
        )
    }
}
