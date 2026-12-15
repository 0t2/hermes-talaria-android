package me.zerot2.talaria.ui.account

import android.app.StatusBarManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.Icon as SystemIcon
import android.os.Build
import androidx.annotation.RequiresApi
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.selection.toggleable
import me.zerot2.talaria.ui.components.AppListItem
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import me.zerot2.talaria.ui.theme.Spacing
import me.zerot2.talaria.ui.navigation.LocalInterfacePending
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.res.painterResource
import kotlin.math.roundToInt
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.core.net.toUri
import me.zerot2.talaria.Preferences
import me.zerot2.talaria.R
import me.zerot2.talaria.integration.NewChatTile

/**
 * Whether chat titles may show outside the app.
 *
 * @param onTitlesOutside called after the choice was stored, to make what is outside follow it
 */
@Composable
fun TitlesOutsideRow(preferences: Preferences, onTitlesOutside: (Boolean) -> Unit) {
    AppListItem(
        modifier = Modifier.settingSearchTarget(R.string.account_titles_outside).toggleable(
            value = preferences.titlesOutside,
            role = Role.Switch,
            onValueChange = {
                preferences.showTitlesOutside(it)
                onTitlesOutside(it)
            },
        ),
        headlineContent = { Text(stringResource(R.string.account_titles_outside)) },
        supportingContent = { Text(stringResource(R.string.account_titles_outside_help)) },
        trailingContent = { Switch(checked = preferences.titlesOutside, onCheckedChange = null) },
    )
}

/** The interface: the tabs, or one conversation and a side menu. */
@Composable
fun InterfaceRow(preferences: Preferences) {
    Column(
        Modifier.settingSearchTarget(R.string.minimal_mode).fillMaxWidth()
            .padding(horizontal = Spacing.large, vertical = Spacing.medium),
        verticalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            val choices = listOf(false to R.string.interface_full, true to R.string.interface_minimal)
            choices.forEachIndexed { index, (minimal, label) ->
                SegmentedButton(
                    selected = preferences.minimal == minimal,
                    onClick = { preferences.chooseMinimal(minimal) },
                    shape = SegmentedButtonDefaults.itemShape(index, choices.size),
                ) { Text(stringResource(label), maxLines = 1) }
            }
        }
        Text(
            stringResource(if (preferences.minimal) R.string.minimal_mode_help else R.string.interface_full_help),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        // Chosen here, put in place on leaving Settings: said, so that nothing seems to have failed.
        if (LocalInterfacePending.current) Text(
            stringResource(R.string.interface_pending),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

/** Which tab the full interface opens on: the chats, or the bots. */
@Composable
fun HomeRow(preferences: Preferences) {
    AppListItem(
        modifier = Modifier.settingSearchTarget(R.string.home_opens_on),
        headlineContent = { Text(stringResource(R.string.home_opens_on)) },
        trailingContent = {
            SingleChoiceSegmentedButtonRow {
                val choices = listOf(true to R.string.feed_agents, false to R.string.feed_recent)
                choices.forEachIndexed { index, (bots, label) ->
                    SegmentedButton(
                        selected = preferences.botsHome == bots,
                        onClick = { preferences.chooseBotsHome(bots) },
                        shape = SegmentedButtonDefaults.itemShape(index, choices.size),
                        icon = {},
                    ) { Text(stringResource(label), maxLines = 1) }
                }
            }
        },
    )
}

/** How large a chat's text is, in steps around the system's text size. */
@Composable
fun TextSizeRow(preferences: Preferences) {
    AppListItem(
        modifier = Modifier.settingSearchTarget(R.string.account_text_size),
        headlineContent = { Text(stringResource(R.string.account_text_size)) },
        supportingContent = { Text(stringResource(R.string.account_text_size_value, (preferences.transcriptScale * 100).roundToInt())) },
        trailingContent = {
            Row {
                IconButton(onClick = { preferences.stepTranscriptScale(-1) }) { Icon(painterResource(R.drawable.ic_remove), stringResource(R.string.keys_text_smaller)) }
                IconButton(onClick = { preferences.stepTranscriptScale(1) }) { Icon(painterResource(R.drawable.ic_add), stringResource(R.string.keys_text_larger)) }
            }
        },
    )
}

/** Opens the system's page for this app's language, which Android keeps per app from version 13 on. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
fun LanguageRow() {
    val context = LocalContext.current
    AppListItem(
        modifier = Modifier.settingSearchTarget(R.string.account_language).clickable {
            try {
                context.startActivity(Intent(Settings.ACTION_APP_LOCALE_SETTINGS, "package:${context.packageName}".toUri()))
            } catch (_: ActivityNotFoundException) {
                // A device without that screen: the app follows the system's language.
            }
        },
        headlineContent = { Text(stringResource(R.string.account_language)) },
        supportingContent = { Text(stringResource(R.string.account_language_help)) },
    )
}

/** Offers the "New chat" tile for Quick Settings. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
fun TileRow() {
    val context = LocalContext.current
    val tileLabel = stringResource(R.string.chat_new)
    AppListItem(
        modifier = Modifier.settingSearchTarget(R.string.account_add_tile).clickable {
            // The system asks; it remembers a refusal and stops asking after a few.
            context.getSystemService(StatusBarManager::class.java)?.requestAddTileService(
                ComponentName(context, NewChatTile::class.java),
                tileLabel,
                SystemIcon.createWithResource(context, R.drawable.ic_notification),
                context.mainExecutor,
            ) {}
        },
        headlineContent = { Text(stringResource(R.string.account_add_tile)) },
        supportingContent = { Text(stringResource(R.string.account_add_tile_help)) },
    )
}
