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
    /** Share of the prompt tokens read from the provider's cache, 0 to 100. */
    val cacheHitPercent: Int? = null,
    /** Prompt tokens read from the cache; [input] leaves them out. Only a gateway that runs the sessions counts them. */
    val cacheRead: Long? = null,
    /** Prompt tokens written to the cache; [input] leaves them out too. */
    val cacheWrite: Long? = null,
    /** Average time a request to the model took, over the last few, in seconds. */
    val averageLatencySeconds: Double? = null,
    /** The model the counters are for, and its provider's id, when the server says. */
    val model: String? = null,
    val provider: String? = null,
    /** The model is a fallback the agent switched to because the configured one failed. */
    val fallback: Boolean = false,
    /** The provider's rate limits, as its last reply told them: only the ones it reported. */
    val rateLimits: List<RateLimit> = emptyList(),
    /** How much of a plan's allowance for the current window is used, on a window plan. */
    val plan: PlanAllowance? = null,
) {
    val context: ContextUsage?
        get() {
            val used = contextUsed ?: return null
            val max = contextMax ?: return null
            return ContextUsage(used, max, contextPercent ?: 0, contextEstimated)
        }
}

/** One of a provider's rate limits. [resetsAtMillis] is in Unix milliseconds, by the server's clock. */
data class RateLimit(val window: RateWindow, val limit: Long, val remaining: Long, val resetsAtMillis: Long?)

enum class RateWindow(val key: String) {
    RequestsPerMinute("requests_min"), RequestsPerHour("requests_hour"),
    TokensPerMinute("tokens_min"), TokensPerHour("tokens_hour"),
}

/** [usedPercent] runs from 0 to 100; [resetsAtMillis] is in Unix milliseconds, or null when not said. */
data class PlanAllowance(val usedPercent: Double, val resetsAtMillis: Long?)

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
        previous.averageLatencySeconds?.let { counters.putIfAbsent("avg_latency_s", JsonPrimitive(it)) }
        previous.cacheHitPercent?.let { counters.putIfAbsent("cache_hit_pct", JsonPrimitive(it)) }
        previous.model?.let { counters.putIfAbsent("model", JsonPrimitive(it)) }
        previous.plan?.let { plan ->
            counters.putIfAbsent("plan_gauge", JsonObject(listOfNotNull("used_bp" to JsonPrimitive((plan.usedPercent * 100).toLong()),
                plan.resetsAtMillis?.let { "resets_at_ms" to JsonPrimitive(it) }).toMap()))
        }
        // A compaction no reply ran reports the size it estimated for the chat.
        frame.string("context_source")?.let { counters["context_estimated"] = JsonPrimitive(it != "provider_usage") }
        counters.putIfAbsent("context_estimated", JsonPrimitive(previous.contextEstimated))
        previous.cacheWarmUntil?.takeIf { "api_calls" !in frame }?.let { counters["cache_warm_until"] = JsonPrimitive(it) }
    }
    counters.putAll(summary.orEmpty())
    return JsonObject(frame + ("usage" to JsonObject(counters)))
}

/**
 * Figures only a gateway that runs the sessions sends, at the top level of its `session.usage`
 * frames. Its `message.complete` and `session.info` carry the nested summary alone. (Its
 * `provider` is read too, but `session.info` also names one, so that key alone says nothing of usage.)
 */
private val SESSION_FIGURES = setOf("cache_read_tokens", "cache_write_tokens", "fallback_model", "rate_limit")

internal fun mergeUsageFrame(previous: UsageSnapshot?, frame: JsonObject): UsageSnapshot? {
    val counters = frame["usage"] as? JsonObject
    val frameDeadline = frame.deadline("prompt_cache_warm_until")
    val figures = SESSION_FIGURES.any { it in frame }
    if (counters == null && frameDeadline == null && !figures) return previous
    val reading = counters?.takeIf { it.keys.any { key -> key != "cache_warm_until" } }?.let(::parseUsage) ?: previous
    val deadline = frameDeadline ?: counters?.deadline("cache_warm_until")
        ?: previous?.cacheWarmUntil?.takeUnless { counters?.containsKey("calls") == true }
    if (reading == null && deadline == null && !figures) return null
    return (reading ?: UsageSnapshot()).copy(cacheWarmUntil = deadline).carrying(previous).withSessionFigures(frame)
}

/**
 * [previous] with what a `session.info` frame says. When the frame names another model than the
 * counters speak of afterwards, the chat moved to it:
 * - with no summary of its own (Hermes 1.0.0 announces a switch so), the model, its provider, its
 *   rate limits and a fallback said of the old one no longer apply, and are dropped;
 * - with a summary still about the old model (Hermes 0.23.6, a switch made during a reply, until
 *   the next one), the counters are the old model's, and so is the provider shown with them.
 */
