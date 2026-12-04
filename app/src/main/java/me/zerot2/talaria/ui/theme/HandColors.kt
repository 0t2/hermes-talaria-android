package me.zerot2.talaria.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * A scheme whose colours are named one by one, for the appearances whose greys follow no single
 * rule: a page that is truly black, or cards darker than usual.
 * [bubble] is the user's own messages and whatever is selected; [low] to [highest] go from cards up to fills.
 * A chosen palette replaces the accent, and the user's messages too where [accentBubble] says they are in the accent's colour.
 */
private fun AppPalette.byHand(
    dark: Boolean, page: Long, ink: Long, quiet: Long, outline: Long, hairline: Long,
    low: Long, container: Long, high: Long, highest: Long,
    primary: Long, onPrimary: Long, primaryContainer: Long, onPrimaryContainer: Long,
    bubble: Long, onBubble: Long,
    tertiary: Long, onTertiary: Long, tertiaryContainer: Long, onTertiaryContainer: Long,
    accentBubble: Boolean = false,
): ColorScheme {
    val accent = (if (dark) darkColors else lightColors).takeIf { isAccent }
    val chosen = accent?.takeIf { accentBubble }?.let { chosenBubble(it, dark, solid = true) }
    val main = accent?.primary ?: Color(primary)
    val onMain = accent?.onPrimary ?: Color(onPrimary)
    return (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = main, onPrimary = onMain,
        primaryContainer = accent?.primaryContainer ?: Color(primaryContainer),
        onPrimaryContainer = accent?.onPrimaryContainer ?: Color(onPrimaryContainer),
        secondary = main, onSecondary = onMain,
        secondaryContainer = chosen?.first ?: Color(bubble), onSecondaryContainer = chosen?.second ?: Color(onBubble),
        tertiary = Color(tertiary), onTertiary = Color(onTertiary),
        tertiaryContainer = Color(tertiaryContainer), onTertiaryContainer = Color(onTertiaryContainer),
        error = if (dark) Color(0xFFF87171) else Color(0xFFC81E1E), onError = if (dark) Color(0xFF450A0A) else Color.White,
        errorContainer = if (dark) Color(0xFF5C1414) else Color(0xFFFEE2E2),
        onErrorContainer = if (dark) Color(0xFFFECACA) else Color(0xFF7F1D1D),
        background = Color(page), onBackground = Color(ink), surface = Color(page), onSurface = Color(ink), surfaceTint = main,
        surfaceVariant = Color(hairline), onSurfaceVariant = Color(quiet),
        surfaceBright = if (dark) Color(highest) else Color.White, surfaceDim = if (dark) Color(page) else Color(highest),
        surfaceContainerLowest = if (dark) Color(page) else Color.White, surfaceContainerLow = Color(low),
        surfaceContainer = Color(container), surfaceContainerHigh = Color(high), surfaceContainerHighest = Color(highest),
        outline = Color(outline), outlineVariant = Color(hairline),
        inverseSurface = Color(ink), inverseOnSurface = Color(page), inversePrimary = main,
    )
}

/**
 * 0t2: white panels on a pale grey ground by day, graphite panels on true black at night, text in
 * near-black or near-white and two greys, and a terminal orange for what acts. The user's own
 * messages are in the ink itself. The ground is a shade lighter than 0t2's own so that the orange
 * and the error red can be read on it.
 */
internal fun AppPalette.zerot2Colors(dark: Boolean): ColorScheme = if (dark) {
    byHand(
        dark, page = 0xFF000000, ink = 0xFFF2F2F2, quiet = 0xFFBABABA, outline = 0xFF7A7A7A, hairline = 0xFF262626,
        low = 0xFF141414, container = 0xFF1A1A1A, high = 0xFF1F1F1F, highest = 0xFF2A2A2A,
        primary = 0xFFFF8A52, onPrimary = 0xFF1A0A02, primaryContainer = 0xFF4A1D08, onPrimaryContainer = 0xFFFFD2BD,
        bubble = 0xFFF2F2F2, onBubble = 0xFF141414,
        tertiary = 0xFF9FBCFF, onTertiary = 0xFF0A1F44, tertiaryContainer = 0xFF1E3260, onTertiaryContainer = 0xFFD6E2FF,
    )
} else {
    byHand(
        dark, page = 0xFFE9EAE8, ink = 0xFF16181D, quiet = 0xFF5C5C5C, outline = 0xFF767676, hairline = 0xFFE0E0E0,
        low = 0xFFFFFFFF, container = 0xFFF7F7F7, high = 0xFFF2F2F2, highest = 0xFFE8E8E8,
        primary = 0xFFB33A09, onPrimary = 0xFFFFFFFF, primaryContainer = 0xFFFFE3D6, onPrimaryContainer = 0xFF5A1E04,
        bubble = 0xFF16181D, onBubble = 0xFFFFFFFF,
        tertiary = 0xFF1F5FBF, onTertiary = 0xFFFFFFFF, tertiaryContainer = 0xFFDCE7FA, onTertiaryContainer = 0xFF0F2F66,
    )
}

/**
 * Airy: a white page whose cards are told by a hairline, cool greys, and a soft periwinkle for what
 * acts and for the user's own messages; a clay for what is to be noticed. At night the same on a
 * blue-black, with the periwinkle lightened so that it can be read.
 */
internal fun AppPalette.airyColors(dark: Boolean): ColorScheme = if (dark) {
    byHand(
        dark, page = 0xFF0E0F12, ink = 0xFFF2F2F4, quiet = 0xFF9A9BA3, outline = 0xFF74757C, hairline = 0xFF26272D,
        low = 0xFF16171B, container = 0xFF1A1B20, high = 0xFF1F2025, highest = 0xFF2A2B31,
        primary = 0xFF8C98E8, onPrimary = 0xFF0E0F12, primaryContainer = 0xFF262B48, onPrimaryContainer = 0xFFD3D8FA,
        bubble = 0xFF5262C2, onBubble = 0xFFFFFFFF,
        tertiary = 0xFFF0AD86, onTertiary = 0xFF2A1206, tertiaryContainer = 0xFF3B2820, onTertiaryContainer = 0xFFF7D4BF, accentBubble = true,
    )
} else {
    byHand(
        dark, page = 0xFFFFFFFF, ink = 0xFF15161A, quiet = 0xFF63646B, outline = 0xFF7E7F86, hairline = 0xFFE3E4E8,
        low = 0xFFFFFFFF, container = 0xFFF8F8FA, high = 0xFFF2F3F6, highest = 0xFFECEDF1,
        primary = 0xFF5262C2, onPrimary = 0xFFFFFFFF, primaryContainer = 0xFFE1E4F6, onPrimaryContainer = 0xFF2B3478,
        bubble = 0xFF5262C2, onBubble = 0xFFFFFFFF,
        tertiary = 0xFFA2481F, onTertiary = 0xFFFFFFFF, tertiaryContainer = 0xFFF4E1D6, onTertiaryContainer = 0xFF5A2309, accentBubble = true,
    )
}

/**
 * The user's messages in a chosen palette, and the text on them: its full colour by day where the
 * look's own are a full colour, and its container otherwise, which at night is deep enough for light text.
 */
private fun chosenBubble(chosen: ColorScheme, dark: Boolean, solid: Boolean): Pair<Color, Color> =
    if (solid && !dark) chosen.primary to chosen.onPrimary else chosen.primaryContainer to chosen.onPrimaryContainer
