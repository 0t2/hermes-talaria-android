package me.zerot2.talaria.ui.theme

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import me.zerot2.talaria.Preferences
import me.zerot2.talaria.R
import me.zerot2.talaria.ui.account.settingSearchTarget
import me.zerot2.talaria.ui.components.AppListItem

/** Light, dark, or whatever the phone is set to. */
@Composable
internal fun ColorModeRow(preferences: Preferences) {
    val selected = preferences.colorMode
    var choosing by rememberSaveable { mutableStateOf(false) }
    AppListItem(
        modifier = Modifier.settingSearchTarget(R.string.color_mode_title).clickable { choosing = true },
        headlineContent = { Text(stringResource(R.string.color_mode_title)) },
        supportingContent = { Text(stringResource(selected.label)) },
    )
    if (choosing) {
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text(stringResource(R.string.color_mode_title)) },
            text = {
                Column(Modifier.selectableGroup()) {
                    for (mode in ColorMode.entries) {
                        AppListItem(
                            modifier = Modifier.selectable(
                                selected = mode == selected,
                                role = Role.RadioButton,
                                onClick = {
                                    preferences.chooseColorMode(mode)
                                    choosing = false
                                },
                            ),
                            headlineContent = { Text(stringResource(mode.label)) },
                            leadingContent = { RadioButton(selected = mode == selected, onClick = null) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { choosing = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}