internal fun usageAfterInfo(previous: UsageSnapshot?, info: JsonObject): UsageSnapshot? {
    val merged = mergeUsageFrame(previous, info) ?: return null
    val named = info.string("model")?.takeIf { it.isNotBlank() }
    if (named == null || merged.model == null || merged.model == named) return merged
    val summarised = (info["usage"] as? JsonObject)?.string("model")
    return if (summarised == merged.model) merged.copy(provider = previous?.provider?.takeIf { previous.model == merged.model })
    else merged.copy(model = null, provider = null, fallback = false, rateLimits = emptyList())
}

/** Takes the figures [frame] has at its top level. A null rate limit or fallback model there clears it. */
private fun UsageSnapshot.withSessionFigures(frame: JsonObject): UsageSnapshot = copy(
    cacheRead = frame.count("cache_read_tokens") ?: cacheRead,
    cacheWrite = frame.count("cache_write_tokens") ?: cacheWrite,
    averageLatencySeconds = averageLatencySeconds ?: frame.seconds("avg_latency_s"),
    model = model ?: frame.string("model")?.takeIf { it.isNotBlank() },
    provider = frame.string("provider")?.takeIf { it.isNotBlank() } ?: provider,
    fallback = if ("fallback_model" in frame) !frame.string("fallback_model").isNullOrBlank() else fallback,
    rateLimits = if ("rate_limit" in frame) parseRateLimits(frame["rate_limit"]) else rateLimits,
    plan = plan ?: (frame["plan_gauge"] as? JsonObject)?.let(::parsePlan),
)

/**
 * Fills in what this reading lacks from [previous]: the figures that come only now and then, as
 * long as they still speak of the same counters. When the counters started again (the server
 * rebuilt the chat's agent) or the model changed, those figures are dropped instead.
 */
internal fun UsageSnapshot.carrying(previous: UsageSnapshot?): UsageSnapshot {
    if (previous == null) return this
    val sameCounters = calls >= previous.calls
    val sameModel = model == null || previous.model == null || model == previous.model
    return copy(
        cacheRead = cacheRead ?: previous.cacheRead.takeIf { sameCounters },
        cacheWrite = cacheWrite ?: previous.cacheWrite.takeIf { sameCounters },
        model = model ?: previous.model,
        provider = provider ?: previous.provider.takeIf { sameModel },
        fallback = fallback || (previous.fallback && sameModel),
        rateLimits = rateLimits.ifEmpty { if (sameModel) previous.rateLimits else emptyList() },
    )
}

/** Fills in the model and provider from the chat's settings, where the usage frames did not say. */
internal fun UsageSnapshot.withModel(chatModel: String, chatProvider: String): UsageSnapshot {
    val shown = model ?: chatModel.ifBlank { null } ?: return this
    val sameModel = chatModel.isBlank() || chatModel == shown
    return copy(model = shown, provider = provider ?: chatProvider.ifBlank { null }?.takeIf { sameModel })
}

private fun JsonObject.seconds(key: String): Double? =
    (this[key] as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.takeIf { it.isFinite() && it > 0 }

/** `rate_limit`: four windows of `{limit, remaining, reset_seconds, captured_at}`. A window with no limit was not reported. */
internal fun parseRateLimits(element: kotlinx.serialization.json.JsonElement?): List<RateLimit> {
    val state = element as? JsonObject ?: return emptyList()
    return RateWindow.entries.mapNotNull { window ->
        val bucket = state[window.key] as? JsonObject ?: return@mapNotNull null
        val limit = bucket.count("limit")?.takeIf { it > 0 } ?: return@mapNotNull null
        val captured = bucket.seconds("captured_at") ?: state.seconds("captured_at")
        val reset = bucket.seconds("reset_seconds")
        RateLimit(window, limit, (bucket.count("remaining") ?: 0).coerceIn(0, limit),
            if (captured != null && reset != null) ((captured + reset) * 1000).toLong() else null)
    }
}

/** `plan_gauge`: `{used_bp, resets_at_ms}`, the used share in hundredths of a percent. */
private fun parsePlan(gauge: JsonObject): PlanAllowance? {
    val used = gauge.count("used_bp") ?: return null
    return PlanAllowance((used / 100.0).coerceIn(0.0, 100.0), gauge.count("resets_at_ms")?.takeIf { it > 0 })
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
        cacheHitPercent = usage.count("cache_hit_pct")?.toInt()?.coerceIn(0, 100),
        // Declared by the summary's contract, though no server sets them yet.
        cacheRead = usage.count("cache_read"),
        cacheWrite = usage.count("cache_write"),
        averageLatencySeconds = usage.seconds("avg_latency_s"),
        model = usage.string("model")?.takeIf { it.isNotBlank() },
        plan = (usage["plan_gauge"] as? JsonObject)?.let(::parsePlan),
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
