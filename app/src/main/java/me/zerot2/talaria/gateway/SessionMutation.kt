package me.zerot2.talaria.gateway

import java.util.UUID
import kotlinx.serialization.json.*
import me.zerot2.talaria.auth.HermesException

/** Read both fences from one owner snapshot. A conflict is returned to the caller for a fresh user decision. */
internal suspend fun GatewaySocket.mutateSession(
    id: String, profile: String?, operation: String, payload: JsonObject, timeout: Long = 60_000,
): JsonObject {
    val scope = buildJsonObject { put("session_id", id); profile?.let { put("profile", it) } }
    val snapshot = call("session.resume", JsonObject(scope + ("omit_messages" to JsonPrimitive(true))))
    fun fence(key: String) = (snapshot[key] as? JsonPrimitive)?.longOrNull ?: throw HermesException.NotHermes()
    return call("session.mutate", buildJsonObject {
        scope.forEach { (key, value) -> put(key, value) }
        put("expected_revision", fence("revision"))
        put("expected_generation", fence("execution_generation"))
        put("request_id", UUID.randomUUID().toString())
        put("operation", operation)
        put("payload", payload)
    }, timeout)
}
