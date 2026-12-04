package me.zerot2.talaria.ops

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.failure

@Serializable
data class BlueprintField(
    val name: String, val label: String, val type: String, val default: JsonElement? = null,
    val options: List<String> = emptyList(), val optional: Boolean = false,
    val strict: Boolean = true, val help: String = "",
) {
    val initial: String get() = (default as? JsonPrimitive)?.takeUnless { it == JsonNull }?.content.orEmpty()
}

@Serializable
data class Blueprint(val key: String, val title: String, val description: String = "", val fields: List<BlueprintField> = emptyList())

@Serializable
private data class Catalog(val blueprints: List<Blueprint>)

class Blueprints(private val api: DashboardApi, private val profile: String?) {
    suspend fun list(): List<Blueprint> {
        val reply = api.get("/api/cron/blueprints", "profile" to profile)
        if (reply.status != 200) throw reply.failure()
        return reply.decode<Catalog>()?.blueprints ?: throw HermesException.NotHermes()
    }

    suspend fun create(template: Blueprint, values: Map<String, String>): String {
        val body = buildJsonObject {
            put("blueprint", template.key)
            putJsonObject("values") {
                for (field in template.fields) {
                    val value = values[field.name] ?: continue
                    if (value.isNotBlank()) put(field.name, value)
                }
            }
        }
        val reply = api.post("/api/cron/blueprints/instantiate", body, "profile" to profile)
        if (reply.status !in 200..299) throw reply.failure()
        return reply.string("id") ?: throw HermesException.NotHermes()
    }
}
