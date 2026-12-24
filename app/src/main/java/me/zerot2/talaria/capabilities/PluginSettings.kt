package me.zerot2.talaria.capabilities

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.gateway.GatewaySocket
import me.zerot2.talaria.gateway.RpcException
import me.zerot2.talaria.groups.child
import me.zerot2.talaria.groups.flag
import me.zerot2.talaria.groups.list
import me.zerot2.talaria.groups.text
import okhttp3.OkHttpClient

/** A setting a plugin declares that is on or off. */
data class PluginSwitch(val key: String, val label: String, val description: String, val on: Boolean)

/**
 * The on/off settings of one enabled plugin.
 *
 * @param key names the plugin when a setting is written; two plugins can share a name, not a key
 * @param path the plugin's folder on the host: the only thing [Plugin], which comes without a key, has in common with it
 */
data class PluginSettings(val key: String, val path: String, val switches: List<PluginSwitch>)

/** Null when the plugin is not enabled, or declares no setting that is on or off. */
private fun parsePluginSettings(row: JsonObject): PluginSettings? {
    if (row.text("status") != "enabled") return null
    val switches = row.list("settings_schema").filter { it.text("type") == "boolean" && it.text("key").isNotEmpty() }.map { field ->
        PluginSwitch(
            key = field.text("key"),
            label = field.text("label").ifBlank { field.text("key") },
            description = field.text("description"),
            on = (field["value"] as? JsonPrimitive)?.booleanOrNull ?: field.flag("default"),
        )
    }
    return PluginSettings(row.text("key"), row.text("install_dir"), switches).takeIf { it.key.isNotEmpty() && switches.isNotEmpty() }
}

/**
 * The settings plugins declare are served only on the chat connection: one short connection per
 * call, as for [Connectors]. Unlike the switch of a whole plugin, these follow [profile].
 */
class PluginSettingsApi(private val session: Session, private val http: OkHttpClient, private val profile: String?) {
    /** The enabled plugins with such settings: none on a Hermes without the call, null when the read failed. */
    suspend fun read(): List<PluginSettings>? = try {
        manage("list").list("plugins").mapNotNull(::parsePluginSettings)
    } catch (e: RpcException) {
        if (e.code == UNKNOWN_METHOD) emptyList() else null
    } catch (_: HermesException) {
        null
    }

    /**
     * Switches [setting] of the plugin [key], and returns the plugin's settings as they are now.
     *
     * @throws RpcException when Hermes refuses, with the reason
     */
    suspend fun write(key: String, setting: String, on: Boolean): PluginSettings? = manage("settings") {
        put("key", key)
        putJsonObject("values") { put(setting, on) }
    }.child("plugin")?.let(::parsePluginSettings)

    private suspend fun manage(action: String, more: JsonObjectBuilder.() -> Unit = {}): JsonObject {
        val socket = session.withTicket { server, ticket -> GatewaySocket.open(http, server, ticket) }
        return try {
            socket.call(
                "plugins.manage",
                buildJsonObject {
                    put("action", action)
                    if (profile != null) put("profile", profile)
                    more()
                },
            )
        } finally {
            socket.close()
        }
    }

    private companion object {
        const val UNKNOWN_METHOD = -32601
    }
}
