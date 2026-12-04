package me.zerot2.talaria.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What an appearance's colours owe the reader, in light and in dark: text that can be read on
 * everything it is put on, and controls that can be told from the page.
 */
class AppearanceColorsTest {
    private fun contrast(a: Color, b: Color): Float {
        val (light, dark) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (light + .05f) / (dark + .05f)
    }

    private val derived = listOf(AppAppearance.ZeroT2, AppAppearance.Airy)

    private fun pairs(c: ColorScheme) = listOf(
        // Text and what it stands on: 4.5 to 1.
        Triple("text on the page", c.onBackground to c.background, 4.5f),
        Triple("text on a card", c.onSurface to c.surfaceContainerLow, 4.5f),
        Triple("text on a reply", c.onSurface to c.surfaceContainerHigh, 4.5f),
        Triple("text on a fill", c.onSurface to c.surfaceContainerHighest, 4.5f),
        Triple("quiet text on the page", c.onSurfaceVariant to c.background, 4.5f),
        Triple("quiet text on a reply", c.onSurfaceVariant to c.surfaceContainerHigh, 4.5f),
        Triple("quiet text on a fill", c.onSurfaceVariant to c.surfaceContainerHighest, 4.5f),
        Triple("accent as text on the page", c.primary to c.background, 4.5f),
        Triple("accent as text on a reply", c.primary to c.surfaceContainerHigh, 4.5f),
        Triple("text on the accent", c.onPrimary to c.primary, 4.5f),
        Triple("text on the accent's container", c.onPrimaryContainer to c.primaryContainer, 4.5f),
        Triple("the user's message", c.onSecondaryContainer to c.secondaryContainer, 4.5f),
        Triple("second accent on the page", c.tertiary to c.background, 4.5f),
        Triple("text on the second accent", c.onTertiary to c.tertiary, 4.5f),
        Triple("text on the second accent's container", c.onTertiaryContainer to c.tertiaryContainer, 4.5f),
        Triple("an error on the page", c.error to c.background, 4.5f),
        Triple("text on an error", c.onError to c.error, 4.5f),
        Triple("text on an error's container", c.onErrorContainer to c.errorContainer, 4.5f),
        Triple("text on a snackbar", c.inverseOnSurface to c.inverseSurface, 4.5f),
        // The outline of a control: 3 to 1.
        Triple("an outline on the page", c.outline to c.background, 3f),
    )

    @Test fun textCanBeReadOnEverythingItStandsOnInEveryAppearance() {
        val failures = buildList {
            for (appearance in derived) for (dark in listOf(false, true)) {
                for ((what, colours, least) in pairs(AppPalette.Default.appearanceColors(appearance, dark))) {
                    val ratio = contrast(colours.first, colours.second)
                    if (ratio < least) add("${appearance.key} ${if (dark) "dark" else "light"}: $what is %.2f, under $least".format(ratio))
                }
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun whatIsRaisedIsLighterAtNightAndCardsAreTheLightestByDay() {
        for (appearance in derived) {
            val night = AppPalette.Default.appearanceColors(appearance, dark = true)
            val steps = listOf(night.background, night.surfaceContainerLow, night.surfaceContainer, night.surfaceContainerHigh, night.surfaceContainerHighest)
            assertEquals("${appearance.key}: each step up is lighter", steps.sortedBy { it.luminance() }, steps)
            val day = AppPalette.Default.appearanceColors(appearance, dark = false)
            assertTrue("${appearance.key}: a card is no darker than the page", day.surfaceContainerLow.luminance() >= day.background.luminance())
        }
    }
}
