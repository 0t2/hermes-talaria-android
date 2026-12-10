package me.zerot2.talaria.chat

import kotlinx.serialization.json.JsonObject
import me.zerot2.talaria.gateway.Inbound
import me.zerot2.talaria.net.HermesJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnFailureTest {
    private fun json(text: String) = HermesJson.decodeFromString<JsonObject>(text)

    @Test
    fun eachLayerHasItsHintAndAFewCodesHaveTheirOwn() {
        for ((layer, hint) in listOf(
            "auth" to FailureHint.Auth, "billing" to FailureHint.Billing, "endpoint" to FailureHint.Endpoint,
            "streaming" to FailureHint.Streaming, "gateway" to FailureHint.Gateway, "disk" to FailureHint.Disk,
            "provider" to FailureHint.Provider,
        )) {
            assertEquals(layer, hint, hintFor(TurnFailure(layer, "something")))
        }
        assertEquals(FailureHint.ContextOverflow, hintFor(TurnFailure("provider", "context_overflow")))
        assertEquals(FailureHint.ContextOverflow, hintFor(TurnFailure("provider", "payload_too_large")))
        assertEquals(FailureHint.RateLimit(1_800_000_000.0), hintFor(TurnFailure("provider", "rate_limit", 1_800_000_000.0)))
        assertEquals(FailureHint.RateLimit(null), hintFor(TurnFailure("provider", "upstream_rate_limit")))
        assertEquals("a plan's window opens again at its time", FailureHint.RateLimit(5.0), hintFor(TurnFailure("billing", "usage_window", 5.0)))
        assertEquals(FailureHint.Billing, hintFor(TurnFailure("billing", "usage_window")))
        assertNull("a layer the app has no words for", hintFor(TurnFailure("runtime", "agent_init_failed")))
    }

    @Test
    fun theSurfaceIsReadFirstThenTheReasonOrCodeOnItsOwn() {
        assertEquals(
            TurnFailure("provider", "rate_limit", 1_800_000_000.5),
            failureOf(json("""{"error_surface":{"layer":"provider","code":"rate_limit","retryable":true,"provider":"openrouter","resets_at":1800000000.5}}""")),
        )
        assertEquals(TurnFailure("billing", "billing"), failureOf(json("""{"failure_reason":"billing","billing":{}}""")))
        assertEquals(TurnFailure("provider", "provider_not_configured"), failureOf(json("""{"message":"Hermes could not start","code":"provider_not_configured"}""")))
        assertEquals(FailureHint.NoProvider, hintFor(failureOf(json("""{"code":"provider_not_configured"}"""))!!))
        assertNull("a reason without words of its own says nothing", failureOf(json("""{"failure_reason":"content_policy_blocked"}""")))
        assertNull(failureOf(json("""{"error_surface":{}}""")))
        assertNull(failureOf(json("""{"status":"error"}""")))
    }

    @Test
    fun aFailedTurnShowsItsHintAndTheWarningInsteadOfRawFields() {
        val live = LiveTranscript()
        live.apply(Inbound.Event("message.delta", "S", json("""{"text":"Partial"}""")))
        live.apply(Inbound.Event("message.complete", "S", json(
            """{"text":"Partial","status":"error","error":"429","recoverable":true,"partial":true,"warning":"Fell back to another model",
               "error_surface":{"layer":"provider","code":"rate_limit","retryable":true}}""",
        )))
        val notices = live.snapshot().items.filterIsInstance<NoticeItem>()
        assertEquals(listOf("turn_outcome", "turn_failure"), notices.map { it.kind })
        assertEquals("Fell back to another model", notices[0].detail)
        assertEquals(TurnFailure("provider", "rate_limit"), notices[1].failure)
        assertTrue("no raw key: value lines", notices.none { "recoverable" in it.detail || "error_surface" in it.detail })
        assertTrue(live.snapshot().items.filterIsInstance<AssistantItem>().single().failed)
    }

    @Test
    fun aFailedTurnWithoutAClassificationShowsOnlyTheFailedReply() {
        val live = LiveTranscript()
        live.apply(Inbound.Event("message.complete", "S", json("""{"text":"","status":"error","error":"boom","recoverable":true}""")))
        assertTrue(live.snapshot().items.none { it is NoticeItem })
        assertEquals("boom", live.snapshot().items.filterIsInstance<AssistantItem>().single().text)
    }

    @Test
    fun aSessionErrorGetsTheSameHint() {
        val live = LiveTranscript()
        live.apply(Inbound.Event("error", "S", json(
            """{"message":"Hermes could not start the assistant","error_surface":{"layer":"auth","code":"auth_permanent","retryable":false}}""",
        )))
        val items = live.snapshot().items
        assertTrue(items[0] is AssistantItem)
        assertEquals(TurnFailure("auth", "auth_permanent"), (items[1] as NoticeItem).failure)
    }
}
