package me.zerot2.talaria.chat

import kotlinx.serialization.json.*

/** Only retain the named fields that a particular card can display. Missing fields keep their previous value. */
internal fun JsonObject.detailFields(vararg fields: String): Map<String, String> = buildMap {
    for (name in fields) {
        val value = this@detailFields[name] ?: continue
        if (value == JsonNull) continue
        val text = (value as? JsonPrimitive)?.content ?: value.toString()
        if (text.isNotBlank()) put(name, text.take(8192))
    }
}
