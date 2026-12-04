package me.zerot2.talaria.ui.navigation

import me.zerot2.talaria.chat.AssistantItem
import me.zerot2.talaria.chat.MessagePage
import me.zerot2.talaria.chat.SessionPage
import me.zerot2.talaria.chat.SessionRow
import me.zerot2.talaria.chat.UserItem
import me.zerot2.talaria.chat.buildTranscript

internal data class HistorySearchScope(val owner: CombinedProfile, val sources: String)

internal data class HistorySearchPosition(
    val scope: HistorySearchScope,
    val sessionOffset: Int = 0,
    val sessions: List<SessionRow> = emptyList(),
    val hasMoreSessions: Boolean = true,
    val messageOffset: Int = 0,
    val firstMessage: Long? = null,
    val resolvedSession: String? = null,
) {
    fun nextSession() = copy(sessions = sessions.drop(1), messageOffset = 0, firstMessage = null, resolvedSession = null)
}

internal data class CombinedHistorySearch(
    val positions: List<HistorySearchPosition>,
    val checked: Int = 0,
    val seen: Set<TranscriptRouteKey> = emptySet(),
    val failures: List<String> = emptyList(),
)

internal data class TranscriptRouteKey(val source: CombinedSource, val profile: String, val id: String)

private fun CombinedChat.historyKey() = TranscriptRouteKey(source, profile.name, row.id)

internal suspend fun advanceCombinedHistorySearch(
    previous: CombinedResult,
    query: String,
    list: suspend (HistorySearchScope, Int) -> SessionPage,
    messages: suspend (CombinedProfile, String, Int) -> MessagePage,
    requestLimit: Int = 20,
): CombinedResult {
    val previousSearch = previous.historySearch ?: return previous
    val positions = ArrayDeque(previousSearch.positions)
    val failed = mutableListOf<HistorySearchPosition>()
    val found = previous.chats.toMutableList()
    val seen = previousSearch.seen.toMutableSet()
    val matches = found.mapTo(hashSetOf(), CombinedChat::historyKey)
    var checked = previousSearch.checked
    var calls = 0
    while (positions.isNotEmpty() && calls < requestLimit) {
        val position = positions.removeFirst()
        val owner = position.scope.owner
        val row = position.sessions.firstOrNull()
        if (row == null) {
            if (!position.hasMoreSessions) continue
            calls++
            val page = combinedRead { list(position.scope, position.sessionOffset) }
            if (page == null) {
                failed += position
            } else {
                val offset = position.sessionOffset + HISTORY_SESSION_PAGE
                positions.addLast(position.copy(sessionOffset = offset, sessions = page.sessions,
                    hasMoreSessions = page.sessions.isNotEmpty() && offset < page.total))
            }
            continue
        }
        val candidate = CombinedChat(owner.source, owner.profile, row)
        val key = candidate.historyKey()
        if (key in seen || key in matches) {
            positions.addLast(position.nextSession())
            continue
        }
        val label = listOfNotNull(row.title, row.id).firstOrNull { it.contains(query, ignoreCase = true) }
        if (label != null) {
            found += candidate.copy(row = row.copy(preview = historySnippet(label, query)))
        } else {
            calls++
            val id = position.resolvedSession ?: row.id
            val page = combinedRead { messages(owner, id, position.messageOffset) }
            if (page == null || (position.firstMessage != null && page.messages.firstOrNull()?.id == position.firstMessage) ||
                (position.resolvedSession != null && page.sessionId.isNotBlank() && page.sessionId != position.resolvedSession)) {
                // Retry a replaced transcript from its first page instead of skipping part of it.
                failed += if (page != null) position.copy(messageOffset = 0, firstMessage = null, resolvedSession = null) else position
                continue
            }
            val match = findHistoryMatch(page, query)
            if (match != null) {
                val resolved = candidate.copy(row = row.copy(id = page.sessionId.ifBlank { id }, preview = match))
                if (matches.add(resolved.historyKey())) found += resolved
            } else if (page.messages.size >= HISTORY_MESSAGE_PAGE) {
                positions.addLast(position.copy(messageOffset = position.messageOffset + page.messages.size,
                    firstMessage = page.messages.first().id, resolvedSession = page.sessionId.ifBlank { id }))
                continue
            }
        }
        checked++
        seen += key
        positions.addLast(position.nextSession())
    }
    val pending = (positions + failed).filter { it.hasMoreSessions || it.sessions.isNotEmpty() }
    return previous.copy(
        chats = combinedOrder(found),
        historySearch = CombinedHistorySearch(pending, checked, seen, failed.map { it.scope.owner.source.name }.distinct()),
    )
}

private fun findHistoryMatch(page: MessagePage, query: String): String? =
    buildTranscript(page.messages).firstNotNullOfOrNull { item ->
        val text = when (item) {
            is UserItem -> item.text
            is AssistantItem -> item.text
            else -> return@firstNotNullOfOrNull null
        }
        if (text.contains(query, ignoreCase = true)) historySnippet(text, query) else null
    }

private fun historySnippet(text: String, query: String): String {
    val match = text.indexOf(query, ignoreCase = true)
    val first = (match - 45).coerceAtLeast(0)
    val last = (match + query.length + 90).coerceAtMost(text.length)
    return (if (first > 0) "…" else "") + text.substring(first, last).replace(Regex("\\s+"), " ") +
        (if (last < text.length) "…" else "")
}

internal const val HISTORY_SESSION_PAGE = 40
internal const val HISTORY_MESSAGE_PAGE = 50
