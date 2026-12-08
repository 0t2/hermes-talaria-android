package me.zerot2.talaria.auth

import java.io.Closeable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.zerot2.talaria.chat.FakeGateway
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.ServerAddress
import me.zerot2.talaria.net.newHttpClient
import mockwebserver3.Dispatcher
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest

/**
 * A stand-in for a gated Hermes dashboard with the `basic` provider. It implements the sign-in
 * routes the way docs/api/01-auth-connection.md describes them, including the real PKCE check.
 */
class FakeDashboard(
    /** Put in front of every token it issues, so that a test can tell whose a token is. */
    private val tokenPrefix: String = "",
    /** Serve over TLS, with a certificate [trusting] clients accept. */
    https: Boolean = false,
) : Closeable {
    class Seen(val method: String, val path: String, val cookie: String?, val authorization: String?, val url: HttpUrl, val headers: okhttp3.Headers)

    /** A proxy in front of the dashboard: every request must carry these, or is refused with a page of the proxy's own. */
    var requiredHeaders: Map<String, String> = emptyMap()

    private val certificate = if (https) HeldCertificate.Builder().addSubjectAlternativeName("localhost").addSubjectAlternativeName("127.0.0.1").build() else null

    /** [client], trusting this dashboard's certificate. */
    fun trusting(client: OkHttpClient): OkHttpClient {
        val held = certificate ?: return client
        val trust = HandshakeCertificates.Builder().addTrustedCertificate(held.certificate).build()
        return client.newBuilder().sslSocketFactory(trust.sslSocketFactory(), trust.trustManager).build()
    }

    private val server = MockWebServer()
    val seen = CopyOnWriteArrayList<Seen>()

    var username = "dev"
    var password = "correct horse"
    var pkceCookieName = "hermes_session_pkce"
    var authRequired = true

    /** Replaces the `/api/health` answer when set. */
    var healthOverride: MockResponse? = null

    /** When set, `/auth/native/authorize` redirects to this dashboard's public address instead. */
    var publicUrl: String? = null

    /** How many upcoming password logins answer "Native login expired". */
    var expiredLogins = 0
    var loginStatusOverride: Int? = null

    /** Status of `/auth/native/refresh`; 200 mints new tokens. */
    var refreshStatus = 200
    var refreshDelayMillis = 0L
    var expiresAt = 4_000_000_000L

    /** Serves the chat WebSocket when set. */
    var gateway: FakeGateway? = null

    /** Other signed-in routes, by path. Each gets the request URL and runs only for a valid bearer token. */
    val api = ConcurrentHashMap<String, (HttpUrl) -> MockResponse>()

    /** A request as a handler in [routes] sees it. */
    class Asked(val method: String, val url: HttpUrl, val headers: okhttp3.Headers, val body: okio.ByteString)

    /** Like [api], for handlers that need the method, the headers or the body. Looked at first. */
    val routes = ConcurrentHashMap<String, (Asked) -> MockResponse>()

    /** Additional WebSockets authenticate with a one-use ticket instead of a bearer header. */
    val sockets = ConcurrentHashMap<String, (HttpUrl) -> MockResponse>()

    private val issued = AtomicInteger()
    private val validAccess = CopyOnWriteArrayList<String>()
    private val validRefresh = CopyOnWriteArrayList<String>()
    private var challenge = ""
    private var state = ""

    init {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = route(request)
        }
        certificate?.let { held ->
            server.useHttps(HandshakeCertificates.Builder().heldCertificate(held).build().sslSocketFactory())
        }
        server.start()
    }

    val address: ServerAddress get() = ServerAddress.parse(server.url("/").toString())

    fun count(path: String): Int = seen.count { it.path == path }

    /** Makes every access token issued so far stop working, as after an expiry. */
    fun rejectAccessTokens() = validAccess.clear()

    override fun close() = server.close()

    private fun route(request: RecordedRequest): MockResponse {
        val url = request.url
        val path = url.encodedPath
        seen += Seen(request.method, path, request.headers["Cookie"], request.headers["Authorization"], url, request.headers)
        if (requiredHeaders.any { (name, value) -> request.headers[name] != value }) {
            return MockResponse.Builder().code(403).addHeader("Content-Type", "text/html").body("<html><body>Forbidden by the proxy</body></html>").build()
        }
        val body = request.body?.utf8().orEmpty()
        sockets[path]?.let { handler ->
            if (url.queryParameter("ticket")?.startsWith("ticket-") == true || url.queryParameter("display_ticket") == "display-test") return handler(url)
            return json(401, """{"detail":"Missing ticket"}""")
        }
        routes[path]?.let { handler ->
            return bearer(request) { handler(Asked(request.method, url, request.headers, request.body ?: okio.ByteString.EMPTY)) }
        }
        return when (path) {
            "/api/ws" -> gateway?.takeIf { url.queryParameter("ticket")?.startsWith("ticket-") == true }?.upgrade()
                ?: MockResponse.Builder().code(403).build()

            "/api/health" -> healthOverride
                ?: json(200, """{"ok":true,"version":"0.23.5","auth_required":$authRequired}""")

            "/api/auth/providers" -> json(
                200,
                """{"providers":[{"name":"basic","display_name":"Username & Password","supports_password":true}]}""",
            )

            "/auth/native/authorize" -> {
                val public = publicUrl
                if (public != null) {
                    return redirect("$public/auth/native/authorize?${url.encodedQuery}&public_host_hop=1")
                }
                if (url.queryParameter("code_challenge_method") != "S256" ||
                    url.queryParameter("redirect_uri") != "http://127.0.0.1/callback" ||
                    url.queryParameter("provider") != "basic"
                ) {
                    return json(400, """{"detail":"bad authorize request"}""")
                }
                challenge = url.queryParameter("code_challenge").orEmpty()
                state = url.queryParameter("state").orEmpty()
                MockResponse.Builder()
                    .code(302)
                    .addHeader("Location", "/login")
                    .addHeader("Set-Cookie", "$pkceCookieName=pending-${count(path)}; HttpOnly; Max-Age=600; Path=/; SameSite=lax")
                    .build()
            }

            "/auth/password-login" -> {
                loginStatusOverride?.let { return json(it, """{"detail":"Too many login attempts. Try again shortly."}""") }
                val fields = Json.decodeFromString<JsonObject>(body)
                when {
                    request.headers["Cookie"]?.startsWith("$pkceCookieName=pending-") != true ->
                        json(200, """{"ok":true,"next":"/"}""")
                    fields["username"]?.jsonPrimitive?.content != username ||
                        fields["password"]?.jsonPrimitive?.content != password ->
                        json(401, """{"detail":"Invalid credentials"}""")
                    expiredLogins > 0 -> {
                        expiredLogins--
                        json(400, """{"detail":"Native login expired or unknown; restart sign-in."}""")
                    }
                    else -> json(200, """{"ok":true,"next":"http://127.0.0.1/callback?code=the-code&state=$state"}""")
                }
            }

            "/auth/native/token" -> {
                val fields = Json.decodeFromString<JsonObject>(body)
                val verifier = fields["code_verifier"]?.jsonPrimitive?.content.orEmpty()
                if (fields["code"]?.jsonPrimitive?.content == "the-code" && Pkce.challenge(verifier) == challenge) {
                    tokens()
                } else {
                    json(400, """{"detail":"Invalid or expired authorization code."}""")
                }
            }

            "/auth/native/refresh" -> {
                if (refreshDelayMillis > 0) Thread.sleep(refreshDelayMillis)
                val fields = Json.decodeFromString<JsonObject>(body)
                when {
                    refreshStatus == 503 -> json(503, """{"detail":"Auth provider 'basic' unreachable"}""")
                    refreshStatus != 200 || fields["refresh_token"]?.jsonPrimitive?.content !in validRefresh ->
                        json(401, """{"error":"session_expired","detail":"Refresh token expired or invalid; start a new sign-in."}""")
                    else -> tokens()
                }
            }

            "/api/auth/me" -> bearer(request) {
                json(200, """{"user_id":"$username","email":"","display_name":"$username","org_id":"","provider":"basic","expires_at":$expiresAt}""")
            }

            "/api/auth/ws-ticket" -> bearer(request) { json(200, """{"ticket":"ticket-${count(path)}","ttl_seconds":30}""") }

            "/auth/logout" -> {
                validRefresh.clear()
                validAccess.clear()
                redirect("/login")
            }

            else -> {
                val handler = api[path] ?: return json(404, """{"detail":"Not Found"}""")
                bearer(request) { handler(url) }
            }
        }
    }

    private fun tokens(): MockResponse {
        val n = issued.incrementAndGet()
        validAccess += "${tokenPrefix}access-$n"
        validRefresh += "${tokenPrefix}refresh-$n"
        return json(
            200,
            """{"access_token":"${tokenPrefix}access-$n","refresh_token":"${tokenPrefix}refresh-$n","token_type":"Bearer","expires_at":$expiresAt,"provider":"basic","user_id":"$username"}""",
        )
    }

    private fun bearer(request: RecordedRequest, ok: () -> MockResponse): MockResponse =
        if (request.headers["Authorization"]?.removePrefix("Bearer ") in validAccess) {
            ok()
        } else {
            json(401, """{"error":"session_expired","detail":"Unauthorized","reason":"invalid_or_expired_session","login_url":"/login"}""")
        }

    private fun redirect(location: String) = MockResponse.Builder().code(302).addHeader("Location", location).build()

    companion object {
        fun json(status: Int, body: String): MockResponse =
            MockResponse.Builder().code(status).addHeader("Content-Type", "application/json").body(body).build()
    }
}

