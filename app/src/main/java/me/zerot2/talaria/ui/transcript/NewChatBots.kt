package me.zerot2.talaria.ui.transcript

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import me.zerot2.talaria.R
import me.zerot2.talaria.ui.components.ChatAvatar
import me.zerot2.talaria.ui.components.LocalChatAvatar
import me.zerot2.talaria.ui.components.LocalChatProfile
import me.zerot2.talaria.ui.theme.Spacing
import me.zerot2.talaria.ui.theme.look
import me.zerot2.talaria.ui.theme.LocalAppearance

/**
 * The bots a chat not yet begun may go to: the one it will use, and a way to give it to another.
 * Profiles are shown by the name the user gave each bot, in [titles], where there is one.
 */
internal class NewChatBots(
    val current: String,
    val choices: List<String>,
    val titles: Map<String, String> = emptyMap(),
    val choose: (String) -> Unit,
) {
    fun title(profile: String): String = titles[profile]?.ifBlank { null } ?: profile
}

/** Set only while a new chat has nothing in it; the chat's bot can be changed until the first message. */
internal val LocalNewChatBots = compositionLocalOf<NewChatBots?> { null }

/** In place of the empty chat: which bot will answer, and a menu of the others. */
@Composable
internal fun NewChatBotChooser(bots: NewChatBots, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Column(
        modifier.padding(horizontal = Spacing.roomy),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.medium),
    ) {
        CompositionLocalProvider(LocalChatProfile provides bots.current, LocalChatAvatar provides null) {
            ChatAvatar(Modifier.size(56.dp))
        }
        Text(
            stringResource(R.string.new_chat_bot_prompt, bots.title(bots.current)),
            style = MaterialTheme.typography.titleLarge,
            textAlign = TextAlign.Center,
        )
        Box {
            OutlinedButton(onClick = { open = true }, shape = LocalAppearance.current.look?.field ?: CircleShape) {
                Text(stringResource(R.string.new_chat_bot_change))
                Icon(painterResource(R.drawable.ic_expand), null, Modifier.padding(start = 4.dp).size(18.dp))
            }
            DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                for (name in bots.choices) {
                    DropdownMenuItem(
                        text = { Text(bots.title(name)) },
                        leadingIcon = {
                            CompositionLocalProvider(LocalChatProfile provides name, LocalChatAvatar provides null) {
                                ChatAvatar(Modifier.size(28.dp))
                            }
                        },
                        trailingIcon = if (name == bots.current) {
                            { Icon(painterResource(R.drawable.ic_check), stringResource(R.string.new_chat_bot_current)) }
                        } else null,
                        onClick = {
                            open = false
                            if (name != bots.current) bots.choose(name)
                        },
                    )
                }
            }
        }
    }
}
