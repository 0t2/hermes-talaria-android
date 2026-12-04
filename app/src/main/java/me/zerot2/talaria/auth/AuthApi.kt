package me.zerot2.talaria.auth

import java.io.IOException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.zerot2.talaria.net.Reply
import me.zerot2.talaria.net.ServerAddress
import me.zerot2.talaria.net.fetch
import me.zerot2.talaria.net.unauthorized
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * The dashboard's sign-in and session routes, one function per request. Stateless.
 * Protocol reference: docs/api/01-auth-connection.md.
 *
 * Every function throws a [HermesException].
 */
class AuthApi(private val http: OkHttpClient) {

    /** `GET /api/health`: proves the address is a Hermes dashboard and tells whether it has sign-in. */
    suspend fun health(server: ServerAddress): Health {
        val reply = send(Request.Builder().url(server.url("/api/health").build()).build())
        val health = if (reply.status == 200) reply.decode<Health>() else null
        if (health == null || !health.ok) {
            // Sent elsewhere, or refused with no word from Hermes: something stands in front of the dashboard.
            val elsewhere = reply.status in 300..399 && reply.headers["Location"]?.toHttpUrlOrNull()?.let { it.host != server.host } == true
            if (elsewhere || (reply.status in setOf(401, 403) && reply.detail() == null)) throw HermesException.RefusedByProxy(reply.status)
            // A Hermes dashboard that refuses the request (e.g. a Host header it does not accept)
            // says why in `detail`; anything else is some other server.
            reply.detail()?.let { throw HermesException.Server(reply.status, it) }
            throw HermesException.NotHermes()
        }
        return health
    }

    /** `GET /api/auth/providers`: the interactive sign-in providers. */
    suspend fun providers(server: ServerAddress): List<AuthProvider> {
        val reply = send(Request.Builder().url(server.url("/api/auth/providers").build()).build())
        if (reply.status == 503) throw HermesException.NoPasswordProvider()
        if (reply.status != 200) throw reply.unexpected()
        return reply.decode<ProviderList>()?.providers ?: throw HermesException.NotHermes()
    }

    /**
     * `GET /auth/native/authorize`: starts a native sign-in for a password provider.
     *
     * @return the `name=value` pair of the PKCE cookie, to be sent with [passwordLogin].
     */
    suspend fun beginNativeSignIn(
        server: ServerAddress,
        provider: String,
        challenge: String,
        state: String,
    ): String {
        val url = server.url("/auth/native/authorize")
            .addQueryParameter("code_challenge", challenge)
            .addQueryParameter("code_challenge_method", "S256")
            .addQueryParameter("redirect_uri", REDIRECT_URI)
            .addQueryParameter("state", state)
            .addQueryParameter("provider", provider)
            .build()
        val reply = send(Request.Builder().url(url).build())
        if (reply.status != 302) throw reply.unexpected()

        val location = reply.headers["Location"]?.let(url::resolve)
        if (location != null && location.queryParameter("public_host_hop") != null) {
            throw HermesException.MovedHost(location.toString())
        }
        return reply.headers.values("Set-Cookie")
            .map { it.substringBefore(';').trim() }
            .firstOrNull { it.substringBefore('=').matches(PKCE_COOKIE) && it.substringAfter('=', "").isNotEmpty() }
            ?: throw HermesException.Server(reply.status, "The dashboard did not start a native sign-in")
    }

    /**
     * `POST /auth/password-login` inside a native sign-in: checks the credentials.
     *
     * @return the single-use authorization code for [redeemCode].
     * @throws PendingSignInExpired when the server no longer knows the sign-in started by [beginNativeSignIn].
     */
    suspend fun passwordLogin(
        server: ServerAddress,
        pkceCookie: String,
        provider: String,
        username: String,
        password: String,
        state: String,
    ): String {
        val body = buildJsonObject {
            put("provider", provider)
            put("username", username)
            put("password", password)
        }
        val request = Request.Builder()
            .url(server.url("/auth/password-login").build())
            .header("Cookie", pkceCookie)
            .post(body.toString().toRequestBody(JSON))
            .build()
        val reply = send(request)
        when (reply.status) {
            200 -> Unit
            401 -> throw if (reply.detail() != null) HermesException.InvalidCredentials() else HermesException.RefusedByProxy(401)
            429 -> throw HermesException.RateLimited()
            503 -> throw HermesException.ProviderUnavailable(reply.detail())
            400 -> {
                val detail = reply.detail()
                if (detail != null && detail.startsWith("Native login expired")) throw PendingSignInExpired()
                throw HermesException.Server(400, detail)
            }
            else -> throw reply.unexpected()
        }
        val next = reply.string("next")?.toHttpUrlOrNull()
        val code = next?.queryParameter("code")
        if (code.isNullOrEmpty() || next.queryParameter("state") != state) {
            throw HermesException.Server(200, "The dashboard did not return an authorization code")
        }
        return code
    }

    /** `POST /auth/native/token`: trades the authorization code for bearer tokens. */
    suspend fun redeemCode(server: ServerAddress, code: String, verifier: String): TokenSet {
        val body = buildJsonObject {
            put("code", code)
            put("code_verifier", verifier)
        }
        val reply = send(post(server, "/auth/native/token", body))
        if (reply.status != 200) throw reply.unexpected()
        return reply.tokens()
    }

