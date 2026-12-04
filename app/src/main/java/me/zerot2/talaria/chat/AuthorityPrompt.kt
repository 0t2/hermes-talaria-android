package me.zerot2.talaria.chat

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/** Authority prompts name their execution generation even after a disconnect. Never answer a different turn. */
internal fun authorityPrompt(payload: JsonObject, eventGeneration: Long? = null): PendingRequest? {
    val id = payload.string("prompt_id") ?: return null
    val generation = (payload["execution_generation"] as? JsonPrimitive)?.longOrNull ?: eventGeneration ?: return null
    val choices = (payload["choices"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }
    return when (payload.string("kind")) {
        "approval" -> ApprovalRequest(id, id, "command", payload.string("command").orEmpty(),
            payload.string("description").orEmpty(), choices, generation)
        "clarify" -> ClarifyRequest(id, listOf(ClarifyQuestion(id, payload.string("question").orEmpty(),
            choices, payload.bool("multi_select") == true)), generation)
        else -> null
    }
}
