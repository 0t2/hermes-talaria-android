package me.zerot2.talaria.chat

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.zerot2.talaria.auth.FakeDashboard
import me.zerot2.talaria.auth.SignedInFixture
import me.zerot2.talaria.management.QuestionTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class MobileParityTest {
    private val user = SignedInFixture()
    private val server = user.dashboard

    @After fun close() = server.close()

    @Test fun timeoutIsSchemaGatedAndSavesOnlyTheSelectedProfileField() = runBlocking {
        val setting = QuestionTimeout(user.api, "lab")
        server.api["/api/config/schema"] = { FakeDashboard.json(200, """{"fields":{}}""") }
        assertNull(setting.read())
        server.api["/api/config/schema"] = { FakeDashboard.json(200, """{"fields":{"agent.clarify_timeout":{"type":"number"}}}""") }
        server.routes["/api/config"] = { call ->
            if (call.method == "PUT") {
                assertEquals(Json.parseToJsonElement("""{"profile":"lab","config":{"agent":{"clarify_timeout":0}}}"""),
                    Json.parseToJsonElement(call.body.utf8()))
                FakeDashboard.json(200,"{}")
            } else {
                assertEquals("lab",call.url.queryParameter("profile"))
                FakeDashboard.json(200,"""{"agent":{"clarify_timeout":25}}""")
            }
        }
        assertEquals(25,setting.read())
        setting.save(0)
    }

    @Test fun scheduledReportPreservesItsFullBodyAndUsesTheReportSession() = runBlocking {
        val text = "[Cron delivery: Daily]\r\nA\r\nB"
        val body = buildJsonObject { put("messages", buildJsonArray { addJsonObject {
            put("id",7);put("role","user");put("content",text)
        } }) }
        server.routes["/api/sessions/run/messages"] = { call ->
            assertEquals("work",call.url.queryParameter("profile")); FakeDashboard.json(200,body.toString())
        }
        assertEquals("A\nB",ChatApi(user.api) { "work" }.scheduledReport("run"))
        assertNull(ScheduledReport.parse("[Cron job is still running]"))
    }
}
