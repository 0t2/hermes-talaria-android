package me.zerot2.talaria.management

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import me.zerot2.talaria.auth.AuthApi
import me.zerot2.talaria.auth.FakeDashboard
import me.zerot2.talaria.auth.MemoryStore
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.auth.SessionState
import me.zerot2.talaria.auth.SignInFlow
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.EnvironmentAccessClosed
import me.zerot2.talaria.net.HermesJson
import me.zerot2.talaria.net.newHttpClient
import mockwebserver3.MockResponse
import org.junit.Assert.*
import org.junit.Test
import me.zerot2.talaria.ui.transcript.environmentCommand

class EnvironmentVariablesTest {
    @Test fun localEnvironmentShortcutNeverEchoesAssignments() {
        assertEquals("WEBCLAW_API_KEY", environmentCommand(" /ENV webclaw_api_key "))
        assertEquals("WEBCLAW_API_KEY", uppercaseEnvironmentName("Webclaw API\tKey"))
        for (text in listOf("/env", "/env KEY=value", "/env KEY value", "/env=value", "/env KEY\nmore")) {
            assertEquals("", environmentCommand(text))
        }
        for (text in listOf("//env", "explain /env", "/environment", "hello")) assertNull(environmentCommand(text))
    }

    @Test fun requiresHttpsExplicitOptInAndTheOriginalProfile() = runBlocking {
        FakeDashboard().use { dashboard ->
            val fixture = login(dashboard)
            val owner = fixture.owner()
            fixture.session.setEnvironmentEditor(owner, true)
            assertFalse(fixture.store.saved.environmentEditor)
            assertTrue(runCatching { fixture.environment("work").list() }.exceptionOrNull() is EnvironmentAccessClosed)
            assertEquals(0, dashboard.count("/api/env"))
        }
        FakeDashboard(https = true).use { dashboard ->
            val fixture = login(dashboard)
            val owner = fixture.owner()
            val editor = fixture.environment("work")
            assertTrue(runCatching { editor.list() }.exceptionOrNull() is EnvironmentAccessClosed)
            fixture.session.setEnvironmentEditor(owner, true)
            assertTrue(fixture.store.saved.environmentEditor)
            fixture.session.setProfile("another")
            assertTrue(runCatching { editor.save("NO_WRITE", "sample", adding = true) }.exceptionOrNull() is EnvironmentAccessClosed)
            fixture.session.setEnvironmentEditor(fixture.owner(), false)
            fixture.session.setProfile("work")
            assertTrue(runCatching { editor.list() }.exceptionOrNull() is EnvironmentAccessClosed)
            assertEquals(0, dashboard.count("/api/env"))
            fixture.session.setEnvironmentEditor(owner, true)
            fixture.session.signOut()
            assertFalse(fixture.store.saved.environmentEditor)
        }
    }

