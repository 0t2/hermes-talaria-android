package me.zerot2.talaria.ui.more

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import me.zerot2.talaria.R
import me.zerot2.talaria.ui.components.SettingsRow

/**
 * Labels of the feature rows. The Settings tab places each in the group it belongs to; the Kanban
 * board is a tab of its own.
 */
internal enum class MoreFeature(@StringRes val title: Int, @StringRes val summary: Int, @DrawableRes val icon: Int) {
    Schedules(R.string.cron_title, R.string.cron_about, R.drawable.ic_schedule),
    Files(R.string.files_title, R.string.files_about, R.drawable.ic_folder_outline),
    Management(R.string.native_admin, R.string.native_admin_about, R.drawable.ic_server_outline),
    Capabilities(R.string.caps_title, R.string.caps_about, R.drawable.ic_tool),
}

/** The row that opens [feature]. */
@Composable
internal fun FeatureRow(feature: MoreFeature, onOpen: (MoreFeature) -> Unit) {
    SettingsRow(stringResource(feature.title), icon = feature.icon, summary = stringResource(feature.summary)) { onOpen(feature) }
}
