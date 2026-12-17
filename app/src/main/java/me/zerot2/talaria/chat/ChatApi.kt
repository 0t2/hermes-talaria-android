package me.zerot2.talaria.chat

import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.Reply
import me.zerot2.talaria.net.decodeOnDefault
import me.zerot2.talaria.net.failure
import me.zerot2.talaria.net.pathSegment

/** The chat list could not be read because the server's session store is damaged. */
class ChatStoreUnavailable : Exception("The dashboard's chat store is unavailable")

internal const val INLINE_ATTACHMENT_BYTES = 10 * 1024 * 1024
internal const val WEBAPP_ATTACHMENT_BYTES = 16 * 1024 * 1024
private const val CHAT_FILE_UPLOAD = "/api/chat/file-upload"

@Serializable
internal data class StagedChatFile(
    val path: String,
    @SerialName("staged_upload") val descriptor: JsonObject? = null,
)

/** Reads chats and their stored messages. Protocol reference: docs/api/03-sessions-files.md. */
class ChatApi(private val api: DashboardApi, private val profile: () -> String? = { null }) {
    /** For a file too large for a message: it goes to the dashboard host instead. */
    internal fun hostUploads(): me.zerot2.talaria.ops.HostUploads =
        me.zerot2.talaria.ops.HostUploads(me.zerot2.talaria.ops.FilesApi(api, profile)) {
            val reply = api.get("/api/config", "profile" to profile())
            if (reply.status != 200) throw reply.failure()
            reply.decodeOnDefault<JsonObject>() ?: throw HermesException.NotHermes()
        }


    /** A page of the chat list, read with the stock unread marks. */
    suspend fun listed(offset: Int, archived: Boolean, source: String? = null, sources: String? = null, excludeSources: String = HIDDEN_SOURCES): SessionPage {
        val selected = profile()
        return sessions(offset, archived, selected, source, sources, excludeSources)
    }

    /**
     * One page of the chat list, most recently active first. Scheduled and background runs
     * (cron, Kanban, one-shot, tool) and empty drafts are left out.
     *
     * @param archived list the archived chats instead of the current ones
     * @param source only the chats that came from here, a messaging platform's id for one
     * @param sources only the chats that came from one of these, separated by commas
     * @param excludeSources none of the chats that came from one of these, separated by commas
     * @throws HermesException
     * @throws ChatStoreUnavailable
     */
    suspend fun sessions(offset: Int, archived: Boolean = false, selected: String? = profile(), source: String? = null, sources: String? = null, excludeSources: String = HIDDEN_SOURCES): SessionPage {
        // Refreshed on every reconnect and check: Hermes 1.0.0 tags the page, and answers an
        // unchanged one with a bare 304, so the page read last time is used again.
        val page = api.getRevalidating(
            "/api/sessions",
            "limit" to SESSION_PAGE_SIZE.toString(),
            "offset" to offset.toString(),
            "min_messages" to "1",
            "archived" to if (archived) "only" else "exclude",
            "order" to "recent",
            "exclude_sources" to excludeSources,
            "source" to source,
            "sources" to sources,
            "profile" to selected,
        ) { reply ->
            if (reply.status != 200) throw reply.failure()
            reply.decode<SessionPage>() ?: throw HermesException.NotHermes()
        }
        if (page.sessions.isEmpty() && page.storage.isNotEmpty()) throw ChatStoreUnavailable()
        return page
    }

    /**
     * One chat's row, or null when there is no such chat. Unlike the list, this also finds hidden chats.
     *
     * @throws HermesException
     */
    suspend fun row(sessionId: String): SessionRow? {
        val reply = api.get("/api/sessions/${pathSegment(sessionId)}", "profile" to profile())
        if (reply.status == 404) return null
        if (reply.status != 200) throw reply.failure()
        return reply.decode<SessionRow>() ?: throw HermesException.NotHermes()
    }

