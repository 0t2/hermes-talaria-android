package me.zerot2.talaria.chat

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

sealed interface EventDetails {
    data class Plugin(val plugin: String, val card: String, val directive: String?, val attrs: Map<String, String>) : EventDetails
    data class Task(val id: String?, val question: String?) : EventDetails
    data class Reference(val label: String?, val index: Int?, val count: Int?) : EventDetails
}

data class ToolOutputRisk(val toolId: String, val level: String?, val findings: List<String>, val redacted: Boolean?) {
    internal companion object {
        fun parse(payload: JsonObject) = ToolOutputRisk(payload.string("tool_id").orEmpty(), payload.string("risk"),
            (payload["findings"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
            payload.bool("redacted"))
    }
}

internal fun pluginNotice(payload: JsonObject, text: String, fallbackKey: String): NoticeItem {
    val plugin = payload.string("plugin_id") ?: return NoticeItem(fallbackKey, "plugin.card", text)
    val card = payload.string("card_id") ?: return NoticeItem(fallbackKey, "plugin.card", text)
    val directive = payload["directive"] as? JsonObject
    val attrs = (directive?.get("attrs") as? JsonObject).orEmpty().mapNotNull { (name, value) ->
        (value as? JsonPrimitive)?.contentOrNull?.let { name to it }
    }.toMap()
    return NoticeItem("plugin:$plugin:$card", "plugin.card", text,
        EventDetails.Plugin(plugin, card, directive?.string("name"), attrs))
}
