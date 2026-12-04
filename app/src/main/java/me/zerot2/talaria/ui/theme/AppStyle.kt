package me.zerot2.talaria.ui.theme

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Fork defaults shared by the app, share target, previews and home-screen widget.
 *
 * Classic uses the navy and gold of the launcher mark over warm paper or graphite.
 * Selection and editable surfaces use the palette's neutral containers.
 */
internal object AppStyle {
    /** True makes the default palette the wallpaper's on Android 12 and later, in place of the one below. Either way the wallpaper's is among the palettes to choose from. */
    val useDynamicColors = false
    val lightColors = lightColorScheme(
        primary = Color(0xFF2B4A8B),
        onPrimary = Color(0xFFFFFFFF),
        primaryContainer = Color(0xFFDAE2FF),
        onPrimaryContainer = Color(0xFF0B1F4B),
        inversePrimary = Color(0xFFAEC6FF),
        secondary = Color(0xFF7A5A0C),
        onSecondary = Color(0xFFFFFFFF),
        secondaryContainer = Color(0xFFFBE3A6),
        onSecondaryContainer = Color(0xFF261A00),
        tertiary = Color(0xFF5A5D94),
        onTertiary = Color(0xFFFFFFFF),
        tertiaryContainer = Color(0xFFE2E0FF),
        onTertiaryContainer = Color(0xFF16184B),
        background = Color(0xFFF7F5F1),
        onBackground = Color(0xFF1B1C1F),
        surface = Color(0xFFF7F5F1),
        onSurface = Color(0xFF1B1C1F),
        surfaceVariant = Color(0xFFE4E2DC),
        onSurfaceVariant = Color(0xFF47474D),
        surfaceTint = Color(0xFF2B4A8B),
        inverseSurface = Color(0xFF303033),
        inverseOnSurface = Color(0xFFF3F1ED),
        outline = Color(0xFF78777D),
        outlineVariant = Color(0xFFCAC8C2),
        surfaceBright = Color(0xFFFFFFFF),
        surfaceDim = Color(0xFFDAD8D3),
        surfaceContainerLowest = Color(0xFFFFFFFF),
        surfaceContainerLow = Color(0xFFFFFFFF),
        surfaceContainer = Color(0xFFF0EEE9),
        surfaceContainerHigh = Color(0xFFEAE8E3),
        surfaceContainerHighest = Color(0xFFE4E2DD),
    )
    val darkColors = darkColorScheme(
        primary = Color(0xFFAEC6FF),
        onPrimary = Color(0xFF0E2B63),
        primaryContainer = Color(0xFF25407A),
        onPrimaryContainer = Color(0xFFDAE2FF),
        inversePrimary = Color(0xFF2B4A8B),
        secondary = Color(0xFFEBC46A),
        onSecondary = Color(0xFF3F2E00),
        secondaryContainer = Color(0xFF5A4300),
        onSecondaryContainer = Color(0xFFFBE3A6),
        tertiary = Color(0xFFC3C5FF),
        onTertiary = Color(0xFF2B2E62),
        tertiaryContainer = Color(0xFF42457A),
        onTertiaryContainer = Color(0xFFE2E0FF),
        background = Color(0xFF121315),
        onBackground = Color(0xFFECECEE),
        surface = Color(0xFF121315),
        onSurface = Color(0xFFECECEE),
        surfaceVariant = Color(0xFF434448),
        onSurfaceVariant = Color(0xFFC3C3CA),
        surfaceTint = Color(0xFFAEC6FF),
        inverseSurface = Color(0xFFE4E2E7),
        inverseOnSurface = Color(0xFF2E3036),
        outline = Color(0xFF8F9099),
        outlineVariant = Color(0xFF434448),
        surfaceBright = Color(0xFF39393D),
        surfaceDim = Color(0xFF121315),
        surfaceContainerLowest = Color(0xFF0D0E10),
        surfaceContainerLow = Color(0xFF191A1D),
        surfaceContainer = Color(0xFF202124),
        surfaceContainerHigh = Color(0xFF292A2D),
        surfaceContainerHighest = Color(0xFF343539),
    )

    /** The system's typeface, which also sets Chinese well; titles carry more weight than Material's defaults. */
    val typography = Typography().run {
        copy(
            displaySmall = displaySmall.copy(fontWeight = FontWeight.SemiBold),
            headlineMedium = headlineMedium.copy(fontWeight = FontWeight.SemiBold),
            headlineSmall = headlineSmall.copy(fontWeight = FontWeight.SemiBold),
            titleLarge = titleLarge.copy(fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 28.sp),
            titleMedium = titleMedium.copy(fontWeight = FontWeight.SemiBold, letterSpacing = 0.sp),
            titleSmall = titleSmall.copy(fontWeight = FontWeight.SemiBold),
        )
    }
    val shapes = Shapes(
        extraSmall = RoundedCornerShape(8.dp),
        small = RoundedCornerShape(12.dp),
        medium = RoundedCornerShape(16.dp),
        large = RoundedCornerShape(20.dp),
        extraLarge = RoundedCornerShape(28.dp),
    )
    val codeFont = FontFamily.Monospace

    val messageMaxWidth = 340.dp

    /** The user's own messages: rounded like the other large surfaces, but for the corner the message comes from. */
    val outgoingBubble = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp, bottomEnd = 6.dp, bottomStart = 20.dp)

    val avatarShape = CircleShape
    /**
     * White or black, whichever stands out more on an avatar of [background]; either way at least 4.5:1,
     * so a bot colour picked on the dashboard keeps its initial legible.
     */
    fun avatarText(background: Color): Color = if (background.luminance() < 0.179f) Color.White else Color.Black
    val mediaBackdrop = Color.Black
    val onMediaBackdrop = Color.White
}

/** Tonal surfaces and edges for Classic adapt to the selected palette, including wallpaper colours. */
internal object ClassicFinish {
    val userBubbleShape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomStart = 24.dp, bottomEnd = 10.dp)
    val controlFill: Color @Composable get() = MaterialTheme.colorScheme.surfaceContainer
    val insetFill: Color @Composable get() = MaterialTheme.colorScheme.surfaceContainerHighest
    val userFill: Color @Composable get() = MaterialTheme.colorScheme.surfaceContainerHigh

    val hairline: Color @Composable get() = with(MaterialTheme.colorScheme) {
        lerp(surfaceContainer, outlineVariant, 0.42f)
    }
    val secondaryLine: Color @Composable get() = with(MaterialTheme.colorScheme) {
        lerp(surface, outlineVariant, 0.25f)
    }
}

/** Shared space between elements and around content. Icon sizes and touch targets are independent. */
internal object Spacing {
    val extraSmall = 4.dp
    val small = 8.dp
    val medium = 12.dp
    val large = 16.dp
    val sheetInset = 20.dp
    val extraLarge = 24.dp
    val roomy = 32.dp
}
