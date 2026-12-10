package me.zerot2.talaria.integration

import kotlinx.serialization.builtins.ListSerializer
import me.zerot2.talaria.AppContainer
import me.zerot2.talaria.cache.DiskCache
import me.zerot2.talaria.chat.SessionRow

/**
 * The chat list as it was last read, kept on the phone: what the chat list shows before the
 * server answers, and what the share screen and the launcher's shortcuts are made from.
 */
object RecentChats {
    private const val KEY = "chats"
    private val ROWS = ListSerializer(SessionRow.serializer())

    suspend fun read(cache: DiskCache, scope: String): List<SessionRow>? = cache.read(scope, KEY, ROWS)

    internal suspend fun writeIfChanged(cache: DiskCache, scope: String, chats: List<SessionRow>): Boolean {
        if (chats == read(cache, scope)) return false
        cache.write(scope, KEY, ROWS, chats)
        return true
    }

    /**
     * The list for whoever is signed in to the dashboard on screen, for use outside the app's own
     * screens. Waits for the saved dashboards to be read first. Null when nobody is signed in or
     * nothing was kept.
     */
    suspend fun read(container: AppContainer): List<SessionRow>? {
        val shown = container.signedIn() ?: return null
        return read(shown.cache, shown.session.dataScope)
    }
}

/** The chat list's order: pinned chats repeat on every page, so duplicates are dropped; pinned ones go first. */
fun arranged(rows: List<SessionRow>): List<SessionRow> = rows.distinctBy { it.id }.sortedByDescending { it.pinned }

/** What a chat is called where there is room for one line: its title, else the start of what was said. */
fun SessionRow.label(): String = title?.takeIf { it.isNotBlank() } ?: preview.lineSequence().firstOrNull().orEmpty().take(60)
