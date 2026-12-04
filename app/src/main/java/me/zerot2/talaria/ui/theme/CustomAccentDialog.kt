package me.zerot2.talaria.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import me.zerot2.talaria.R

/** Hues offered as one tap each, every 30 degrees. */
private val QUICK_HUES = List(12) { it * 30f }

/** A colour of [hue] at a middle tone, to draw the slider's track and the quick picks. */
private fun hueColor(hue: Float, tone: Float = 55f): Color = Color(ColorUtils.M3HCTToColor(hue, 60f, tone))

/**
 * Picks the hue of a custom accent. Only the hue is the user's: tones stay fixed, so the result
 * reads as well as the built-in palettes in both light and dark.
 */
@Composable
internal fun CustomAccentDialog(initialHue: Float, appearance: AppAppearance, onDismiss: () -> Unit, onPick: (AppPalette) -> Unit) {
    var hue by rememberSaveable { mutableFloatStateOf(initialHue) }
    val palette = remember(hue) { AppPalette.custom(hue) }
    val dark = isSystemInDarkTheme()
    val hueLabel = stringResource(R.string.theme_custom_hue)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.theme_custom_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                // How it looks in the appearance in use, day and night side by side.
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    for (night in listOf(dark, !dark)) {
                        AccentPreview(palette.appearanceColors(appearance, night), Modifier.weight(1f))
                    }
                }
                Box(
                    Modifier.fillMaxWidth().height(12.dp).clip(CircleShape)
                        .background(Brush.horizontalGradient(List(13) { hueColor(it * 30f) })),
                )
                Slider(
                    value = hue,
                    onValueChange = { hue = it },
                    valueRange = 0f..359f,
                    modifier = Modifier.semantics { contentDescription = hueLabel },
                    colors = SliderDefaults.colors(thumbColor = hueColor(hue), activeTrackColor = Color.Transparent, inactiveTrackColor = Color.Transparent),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    for (quick in QUICK_HUES) {
                        val chosen = kotlin.math.abs(quick - hue) < 1f
                        Box(
                            Modifier.size(20.dp).clip(CircleShape).background(hueColor(quick))
                                .then(if (chosen) Modifier.border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier)
                                .clickable { hue = quick },
                        )
                    }
                }
                Text(stringResource(R.string.theme_custom_help), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = { TextButton(onClick = { onPick(palette) }) { Text(stringResource(R.string.action_save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** A page of [colors] with a button and a message bubble on it. */
@Composable
private fun AccentPreview(colors: androidx.compose.material3.ColorScheme, modifier: Modifier) {
    Column(
        modifier.clip(RoundedCornerShape(12.dp)).background(colors.background)
            .border(1.dp, colors.outlineVariant, RoundedCornerShape(12.dp)).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
        horizontalAlignment = Alignment.End,
    ) {
        Text(
            "Aa", color = colors.onSecondaryContainer, style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(colors.secondaryContainer).padding(horizontal = 10.dp, vertical = 4.dp),
        )
        Button(
            onClick = {}, enabled = true, modifier = Modifier.fillMaxWidth().height(32.dp),
            colors = ButtonDefaults.buttonColors(containerColor = colors.primary, contentColor = colors.onPrimary),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp),
        ) { Text(stringResource(R.string.theme_custom_sample), style = MaterialTheme.typography.labelMedium) }
    }
}
