package me.zerot2.talaria.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import me.zerot2.talaria.R
import me.zerot2.talaria.ui.theme.AppStyle
import me.zerot2.talaria.ui.theme.AppAppearance
import me.zerot2.talaria.ui.theme.LocalAppearance

internal val LocalOpenBotDetails = staticCompositionLocalOf<((String, String) -> Unit)?> { null }

/** The same accessible hit target for portraits in conversation headers and rooms. */
@Composable
internal fun BotDetailsButton(onClick: (() -> Unit)?, name: String? = null, portrait: @Composable () -> Unit) {
    if (onClick == null) {
        portrait()
    } else {
        val description = if (name == null) stringResource(R.string.bot_details)
            else stringResource(R.string.bot_details_for, name)
        IconButton(onClick = onClick, modifier = Modifier.size(48.dp).semantics { contentDescription = description }) {
            portrait()
        }
    }
}

/** Used for bot portraits in the roster and member initials throughout rooms. */
@Composable
internal fun BotAvatar(
    seed: String,
    color: String,
    name: String,
    size: Dp,
    modifier: Modifier = Modifier,
    image: ImageBitmap? = null,
    textStyle: TextStyle = MaterialTheme.typography.labelSmall,
) {
    val frame = modifier.size(size).clip(AppStyle.avatarShape)
    if (image != null) {
        Image(image, contentDescription = null, modifier = frame, contentScale = ContentScale.Crop)
    } else if (LocalAppearance.current == AppAppearance.Classic) {
        // Hermes itself wears the brand mark until the user gives it a colour of its own.
        if ((seed.isBlank() || seed == "default") && chosenColor(color) == null) {
            BrandMark(size, frame)
        } else {
            val colors = MaterialTheme.colorScheme
            val hue = botColor(seed, color)
            val paper = colors.surface
            val ink = if (paper.luminance() < .5f) Color.White else Color.Black
            // The display name's initial, as everywhere else; the profile's own name until the roster is read.
            val label = name.trim().ifEmpty { seed }
            val first = label.codePointAt(0)
            Box(frame.background(lerp(paper, hue, .20f)).clearAndSetSemantics {}, contentAlignment = Alignment.Center) {
                Text(String(Character.toChars(first)).uppercase(), style = textStyle, fontWeight = FontWeight.SemiBold,
                    maxLines = 1, color = lerp(hue, ink, .65f))
            }
        }
    } else {
        val fill = botColor(seed, color)
        Box(frame.background(fill), contentAlignment = Alignment.Center) {
            Text(name.trim().take(1).uppercase(), style = textStyle, color = AppStyle.avatarText(fill))
        }
    }
}

private val HEX_COLOR = Regex("""#([0-9a-fA-F]{3,8})""")

/**
 * The colour a client wrote to the bot's `ui_meta`, when it is one Talaria web also reads: `#rgb`,
 * `#rgba`, `#rrggbb` or `#rrggbbaa`. Drawn opaque. Null for anything else, such as Desktop's `hsl(...)`.
 */
internal fun chosenColor(color: String): Color? {
    val digits = HEX_COLOR.matchEntire(color.trim())?.groupValues?.get(1) ?: return null
    val rgb = when (digits.length) {
        3, 4 -> digits.take(3).map { "$it$it" }.joinToString("")
        6, 8 -> digits.take(6)
        else -> return null
    }
    return Color(0xFF000000 or rgb.toLong(16))
}

/** Use the dashboard's chosen color or derive a stable one from the profile name. */
internal fun botColor(seed: String, color: String): Color {
    chosenColor(color)?.let { return it }
    val hue = ((seed.hashCode() % 360) + 360) % 360
    return Color.hsl(hue.toFloat(), saturation = 0.45f, lightness = 0.42f)
}
