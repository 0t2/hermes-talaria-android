package me.zerot2.talaria.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf

/**
 * What a conversation's bar offers beyond its own, set by the place that shows the conversation.
 *
 * @param title takes the place of the conversation's own title
 * @param onMenu with [title], takes the place of the way back; null leaves the bar without either
 * @param onCall talks to the conversation's bot out loud
 * @param onNewTopic starts a new chat with the conversation's bot
 */
internal class ChatChrome(
    val title: (@Composable () -> Unit)? = null,
    val onMenu: (() -> Unit)? = null,
    val onCall: (() -> Unit)? = null,
    val onNewTopic: (() -> Unit)? = null,
) {
    /** The bar has no way back: the conversation is the app's home. */
    val home: Boolean get() = title != null
}

internal val LocalChatChrome = compositionLocalOf<ChatChrome?> { null }
