package me.zerot2.talaria.management

import kotlinx.serialization.json.*
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.failure

internal class QuestionTimeout(private val api: DashboardApi, private val profile: String?) {
    suspend fun read(): Int? {
        val schema = api.get("/api/config/schema", "profile" to profile)
        if (schema.status != 200) throw schema.failure()
        val fields = schema.decode<JsonObject>()?.get("fields") as? JsonObject ?: throw HermesException.NotHermes()
        if ("agent.clarify_timeout" !in fields) return null
        val config = api.get("/api/config", "profile" to profile)
        if (config.status != 200) throw config.failure()
        val data = config.decode<JsonObject>() ?: throw HermesException.NotHermes()
        val agent = data["agent"] as? JsonObject
        return (agent?.get("clarify_timeout") as? JsonPrimitive)?.intOrNull ?: 90
    }

    suspend fun save(seconds: Int) {
        require(seconds >= 0)
        val reply = api.put("/api/config", buildJsonObject {
            profile?.let { put("profile", it) }
            putJsonObject("config") { putJsonObject("agent") { put("clarify_timeout", seconds) } }
        }, "preserve_language" to "true")
        if (reply.status !in 200..299) throw reply.failure()
    }
}
