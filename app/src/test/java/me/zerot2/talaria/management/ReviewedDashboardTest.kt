package me.zerot2.talaria.management

import kotlinx.coroutines.runBlocking
import me.zerot2.talaria.auth.FakeDashboard
import me.zerot2.talaria.auth.SignedInFixture
import me.zerot2.talaria.capabilities.CapabilitiesApi
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.ops.FilesApi
import me.zerot2.talaria.providers.ProvidersApi
import okhttp3.Request
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class ReviewedDashboardTest {
    private val owner = SignedInFixture()
    @After fun close() = owner.dashboard.close()

    private fun route(method: String, path: String, json: String, profile: String? = "work") {
        owner.dashboard.routes[path] = { req ->
            assertEquals(method, req.method)
            assertEquals(profile, req.url.queryParameter("profile"))
            FakeDashboard.json(200, json)
        }
    }

    @Test fun catalogAndSkillUpdatesDecodeTheirResultsInTheRightScope() = runBlocking {
        val api = CapabilitiesApi(owner.api, "work")
        route("GET", "/api/dashboard/plugins/catalog", """{"entries":[{"name":"calendar","tier":"verified"}]}""", null)
        route("GET", "/api/skills/hub/official", """{"skills":[{"identifier":"official/notes"}]}""")
        route("GET", "/api/skills/hub/updates", """{"updates":[{"name":"notes","source":"official"}]}""")
        route("POST", "/api/skills/hub/update", """{"ok":true,"background":true,"action":"update-2"}""")
        assertEquals("verified", api.pluginCatalog().single().tier)
        assertEquals("official/notes", api.hubOfficial().single().identifier)
        assertEquals("notes", api.hubUpdates().single().name)
        assertEquals("update-2", api.hubUpdateAll().follow)
    }

    @Test fun deviceSignInPollsTheIssuedSessionForTheSelectedProvider() = runBlocking {
        val api = ProvidersApi(owner.api, "work")
        route("POST", "/api/providers/oauth/fixture/start", """{"session_id":"flow","user_code":"sample"}""")
        owner.dashboard.routes["/api/providers/oauth/fixture/poll/flow"] = { req ->
            assertEquals("GET", req.method)
            assertEquals("work", req.url.queryParameter("profile"))
            assertEquals("15", req.url.queryParameter("wait"))
            FakeDashboard.json(200, """{"status":"approved"}""")
        }
        val start = api.startAccountSignIn("fixture")
        assertEquals("sample", start.userCode)
        assertEquals("approved", api.pollAccountSignIn("fixture", start.sessionId))
    }

    @Test fun deletingAChatUsesTheRevisionAndGenerationReadForItsProfile() = runBlocking {
        route("GET", "/api/sessions/one/mutation-snapshot", """{"runtime_revision":8,"runtime_generation":3}""")
        owner.dashboard.routes["/api/sessions/one"] = { req ->
            assertEquals("DELETE", req.method)
            assertEquals("8", req.url.queryParameter("expected_revision"))
            assertEquals("3", req.url.queryParameter("expected_generation"))
            assertEquals("work", req.url.queryParameter("profile"))
            assertFalse(req.url.queryParameter("request_id").isNullOrBlank())
            FakeDashboard.json(200, "{}")
        }
        ChatApi(owner.api) { "work" }.delete("one")
        assertEquals(1, owner.dashboard.count("/api/sessions/one"))
    }

    @Test fun hostListingAndAuthenticatedPlaybackRetainThePathAndProfile() = runBlocking {
        val files = FilesApi(owner.api) { "work" }
        route("GET", "/api/files", """{"path":"/docs","entries":[{"name":"clip.mov","path":"/docs/clip.mov"}]}""", null)
        val path = files.details("/docs").entries.single().path
        owner.dashboard.routes["/api/files/stream"] = { req ->
            assertEquals("GET", req.method)
            assertEquals(path, req.url.queryParameter("path"))
            assertEquals("work", req.url.queryParameter("profile"))
            assertEquals("K", req.url.queryParameter("session_id"))
            assertTrue(req.headers["Authorization"]?.startsWith("Bearer ") == true)
            FakeDashboard.json(200, "fixture-bytes")
        }
        files.player.newCall(Request.Builder().url(files.streamAddress(path, "K")).build()).execute().use {
            assertEquals("fixture-bytes", it.body.string())
        }
    }
}
