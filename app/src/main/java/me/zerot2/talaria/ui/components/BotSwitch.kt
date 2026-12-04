package me.zerot2.talaria.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import me.zerot2.talaria.R

/**
 * The bots of a dashboard: the one in use and the others it can be changed to.
 * Profiles are shown by the name the user gave each bot, in [titles], where there is one.
 */
internal class BotChoices(
    val current: String,
    val choices: List<String>,
    val titles: Map<String, String> = emptyMap(),
    val choose: (String) -> Unit,
) {
    fun title(profile: String): String = titles[profile]?.trim()?.ifEmpty { null } ?: profile
}

/** The portrait of the bot in use, which says at a glance whose chats these are; a tap offers the others. */
@Composable
internal fun BotSwitchButton(bots: BotChoices, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    val label = stringResource(R.string.bot_switch, bots.title(bots.current))
    Box(modifier) {
        IconButton(onClick = { open = true }, modifier = Modifier.semantics { contentDescription = label }) {
            PortraitOf(bots.current)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (name in bots.choices) {
                val chosen = name == bots.current
                DropdownMenuItem(
                    text = { Text(bots.title(name)) },
                    leadingIcon = {
                        PortraitOf(name)
                    },
                    trailingIcon = if (chosen) {
                        { Icon(painterResource(R.drawable.ic_check), stringResource(R.string.bot_in_use)) }
                    } else null,
                    modifier = Modifier.semantics { selected = chosen },
                    onClick = {
                        open = false
                        if (!chosen) bots.choose(name)
                    },
                )
            }
        }
    }
}

/** A small portrait of [profile]: the picture the screen already has for the bot in use, else its initial. */
@Composable
private fun PortraitOf(profile: String) {
    if (profile == LocalChatProfile.current) ChatAvatar(Modifier.size(28.dp))
    else CompositionLocalProvider(LocalChatProfile provides profile, LocalChatAvatar provides null) { ChatAvatar(Modifier.size(28.dp)) }
}
