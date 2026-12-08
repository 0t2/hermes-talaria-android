package me.zerot2.talaria.ui.theme

import androidx.annotation.StringRes
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.staticCompositionLocalOf
import me.zerot2.talaria.R

internal enum class AppAppearance(val key: String, @param:StringRes val label: Int) {
    Classic("classic", R.string.appearance_classic),
    Material("material", R.string.appearance_material),
    ZeroT2("zerot2", R.string.appearance_zerot2),
    Airy("airy", R.string.appearance_airy);

    val hasPlainReplies get() = this == Classic || look?.plainReplies == true

    /** A hairline separates the chats of the list. */
    val hasRowDividers get() = look?.rowDividers == true

    companion object {
        /** What the app wears until the user chooses: on a new install, and for a saved key that is no longer offered. */
        val Default = Airy

        /** In the order the pickers show them: the default first. */
        val offered = listOf(Airy, Material, Classic, ZeroT2)

        fun fromKey(key: String?) = offered.firstOrNull { it.key == key } ?: Default
    }
}

internal val LocalAppearance = staticCompositionLocalOf { AppAppearance.Classic }

internal fun AppPalette.appearanceColors(appearance: AppAppearance, dark: Boolean): ColorScheme = when (appearance) {
    AppAppearance.Classic -> if (dark) darkColors else lightColors
    AppAppearance.Material -> materialColors(dark)
    AppAppearance.ZeroT2 -> zerot2Colors(dark)
    AppAppearance.Airy -> airyColors(dark)
}
