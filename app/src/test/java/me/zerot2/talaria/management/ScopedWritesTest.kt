package me.zerot2.talaria.management

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.zerot2.talaria.auth.*
import me.zerot2.talaria.ops.OpsApi
import me.zerot2.talaria.providers.ProvidersApi
import me.zerot2.talaria.providers.ProviderDisconnect
import org.junit.Assert.*
import org.junit.Test

class ScopedWritesTest {
    @Test fun providerAccountListLeavesNousSetupOnTheHermesHost() = runBlocking {
        val owner = SignedInFixture()
        owner.dashboard.use { dashboard ->
            dashboard.routes["/api/providers/oauth"] = { request ->
                assertEquals("research", request.url.queryParameter("profile"))
                FakeDashboard.json(200, """{"providers":[
                    {"id":"nous","flow":"device_code"},
                    {"id":"browser","flow":"pkce"}
                ]}""")
            }
            assertEquals(listOf("browser"), ProvidersApi(owner.api, "research").accounts().map { it.id })
        }
    }

    @Test fun browserProviderSignInAndAccountRemovalStayInTheirProfile() = runBlocking {
        val owner = SignedInFixture()
        owner.dashboard.use { dashboard ->
            val api = ProvidersApi(owner.api, "research")
            val path = "/api/providers/oauth/browser"
            dashboard.routes["$path/start"] = { req ->
                assertEquals("research", req.url.queryParameter("profile"))
                FakeDashboard.json(200, """{"session_id":"browser-flow","flow":"pkce","auth_url":"https://provider.example/authorize"}""")
            }
            dashboard.routes["$path/submit"] = { req ->
                assertEquals("research", req.url.queryParameter("profile"))
                val body = Json.parseToJsonElement(req.body.utf8()).jsonObject
                assertEquals(JsonPrimitive("browser-flow"), body["session_id"])
                assertEquals(JsonPrimitive("callback-value"), body["code"])
                FakeDashboard.json(200, """{"ok":true,"status":"approved"}""")
            }
            dashboard.routes[path] = { req ->
                assertEquals("DELETE", req.method)
                assertEquals("research", req.url.queryParameter("profile"))
                assertEquals("sign_out", req.url.queryParameter("mode"))
                assertEquals("account/id", req.url.queryParameter("sub"))
                FakeDashboard.json(200, """{"ok":true,"mode":"sign_out","revoked":false}""")
            }
            val started = api.startAccountSignIn("browser")
            assertTrue(started.browserPkce)
            assertEquals("https://provider.example/authorize", started.browserUrl)
            assertEquals("approved", api.submitAccountSignIn("browser", started.sessionId, "callback-value"))
            assertEquals(false, api.disconnectAccount("browser", ProviderDisconnect.SignOut, "account/id").revoked)
        }
    }

    @Test fun providerRemovalAndCancellationReportRefusalOnTheBoundDashboard() = runBlocking {
        val first = SignedInFixture()
        val other = SignedInFixture()
        try {
            val api = ProvidersApi(first.api, "research")
            val calls = mapOf<String, suspend () -> Unit>(
                "/api/providers/oauth/sessions/one" to { api.cancelAccountSignIn("one") },
                "/api/providers/oauth/one" to { api.disconnectAccount("one") },
                "/api/providers/custom-endpoints/one" to { api.removeEndpoint("one") },
                "/api/env" to { api.removeKey("SAMPLE_KEY") })
            for ((path, call) in calls) {
                first.dashboard.routes[path] = { req ->
                    assertEquals("DELETE", req.method)
                    if (path == "/api/env") {
                        val body = Json.parseToJsonElement(req.body.utf8()).jsonObject
                        assertEquals(JsonPrimitive("research"), body["profile"])
                        assertEquals(JsonPrimitive("SAMPLE_KEY"), body["key"])
                    } else assertEquals("research", req.url.queryParameter("profile"))
                    FakeDashboard.json(403, """{"detail":"permission denied"}""")
                }
                assertTrue(runCatching { call() }.exceptionOrNull() is HermesException)
                assertEquals(1, first.dashboard.count(path))
                assertEquals(0, other.dashboard.count(path))
            }
        } finally { first.dashboard.close(); other.dashboard.close() }
    }

    @Test fun kanbanCreatesOnceAndSurfacesARefusedPlacementOnTheSameBoard() = runBlocking {
        val owner = SignedInFixture()
        try {
            val api = OpsApi(owner.api) { "research" }
            val root = "/api/plugins/kanban/tasks"
            owner.dashboard.routes[root] = { req ->
                assertEquals("POST", req.method)
                assertEquals("work", req.url.queryParameter("board"))
                assertEquals(JsonPrimitive("draft-1"), Json.parseToJsonElement(req.body.utf8()).jsonObject["idempotency_key"])
                FakeDashboard.json(200, """{"task":{"id":"T1","status":"todo"}}""")
            }
            owner.dashboard.routes["$root/T1"] = { req ->
                assertEquals("PATCH", req.method)
                assertEquals("work", req.url.queryParameter("board"))
                assertEquals("""{"status":"blocked"}""", req.body.utf8())
                FakeDashboard.json(409, """{"detail":"transition denied"}""")
            }
            val error = runCatching { api.createTask("work", "One", "", "blocked", requestId = "draft-1") }.exceptionOrNull()
            assertEquals("T1", (error as TaskPlacementFailed).taskId)
            assertTrue(runCatching { api.createTask("work", "Two", "", "running") }.exceptionOrNull() is IllegalArgumentException)
            assertEquals(1, owner.dashboard.count(root))
        } finally { owner.dashboard.close() }
    }
}
