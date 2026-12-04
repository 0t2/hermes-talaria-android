package me.zerot2.talaria.ui

import androidx.compose.runtime.remember
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import me.zerot2.talaria.integration.Shortcut

/**
 * Where the chat on screen takes its keyboard shortcuts from. The activity catches them before
 * anything in the window sees the keys, so that "stop the reply" works wherever the focus is, or
 * with no focus at all, and they are handed to whichever chat registered last.
 */
class ChatKeys {
    private val handlers = ArrayList<(Shortcut) -> Boolean>()

    fun add(handler: (Shortcut) -> Boolean) = handlers.add(handler)

    fun remove(handler: (Shortcut) -> Boolean) = handlers.remove(handler)

    /** The chat the user is in: with two side by side, the shortcuts are for the one that has the focus. */
    fun prefer(handler: (Shortcut) -> Boolean) {
        if (handlers.remove(handler)) handlers.add(handler)
    }

    /** Whether a chat took it. */
    fun handle(shortcut: Shortcut): Boolean = handlers.lastOrNull()?.invoke(shortcut) == true
}

val LocalChatKeys = staticCompositionLocalOf { ChatKeys() }

/** The chat on screen answers the shortcuts meant for a chat with [handler], for as long as it is shown. */
/** @return what to call when this chat gets the focus: the shortcuts are then for it, whatever other chat is on screen */
@Composable
fun chatShortcuts(handler: (Shortcut) -> Boolean): () -> Unit {
    val keys = LocalChatKeys.current
    val current by rememberUpdatedState(handler)
    val registered = remember(keys) { { shortcut: Shortcut -> current(shortcut) } }
    DisposableEffect(keys) {
        keys.add(registered)
        onDispose { keys.remove(registered) }
    }
    return remember(keys) { { keys.prefer(registered) } }
}