/** A session signed in to this dashboard, plus the client for its signed-in routes. */
class SignedInFixture(val dashboard: FakeDashboard = FakeDashboard()) {
    private val http = newHttpClient()
    private val authApi = AuthApi(http)
    val session = Session(authApi, MemoryStore(), SignInFlow(authApi), Dispatchers.Unconfined)
    val api = DashboardApi(http, session)

    init {
        runBlocking {
            session.restore()
            session.signIn(dashboard.address, dashboard.username, dashboard.password)
        }
        dashboard.seen.clear()
    }
}

class MemoryDashboardStore(var all: SavedDashboards = SavedDashboards()) : DashboardStore {
    var writes = 0

    /** How many reads still fail the way a Keystore that does not answer makes them fail. */
    var unreadable = 0

    override fun read(): SavedDashboards {
        if (unreadable > 0) {
            unreadable--
            throw SealerUnavailable(IllegalStateException("The Keystore did not answer"))
        }
        return all
    }

    /** Runs in the middle of every write, where sealing and the disk take their time. */
    var whileWriting: () -> Unit = {}

    override fun write(all: SavedDashboards) {
        whileWriting()
        this.all = all
        writes++
    }
}

class MemoryStore(var saved: Saved = Saved()) : SavedStore {
    override fun read(): Saved = saved
    override fun write(saved: Saved) {
        this.saved = saved
    }
}
