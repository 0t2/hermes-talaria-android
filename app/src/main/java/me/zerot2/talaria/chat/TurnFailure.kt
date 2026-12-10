package me.zerot2.talaria.chat

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull

/**
 * Why a turn failed, as Hermes classifies it: the `error_surface` of a failed `message.complete`
 * or of an `error` event (`agent/error_surface.py`), else what the event's `failure_reason` or
 * `code` says on its own.
 *
 * @param layer where it broke: `provider`, `endpoint`, `streaming`, `auth`, `billing`, `gateway`,
 *   `disk`, or another word a newer Hermes adds
 * @param code the finer reason, mostly a `FailoverReason` (`rate_limit`, `context_overflow`, ...)
 * @param resetsAt when a limit lifts, in Unix seconds, when the server knows
 */
data class TurnFailure(val layer: String, val code: String = "", val resetsAt: Double? = null)

/** What the app tells the user about a [TurnFailure]: one sentence each, in the app's language. */
sealed interface FailureHint {
    data object Auth : FailureHint
    data object Billing : FailureHint
    data object Endpoint : FailureHint
    data object Streaming : FailureHint
    data object Gateway : FailureHint
    data object Disk : FailureHint
    data object Provider : FailureHint
    data object ContextOverflow : FailureHint
    data object NoProvider : FailureHint

    /** A limit that lifts by itself; [resetsAt] in Unix seconds when the server says when. */
    data class RateLimit(val resetsAt: Double?) : FailureHint
}

/** The failure an event describes, or null when it says nothing about why. */
internal fun failureOf(payload: JsonObject): TurnFailure? {
    (payload["error_surface"] as? JsonObject)?.let { surface ->
        val layer = surface.string("layer").orEmpty()
        val code = surface.string("code").orEmpty()
        if (layer.isNotEmpty() || code.isNotEmpty()) {
            val resets = (surface["resets_at"] as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull?.takeIf { it > 0 }
            return TurnFailure(layer, code, resets)
        }
    }
    // Without a surface, a reason or code Hermes names alike for every client still says what to do.
    val reason = payload.string("failure_reason") ?: payload.string("code") ?: return null
    return REASON_LAYERS[reason]?.let { TurnFailure(it, reason) }
}

/** The layer Hermes gives a reason when it builds a surface itself (`_REASON_TO_LAYER`), for the ones worth a hint. */
private val REASON_LAYERS = mapOf(
    "auth" to "auth", "auth_permanent" to "auth",
    "billing" to "billing", "billing_unverified" to "billing",
    "context_overflow" to "provider", "payload_too_large" to "provider",
    "rate_limit" to "provider", "upstream_rate_limit" to "provider",
    "provider_not_configured" to "provider",
)

/**
 * The hint for [failure]: a few codes have words of their own, the rest go by layer. Null for a
 * layer the app has no words for: the failed reply's own text is then all there is.
 */
fun hintFor(failure: TurnFailure): FailureHint? = when (failure.code) {
    "context_overflow", "payload_too_large" -> FailureHint.ContextOverflow
    "rate_limit", "upstream_rate_limit", "free_plan_limit" -> FailureHint.RateLimit(failure.resetsAt)
    // A plan's usage window: it opens again by itself, at the time given.
    "usage_window" -> if (failure.resetsAt != null) FailureHint.RateLimit(failure.resetsAt) else FailureHint.Billing
    "provider_not_configured" -> FailureHint.NoProvider
    else -> when (failure.layer) {
        "auth" -> FailureHint.Auth
        "billing" -> FailureHint.Billing
        "endpoint" -> FailureHint.Endpoint
        "streaming" -> FailureHint.Streaming
        "gateway" -> FailureHint.Gateway
        "disk" -> FailureHint.Disk
        "provider" -> FailureHint.Provider
        else -> null
    }
}
