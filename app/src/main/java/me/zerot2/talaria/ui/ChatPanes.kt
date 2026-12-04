package me.zerot2.talaria.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import java.io.Serializable

/**
 * The chat shown beside the chat list on a wide window. Saved with the screen, so it is made of
 * plain values only.
 *
 * @param owner the profile whose chat it is: after a change of profile it is no longer shown
 * @param incoming the token of content waiting in the Inbox for this chat's message field
 * @param fresh tells one new chat from the next
 */
data class ChatPane(
    val sessionId: String?,
    val title: String,
    val owner: String,
    val incoming: String? = null,
    val fresh: String? = null,
    val cwd: String? = null,
) : Serializable {
    /** What tells this chat's state from any other's. */
    val key: String get() = "chat:$sessionId:null:$fresh"
}

/**
 * Holds the state of the chat shown beside the list. A chat on a screen of its own gets its
 * state from that screen's place in the back stack; a chat in a pane has no such place, so its
 * state is kept here, for as long as the chat stays selected, and thrown away when another is.
 *
 * It lives with the chat list's screen: it outlasts a rotation, and a screen put on top.
 */
class PaneStores : ViewModel() {
    private val stores = HashMap<String, ViewModelStore>()

    /** The store for the chat with [key], made when first asked for. */
    fun storeFor(key: String): ViewModelStore = stores.getOrPut(key) { ViewModelStore() }

    /**
     * Throws away every chat's state but those of [keys]: the one chat beside the list, or the
     * two side by side. Called once the screen shows them, so that a chat leaves the screen
     * before its state is cleared, as it does everywhere else.
     */
    fun keepOnly(keys: Set<String>) {
        val gone = stores.keys.filter { it !in keys }
        for (name in gone) stores.remove(name)?.clear()
    }

    fun keepOnly(key: String?) = keepOnly(setOfNotNull(key))

    public override fun onCleared() = keepOnly(emptySet())
}
