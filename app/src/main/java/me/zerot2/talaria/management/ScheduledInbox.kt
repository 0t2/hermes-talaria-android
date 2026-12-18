package me.zerot2.talaria.management

import kotlinx.serialization.json.*
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.chat.ScheduledReport
import me.zerot2.talaria.gateway.RpcException
import me.zerot2.talaria.gateway.GatewaySocket
import okhttp3.OkHttpClient

/** A missing profile denotes the host inbox, not the bot currently selected in chat. */
internal fun reportProfileLabel(profile: String?) = "@" + (profile?.takeIf { it.isNotBlank() } ?: "default")

internal data class InboxEntry(
    val sessionId: String, val jobId: String?, val title: String, val preview: String?,
    val deliveredAt: Double?, val running: Boolean?, val unread: Boolean,
)
internal data class InboxPage(val items: List<InboxEntry>, val unreadCount: Int?) {
    /** A notification identifies a run, even if several runs share the job and title. */
    fun rows(open: String?): List<InboxEntry> = if (open == null) items.distinctBy { it.sessionId }
        else listOfNotNull(items.firstOrNull { it.sessionId == open })
}

/** Session IDs are only unique inside their profile. A null filter means all visible inboxes. */
internal fun Map<String, InboxPage>.reportsFor(filter: String?): List<Pair<String, InboxEntry>> =
    flatMap { (name, page) ->
        if (filter == null || filter == name) page.rows(null).map { name to it } else emptyList()
    }.sortedByDescending { it.second.deliveredAt }

internal val InboxPage.unreadTotal get() = unreadCount ?: items.count { it.unread }

internal interface InboxService {
    suspend fun list(limit: Int): InboxPage
    suspend fun mark(id: String, read: Boolean)
    suspend fun report(id: String, dashboardHistory: suspend (String) -> String?): String?
}

/** The inbox shipped on the authority after v0.23.5. A missing method is a normal capability response. */
internal class ScheduledInbox(private val session: Session, private val http: OkHttpClient, private val profile: String?) : InboxService {
    private suspend fun call(method: String, args: JsonObject): JsonObject {
        val socket = session.withTicket { server, ticket -> GatewaySocket.open(http, server, ticket) }
        try {
            val body = if (profile == null) args else JsonObject(args + ("profile" to JsonPrimitive(profile)))
            return socket.call(method, body)
        } finally { socket.close() }
    }

    override suspend fun list(limit: Int): InboxPage {
        require(limit in 1..MAX_ITEMS)
        return parsePage(call("inbox.list", buildJsonObject { put("limit", limit) }))
    }

    /** Read the delivered run without attaching a viewer or changing its unread state. */
    override suspend fun report(id: String, dashboardHistory: suspend (String) -> String?): String? {
        val cursors = mutableSetOf<String>()
        var cursor: String? = null
        do {
            val page = try {
                call("session.transcript", buildJsonObject {
                    put("session_id", id)
                    put("order", "latest")
                    put("limit", 80)
                    put("inline_images", false)
                    cursor?.let { put("cursor", it) }
                })
            } catch (e: RpcException) {
                if (e.code == -32601) return dashboardHistory(id)
                throw e
            }
            // Hermes returns each page in display order, even when paging newest first.
            for (element in page.getValue("rows").jsonArray.asReversed()) {
                val row = element as? JsonObject ?: continue
                val text = (row["text"] as? JsonPrimitive)?.contentOrNull ?: continue
                when ((row["role"] as? JsonPrimitive)?.contentOrNull) {
                    "system", "user" -> ScheduledReport.parse(text)?.let { return it.body }
                    "assistant" -> if (text.isNotBlank()) return text
                }
            }
            cursor = page["next_cursor"]?.jsonPrimitive?.contentOrNull
        } while (cursor != null && cursors.add(cursor))
        return null
    }

    companion object {
        const val MAX_ITEMS = 200

        /** The inbox of [profile] over a connection that is already open, for a caller that reads several. */
        suspend fun list(socket: GatewaySocket, profile: String?, limit: Int, timeoutMillis: Long): InboxPage {
            require(limit in 1..MAX_ITEMS)
            return parsePage(socket.call("inbox.list", buildJsonObject {
                put("limit", limit)
                profile?.let { put("profile", it) }
            }, timeoutMillis))
        }

        private fun parsePage(page: JsonObject): InboxPage {
            // An answer without the list is an empty inbox to a caller that cannot show an error: the background check.
            val items = (page["items"] as? JsonArray).orEmpty().mapNotNull { row ->
                val item = row as? JsonObject ?: return@mapNotNull null
                val id = item["session_id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                val job = item["job_id"]?.jsonPrimitive?.contentOrNull
                InboxEntry(id, job, item["job_name"]?.jsonPrimitive?.contentOrNull?.ifBlank { null } ?: job ?: id,
                    item["preview"]?.jsonPrimitive?.contentOrNull, item["delivered_at"]?.jsonPrimitive?.doubleOrNull,
                    item["running"]?.jsonPrimitive?.booleanOrNull, item["unread"]?.jsonPrimitive?.booleanOrNull == true)
            }
            return InboxPage(items, page["unread_count"]?.jsonPrimitive?.intOrNull)
        }
    }
    override suspend fun mark(id: String, read: Boolean) {
        call("inbox.read", buildJsonObject { put("session_id", id); put("read", read) })
    }
}
