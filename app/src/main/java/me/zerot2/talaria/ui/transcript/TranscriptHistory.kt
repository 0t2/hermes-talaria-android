package me.zerot2.talaria.ui.transcript

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.cache.DiskCache
import me.zerot2.talaria.chat.ArtifactPages
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.chat.LiveSnapshot
import me.zerot2.talaria.chat.MessageRow
import me.zerot2.talaria.chat.Reaction
import me.zerot2.talaria.chat.UserItem
import me.zerot2.talaria.chat.buildTranscript
import me.zerot2.talaria.chat.stopsInsideATurn
import me.zerot2.talaria.chat.storedRowId
import me.zerot2.talaria.chat.storedPreview

private const val MAX_ARTIFACT_PAGES = 40

/**
 * One chat's REST pages and the snapshot they produce. Only the owning screen changes
 * the rows, on Main. A worker builds the display items from a private copy of the rows.
 */
internal class TranscriptHistory(
    private val api: ChatApi,
    private val initialId: String?,
    private val cache: DiskCache?,
    private val scope: String,
    private val pageSize: Int = ChatApi.MESSAGE_PAGE_SIZE,
    private val attachedId: () -> String?,
) {
    /** A compressed chat can resolve to a newer segment when paging backwards. */
    var sessionId = initialId
        private set
    var hasOlder = initialId != null
        private set
    private val rows = HashMap<Long, MessageRow>()
    // Counts rows scanned from the newest end, including overlap with earlier requests.
    private var nextOffset = 0
    private val rebuilding = Mutex()
    private var snapshot = StoredHistory(emptyList())
    val items get() = snapshot.items
    val preview get() = snapshot.preview
    val size get() = rows.size
    val oldestRow get() = rows.keys.minOrNull()
    operator fun contains(row: Long) = row in rows
    fun newestRow() = rows.keys.maxOrNull() ?: 0L
    fun cutShort() = stopsInsideATurn(rows.values)
    fun sentSince(row: Long, text: String) =
        items.any { it is UserItem && it.text.trim() == text && (storedRowId(it.key) ?: 0) > row }

    /** Overrides from the live session last until the affected stored row is read again. */
    private val reactions = HashMap<String, List<Reaction>>()
    fun setReactions(key: String, value: List<Reaction>?) =
        if (value == null) reactions.remove(key) else reactions.put(key, value)

    fun merged(live: LiveSnapshot) = layOver(snapshot, live, reactions)

    /** The last visit's preview must not replace a page that arrived while it was decoding. */
    suspend fun restore(): Boolean {
        val id = initialId ?: return false
        val remembered = cache?.read(scope, "chat:$id", ListSerializer(MessageRow.serializer())) ?: return false
        if (rows.isNotEmpty()) return false
        val preview = withContext(Dispatchers.Default) { StoredHistory(buildTranscript(remembered), stopsInsideATurn(remembered), storedPreview(remembered)) }
        if (rows.isNotEmpty()) return false
        snapshot = preview
        return true
    }

    /** A later page may fail after one or more earlier requests succeeded. Publish those pages too. */
    class Read(val updated: Boolean, val error: HermesException?)

    suspend fun readOlder(limit: Int, whileWanted: (() -> Boolean)?): Read {
        val initialPage = rows.isEmpty()
        var pages = 0
        var error: HermesException? = null
        try {
            do {
                val previous = rows.size
                val oldest = oldestRow
                var lastFirst: Long? = null
                // A long reply can shift the saved window by several complete pages.
                // Keep the newest part with the live overlay and extend only the older end.
                for (attempt in 1..8) {
                    val id = sessionId ?: break
                    val offset = nextOffset
                    val page = api.messages(id, offset, pageSize)
                    if (oldest != null && oldest !in rows) break // Replaced by a concurrent reload.
                    if (page.sessionId.isNotEmpty()) sessionId = page.sessionId
                    val first = page.messages.firstOrNull()?.id
                    hasOlder = page.messages.size >= pageSize
                    if (lastFirst != null && first != null && first >= lastFirst) {
                        hasOlder = false // Server repeated a page even after the offset advanced.
                        break
                    }
                    page.messages.forEach { if (oldest == null || it.id < oldest) rows[it.id] = it }
                    nextOffset = maxOf(rows.size, offset + page.messages.size)
                    if (rows.size > previous || !hasOlder) break
                    lastFirst = first
                }
                pages++
                if (rows.size <= previous) break
            } while (hasOlder && pages < limit && whileWanted?.invoke() == true)
        } catch (e: HermesException) {
            error = e
        }
        if (pages > 0) rebuild(rememberPage = initialPage)
        return Read(pages > 0, error)
    }

    /** Reconcile a reconnect or a store change with the newest page. */
    suspend fun reloadNewest(storedId: String) {
        val page = api.messages(storedId, offset = 0, limit = pageSize)
        sessionId = page.sessionId.ifEmpty { storedId }
        // A missed page leaves a gap. Start over from the newest page in that case.
        if (rows.isNotEmpty() && page.messages.none { it.id in rows }) rows.clear()
        val read = page.messages.mapTo(HashSet()) { it.id }
        // A withdrawn waiting message can disappear from the range covered by this page.
        page.messages.minOfOrNull { it.id }?.let { oldest ->
            rows.keys.removeAll { it >= oldest && it !in read }
        }
        if (rows.isEmpty()) hasOlder = page.messages.size >= pageSize
        page.messages.forEach { rows[it.id] = it }
        nextOffset = rows.size
        reactions.keys.removeAll { storedRowId(it) in read }
        rebuild(rememberPage = true)
    }

    /** "Files in this chat" has its own cursor. It never extends the visible chat or its cache. */
    suspend fun artifacts(storedId: String): ArtifactsState = withContext(Dispatchers.Default) {
        val found = ArtifactPages()
        var pages = 0
        do {
            val known = found.offset
            val page = api.messages(storedId, offset = known)
            found.add(page.messages)
            pages++
        } while (isActive && page.messages.size >= ChatApi.MESSAGE_PAGE_SIZE && found.offset > known && pages < MAX_ARTIFACT_PAGES)
        ArtifactsState(found.items(), loading = false, partial = pages >= MAX_ARTIFACT_PAGES)
    }

    // An older page and a refresh can arrive together. Build and cache them in arrival order.
    private suspend fun rebuild(rememberPage: Boolean) = rebuilding.withLock {
        val captured = rows.values.toList()
        snapshot = withContext(Dispatchers.Default) { StoredHistory(buildTranscript(captured), stopsInsideATurn(captured), storedPreview(captured)) }
        if (rememberPage && cache != null) {
            val newest = captured.sortedBy { it.id }.takeLast(ChatApi.MESSAGE_PAGE_SIZE)
            for (id in setOfNotNull(initialId, attachedId())) {
                cache.write(scope, "chat:$id", ListSerializer(MessageRow.serializer()), newest)
            }
        }
    }
}
