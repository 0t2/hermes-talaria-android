package me.zerot2.talaria.chat

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Test

class UsageContractTest {
    @Test
    fun usageEventsFollowTheSameCountersAsTheWebClient() {
        val source = requireNotNull(javaClass.getResource("/session-usage.json")).readText()
        var previous: UsageSnapshot? = null
        for (frame in Json.parseToJsonElement(source).jsonArray) {
            val event = frame.jsonObject
            val type = event.getValue("type").jsonPrimitive.content
            val payload = event.getValue("payload").jsonObject
            val usage = requireNotNull(when (type) {
                "session.usage" -> mergeUsageFrame(previous, normalizeUsageEvent(payload, previous))
                "message.complete" -> mergeUsageFrame(previous, payload)
                "session.info" -> usageAfterInfo(previous, payload)
                else -> error("Unknown usage event")
            })
            assertEquals(type, event.getValue("expected"), buildJsonObject {
                put("model", usage.model)
                put("input", usage.input)
                put("output", usage.output)
                put("total", usage.total)
                put("calls", usage.calls)
                put("context_used", usage.contextUsed)
                put("context_max", usage.contextMax)
            })
            previous = usage
        }
    }
}
