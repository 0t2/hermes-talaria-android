package me.zerot2.talaria.management

import java.io.File
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.failure
import me.zerot2.talaria.net.pathSegment
import okio.buffer
import okio.source

internal class Documents(private val api: DashboardApi, private val profile: String?) {
    private fun segment(id: String): String {
        require(id.isNotBlank() && id != "." && id != ".." && '/' !in id && '\\' !in id)
        return pathSegment(id)
    }

    suspend fun exportChat(id: String, target: File) {
        val reply = api.download("/api/sessions/${segment(id)}/export", listOf("profile" to profile), target)
        if (reply.status != 200) throw reply.failure()
    }

    suspend fun importChat(open: () -> InputStream, requestId: String): JsonObject {
        val body = withContext(Dispatchers.IO) {
            val rows = open().source().buffer().use { source ->
                require(!source.request(25L * 1024 * 1024 + 1)) { "Chat document exceeds 25 MiB" }
                when (val doc = Json.parseToJsonElement(source.readUtf8())) {
                    is JsonArray -> doc
                    is JsonObject -> if ("sessions" in doc) doc.getValue("sessions").jsonArray else JsonArray(listOf(doc))
                    else -> throw IllegalArgumentException("Expected chat records")
                }
            }
            require(rows.isNotEmpty() && rows.all { it is JsonObject && !it["id"]?.jsonPrimitive?.contentOrNull.isNullOrBlank() })
            buildJsonObject {
                put("sessions", rows)
                put("request_id", requestId)
                put("expected_revision", 0)
                profile?.let { put("profile", it) }
            }
        }
        val reply = api.postSlow("/api/sessions/import", body)
        if (reply.status !in 200..299) throw reply.failure()
        return reply.decode<JsonObject>() ?: throw HermesException.NotHermes()
    }

    suspend fun downloadAttachment(id: String, board: String?, target: File) {
        require(id.toLong() > 0)
        val reply = api.download("/api/plugins/kanban/attachments/${segment(id)}", listOf("profile" to profile, "board" to board), target)
        if (reply.status != 200) throw reply.failure()
    }

    suspend fun uploadAttachment(task: String, board: String?, name: String, mime: String, open: () -> InputStream): JsonObject {
        val reply = api.upload("/api/plugins/kanban/tasks/${segment(task)}/attachments", emptyList(), name, mime, -1, open,
            query = listOf("profile" to profile, "board" to board))
        if (reply.status !in 200..299) throw reply.failure()
        return reply.decode<JsonObject>() ?: throw HermesException.NotHermes()
    }
}
