package me.zerot2.talaria.ui.theme

import androidx.compose.foundation.border
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import me.zerot2.talaria.Preferences
import me.zerot2.talaria.R
import me.zerot2.talaria.ui.account.settingSearchTarget
import me.zerot2.talaria.ui.components.AppListItem
import androidx.compose.material3.RadioButtonDefaults

@Composable
internal fun AppearancePickerRow(preferences: Preferences) {
    val context = LocalContext.current
    val selected = preferences.appearance
    var choosing by rememberSaveable { mutableStateOf(false) }
    AppListItem(
        modifier = Modifier.clickable { choosing = true },
        headlineContent = { Text(stringResource(R.string.appearance_title)) },
        supportingContent = { Text(stringResource(selected.label)) },
    )
    if (choosing) {
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text(stringResource(R.string.appearance_title)) },
            text = {
                AppearanceOptions(selected, preferences.palette, Modifier.verticalScroll(rememberScrollState())) { appearance ->
                    preferences.selectAppearance(context, appearance)
                    choosing = false
                }
            },
            confirmButton = { TextButton(onClick = { choosing = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
internal fun ThemePickerRow(preferences: Preferences) {
    val context = LocalContext.current
    val selected = preferences.palette
    var choosing by rememberSaveable { mutableStateOf(false) }
    var pickingHue by rememberSaveable { mutableStateOf(false) }
    if (pickingHue) {
        CustomAccentDialog(
            initialHue = selected.customHue ?: preferences.lastCustomHue,
            appearance = LocalAppearance.current,
            onDismiss = { pickingHue = false },
            onPick = {
                preferences.selectPalette(context, it)
                pickingHue = false
            },
        )
    }
    AppListItem(
        modifier = Modifier.settingSearchTarget(R.string.theme_title).clickable { choosing = true },
        headlineContent = { Text(stringResource(R.string.theme_title)) },
        supportingContent = { Text(paletteLabel(selected)) },
        trailingContent = { PaletteSwatches(selected) },
    )
    if (choosing) {
        val usesWallpaperByDefault = LocalAppearance.current == AppAppearance.Material
        val palettes = AppPalette.offered.filter {
            it != AppPalette.Wallpaper || !usesWallpaperByDefault || selected == AppPalette.Wallpaper
        }
        AlertDialog(
            onDismissRequest = { choosing = false },
            title = { Text(stringResource(R.string.theme_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                    for (palette in palettes) {
                        AppListItem(
                            modifier = Modifier.selectable(
                                selected = palette == selected,
                                role = Role.RadioButton,
                                onClick = {
                                    preferences.selectPalette(context, palette)
                                    choosing = false
                                },
                            ),
                            headlineContent = { Text(paletteLabel(palette)) },
                            leadingContent = { RadioButton(selected = palette == selected, onClick = null) },
                            trailingContent = { PaletteSwatches(palette) },
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        )
                    }
                    // A hue of the user's own; tapping it again changes the hue.
                    AppListItem(
                        modifier = Modifier.selectable(
                            selected = selected.isCustom,
                            role = Role.RadioButton,
                            onClick = {
                                choosing = false
                                pickingHue = true
                            },
                        ),
                        headlineContent = { Text(stringResource(R.string.theme_custom)) },
                        supportingContent = { Text(stringResource(R.string.theme_custom_summary)) },
                        leadingContent = { RadioButton(selected = selected.isCustom, onClick = null) },
                        trailingContent = { PaletteSwatches(if (selected.isCustom) selected else AppPalette.custom(preferences.lastCustomHue)) },
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { choosing = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

@Composable
private fun paletteLabel(palette: AppPalette): String {
    val appearance = LocalAppearance.current
    val label = when {
        palette != AppPalette.Default -> palette.label
        appearance.look != null -> R.string.appearance_accent
        else -> palette.label
    }
    return stringResource(label)
}

@Composable
private fun PaletteSwatches(palette: AppPalette) {
    val colors = palette.colorScheme()
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
        for (color in listOf(colors.primary, colors.secondary, colors.tertiary)) {
            Spacer(Modifier.size(12.dp).background(color, CircleShape))
        }
    }
}

@Composable
internal fun AppearanceOptions(
    selected: AppAppearance,
    palette: AppPalette,
    modifier: Modifier = Modifier,
    onSelect: (AppAppearance) -> Unit,
) {
    Column(modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
        for (row in AppAppearance.offered.chunked(2)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                for (appearance in row) {
                    AppearanceTile(appearance, selected == appearance, palette, Modifier.weight(1f)) {
                        onSelect(appearance)
                    }
                }
                if (row.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    }
}

/** One appearance to choose: a sample of it in its own colours, its name, and whether it is the one chosen. */
@Composable
private fun AppearanceTile(appearance: AppAppearance, selected: Boolean, palette: AppPalette, modifier: Modifier, onClick: () -> Unit) {
    val colors = palette.colorScheme(appearance = appearance)
    Column(
        modifier.clip(RoundedCornerShape(16.dp))
            .background(colors.surfaceContainerLow)
            .then(if (selected) Modifier.border(2.dp, colors.primary, RoundedCornerShape(16.dp)) else Modifier)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(Spacing.small),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
    ) {
        Box(Modifier.fillMaxWidth().height(54.dp), contentAlignment = Alignment.Center) {
            // Two messages in the appearance's own colours, corners and line.
            val look = appearance.look
            val corner = look?.shapes?.extraSmall ?: CircleShape
            val line = look?.stroke(colors)?.let { Modifier.border(it, corner) } ?: Modifier
            Column(Modifier.width(72.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Spacer(Modifier.align(Alignment.End).size(40.dp, 14.dp)
                    .background(if (look == null) colors.primaryContainer else colors.secondaryContainer, corner).then(line))
                Spacer(Modifier.size(52.dp, 14.dp)
                    .background(if (look == null) colors.secondaryContainer else colors.surfaceContainerHigh, corner).then(line))
            }
        }
        Text(stringResource(appearance.label), color = colors.onSurface, style = MaterialTheme.typography.labelLarge)
        RadioButton(
            selected = selected,
            onClick = null,
            colors = RadioButtonDefaults.colors(
                selectedColor = colors.primary, unselectedColor = colors.onSurfaceVariant,
            ),
        )
    }
}