    /** The stock endpoint follows only continuation edges, including compression. */
    internal suspend fun latestDescendant(sessionId: String): String {
        val reply = api.get("/api/sessions/${pathSegment(sessionId)}/latest-descendant", "profile" to profile())
        if (reply.status == 404 || reply.status == 405) return sessionId
        if (reply.status != 200) throw reply.failure()
        return reply.string("session_id")?.takeIf { it.isNotBlank() } ?: throw HermesException.NotHermes()
    }

    /** Reads a page of human prompts and their durable jump addresses. */
    internal suspend fun promptTimeline(sessionId: String, after: Long): PromptTimelinePage? {
        val reply = api.get(
            "/api/sessions/${pathSegment(sessionId)}/timeline",
            "after_row_id" to after.toString(),
            "limit" to "100",
            "profile" to profile(),
        )
        if (reply.status in setOf(404, 405, 501)) return null
        if (reply.status != 200) throw reply.failure()
        val page = reply.decode<PromptTimelinePage>() ?: throw HermesException.NotHermes()
        if (page.entries.any { it.row <= 0 }) throw HermesException.NotHermes()
        return page
    }

    /** Reads only the original prompt row, with inline images. Older dashboards may lack this route. */
    internal suspend fun originalPrompt(sessionId: String, row: Long): MessageRow? {
        val reply = api.getLarge(
            "/api/sessions/${pathSegment(sessionId)}/messages/around",
            "row_id" to row.toString(),
            "limit" to "1",
            "profile" to profile(),
        )
        if (reply.status in setOf(404, 405, 501)) return null
        return withContext(Dispatchers.Default) {
            if (reply.status != 200) throw reply.failure()
            val page = reply.decode<MessagePage>() ?: throw HermesException.NotHermes()
            val prompt = page.messages.singleOrNull() ?: throw HermesException.NotHermes()
            if (prompt.id != row || prompt.role != "user") throw HistoryChanged()
            prompt
        }
    }

    internal suspend fun restoredAttachment(path: String, sessionId: String): RemoteFile =
        MediaApi(api, profile).read(path, sessionId)

    /** Detect the Webapp upload route with an empty request that cannot stage a file. */
    internal suspend fun attachmentLimit(selected: String? = profile()): Int {
        val reply = api.post(CHAT_FILE_UPLOAD, JsonObject(emptyMap()), "profile" to selected)
        val missingFile = reply.decode<JsonObject>()?.get("detail") as? JsonArray
        val acceptsUpload = reply.status == 422 && missingFile.orEmpty().any { error ->
            val fields = (error as? JsonObject)?.get("loc") as? JsonArray
            (fields?.lastOrNull() as? JsonPrimitive)?.content == "file"
        }
        return if (acceptsUpload) WEBAPP_ATTACHMENT_BYTES else INLINE_ATTACHMENT_BYTES
    }

    internal suspend fun stageChatFile(file: OutgoingFile): StagedChatFile {
        val reply = api.upload(CHAT_FILE_UPLOAD, emptyList(), file.name, file.mime, file.bytes.size.toLong(),
            open = { file.bytes.inputStream() }, query = listOf("profile" to profile()),
            maxBytes = WEBAPP_ATTACHMENT_BYTES.toLong())
        if (reply.status != 200) throw reply.failure()
        return reply.decode<StagedChatFile>()?.takeIf { it.path.isNotBlank() } ?: throw HermesException.NotHermes()
    }

    /**
     * The most recent runs of scheduled tasks. Each run is a chat of its own, which the chat
     * list leaves out.
     *
     * @throws HermesException
     */
    suspend fun taskRuns(): List<SessionRow> {
        val reply = api.get(
            "/api/sessions",
            "limit" to "20",
            "min_messages" to "1",
            "order" to "recent",
            "source" to "cron",
            "profile" to profile(),
        )
        if (reply.status != 200) throw reply.failure()
        return reply.decode<SessionPage>()?.sessions ?: throw HermesException.NotHermes()
    }