    /**
     * `POST /auth/native/refresh`: new tokens without the password.
     *
     * @throws HermesException.SessionExpired when the refresh token is no longer accepted.
     */
    suspend fun refresh(server: ServerAddress, refreshToken: String, provider: String): TokenSet {
        val body = buildJsonObject {
            put("refresh_token", refreshToken)
            put("provider", provider)
        }
        val reply = send(post(server, "/auth/native/refresh", body))
        return when (reply.status) {
            200 -> reply.tokens()
            // The one answer that ends a session for good: taken only from Hermes itself, which says why in `detail`.
            400, 401 -> throw if (reply.detail() != null) HermesException.SessionExpired() else HermesException.RefusedByProxy(reply.status)
            503 -> throw HermesException.ProviderUnavailable(reply.detail())
            else -> throw reply.unexpected()
        }
    }

    /** `GET /api/auth/me`: who the access token belongs to. */
    suspend fun me(server: ServerAddress, accessToken: String): Identity {
        val request = Request.Builder()
            .url(server.url("/api/auth/me").build())
            .bearer(accessToken)
            .build()
        return send(request).authorized().decode<Identity>() ?: throw HermesException.NotHermes()
    }

    /** `POST /api/auth/ws-ticket`: a single-use ticket, valid 30 s, that opens one WebSocket. */
    suspend fun wsTicket(server: ServerAddress, accessToken: String): String =
        socketTicket(server, accessToken, "/api/auth/ws-ticket")

    internal suspend fun hostTerminalTicket(server: ServerAddress, accessToken: String): String =
        socketTicket(server, accessToken, "/api/webapp/socket-ticket?socket=host-terminal")

    private suspend fun socketTicket(server: ServerAddress, accessToken: String, route: String): String {
        val request = Request.Builder()
            .url(server.url(route).build())
            .bearer(accessToken)
            .post(ByteArray(0).toRequestBody())
            .build()
        return send(request).authorized().string("ticket")?.takeIf { it.isNotEmpty() }
            ?: throw HermesException.NotHermes()
    }

    /**
     * `POST /auth/logout`: revokes the whole login server-side. The route reads the refresh token
     * from a cookie only, and the cookie's name depends on how the server sees the connection.
     */
    suspend fun logout(server: ServerAddress, tokens: TokenSet) {
        val prefixes = if (server.isHttps) listOf("__Host-", "__Secure-") else listOf("")
        val cookies = buildList {
            for (prefix in prefixes) {
                if (tokens.refreshToken.isNotEmpty()) add("${prefix}hermes_session_rt=${tokens.refreshToken}")
                add("${prefix}hermes_session_at=${tokens.accessToken}")
            }
        }
        val request = Request.Builder()
            .url(server.url("/auth/logout").build())
            .header("Cookie", cookies.joinToString("; "))
            .post(ByteArray(0).toRequestBody())
            .build()
        val reply = send(request)
        val next = reply.headers["Location"]?.let(request.url::resolve)
        val login = server.url("/login").build()
        if (reply.status != 302 || (next != login && next != request.url.resolve("/login"))) throw reply.unexpected()
    }

    private fun post(server: ServerAddress, route: String, body: JsonObject): Request =
        Request.Builder().url(server.url(route).build()).post(body.toString().toRequestBody(JSON)).build()

    private fun Request.Builder.bearer(token: String) = header("Authorization", "Bearer $token")

    private suspend fun send(request: Request): Reply =
        try {
            http.fetch(request)
        } catch (e: IOException) {
            throw HermesException.Unreachable(e)
        }

    /** Maps the answers every bearer request can get; returns the reply when it is a 200. */
    private fun Reply.authorized(): Reply = when (status) {
        200 -> this
        401 -> throw unauthorized()
        503 -> throw HermesException.ProviderUnavailable(detail())
        else -> throw unexpected()
    }

    private fun Reply.unexpected(): HermesException {
        val detail = detail()
        // Without a JSON `detail` the answer came from something other than Hermes (a proxy, a captive portal).
        return when {
            detail == null && status in setOf(401, 403) -> HermesException.RefusedByProxy(status)
            detail == null && status !in 500..599 -> HermesException.NotHermes()
            else -> HermesException.Server(status, detail)
        }
    }

    private fun Reply.tokens(): TokenSet =
        decode<TokenSet>()?.takeIf { it.accessToken.isNotEmpty() } ?: throw HermesException.NotHermes()

    @kotlinx.serialization.Serializable
    private class ProviderList(val providers: List<AuthProvider>)

    private companion object {
        val JSON = "application/json".toMediaType()

        /** Never connected to: the server only echoes it back with the code appended. */
        const val REDIRECT_URI = "http://127.0.0.1/callback"
        private val PKCE_COOKIE = Regex("(?:__Host-|__Secure-)?hermes_session_pkce(?:_[0-9a-f]{16})?")
    }
}

/** The server forgot the pending native sign-in (10-minute lifetime); start a new one. */
class PendingSignInExpired : Exception("The pending native sign-in expired")
