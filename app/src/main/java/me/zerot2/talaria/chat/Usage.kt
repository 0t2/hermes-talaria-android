package me.zerot2.talaria.chat

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

@Serializable
data class ContextUsage(val used: Long, val max: Long, val percent: Int, val estimated: Boolean)

/**
 * What a chat has used so far, as the live session counts it (docs/api/02, section 4.3).
 * The counters belong to the server's live agent and start again when it is rebuilt. Cost is not
 * among them: this server never sends it over the socket; see [SessionRow].
 */
data class UsageSnapshot(
    val input: Long = 0,
    val output: Long = 0,
    val reasoning: Long = 0,
    val total: Long = 0,
    /** Requests to the model. */
    val calls: Long = 0,
    val compressions: Long = 0,
    /** Tokens in the model's context window now; null until a request has reported it. Null is unknown, not zero. */
    val contextUsed: Long? = null,
    val contextMax: Long? = null,
    /** 0 to 100, or null while unknown. */
    val contextPercent: Int? = null,
    /** The context numbers are an estimate, not what the provider reported. */
    val contextEstimated: Boolean = false,
    /** Output tokens per second over the last few requests, when the provider reports timing. */
    val averageTps: Double? = null,
    /** Epoch seconds reported by Hermes. Zero means the prompt cache is cold. */
    val cacheWarmUntil: Double? = null,
    val details: Map<String, String> = emptyMap(),
) {
    val context: ContextUsage?
        get() {
            val used = contextUsed ?: return null
            val max = contextMax ?: return null
            return ContextUsage(used, max, contextPercent ?: 0, contextEstimated)
        }
}

private fun JsonObject.count(key: String): Long? = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull

private fun JsonObject.deadline(key: String): Double? = (this[key] as? JsonPrimitive)?.takeUnless { it.isString }
    ?.doubleOrNull?.takeIf { it.isFinite() }?.coerceAtLeast(0.0)

/** A legacy usage event can carry flat counters alongside or instead of the nested summary. */
internal fun normalizeUsageEvent(frame: JsonObject, previous: UsageSnapshot?): JsonObject {
    val legacy = mapOf("input_tokens" to "input", "prompt_tokens" to "input", "output_tokens" to "output",
        "completion_tokens" to "output", "reasoning_tokens" to "reasoning", "total_tokens" to "total",
        "api_calls" to "calls", "compression_count" to "compressions", "context_tokens" to "context_used",
        "last_prompt_tokens" to "context_used", "context_length" to "context_max", "config_context_length" to "context_max",
        "tokens_per_s" to "avg_tps")
    val counters = mutableMapOf<String, kotlinx.serialization.json.JsonElement>()
    for ((source, target) in legacy) frame[source]?.let { if (it is JsonPrimitive && !it.isString && it.doubleOrNull != null) counters.putIfAbsent(target, it) }
    if (counters.isEmpty()) return frame
    val summary = frame["usage"] as? JsonObject
    if (summary == null && previous != null) {
        // Flat notifications can update a single counter. Nested usage is a full snapshot.
        val prior = mapOf("input" to previous.input, "output" to previous.output, "reasoning" to previous.reasoning,
            "total" to previous.total, "calls" to previous.calls, "compressions" to previous.compressions,
            "context_used" to previous.contextUsed, "context_max" to previous.contextMax)
        for ((key, value) in prior) if (value != null) counters.putIfAbsent(key, JsonPrimitive(value))
        previous.averageTps?.let { counters.putIfAbsent("avg_tps", JsonPrimitive(it)) }
        counters.putIfAbsent("context_estimated", JsonPrimitive(previous.contextEstimated))
        previous.cacheWarmUntil?.takeIf { "api_calls" !in frame }?.let { counters["cache_warm_until"] = JsonPrimitive(it) }
    }
    counters.putAll(summary.orEmpty())
    return JsonObject(frame + ("usage" to JsonObject(counters)))
}

internal fun mergeUsageFrame(previous: UsageSnapshot?, frame: JsonObject): UsageSnapshot? {
    val counters = frame["usage"] as? JsonObject
    val frameDeadline = frame.deadline("prompt_cache_warm_until")
    if (counters == null && frameDeadline == null) return previous
    val reading = counters?.takeIf { it.keys.any { key -> key != "cache_warm_until" } }?.let(::parseUsage) ?: previous
    val deadline = frameDeadline ?: counters?.deadline("cache_warm_until")
        ?: previous?.cacheWarmUntil?.takeUnless { counters?.containsKey("calls") == true }
    if (reading == null && deadline == null) return null
    return (reading ?: UsageSnapshot()).copy(cacheWarmUntil = deadline)
}

fun parseUsage(usage: JsonObject): UsageSnapshot {
    val used = usage.count("context_used")
    val max = usage.count("context_max")?.takeIf { it > 0 }
    return UsageSnapshot(
        input = usage.count("input") ?: 0,
        output = usage.count("output") ?: 0,
        reasoning = usage.count("reasoning") ?: 0,
        total = usage.count("total") ?: 0,
        calls = usage.count("calls") ?: 0,
        compressions = usage.count("compressions") ?: 0,
        contextUsed = used,
        contextMax = max,
        contextPercent = usage.count("context_percent")?.toInt()?.coerceIn(0, 100)
            ?: if (used != null && max != null) (used * 100 / max).toInt().coerceIn(0, 100) else null,
        contextEstimated = (usage["context_estimated"] as? JsonPrimitive)?.booleanOrNull == true,
        averageTps = (usage["avg_tps"] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.takeIf { it > 0 },
        cacheWarmUntil = usage.deadline("cache_warm_until"),
    )
}

/** One entry of the agent's task list. */
data class TodoItem(
    val id: String,
    val content: String,
    /** `pending`, `in_progress`, `completed` or `cancelled`. */
    val status: String,
)

/** The agent's task list for a chat: the whole list as of [revision]. */
data class TodoList(val revision: Long, val items: List<TodoItem>) {
    val done: Int get() = items.count { it.status == "completed" }

    /** Entries that still count: a cancelled one is neither done nor to do. */
    val counted: Int get() = items.count { it.status != "cancelled" }
}

/** Reads `{todos, revision}` as an event or a snapshot carries it. Null when there is no list in [holder]. */
fun parseTodos(holder: JsonObject): TodoList? {
    val rows = holder["todos"] as? JsonArray ?: return null
    return TodoList(
        revision = holder.count("revision") ?: 0,
        items = rows.mapNotNull { element ->
            val row = element as? JsonObject ?: return@mapNotNull null
            TodoItem(
                id = row.string("id") ?: row.count("id")?.toString().orEmpty(),
                content = row.string("content").orEmpty().ifBlank { return@mapNotNull null },
                status = row.string("status").orEmpty(),
            )
        },
    )
}

/** What became of a request to compress a chat. */
sealed interface CompressOutcome {
    /** Done. [headline] and [detail] are the server's own summary of it. */
    data class Compressed(val headline: String, val detail: String) : CompressOutcome

    /** There was nothing worth compressing. */
    data object NothingToDo : CompressOutcome

    /** The summary was refused; the chat is as it was. */
    data object Aborted : CompressOutcome

    /** Something else holds the chat: a reply, or another compression. [message] is the server's word. */
    data class Busy(val message: String) : CompressOutcome
}