    /**
     * One page of a chat's stored messages. [offset] counts back from the newest message;
     * the page itself is oldest first. Includes what compression archived, so the transcript
     * does not silently start at the last compression. Images come as the text `[image]`.
     *
     * @throws HermesException
     */
    suspend fun messages(sessionId: String, offset: Int, limit: Int = MESSAGE_PAGE_SIZE): MessagePage {
        // A stored user row may include the text of an attached file, even with inline images off.
        val reply = api.getLarge(
            "/api/sessions/${pathSegment(sessionId)}/messages",
            "limit" to limit.toString(),
            "offset" to offset.toString(),
            "order" to "latest",
            "include_compacted" to "true",
            "inline_images" to "false",
            "profile" to profile(),
        )
        return withContext(Dispatchers.Default) {
            if (reply.status != 200) throw reply.failure()
            reply.decode<MessagePage>() ?: throw HermesException.NotHermes()
        }
    }

    /** A read-only scan of the selected sources' history, including archived conversations. */
    internal suspend fun historySearchSessions(offset: Int, sources: String, pageSize: Int): SessionPage {
        val reply = api.get("/api/sessions",
            "limit" to pageSize.toString(), "offset" to offset.toString(), "min_messages" to "0",
            "archived" to "include", "order" to "created", "sources" to sources,
            "exclude_sources" to HIDDEN_SOURCES, "profile" to profile())
        if (reply.status != 200) throw reply.failure()
        val page = reply.decode<SessionPage>() ?: throw HermesException.NotHermes()
        if (page.sessions.isEmpty() && page.storage.isNotEmpty()) throw ChatStoreUnavailable()
        return page
    }

    /** Read forward so messages appended while the scan runs do not shift an older page. */
    internal suspend fun historySearchMessages(sessionId: String, offset: Int, pageSize: Int): MessagePage {
        val reply = api.get("/api/sessions/${pathSegment(sessionId)}/messages",
            "limit" to pageSize.toString(), "offset" to offset.toString(), "order" to "oldest",
            "include_compacted" to "true", "inline_images" to "false", "profile" to profile())
        return withContext(Dispatchers.Default) {
            if (reply.status != 200) throw reply.failure()
            reply.decode<MessagePage>() ?: throw HermesException.NotHermes()
        }
    }

    /** Read a small history tail for one visible list row, omitting inline media. */
    internal suspend fun latestPreview(sessionId: String): VisibleChatPreview? {
        // Several rows can load at once, and even one stored message can contain megabytes of
        // attached text. Keep those reads small so the list can use the server's summary instead.
        val reply = api.getBounded("/api/sessions/${pathSegment(sessionId)}/messages", 256L * 1024,
            "limit" to "12", "order" to "latest", "inline_images" to "false", "profile" to profile())
        if (reply.status != 200) throw reply.failure()
        return withContext(Dispatchers.Default) {
            val page = reply.decode<MessagePage>() ?: throw HermesException.NotHermes()
            visibleChatPreview(page.messages)
        }
    }

    /**
     * Searches chat ids, message text and titles. One hit per chat; archived chats are included.
     *
     * @throws HermesException
     */
    suspend fun search(query: String, sources: String? = null, limit: Int = 60): List<SearchHit> {
        val reply = api.get(
            "/api/sessions/search",
            "q" to query,
            "limit" to limit.coerceIn(1, MAX_SESSION_SEARCH_LIMIT).toString(),
            "exclude_sources" to "kanban,oneshot,tool",
            "sources" to sources,
            "profile" to profile(),
        )
        if (reply.status != 200) throw reply.failure()
        return reply.decode<SearchResults>()?.results ?: throw HermesException.NotHermes()
    }

    /** Resolve the full stored result for a scheduled-run card. Skip trailing tool-only pages. */
    suspend fun scheduledReport(sessionId: String): String? {
        var id = sessionId
        var offset = 0
        var oldest = Long.MAX_VALUE
        while (true) {
            val page = messages(id, offset)
            val first = page.messages.minOfOrNull { it.id } ?: return null
            if (first >= oldest) return null
            oldest = first
            for (item in buildTranscript(page.messages).asReversed()) {
                if (item is NoticeItem && item.kind == "cron_report") return ScheduledReport.parse(item.detail)?.body
                if (item is AssistantItem && item.text.isNotBlank()) return item.text
            }
            if (page.messages.size < MESSAGE_PAGE_SIZE) return null
            offset += page.messages.size
            id = page.sessionId.ifBlank { id }
        }
    }

