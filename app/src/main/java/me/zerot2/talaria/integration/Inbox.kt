package me.zerot2.talaria.integration

import java.util.UUID
import me.zerot2.talaria.ui.LargeFile
import me.zerot2.talaria.ui.PickedFile
import me.zerot2.talaria.ui.PickedImage

/**
 * What arrived from outside for a chat's message field: words, and files already read.
 *
 * @param confirmSend the words came with a request to send them; the user is asked first
 */
class Incoming(
    val text: String = "",
    val images: List<PickedImage> = emptyList(),
    val files: List<PickedFile> = emptyList(),
    val confirmSend: Boolean = false,
    val originals: List<LargeFile> = emptyList(),
    val batch: Boolean = false,
    val textFile: PickedFile? = null,
) {
    internal fun needsHost(imageSlots: Int, fileSlots: Int): Boolean =
        originals.isNotEmpty() && (batch || images.size > imageSlots || files.size > fileSlots)
}

/**
 * Where content from outside waits for the chat it is meant for. A token identifies it in
 * intents and routes (only read grants accompany the token): both are saved by Android in a space of about a megabyte, which is no
 * place for text of unknown length or for files. What waits here is taken once, and is gone
 * with the app's process, as an unsent draft is.
 */
class Inbox {
    private val waiting = LinkedHashMap<String, Incoming>()

    /** @return the token to ask for [content] with */
    @Synchronized
    fun put(content: Incoming): String {
        // Shares nobody came for must not pile up: each may hold megabytes.
        while (waiting.size >= MAX_WAITING) waiting.remove(waiting.keys.first())
        return UUID.randomUUID().toString().also { waiting[it] = content }
    }

    /** Hands out what waits under [token], once. */
    @Synchronized
    fun take(token: String): Incoming? = waiting.remove(token)

    private companion object {
        const val MAX_WAITING = 4
    }
}
