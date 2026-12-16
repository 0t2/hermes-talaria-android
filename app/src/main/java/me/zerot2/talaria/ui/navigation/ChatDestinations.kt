package me.zerot2.talaria.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalResources
import androidx.navigation.NavHostController
import me.zerot2.talaria.Preferences
import me.zerot2.talaria.R
import me.zerot2.talaria.ui.AccountRoute
import me.zerot2.talaria.ui.BoardRoute
import me.zerot2.talaria.ui.BotManageRoute
import me.zerot2.talaria.ui.BotsRoute
import me.zerot2.talaria.ui.CapabilitiesRoute
import me.zerot2.talaria.ui.CronRoute
import me.zerot2.talaria.ui.FilesRoute
import me.zerot2.talaria.ui.HostStatusRoute
import me.zerot2.talaria.ui.InboxRoute
import me.zerot2.talaria.ui.SettingsPageRoute
import me.zerot2.talaria.ui.UsageRoute
import me.zerot2.talaria.ui.account.isVisible
import me.zerot2.talaria.ui.account.settingsSearchRows
import me.zerot2.talaria.ui.chats.SearchDestination

/** Only built while searching. Use the same visibility rules and focus targets as Settings. */
@Composable
internal fun chatDestinations(
    nav: NavHostController,
    preferences: Preferences,
    profile: String?,
    bots: List<String>,
    titles: Map<String, String>,
    newChat: () -> Unit,
    archive: (() -> Unit)? = null,
): List<SearchDestination> {
    val resources = LocalResources.current
    val go = resources.getString(R.string.work_go)
    return buildList {
        fun destination(label: Int, aliases: String = "", open: () -> Unit) {
            add(SearchDestination(resources.getString(label), go, aliases, open))
        }
        destination(R.string.chat_new, resources.getString(R.string.files_add), newChat)
        if (archive != null) destination(R.string.chats_archived, open = archive)
        destination(R.string.reports_inbox, "inbox") { nav.navigate(InboxRoute(profile)) }
        destination(R.string.cron_title, "cron routines") { nav.navigate(CronRoute(profile)) }
        destination(R.string.bots_title, "agents profiles") { nav.navigate(BotsRoute) }
        destination(R.string.files_title) { nav.navigate(FilesRoute(profile = profile)) }
        destination(R.string.board_title, "kanban") { nav.navigate(BoardRoute) }
        destination(R.string.host_status_title) { nav.navigate(HostStatusRoute) }
        destination(R.string.host_usage_title) { nav.navigate(UsageRoute(profile)) }
        destination(R.string.caps_title) { nav.navigate(CapabilitiesRoute(profile)) }
        destination(R.string.tab_settings) { nav.navigate(AccountRoute) }
        for (id in bots) {
            val name = titles[id]?.takeIf(String::isNotBlank) ?: id
            add(SearchDestination(name, resources.getString(R.string.bot_details), id) { nav.navigate(BotManageRoute(id, name)) })
        }
        for (row in settingsSearchRows) {
            if (!row.isVisible(preferences)) continue
            add(SearchDestination(resources.getString(row.label), resources.getString(R.string.tab_settings)) {
                // A settings page shares the tab's view model.
                nav.navigate(AccountRoute) { launchSingleTop = true }
                nav.navigate(SettingsPageRoute(row.page.name, resources.getResourceEntryName(row.label)))
            })
        }
    }
}