    /** @throws HermesException */
    suspend fun rename(sessionId: String, title: String) = change(sessionId) { put("title", title) }

    /** @throws HermesException */
    suspend fun setPinned(sessionId: String, pinned: Boolean) = change(sessionId) { put("pinned", pinned) }

    /** @throws HermesException */
    suspend fun setArchived(sessionId: String, archived: Boolean) = change(sessionId) { put("archived", archived) }

    /** @throws HermesException */
    suspend fun setUnread(sessionId: String, unread: Boolean) = change(sessionId) { put("unread", unread) }

    suspend fun markRead(sessionId: String) = setUnread(sessionId, false)

    /**
     * Deletes a chat for good, with every segment a compressed chat consists of.
     *
     * @throws HermesException `Server(409)` with detail `session_busy` while a reply is running
     */
    suspend fun delete(sessionId: String) = fenced(sessionId) { snapshot, requestId ->
        api.delete(
            "/api/sessions/${pathSegment(sessionId)}",
            "request_id" to requestId,
            "expected_revision" to snapshot.revision.toString(),
            "expected_generation" to (snapshot.generation ?: 0).toString(),
            "profile" to profile(),
        )
    }

    internal suspend fun updateAttributes(id: String, fields: kotlinx.serialization.json.JsonObject) {
        require(fields.isNotEmpty() && fields.keys.all { it in setOf("title", "hidden", "archived", "unread", "pinned") })
        change(id) { fields.forEach { (key, value) -> put(key, value) } }
    }

    private suspend fun change(sessionId: String, fields: JsonObjectBuilder.() -> Unit) = fenced(sessionId) { snapshot, requestId ->
        api.patch(
            "/api/sessions/${pathSegment(sessionId)}",
            buildJsonObject {
                put("request_id", requestId)
                put("expected_revision", snapshot.revision)
                snapshot.generation?.let { put("expected_generation", it) }
                // This route reads the profile from the body, not the query.
                profile()?.let { put("profile", it) }
                fields()
            },
        )
    }

    /**
     * A write to a chat must name the revision it was based on, so that two devices cannot
     * overwrite each other blindly. Reads the revision, writes, and tries once more with a fresh
     * revision when the chat changed in between.
     */
    private suspend fun fenced(sessionId: String, write: suspend (MutationSnapshot, requestId: String) -> Reply) {
        var reply: Reply? = null
        repeat(2) {
            val read = api.get("/api/sessions/${pathSegment(sessionId)}/mutation-snapshot", "profile" to profile())
            if (read.status != 200) throw read.failure()
            val snapshot = read.decode<MutationSnapshot>() ?: throw HermesException.NotHermes()
            // A new id per attempt: the same id with other expected values would be refused.
            val answer = write(snapshot, UUID.randomUUID().toString())
            if (answer.status == 200) return
            reply = answer
            if (answer.status != 409 || RETRYABLE_CONFLICTS.none { answer.detail()?.startsWith(it) == true }) throw answer.failure()
        }
        throw reply!!.failure()
    }

    companion object {
        /** A write lost a race with another change; a fresh revision settles it. */
        private val RETRYABLE_CONFLICTS = listOf("revision_conflict", "stale_generation", "mutation_identity_required")

        /** Scheduled and background runs, which are not chats: left out of every list of chats. */

        const val HIDDEN_SOURCES = "cron,kanban,oneshot,tool"

        const val SESSION_PAGE_SIZE = 100
        internal const val MAX_SESSION_SEARCH_LIMIT = 100
        const val MESSAGE_PAGE_SIZE = 120
    }
}
