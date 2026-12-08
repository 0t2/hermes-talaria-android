package me.zerot2.talaria.net

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.auth.Dashboards
import me.zerot2.talaria.auth.ExtraHeader
import me.zerot2.talaria.auth.ConnectLink
import me.zerot2.talaria.auth.FakeDashboard
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.MemoryDashboardStore
import me.zerot2.talaria.auth.SessionState
import me.zerot2.talaria.chat.FakeGateway
import me.zerot2.talaria.gateway.GatewaySocket
import me.zerot2.talaria.ui.signin.SignInViewModel
import okhttp3.Request
import okhttp3.Response
import okhttp3.Protocol
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExtraHeadersTest {
    private val secure = FakeDashboard(tokenPrefix = "s-", https = true)
    private val plain = FakeDashboard(tokenPrefix = "p-")
    private val folder: File = Files.createTempDirectory("headers").toFile()
    private val store = MemoryDashboardStore()
    private val http = secure.trusting(newHttpClient())
    private val key = ExtraHeader("X-Proxy-Key", "s3cret")
    private val dashboards = Dashboards(
        store = store,
        baseHttp = http,
        make = { record, own -> Dashboard(record, own, http, File(folder, "cache/${record.id}"), File(folder, "sends/${record.id}")) },
        io = Dispatchers.Unconfined,
    ).also { runBlocking { it.restore() } }

    @After
    fun close() {
        secure.close()
        plain.close()
        folder.deleteRecursively()
    }

    @Test
    fun everyRequestToTheDashboardCarriesItsHeadersFromTheFirstProbeOn() = runBlocking {
        // The proxy lets nothing through without its key: not the health check, not the sign-in, not the socket.
        secure.requiredHeaders = mapOf(key.name to key.value)
        secure.gateway = FakeGateway()
        secure.api["/api/x"] = { FakeDashboard.json(200, "{}") }
        val dash = dashboards.signIn(secure.address, secure.username, secure.password, headers = listOf(key))
        assertEquals(200, dash.dashboard.get("/api/x").status)
        dash.session.withTicket { server, ticket -> GatewaySocket.open(dash.socketHttp, server, ticket) }.close()
        dash.session.signOut()
        val paths = secure.seen.map { it.path }.toSet()
        assertTrue(paths.toString(), paths.containsAll(listOf("/api/health", "/api/auth/providers", "/auth/native/authorize", "/auth/password-login", "/auth/native/token", "/api/auth/me", "/api/x", "/api/auth/ws-ticket", "/api/ws", "/auth/logout")))
        assertTrue(secure.seen.all { it.headers[key.name] == key.value })
    }

    @Test
    fun withoutTheHeadersTheProxyRefusesAndTheAppSaysSoRatherThanNotHermes() = runBlocking {
        secure.requiredHeaders = mapOf(key.name to key.value)
        val failed = runCatching { dashboards.signIn(secure.address, secure.username, secure.password) }.exceptionOrNull()
        assertTrue(failed.toString(), failed is HermesException.RefusedByProxy)
        assertEquals(403, (failed as HermesException.RefusedByProxy).status)
    }

    @Test
    fun aProxyThatStartsRefusingDoesNotCostTheHermesSession() = runBlocking {
        secure.api["/api/x"] = { FakeDashboard.json(200, "{}") }
        val dash = dashboards.signIn(secure.address, secure.username, secure.password, headers = listOf(key))
        // The service token was rotated on the proxy.
        secure.requiredHeaders = mapOf(key.name to "another")
        // A call hands back what it got; the caller's reading of it names the proxy.
        val refused = dash.dashboard.get("/api/x")
        assertEquals(403, refused.status)
        assertTrue(refused.failure() is HermesException.RefusedByProxy)
        assertTrue(dash.session.state.value is SessionState.SignedIn)
        assertTrue(store.all.dashboards.single().tokens != null)
        // Put right, it works again without signing in.
        secure.requiredHeaders = mapOf(key.name to key.value)
        assertEquals(200, dash.dashboard.get("/api/x").status)
    }

    @Test
    fun aProxysOwn401IsNotTakenForHermesEndingTheSession() = runBlocking {
        val dash = dashboards.signIn(secure.address, secure.username, secure.password)
        secure.routes["/api/x"] = { FakeDashboard.json(200, "{}") }
        secure.healthOverride = mockwebserver3.MockResponse.Builder().code(401).addHeader("WWW-Authenticate", "Basic").body("<html>Sign in to the proxy</html>").build()
        assertTrue(runCatching { dash.api.health(secure.address) }.exceptionOrNull() is HermesException.RefusedByProxy)
        // Hermes's own 401 still renews the token, and ends the session when renewing is refused too.
        secure.rejectAccessTokens()
        assertEquals(200, dash.dashboard.get("/api/x").status)
        secure.rejectAccessTokens()
        secure.refreshStatus = 401
        assertTrue(runCatching { dash.dashboard.get("/api/x") }.exceptionOrNull() is HermesException.SessionExpired)
        assertTrue(dash.session.state.value is SessionState.SignedOut)
    }

    @Test
    fun a401WithNoBodyRightAfterHermesRenewedTheSessionDoesNotEndIt() = runBlocking {
        val dash = dashboards.signIn(secure.address, secure.username, secure.password)
        secure.api["/api/x"] = { FakeDashboard.json(200, "{}") }
        // A proxy that guards one path and says nothing in its refusal, as Caddy's does; the rest reaches Hermes.
        secure.routes["/api/guarded"] = { mockwebserver3.MockResponse.Builder().code(401).addHeader("WWW-Authenticate", "Basic").build() }
        val refreshes = secure.count("/auth/native/refresh")
        val failed = runCatching { dash.dashboard.get("/api/guarded") }.exceptionOrNull()
        assertTrue(failed.toString(), failed is HermesException.RefusedByProxy)
        assertEquals("an answer that says nothing may be Hermes's own, so the session was renewed once", refreshes + 1, secure.count("/auth/native/refresh"))
        assertTrue(dash.session.state.value is SessionState.SignedIn)
        assertTrue(store.all.dashboards.single().tokens != null)
        assertEquals(200, dash.dashboard.get("/api/x").status)
    }

    @Test
    fun headersNeverTravelInTheClearOrToAnotherServer() = runBlocking {
        plain.api["/api/x"] = { FakeDashboard.json(200, "{}") }
        // Typed for a dashboard reached over plain http: kept, and never sent.
        val open = dashboards.signIn(plain.address, plain.username, plain.password, headers = listOf(key))
        open.dashboard.get("/api/x")
        assertTrue(plain.seen.isNotEmpty())
        assertTrue(plain.seen.all { it.headers[key.name] == null })
        // And a client made for the secure dashboard sends them there only.
        val client = http.withExtraHeaders(secure.address, listOf(key))
        client.fetch(okhttp3.Request.Builder().url(plain.address.url("/api/health").build()).build())
        client.fetch(okhttp3.Request.Builder().url(secure.address.url("/api/health").build()).build())
        assertNull(plain.seen.last().headers[key.name])
        assertEquals(key.value, secure.seen.last().headers[key.name])
        // A header the request already has is left as it is.
        client.fetch(okhttp3.Request.Builder().url(secure.address.url("/api/health").build()).header(key.name, "own").build())
        assertEquals("own", secure.seen.last().headers[key.name])
    }

    @Test
    fun changingASignInOriginDiscardsItsSecretsAndAnyOpenHeaderEditor() {
        val form = SignInViewModel(dashboards)
        val original = ServerAddress.parse("https://home.example")
        form.changeAddress(original.value)
        form.saveHeaders(original, listOf(key))
        form.password = "private"
        form.changeAddress("https://home.example:443/hermes")
        assertEquals(listOf(key), form.headers)
        assertEquals("private", form.password)

        form.fill(ConnectLink("https://office.example", "user", "from-scan"))
        assertTrue(form.headers.isEmpty())
        assertEquals("from-scan", form.password)
        form.saveHeaders(original, listOf(key))
        assertTrue(form.headers.isEmpty())
        val office = ServerAddress.parse(form.address)
        form.saveHeaders(office, listOf(key))
        form.fill(ConnectLink("https://office.example:8443").withoutPassword())
        assertTrue(form.headers.isEmpty())
        assertEquals("", form.password)
        form.saveHeaders(ServerAddress.parse(form.address), listOf(key))
        form.changeAddress("")
        assertTrue(form.headers.isEmpty())
        form.saveHeaders(null, listOf(key))
        assertTrue(form.headers.isEmpty())
    }

    @Test
    fun signingInToASavedRowRequiresItsConfiguredAddress() = runBlocking {
        val dash = dashboards.signIn(secure.address, secure.username, secure.password, headers = listOf(key))
        val failure = runCatching {
            dashboards.signIn(plain.address, plain.username, plain.password, into = dash.id)
        }.exceptionOrNull()
        assertTrue(failure is HermesException.WantsAddress)
        assertTrue(plain.seen.isEmpty())
    }

    @Test
    fun streamingCredentialsFollowTheEntireDashboardOrigin() = runBlocking {
        val dash = dashboards.signIn(secure.address, secure.username, secure.password, headers = listOf(key))
        val requests = mutableListOf<Request>()
        val client = dash.dashboard.streaming.newBuilder().addInterceptor { chain ->
            val request = chain.request()
            requests.add(request)
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200)
                .message("OK").body("".toResponseBody()).build()
        }.build()
        val url = secure.address.url("/media").build()
        for (target in listOf(url, url.newBuilder().scheme("http").port(url.port).build(), plain.address.url("/media").build())) {
            client.fetch(Request.Builder().url(target).build())
        }
        assertEquals("Bearer s-access-1", requests.first().header("Authorization"))
        assertEquals(key.value, requests.first().header(key.name))
        assertTrue(requests.drop(1).all { it.header("Authorization") == null && it.header(key.name) == null })
    }

    @Test
    fun withHeadersSetTheAppDoesNotFollowTheDashboardToItsPublicAddress() = runBlocking {
        plain.publicUrl = secure.address.value
        val failed = runCatching { dashboards.signIn(plain.address, plain.username, plain.password, headers = listOf(key)) }.exceptionOrNull()
        assertTrue(failed.toString(), failed is HermesException.WantsAddress)
        assertEquals(secure.address.value, (failed as HermesException.WantsAddress).address)
        assertTrue(secure.seen.isEmpty())
        // Without headers it goes there by itself, as before.
        val dash = dashboards.signIn(plain.address, plain.username, plain.password)
        assertEquals(secure.address.value, store.all.dashboards.single { it.id == dash.id }.address)
    }

    @Test
    fun onlyHeadersThatCannotBreakTheConnectionOrTheSessionAreTaken() {
        fun problem(name: String, value: String = "v") = ExtraHeaderRules.problem(ExtraHeader(name, value))
        assertNull(problem("X-Proxy-Key"))
        assertNull(problem(ExtraHeaderRules.CLOUDFLARE_ID, "abc.access"))
        assertNull(problem("X-Tab", "a\tb"))
        for (name in listOf("", "Bad Name", "Naïve", "A:B", "x".repeat(65))) assertEquals(name, HeaderProblem.NAME, problem(name))
        for (name in listOf("Authorization", "authorization", "Cookie", "Host", "Origin", "Content-Length", "Content-Type", "Transfer-Encoding", "Connection", "Upgrade", "Keep-Alive", "Proxy-Connection", "TE", "Trailer", "Expect", "Sec-WebSocket-Key", "X-Hermes-Session-Token")) {
            assertEquals(name, HeaderProblem.RESERVED, problem(name))
        }
        for (value in listOf("", "line\nbreak", "bell\u0007", "né")) assertEquals(value, HeaderProblem.VALUE, problem("X-A", value))
        assertEquals(HeaderProblem.TOO_LONG, problem("X-A", "v".repeat(4097)))
        assertNull(problem("X-A", "v".repeat(4096)))
    }

    @Test
    fun aListOfHeadersNeedsHttpsAndHasALimit() {
        val https = ServerAddress.parse("https://hermes.example")
        val http = ServerAddress.parse("http://192.168.1.5:9119")
        assertNull(ExtraHeaderRules.problem(http, emptyList()))
        assertEquals(HeaderProblem.NEEDS_HTTPS, ExtraHeaderRules.problem(http, listOf(key)))
        assertNull(ExtraHeaderRules.problem(https, listOf(key)))
        assertEquals(HeaderProblem.TOO_MANY, ExtraHeaderRules.problem(https, (1..11).map { ExtraHeader("X-$it", "v") }))
        assertEquals(HeaderProblem.RESERVED, ExtraHeaderRules.problem(https, listOf(key, ExtraHeader("Cookie", "a=b"))))
        // The same name again replaces, whatever its case.
        val replaced = ExtraHeaderRules.with(listOf(key, ExtraHeader("X-B", "1")), ExtraHeader("x-proxy-key", "new"))
        assertEquals(listOf("X-B", "x-proxy-key"), replaced.map { it.name })
        assertFalse(replaced.any { it.value == "s3cret" })
    }
}
