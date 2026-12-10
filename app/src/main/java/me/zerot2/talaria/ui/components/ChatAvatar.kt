package me.zerot2.talaria.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import me.zerot2.talaria.R
import me.zerot2.talaria.ui.theme.LocalAppearance
import me.zerot2.talaria.ui.theme.look

/** Default portrait size. Compact inbox rows and conversation headers constrain it further. */
internal val ChatAvatarSize = 48.dp
internal val LocalChatAvatar = compositionLocalOf<ImageBitmap?> { null }
internal val LocalChatProfile = compositionLocalOf { "" }

/** Each bot's display name by profile, so a portrait's initial matches the Bots tab. */
internal val LocalChatProfileTitles = compositionLocalOf<Map<String, String>> { emptyMap() }

/**
 * The colour chosen for each bot, by profile, as `ui_meta["hermes-bots"].color` holds it; a bot
 * without one is absent. Portraits without a picture use it, as the Bots tab does.
 */
internal val LocalChatProfileColors = compositionLocalOf<Map<String, String>> { emptyMap() }

/** The portrait of the bot a chat belongs to: its picture, else its initial in its own tint. */
@Composable
internal fun ChatAvatar(modifier: Modifier = Modifier) {
    val portrait = LocalChatAvatar.current
    val profile = LocalChatProfile.current
    val title = LocalChatProfileTitles.current[profile]?.trim()?.ifEmpty { null } ?: profile
    val color = LocalChatProfileColors.current[profile].orEmpty()
    val frame = modifier.size(ChatAvatarSize)
    val look = LocalAppearance.current.look
    if (portrait != null) {
        Image(portrait, null, frame.clip(CircleShape), contentScale = ContentScale.Crop)
        return
    }
    if (look == null) {
        BotAvatar(profile, color, title, ChatAvatarSize, textStyle = MaterialTheme.typography.titleMedium, modifier = modifier)
        return
    }
    val colors = MaterialTheme.colorScheme
    if (profile.isNotBlank()) {
        // Each bot in its own tint and initial, so the chats of several bots can be told apart in one list.
        val hue = botColor(profile, color)
        val ink = if (colors.surface.luminance() < .5f) Color.White else Color.Black
        Box(
            frame.background(lerp(colors.surface, hue, .22f), CircleShape).clearAndSetSemantics {},
            contentAlignment = Alignment.Center,
        ) {
            Text(String(Character.toChars(title.codePointAt(0))).uppercase(), style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold, maxLines = 1, color = lerp(hue, ink, .55f))
        }
        return
    }
    Icon(
        painterResource(R.drawable.ic_bot), null,
        frame.background(colors.surfaceContainerHighest, CircleShape)
            .then(look.stroke(colors)?.let { Modifier.border(it, CircleShape) } ?: Modifier)
            .padding(11.dp),
        tint = colors.onSurfaceVariant,
    )
}
