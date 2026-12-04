package me.zerot2.talaria.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * What an appearance draws differently from Classic, for the appearances that are told by shape,
 * line and type alone. Classic has no look: its differences are in the screens themselves.
 *
 * @param shapes the corners of cards, dialogs, menus and fields
 * @param outgoing the user's own messages
 * @param incoming replies
 * @param hairline bubbles, cards and the search field are outlined by a hairline
 * @param field the search field, and the message field unless it is a full pill
 * @param filledField the search field is a filled patch without an outline
 * @param tabPill the tab in use has a pill behind its icon; without one it is tinted
 */
internal class Look(
    val shapes: Shapes = AppStyle.shapes,
    val outgoing: Shape,
    val incoming: Shape,
    val hairline: Boolean = false,
    val field: Shape = CircleShape,
    val filledField: Boolean = false,
    val tabPill: Boolean = true,
    val typography: Typography? = null,
    val rowDividers: Boolean = false,
    val plainReplies: Boolean = false,
) {
    fun lineColor(colors: ColorScheme): Color? = if (hairline) colors.outlineVariant else null

    fun stroke(colors: ColorScheme): BorderStroke? = lineColor(colors)?.let { BorderStroke(1.dp, it) }
}

/** 0t2's type: headings heavy and set very tight, labels small with a little air between their letters. */
private val zerot2Typography = AppStyle.typography.run {
    copy(
        headlineMedium = headlineMedium.copy(fontSize = 34.sp, lineHeight = 36.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-1.2).sp),
        headlineSmall = headlineSmall.copy(fontSize = 30.sp, lineHeight = 34.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-1.0).sp),
        titleLarge = titleLarge.copy(fontSize = 20.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.2).sp),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold),
        bodyLarge = bodyLarge.copy(fontSize = 16.sp, lineHeight = 24.sp),
        labelMedium = labelMedium.copy(fontWeight = FontWeight.Medium, letterSpacing = 0.5.sp),
        labelSmall = labelSmall.copy(fontWeight = FontWeight.Medium, letterSpacing = 0.5.sp),
    )
}

/** Airy's type: large titles in the regular weight, set a little tight, with room between the lines of text. */
private val airyTypography = AppStyle.typography.run {
    copy(
        headlineMedium = headlineMedium.copy(fontSize = 34.sp, lineHeight = 40.sp, fontWeight = FontWeight.Normal, letterSpacing = (-0.7).sp),
        headlineSmall = headlineSmall.copy(fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Normal, letterSpacing = (-0.6).sp),
        titleLarge = titleLarge.copy(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Normal, letterSpacing = (-0.3).sp),
        titleMedium = titleMedium.copy(fontWeight = FontWeight.Medium),
        bodyLarge = bodyLarge.copy(lineHeight = 24.sp),
        bodyMedium = bodyMedium.copy(lineHeight = 21.sp),
    )
}

private fun corners(extraSmall: Int, small: Int, medium: Int, large: Int, extraLarge: Int) = Shapes(
    RoundedCornerShape(extraSmall.dp), RoundedCornerShape(small.dp), RoundedCornerShape(medium.dp),
    RoundedCornerShape(large.dp), RoundedCornerShape(extraLarge.dp),
)

private fun bubble(radius: Int, tail: Int, mine: Boolean) =
    if (mine) RoundedCornerShape(radius.dp, radius.dp, tail.dp, radius.dp) else RoundedCornerShape(tail.dp, radius.dp, radius.dp, radius.dp)

private val looks: Map<AppAppearance, Look> = mapOf(
    AppAppearance.Material to Look(
        shapes = Shapes(),
        outgoing = RoundedCornerShape(20.dp, 20.dp, 4.dp, 20.dp), incoming = RoundedCornerShape(20.dp, 20.dp, 20.dp, 4.dp),
    ),
    // 0t2: white panels on a grey ground, told apart by the gap between them and nothing else; square everywhere
    // but the portraits, replies as plain text, and one orange for what acts.
    AppAppearance.ZeroT2 to Look(
        shapes = corners(0, 0, 0, 0, 0), outgoing = RectangleShape, incoming = RectangleShape,
        field = RectangleShape, filledField = true, typography = zerot2Typography,
        tabPill = false, rowDividers = true, plainReplies = true,
    ),
    // Airy: a white page with cards and pills drawn by a hairline and large corners, titles in a light weight,
    // and a soft periwinkle for what acts.
    AppAppearance.Airy to Look(
        shapes = corners(10, 14, 20, 24, 28), outgoing = bubble(20, 6, mine = true), incoming = bubble(20, 6, mine = false),
        hairline = true, typography = airyTypography, tabPill = false, rowDividers = true,
    ),
)

/** Null for Classic, which has code of its own. */
internal val AppAppearance.look: Look? get() = looks[this]

/** The shape of the user's own messages in every appearance. */
internal val AppAppearance.outgoingShape: Shape
    get() = look?.outgoing ?: AppStyle.outgoingBubble

/** Material 3 as it comes: the baseline colours and corners, for comparison with everything else. */
internal fun AppPalette.materialColors(dark: Boolean): ColorScheme {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val accent = (if (dark) darkColors else lightColors).takeIf { isAccent } ?: return base
    return base.copy(
        primary = accent.primary, onPrimary = accent.onPrimary,
        primaryContainer = accent.primaryContainer, onPrimaryContainer = accent.onPrimaryContainer, surfaceTint = accent.primary,
    )
}
