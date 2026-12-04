package me.zerot2.talaria.net

import me.zerot2.talaria.auth.ExtraHeader
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response

/**
 * Adds a dashboard's extra headers to the requests that go to that dashboard, and to no other:
 * only over `https`, and only when host and port are the dashboard's own. A header the request
 * already carries is never replaced.
 *
 * The app's client follows no redirects, so a request cannot wander off by itself; this check
 * is the second lock, not the only one.
 */
class ExtraHeadersInterceptor(private val server: ServerAddress, private val headers: List<ExtraHeader>) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        val url = request.url
        // A WebSocket's address is https by the time it is a request.
        if (headers.isEmpty() || !url.isHttps || !server.sameOrigin(url)) return chain.proceed(request)
        val builder = request.newBuilder()
        for (header in headers) if (request.header(header.name) == null) builder.header(header.name, header.value)
        return chain.proceed(builder.build())
    }
}

/** This client, sending [headers] to [server] and nowhere else. The connection pool is shared. */
fun OkHttpClient.withExtraHeaders(server: ServerAddress?, headers: List<ExtraHeader>): OkHttpClient =
    if (server == null || headers.isEmpty()) this else newBuilder().addInterceptor(ExtraHeadersInterceptor(server, headers)).build()

/** Why a header may not be an extra header. */
enum class HeaderProblem { NAME, RESERVED, VALUE, TOO_LONG, TOO_MANY, NEEDS_HTTPS }

/** What an extra header may be. Checked before a header is kept, and so before the HTTP client ever sees it. */
object ExtraHeaderRules {
    const val MAX_HEADERS = 10
    const val MAX_VALUE = 4096

    /** The two headers a Cloudflare Access service token is sent as. */
    const val CLOUDFLARE_ID = "CF-Access-Client-Id"
    const val CLOUDFLARE_SECRET = "CF-Access-Client-Secret"

    /**
     * Names the app or the connection sets itself. `Authorization` is how the app holds its
     * Hermes session, so a proxy that wants it too cannot be served.
     */
    private val RESERVED = setOf(
        "authorization", "cookie", "host", "origin", "content-length", "content-type", "transfer-encoding", "connection",
        "upgrade", "keep-alive", "proxy-connection", "te", "trailer", "expect",
    )
    private val TOKEN = Regex("[A-Za-z0-9!#$%&'*+.^_`|~-]{1,64}")

    /** What is wrong with [header], or null. */
    fun problem(header: ExtraHeader): HeaderProblem? {
        val name = header.name.lowercase()
        return when {
            !TOKEN.matches(header.name) -> HeaderProblem.NAME
            name in RESERVED || name.startsWith("sec-") || name.startsWith("x-hermes-") -> HeaderProblem.RESERVED
            header.value.length > MAX_VALUE -> HeaderProblem.TOO_LONG
            header.value.isEmpty() || header.value.any { it != '\t' && it !in ' '..'~' } -> HeaderProblem.VALUE
            else -> null
        }
    }

    /**
     * What is wrong with sending [headers] to [server], or null. They travel over `https` only:
     * a cleartext request would show them to anyone on the way.
     */
    fun problem(server: ServerAddress?, headers: List<ExtraHeader>): HeaderProblem? = when {
        headers.isEmpty() -> null
        server?.isHttps != true -> HeaderProblem.NEEDS_HTTPS
        headers.size > MAX_HEADERS -> HeaderProblem.TOO_MANY
        else -> headers.firstNotNullOfOrNull(::problem)
    }

    /** [headers] with [added] in the place of any header of the same name. */
    fun with(headers: List<ExtraHeader>, added: ExtraHeader): List<ExtraHeader> =
        headers.filterNot { it.name.equals(added.name, ignoreCase = true) } + added
}

