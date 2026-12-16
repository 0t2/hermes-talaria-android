package me.zerot2.talaria.ui.more

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.material3.Badge
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import me.zerot2.talaria.TalariaApplication
import androidx.compose.ui.res.stringResource
import me.zerot2.talaria.R
import me.zerot2.talaria.ui.components.SettingsRow

/**
 * Labels of the feature rows. The Settings tab places each in the group it belongs to; the Kanban
 * board is a tab of its own.
 */
internal enum class MoreFeature(@StringRes val title: Int, @StringRes val summary: Int, @DrawableRes val icon: Int) {
    NewBot(R.string.bot_new, R.string.feed_manage, R.drawable.ic_add),
    Agents(R.string.feed_agents, R.string.feed_manage, R.drawable.ic_bot),
    Schedules(R.string.cron_title, R.string.cron_about, R.drawable.ic_schedule),
    Files(R.string.files_title, R.string.files_about, R.drawable.ic_folder_outline),
    Management(R.string.native_admin, R.string.native_admin_about, R.drawable.ic_server_outline),
    Capabilities(R.string.caps_title, R.string.caps_about, R.drawable.ic_tool),
    HostStatus(R.string.host_status_title, R.string.host_status_about, R.drawable.ic_pulse),
    Usage(R.string.host_usage_title, R.string.host_usage_about, R.drawable.ic_chart_bar),
}

/** The row that opens [feature]. The scheduled tasks' row says how many of their reports wait unread. */
@Composable
internal fun FeatureRow(feature: MoreFeature, onOpen: (MoreFeature) -> Unit) {
    val unread = if (feature == MoreFeature.Schedules) unreadReports() else 0
    SettingsRow(
        stringResource(feature.title), icon = feature.icon, summary = stringResource(feature.summary),
        trailing = if (unread > 0) ({
            val label = stringResource(R.string.inbox_unread_total, unread)
            Badge(Modifier.semantics { contentDescription = label }) { Text(unread.toString()) }
        }) else null,
    ) { onOpen(feature) }
}

/** Unread scheduled reports on the dashboard in use, as last read; zero when not known. */
@Composable
private fun unreadReports(): Int {
    val reports = (LocalContext.current.applicationContext as? TalariaApplication)?.container?.active?.reports ?: return 0
    val unread by reports.unread.collectAsState()
    return unread?.sumOf { it.count } ?: 0
}
