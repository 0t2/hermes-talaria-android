package me.zerot2.talaria.ui.theme

import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalView
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.SideEffect
import androidx.core.view.WindowCompat

@Composable
internal fun TalariaTheme(
    palette: AppPalette = AppPalette.Default,
    appearance: AppAppearance = AppAppearance.Classic,
    colorMode: ColorMode = ColorMode.System,
    content: @Composable () -> Unit,
) {
    val darkTheme = colorMode.dark(isSystemInDarkTheme())
    // Everything below that asks whether the system is dark, appearance previews included, gets the app's answer.
    val system = LocalConfiguration.current
    val configuration = remember(system, darkTheme) {
        Configuration(system).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                if (darkTheme) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        }
    }
    CompositionLocalProvider(LocalConfiguration provides configuration) {
        WindowBars(darkTheme)
        AppearanceTheme(palette, appearance, darkTheme, content)
    }
}

@Composable
private fun WindowBars(darkTheme: Boolean) {
    val view = LocalView.current
    val activity = LocalActivity.current
    val lightBars = !darkTheme
    SideEffect {
        if (activity != null && !view.isInEditMode) {
            WindowCompat.getInsetsController(activity.window, view).apply {
                isAppearanceLightStatusBars = lightBars
                isAppearanceLightNavigationBars = lightBars
            }
        }
    }
}

/**
 * An appearance's colours, type and shapes, without touching the window. [TalariaTheme] uses it
 * for the app; a preview uses it to show an appearance other than the one in use.
 */
@Composable
internal fun AppearanceTheme(palette: AppPalette, appearance: AppAppearance, darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val look = appearance.look
    CompositionLocalProvider(LocalAppearance provides appearance) {
        MaterialTheme(
            colorScheme = palette.colorScheme(darkTheme, appearance),
            typography = look?.typography ?: AppStyle.typography,
            shapes = look?.shapes ?: AppStyle.shapes,
            content = content,
        )
    }
}

@Composable
internal fun AppPalette.colorScheme(
    dark: Boolean = isSystemInDarkTheme(),
    appearance: AppAppearance = LocalAppearance.current,
): ColorScheme {
    val context = LocalContext.current
    return remember(this, dark, appearance, context, LocalConfiguration.current) {
        resolvedColors(context, appearance, dark)
    }
}

/** Share the wallpaper accent between app screens, appearance previews and the home-screen widget. */
internal fun AppPalette.resolvedColors(context: Context, appearance: AppAppearance, dark: Boolean): ColorScheme {
    if (!usesSystemColors(appearance)) return appearanceColors(appearance, dark)
    val wallpaper = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    if (appearance == AppAppearance.Classic || appearance == AppAppearance.Material) return wallpaper
    val base = appearanceColors(appearance, dark)
    return base.copy(
        primary = wallpaper.primary, onPrimary = wallpaper.onPrimary,
        primaryContainer = wallpaper.primaryContainer, onPrimaryContainer = wallpaper.onPrimaryContainer,
        secondary = if (base.secondary == base.primary) wallpaper.primary else base.secondary,
        onSecondary = if (base.secondary == base.primary) wallpaper.onPrimary else base.onSecondary,
        inversePrimary = wallpaper.inversePrimary, surfaceTint = wallpaper.primary,
    )
}
