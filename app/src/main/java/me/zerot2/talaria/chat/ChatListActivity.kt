package me.zerot2.talaria.chat

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.SerialName
import kotlinx.serialization.Transient
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.gateway.RpcException
import me.zerot2.talaria.gateway.GatewaySocket
import okhttp3.OkHttpClient

enum class ChatActivity { Running, NeedsApproval, Waiting }

@Serializable
internal data class ActiveChatSessions(val sessions: List<ActiveChatSession> = emptyList())

@Serializable
internal data class ActiveChatSession(
    @SerialName("session_key") val sessionKey: String,
    val status: String,
    /** The authority and older sidecars can return different stored and runtime IDs. */
    @SerialName("started_at") val startedAt: Double = 0.0,
    @SerialName("id") val runtimeId: String = "",
    @Transient val profileScoped: Boolean = false,
    @Transient val requiresApproval: Boolean = false,
)

private val activeChatJson = Json { ignoreUnknownKeys = true }

internal suspend fun activeChats(
    session: Session,
    http: OkHttpClient,
    profile: String?,
    chats: List<SessionRow>,
    approvalStart: Int = 0,
): List<ActiveChatSession> {
    val socket = session.withTicket { server, ticket -> GatewaySocket.open(http, server, ticket) }
    try {
        return activeChats(socket, profile, chats, approvalStart)
    } finally {
        socket.close()
    }
}

internal suspend fun activeChats(
    socket: GatewaySocket,
    profile: String?,
    chats: List<SessionRow>,
    approvalStart: Int = 0,
): List<ActiveChatSession> {
    val payload = socket.call("session.active_list", buildJsonObject { profile?.let { put("profile", it) } })
    val entries = activeChatJson.decodeFromString<ActiveChatSessions>(payload.toString()).sessions
        .map { it.copy(profileScoped = socket.hello.sessionAuthority && it.runtimeId == it.sessionKey) }
    val waiting = chats.mapNotNull(entries::entryFor)
        .filter { it.status == "waiting" && it.runtimeId.isNotEmpty() }.distinct()
    if (waiting.isEmpty()) return entries
    val start = approvalStart.mod(waiting.size)
    val limit = Semaphore(3)
    val confirmed = coroutineScope {
        (waiting.drop(start) + waiting.take(start)).take(APPROVAL_CHECK_BATCH).map { entry ->
            async {
                limit.withPermit {
                    val approval = try {
                        socket.call("approval.pending", buildJsonObject {
                            put("session_id", entry.runtimeId)
                            if (socket.hello.sessionAuthority) profile?.let { put("profile", it) }
                        }, timeoutMillis = 1_800)["approvals"] as? JsonArray
                    } catch (_: RpcException) {
                        null
                    } catch (_: HermesException) {
                        null
                    }
                    entry.takeIf { approval.orEmpty().any { it is JsonObject && !it.string("request_id").isNullOrBlank() } }
                }
            }
        }.awaitAll().filterNotNull().toSet()
    }
    return entries.map { if (it in confirmed) it.copy(requiresApproval = true) else it }
}

internal const val APPROVAL_CHECK_BATCH = 12

/**
 * Compare durable IDs. A legacy process reports when each live handle was opened, which for a chat
 * reopened later is not when the chat began: the one handle with the chat's ID, opened after it began,
 * is that chat. Only when several share the ID must the start times agree.
 */
private fun List<ActiveChatSession>.entryFor(row: SessionRow): ActiveChatSession? {
    val candidates = filter { it.sessionKey == row.id }
    candidates.singleOrNull { it.profileScoped }?.let { return it }
    // Reopened: the only handle with the chat's ID, opened after the chat began.
    candidates.singleOrNull()?.takeIf { row.startedAt > 0 && it.startedAt >= row.startedAt - 1 }?.let { return it }
    return candidates.singleOrNull {
        row.startedAt > 0 && it.startedAt > 0 && kotlin.math.abs(it.startedAt - row.startedAt) < 1
    }
}

internal fun List<ActiveChatSession>.activity(row: SessionRow): ChatActivity? {
    val entry = entryFor(row) ?: return null
    return when (entry.status) {
        "waiting" -> if (entry.requiresApproval) ChatActivity.NeedsApproval else ChatActivity.Waiting
        "starting", "working", "streaming", "resuming" -> ChatActivity.Running
        else -> null
    }
}

/** For background delivery, defer on any matching busy handle, even an ambiguous legacy one. */
internal fun List<ActiveChatSession>.busy(id: String) = any {
    it.sessionKey == id && it.status in setOf("starting", "working", "streaming", "resuming", "waiting")
}

data class VisibleChatPreview(val text: String, val mine: Boolean, val failed: Boolean = false)

internal fun visibleChatPreview(rows: List<MessageRow>): VisibleChatPreview? =
    buildTranscript(rows).asReversed().firstNotNullOfOrNull { item ->
        when (item) {
            is UserItem -> item.text.trim().take(180).takeIf(String::isNotEmpty)?.let { VisibleChatPreview(it, true) }
            is AssistantItem -> item.text.trim().take(180).takeIf { it.isNotEmpty() || item.failed }?.let { VisibleChatPreview(it, false, item.failed) }
            else -> null
        }
    }
