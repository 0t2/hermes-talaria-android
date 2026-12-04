package me.zerot2.talaria.ops

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive

/**
 * What a scheduled task pins for itself instead of following its profile: a model, a thinking
 * level, and where its result goes.
 *
 * @param provider with [model], the pinned model; both empty when the task follows the profile
 * @param level the thinking level, or empty for the model's own
 * @param deliver target ids as stored, in order; `local` alone means "save only"
 */
data class CronPins(val provider: String = "", val model: String = "", val level: String = "", val deliver: List<String> = listOf(LOCAL)) {
    companion object {
        const val LOCAL = "local"
    }
}

/** What [job] pins now. A new task pins nothing. */
fun pinsOf(job: CronJob?): CronPins {
    val stored = when (val raw = job?.deliver) {
        is JsonPrimitive -> raw.content.split(',')
        is JsonArray -> raw.mapNotNull { (it as? JsonPrimitive)?.content }
        else -> emptyList()
    }.map { it.trim() }.filter { it.isNotEmpty() }
    return CronPins(
        provider = job?.provider.orEmpty(),
        model = job?.model.orEmpty(),
        level = job?.reasoningEffort.orEmpty(),
        deliver = stored.ifEmpty { listOf(CronPins.LOCAL) },
    )
}

/**
 * The fields to send so that a task that pinned [before] pins [after]: only what the user
 * changed. A stored `deliver` can hold values no picker lists; left alone, it is never rewritten.
 */
fun pinUpdates(before: CronPins, after: CronPins): Map<String, String> = buildMap {
    if (after.provider != before.provider || after.model != before.model) {
        // Always the pair, and the address with it: a model without its provider would be read against another's list.
        put("model", after.model)
        put("provider", after.provider)
        put("base_url", "")
    }
    if (after.level != before.level) put("reasoning_effort", after.level)
    if (after.deliver != before.deliver) put("deliver", after.deliver.ifEmpty { listOf(CronPins.LOCAL) }.joinToString(","))
}

/** One line of the "Deliver to" list. */
data class DeliverRow(
    val id: String,
    val name: String,
    val checked: Boolean,
    /** False for a messaging platform with no home channel set: it cannot be delivered to yet. */
    val enabled: Boolean = true,
    /** The setting that would enable it, to show as a hint. */
    val hint: String? = null,
)

/**
 * The "Deliver to" list: every target the server offers, and after them whatever the task
 * already delivers to that the server does not list (the chat it was made in, a channel set
 * on the host). Those stay as rows of their own, checked, so that saving does not drop them.
 */
fun deliverRows(targets: List<DeliveryTarget>, chosen: List<String>): List<DeliverRow> =
    targets.map { DeliverRow(it.id, it.name.ifBlank { it.id }, it.id in chosen, it.homeTargetSet || it.id in chosen, it.homeEnvVar.takeIf { _ -> !it.homeTargetSet }) } +
        chosen.filter { id -> targets.none { it.id == id } }.map { DeliverRow(it, it, checked = true) }

/** [chosen] with [id] switched. "Save only" and a real target exclude each other; nothing chosen is "save only". */
fun toggleDeliver(chosen: List<String>, id: String): List<String> {
    val next = when {
        id in chosen -> chosen - id
        id == CronPins.LOCAL -> listOf(CronPins.LOCAL)
        else -> chosen - CronPins.LOCAL + id
    }
    return next.ifEmpty { listOf(CronPins.LOCAL) }
}
