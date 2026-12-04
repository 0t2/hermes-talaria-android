package me.zerot2.talaria.ui.theme

import android.os.Build
import androidx.annotation.ChecksSdkIntAtLeast
import androidx.annotation.StringRes
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.core.graphics.ColorUtils
import me.zerot2.talaria.R

/**
 * Where the app's accent comes from: the fork's own colours, the wallpaper, one of a few fixed
 * families, or a hue the user picked. Accents are built on fixed Material tones, so whatever the
 * hue, text on them and they on the page keep the contrast the fixed families have.
 */
internal class AppPalette private constructor(
    val key: String,
    @param:StringRes val label: Int,
    private val hues: PaletteHues? = null,
    /** The hue the user picked, for [CUSTOM]; null for the others. */
    val customHue: Float? = null,
) {
    @ChecksSdkIntAtLeast(api = Build.VERSION_CODES.S)
    fun usesSystemColors(appearance: AppAppearance): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            (this == Wallpaper || (this == Default && (AppStyle.useDynamicColors || appearance == AppAppearance.Material)))

    /** A palette with its own accent hues. */
    val isAccent: Boolean get() = hues != null

    val isCustom: Boolean get() = customHue != null

    val lightColors by lazy { hues?.scheme(dark = false) ?: AppStyle.lightColors }
    val darkColors by lazy { hues?.scheme(dark = true) ?: AppStyle.darkColors }

    override fun equals(other: Any?) = other is AppPalette && other.key == key && other.customHue == customHue
    override fun hashCode() = 31 * key.hashCode() + (customHue?.hashCode() ?: 0)
    override fun toString() = if (customHue == null) key else "$key($customHue)"

    companion object {
        const val CUSTOM = "custom"

        /** The fork's own palette, from [AppStyle]. */
        val Default = AppPalette("default", R.string.theme_default)

        /** The device wallpaper supplies the accent on Android 12 and later. */
        val Wallpaper = AppPalette("wallpaper", R.string.theme_wallpaper)
        val Ocean = AppPalette("ocean", R.string.theme_ocean, PaletteHues(245f, 195f, 85f))
        val Forest = AppPalette("forest", R.string.theme_forest, PaletteHues(155f, 110f, 60f))
        val Terracotta = AppPalette("terracotta", R.string.theme_terracotta, PaletteHues(42f, 75f, 345f))

        private val fixed = listOf(Default, Wallpaper, Ocean, Forest, Terracotta)

        /** An accent of the user's own [hue] (0 to 360), with neighbours for the secondary and tertiary colours. */
        fun custom(hue: Float): AppPalette {
            val h = ((hue % 360f) + 360f) % 360f
            return AppPalette(CUSTOM, R.string.theme_custom, PaletteHues(h, (h + 330f) % 360f, (h + 60f) % 360f), customHue = h)
        }

        /** The fixed palettes this device can show; a custom one is offered beside them. */
        val offered get() = fixed.filter { it != Wallpaper || Build.VERSION.SDK_INT >= Build.VERSION_CODES.S }

        fun fromKey(key: String?, customHue: Float? = null): AppPalette =
            if (key == CUSTOM && customHue != null) custom(customHue) else fixed.firstOrNull { it.key == key } ?: Default
    }
}

/** Material hue, chroma and tone keep foregrounds legible across all three accent families. */
private class PaletteHues(val primary: Float, val secondary: Float, val tertiary: Float) {
    fun scheme(dark: Boolean): ColorScheme {
        fun color(hue: Float, chroma: Float, lightTone: Int, darkTone: Int): Color {
            val tone = if (dark) darkTone else lightTone
            return Color(ColorUtils.M3HCTToColor(hue, chroma, tone.toFloat()))
        }
        fun primary(light: Int, night: Int) = color(primary, 52f, light, night)
        fun secondary(light: Int, night: Int) = color(secondary, 28f, light, night)
        fun tertiary(light: Int, night: Int) = color(tertiary, 36f, light, night)
        fun neutral(light: Int, night: Int) = color(primary, 6f, light, night)
        fun variant(light: Int, night: Int) = color(primary, 12f, light, night)

        val base = if (dark) darkColorScheme() else lightColorScheme()
        val accent = primary(40, 80)
        val surface = neutral(98, 6)
        val onSurface = neutral(10, 90)
        return base.copy(
            primary = accent, onPrimary = primary(100, 20),
            primaryContainer = primary(90, 30), onPrimaryContainer = primary(10, 90),
            secondary = secondary(40, 80), onSecondary = secondary(100, 20),
            secondaryContainer = secondary(90, 30), onSecondaryContainer = secondary(10, 90),
            tertiary = tertiary(40, 80), onTertiary = tertiary(100, 20),
            tertiaryContainer = tertiary(90, 30), onTertiaryContainer = tertiary(10, 90),
            background = surface, onBackground = onSurface,
            surface = surface, onSurface = onSurface, surfaceTint = accent,
            surfaceVariant = variant(90, 30), onSurfaceVariant = variant(30, 80),
            surfaceBright = neutral(98, 24), surfaceDim = neutral(87, 6),
            surfaceContainerLowest = neutral(100, 4), surfaceContainerLow = neutral(96, 10),
            surfaceContainer = neutral(94, 12), surfaceContainerHigh = neutral(92, 17),
            surfaceContainerHighest = neutral(90, 22),
            inversePrimary = primary(80, 40), inverseSurface = neutral(20, 90),
            inverseOnSurface = neutral(95, 20), outline = variant(50, 60), outlineVariant = variant(80, 30),
            primaryFixed = primary(90, 90), primaryFixedDim = primary(80, 80),
            onPrimaryFixed = primary(10, 10), onPrimaryFixedVariant = primary(30, 30),
            secondaryFixed = secondary(90, 90), secondaryFixedDim = secondary(80, 80),
            onSecondaryFixed = secondary(10, 10), onSecondaryFixedVariant = secondary(30, 30),
            tertiaryFixed = tertiary(90, 90), tertiaryFixedDim = tertiary(80, 80),
            onTertiaryFixed = tertiary(10, 10), onTertiaryFixedVariant = tertiary(30, 30),
        )
    }
}
