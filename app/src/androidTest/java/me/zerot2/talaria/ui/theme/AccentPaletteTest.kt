package me.zerot2.talaria.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Accents are built with Android's colour maths, so these run on a device. */
class AccentPaletteTest {
    private fun contrast(a: Color, b: Color): Float {
        val (light, dark) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (light + .05f) / (dark + .05f)
    }

    @Test fun anAccentOfAnyHueStaysReadableInEveryAppearance() {
        val palettes = listOf(AppPalette.Ocean, AppPalette.Forest, AppPalette.Terracotta) + List(36) { AppPalette.custom(it * 10f) }
        val failures = buildList {
            for (palette in palettes) for (appearance in AppAppearance.offered) for (dark in listOf(false, true)) {
                val c = palette.appearanceColors(appearance, dark)
                for ((what, pair) in listOf(
                    "accent as text on the page" to (c.primary to c.background),
                    "accent as text on a reply" to (c.primary to c.surfaceContainerHigh),
                    "text on the accent" to (c.onPrimary to c.primary),
                    "text on the accent's container" to (c.onPrimaryContainer to c.primaryContainer),
                    "the user's message" to (c.onSecondaryContainer to c.secondaryContainer),
                )) {
                    val ratio = contrast(pair.first, pair.second)
                    if (ratio < 4.5f) add("$palette ${appearance.key} ${if (dark) "dark" else "light"}: $what is %.2f".format(ratio))
                }
            }
        }
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }

    @Test fun aCustomHueIsKeptAndReadBack() {
        val picked = AppPalette.custom(370f)
        assertEquals(10f, picked.customHue)
        assertEquals(picked, AppPalette.fromKey(AppPalette.CUSTOM, 10f))
        assertEquals(AppPalette.Default, AppPalette.fromKey(AppPalette.CUSTOM, null))
        assertEquals(AppPalette.Ocean, AppPalette.fromKey("ocean", 10f))
    }
}