    @Test fun readsLiveMetadataAndScopesEachExplicitOperation() = runBlocking {
        FakeDashboard(https = true).use { dashboard ->
            val fixture = login(dashboard)
            val owner = fixture.owner()
            fixture.session.setEnvironmentEditor(owner, true)
            val editor = fixture.environment("work")
            val key = "DEMO_VARIABLE"
            var configured = false
            dashboard.routes["/api/env"] = { request ->
                assertEquals("work", request.url.queryParameter("profile"))
                assertTrue(request.headers["Cache-Control"].orEmpty().contains("no-cache"))
                assertTrue(request.headers["Cache-Control"].orEmpty().contains("no-store"))
                when (request.method) {
                    "GET" -> MockResponse.Builder().code(200).addHeader("Content-Type", "application/json")
                        .addHeader("Cache-Control", "max-age=600").body("""
                            {"DEMO_VARIABLE":{"is_set":$configured,"custom":$configured,"redacted_value":"unused-preview"},
                             "LEGACY_VALUE":{"is_set":false},"legacy_name":{"is_set":false,"custom":true}}
                        """.trimIndent()).build()
                    "PUT" -> {
                        val body = HermesJson.parseToJsonElement(request.body.utf8()).jsonObject
                        assertEquals(JsonPrimitive(key), body["key"])
                        assertEquals(JsonPrimitive(" value with spaces "), body["value"])
                        configured = true
                        FakeDashboard.json(200, """{"ok":true,"key":"$key"}""")
                    }
                    "DELETE" -> {
                        val body = HermesJson.parseToJsonElement(request.body.utf8()).jsonObject
                        assertEquals(mapOf("key" to JsonPrimitive(key)), body)
                        configured = false
                        FakeDashboard.json(200, """{"ok":true,"key":"$key","found":true}""")
                    }
                    else -> error("Unknown environment operation")
                }
            }
            dashboard.routes["/api/env/reveal"] = { request ->
                assertEquals("POST", request.method)
                assertEquals("work", request.url.queryParameter("profile"))
                assertEquals("""{"key":"$key"}""", request.body.utf8())
                FakeDashboard.json(200, """{"key":"$key","value":" value with spaces "}""")
            }

            val initial = editor.list()
            assertFalse(initial.getValue(key).configured)
            assertTrue(initial.getValue("legacy_name").configured)
            assertFalse(initial.toString().contains("unused-preview"))
            assertEquals(0, dashboard.count("/api/env/reveal"))
            editor.save(key, " value with spaces ", adding = true)
            assertTrue(editor.list().getValue(key).isSet)
            assertEquals(" value with spaces ", editor.reveal(key))
            editor.remove(key)
            assertFalse(editor.list().getValue(key).configured)
            assertEquals(5, dashboard.count("/api/env"))
            assertEquals(1, dashboard.count("/api/env/reveal"))
        }
    }

    @Test fun rejectsInvalidValuesAndKeepsReturnedSecretErrorsOutOfMessages() = runBlocking {
        FakeDashboard(https = true).use { dashboard ->
            val fixture = login(dashboard)
            fixture.session.setEnvironmentEditor(fixture.owner(), true)
            val editor = fixture.environment("work")
            assertEquals("MY_KEY_1", uppercaseEnvironmentName("my_key_1"))
            assertTrue(validNewEnvironmentName("_MY_KEY"))
            assertFalse(validNewEnvironmentName("ß"))
            assertFalse(validNewEnvironmentName("1_KEY"))
            assertFalse(validEnvironmentValue("part\nvalue"))
            assertTrue(validEnvironmentValue(""))
            assertTrue(runCatching { editor.save("mixed_case", "v", adding = true) }.exceptionOrNull() is IllegalArgumentException)
            assertTrue(runCatching { editor.save("MY_KEY", "«redacted:abcd»", adding = true) }.exceptionOrNull() is IllegalArgumentException)
            assertEquals(0, dashboard.count("/api/env"))
            dashboard.routes["/api/env"] = { request ->
                assertEquals("""{"key":"legacy_name","value":"sample-secret"}""", request.body.utf8())
                FakeDashboard.json(422, """{"detail":[{"input":"sample-secret","msg":"refused"}]}""")
            }
            val refusal = runCatching { editor.save("legacy_name", "sample-secret", adding = false) }.exceptionOrNull() as EnvironmentRequestFailed
            assertEquals(422, refusal.status)
            assertFalse(refusal.uncertain)
            assertFalse(refusal.toString().contains("sample-secret"))
            dashboard.routes["/api/env"] = { FakeDashboard.json(200, """{"partial":true}""") }
            val ambiguous = runCatching { editor.save("MY_KEY", "sample-secret", adding = true) }.exceptionOrNull() as EnvironmentRequestFailed
            assertTrue(ambiguous.uncertain)
        }
    }

    private suspend fun login(dashboard: FakeDashboard): Fixture {
        val http = dashboard.trusting(newHttpClient())
        val auth = AuthApi(http)
        val store = MemoryStore()
        val session = Session(auth, store, SignInFlow(auth))
        session.restore()
        session.signIn(dashboard.address, dashboard.username, dashboard.password)
        session.setProfile("work")
        return Fixture(session, store, DashboardApi(http, session))
    }

    private class Fixture(val session: Session, val store: MemoryStore, private val api: DashboardApi) {
        fun owner() = session.state.value as SessionState.SignedIn
        fun environment(profile: String) = EnvironmentVariables(api, owner(), profile)
    }
}
