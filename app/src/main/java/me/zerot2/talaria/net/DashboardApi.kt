package me.zerot2.talaria.net

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.auth.SessionState
import okhttp3.CacheControl
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink

internal class EnvironmentAccessClosed : IOException("Environment editor access is closed")

/** A transfer exceeded its client-side byte limit. */
internal class TransferSizeExceeded : IOException("File exceeds transfer limit")

/**
 * Authenticated JSON requests to the signed-in dashboard. Every REST feature goes through here,
 * so each gets the session's token renewal for free.
 */
class DashboardApi(private val http: OkHttpClient, private val session: Session) {
    /**
     * Routes this dashboard answered as not being there at all: a Hermes older than the route.
     * Kept for as long as this sign-in, so that a feature that falls back does not ask again
     * each time; a new sign-in starts empty, and with it a Hermes that was updated meanwhile.
     */
    val absentRoutes: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /**
     * The last answer to each request made with [getRevalidating], by route and whole query, with
     * the `ETag` it came with. Held in memory only, for this sign-in: a new sign-in makes a new
     * [DashboardApi], and the end of this one empties it.
     */
    private val validated = ConcurrentHashMap<String, Validated>()

    private class Validated(val tag: String, val value: Any)

    /** For the few routes that answer only when a long job has finished. */
    private val patientHttp by lazy { http.newBuilder().readTimeout(15, TimeUnit.MINUTES).build() }

    private val privateHttp by lazy {
        http.newBuilder().cache(null).retryOnConnectionFailure(false).followRedirects(false).followSslRedirects(false).build()
    }

    /** Uses only the opted-in HTTPS session, including on the second attempt after token renewal. */
    internal suspend fun environmentRequest(owner: SessionState.SignedIn, method: String, route: String,
        profile: String?, body: JsonObject? = null,
    ): Reply {
        if (!session.allowsEnvironmentEditor(owner)) throw EnvironmentAccessClosed()
        return send(method, route, arrayOf("profile" to profile), body, environmentOwner = owner)
    }


    /**
     * `GET route?query`. Returns the reply for any status the caller may want to read;
     * a 401 is handled here (renew, retry, or end the session).
     *
     * @param query pairs with a null value are left out
     * @throws HermesException
     */
    suspend fun get(route: String, vararg query: Pair<String, String?>): Reply = send("GET", route, query, body = null)

    /**
     * [get] for a route that tags its answers with an `ETag` and answers `304 Not Modified`, with
     * no body, when asked with the tag of what it would send. The last answer [read] made of each
     * request (route and every query value together) is kept with its tag; asking again sends the
     * tag, and a 304 hands back what [read] made last time without reading anything. An answer
     * without a tag (a Hermes older than the tags) is read each time, as by [get].
     *
     * The app's HTTP client has no cache on purpose; this is the one place answers are reused.
     *
     * @param read makes the value of any answer but a 304; it may throw for a status it does not take
     * @throws HermesException
     */
    internal suspend fun <T : Any> getRevalidating(route: String, vararg query: Pair<String, String?>, read: suspend (Reply) -> T): T {
        val key = route + "?" + query.filter { it.second != null }.joinToString("&") { "${it.first}=${it.second}" }
        val kept = validated[key]
        val reply = try {
            send("GET", route, query, body = null, headers = kept?.let { listOf("If-None-Match" to it.tag) }.orEmpty())
        } catch (e: HermesException.SessionExpired) {
            validated.clear()
            throw e
        }
        if (reply.status == 304 && kept != null) {
            @Suppress("UNCHECKED_CAST")
            return kept.value as T
        }
        val value = read(reply)
        val tag = reply.headers["ETag"]?.takeIf { it.isNotBlank() }
        if (reply.status == 200 && tag != null) validated[key] = Validated(tag, value) else validated.remove(key)
        return value
    }

    /** [get] with a smaller body budget for callers that can fall back when the JSON is too large. */
    internal suspend fun getBounded(route: String, maxBodyBytes: Long, vararg query: Pair<String, String?>): Reply =
        send("GET", route, query, body = null, maxBodyBytes = maxBodyBytes)

    /** [get] for a route that answers with a whole file inside its JSON (up to 16 MiB before encoding). */
    suspend fun getLarge(route: String, vararg query: Pair<String, String?>, ifNoneMatch: String? = null): Reply =
        send("GET", route, query, body = null, maxBodyBytes = 24L * 1024 * 1024,
            headers = ifNoneMatch?.let { listOf("If-None-Match" to it) }.orEmpty())

    /** [get] for a route that may take minutes to answer: a search of the skills hub, a scan, a long poll. */
    suspend fun getSlow(route: String, vararg query: Pair<String, String?>): Reply =
        send("GET", route, query, body = null, patient = true)

    /** `POST route?query` with a JSON [body]. Same rules as [get]. */
    suspend fun post(route: String, body: JsonObject, vararg query: Pair<String, String?>): Reply =
        send("POST", route, query, body)

    /** [post] for a route that answers only when a long-running job is done: waits up to 15 minutes. */
    suspend fun postSlow(route: String, body: JsonObject, vararg query: Pair<String, String?>): Reply =
        send("POST", route, query, body, patient = true)

    /** Encoded speech can exceed the limit for ordinary JSON reports. */
    internal suspend fun postAudio(route: String, body: JsonObject, profile: String?): Reply =
        send("POST", route, arrayOf("profile" to profile), body, patient = true, maxBodyBytes = 32L * 1024 * 1024)

    /** `PUT route?query` with a JSON [body]. Same rules as [get]. */
    suspend fun put(route: String, body: JsonObject, vararg query: Pair<String, String?>): Reply =
        send("PUT", route, query, body)

    /** `PATCH route` with a JSON [body]. Same rules as [get]. */
    suspend fun patch(route: String, body: JsonObject, vararg query: Pair<String, String?>): Reply = send("PATCH", route, query, body)

    /** `DELETE route?query`. Same rules as [get]. */
    suspend fun delete(route: String, vararg query: Pair<String, String?>): Reply = send("DELETE", route, query, body = null)

    /** `DELETE route` with a JSON [body], for the routes that take what to delete that way. Same rules as [get]. */
    suspend fun deleteWith(route: String, body: JsonObject, vararg query: Pair<String, String?>): Reply = send("DELETE", route, query, body)

    /** `HEAD route?query`: the status and headers [get] would answer with, and no body. Same rules as [get]. */
    suspend fun head(route: String, vararg query: Pair<String, String?>): Reply = send("HEAD", route, query, body = null)

    /**
     * `POST route` as a multipart form: the text [fields], then one file read from [open] as it
     * is sent, never held in memory whole. [open] is called again if the request has to be
     * repeated with a renewed token.
     *
     * @param length the file's size in bytes when known, else -1
     * @param onProgress called with the bytes sent so far, on a background thread
     * @throws HermesException
     */
    suspend fun upload(
        route: String,
        fields: List<Pair<String, String>>,
        fileName: String,
        mime: String,
        length: Long,
        open: () -> InputStream,
        query: List<Pair<String, String?>> = emptyList(),
        maxBytes: Long = Long.MAX_VALUE,
        onProgress: (sent: Long) -> Unit = {},
    ): Reply = session.authorized { server, token ->
        if (length > maxBytes) throw TransferSizeExceeded()
        val file = object : RequestBody() {
            override fun contentType() = mime.toMediaTypeOrNull()
            override fun contentLength() = length
            override fun writeTo(sink: BufferedSink) {
                // This runs on an OkHttp thread, where anything but an IOException would crash the
                // app: a picked file whose permission was revoked throws SecurityException.
                val stream = try {
                    open()
                } catch (e: IOException) {
                    throw e
                } catch (e: RuntimeException) {
                    throw IOException(e)
                }
                stream.use { input ->
                    val buffer = ByteArray(64 * 1024)
                    var sent = 0L
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (count > maxBytes - sent) throw TransferSizeExceeded()
                        sink.write(buffer, 0, count)
                        sent += count
                        onProgress(sent)
                    }
                }
            }
        }
        val form = MultipartBody.Builder().setType(MultipartBody.FORM)
        for ((name, value) in fields) form.addFormDataPart(name, value)
        form.addFormDataPart("file", fileName, file)
        val url = server.url(route)
        for ((key, value) in query) if (value != null) url.addQueryParameter(key, value)
        val request = Request.Builder().url(url.build()).header("Authorization", "Bearer $token").post(form.build()).build()
        val reply = try {
            patientHttp.fetch(request)
        } catch (e: TransferSizeExceeded) {
            throw e
        } catch (e: IOException) {
            throw HermesException.Unreachable(e)
        }
        if (reply.status == 401) throw reply.unauthorized()
        reply
    }

    /**
     * `GET route?query`, with the body written to [target] as it arrives. A 200 replaces what
     * [target] held; a 206 (asked for with [from]) is added to it. Any other status leaves
     * [target] alone, and the reply carries the server's message.
     *
     * @param from how many bytes of the file [target] already holds, to ask only for the rest
     * @param validator the `ETag` those bytes came with: the server then sends the rest only
     *   if the file is still the same one, and the whole file otherwise
     * @param onProgress called with the bytes [target] holds and the file's whole size when known
     * @return the status and headers; `text` is empty unless the status is an error
     * @throws HermesException
     */
    suspend fun download(
        route: String,
        query: List<Pair<String, String?>>,
        target: File,
        from: Long = 0,
        validator: String? = null,
        maxBytes: Long = Long.MAX_VALUE,
        onProgress: (have: Long, total: Long?) -> Unit = { _, _ -> },
    ): Reply = session.authorized { server, token ->
        val url = server.url(route)
        for ((name, value) in query) if (value != null) url.addQueryParameter(name, value)
        val request = Request.Builder().url(url.build()).header("Authorization", "Bearer $token")
        if (from > 0 && validator != null) request.header("Range", "bytes=$from-").header("If-Range", validator)
        val reply = try {
            patientHttp.stream(request.build()) { response ->
                if (response.code != 200 && response.code != 206) {
                    return@stream Reply(response.code, response.headers, response.peekBody(64 * 1024).string())
                }
                val resumed = response.code == 206
                var have = if (resumed) from else 0L
                val total = response.body.contentLength().takeIf { it >= 0 }?.let { it + have }
                FileOutputStream(target, resumed).use { output ->
                    val input = response.body.byteStream()
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (count > maxBytes - have) throw TransferSizeExceeded()
                        output.write(buffer, 0, count)
                        have += count
                        onProgress(have, total)
                    }
                }
                Reply(response.code, response.headers, "")
            }
        } catch (e: TransferSizeExceeded) {
            throw e
        } catch (e: IOException) {
            throw HermesException.Unreachable(e)
        }
        if (reply.status == 401) throw reply.unauthorized()
        reply
    }

    /** The full address of a signed-in route, for a player that fetches it by itself through [streaming]. */
    suspend fun address(route: String, vararg query: Pair<String, String?>): HttpUrl = session.authorized { server, _ ->
        val url = server.url(route)
        for ((name, value) in query) if (value != null) url.addQueryParameter(name, value)
        url.build()
    }

    /**
     * A client for a media player, which makes its own requests and many of them. Each request
     * to the dashboard gets the session's token as it is at that moment, renewed when due; a
     * request to anywhere else gets none.
     */
    val streaming: OkHttpClient by lazy {
        http.newBuilder().readTimeout(60, TimeUnit.SECONDS).addInterceptor { chain ->
            val asked = chain.request()
            val token = runBlocking {
                try {
                    session.authorized { server, token -> token.takeIf { server.sameOrigin(asked.url) } }
                } catch (_: HermesException) {
                    null
                }
            }
            chain.proceed(if (token == null) asked else asked.newBuilder().header("Authorization", "Bearer $token").build())
        }.build()
    }

    private suspend fun send(
        method: String,
        route: String,
        query: Array<out Pair<String, String?>>,
        body: JsonObject?,
        maxBodyBytes: Long = 4L * 1024 * 1024,
        patient: Boolean = false,
        environmentOwner: SessionState.SignedIn? = null,
        headers: List<Pair<String, String>> = emptyList(),
    ): Reply =
        session.authorized { server, token ->
            if (environmentOwner != null &&
                (server != environmentOwner.server || !session.allowsEnvironmentEditor(environmentOwner))) throw EnvironmentAccessClosed()
            val url = server.url(route)
            for ((name, value) in query) if (value != null) url.addQueryParameter(name, value)
            val request = Request.Builder()
                .url(url.build())
                .header("Authorization", "Bearer $token")
                .apply { for ((name, value) in headers) header(name, value) }
                .method(method, body?.toString()?.toRequestBody(JSON))
                .apply { if (environmentOwner != null) cacheControl(PRIVATE_REQUEST) }
                .build()
            val client = when {
                environmentOwner != null -> privateHttp
                patient -> patientHttp
                else -> http
            }
            val reply = try {
                client.fetch(request, maxBodyBytes)
            } catch (e: IOException) {
                throw HermesException.Unreachable(e)
            }
            if (reply.status == 401) throw reply.unauthorized()
            reply
        }

    private companion object {
        val JSON = "application/json".toMediaType()
        val PRIVATE_REQUEST = CacheControl.Builder().noCache().noStore().build()
    }
}

/** [value] percent-encoded for use as one path segment of a route, so an id can never add segments or a query. */
fun pathSegment(value: String): String =
    HttpUrl.Builder().scheme("http").host("localhost").addPathSegment(value).build().encodedPathSegments.last()

/**
 * An answer that says the route is not there at all, rather than the route's own refusal: the
 * server is a Hermes older than the route. Hermes answers an unknown `/api/...` path with 404
 * `No such API endpoint`; a method its web pages do not take, on a path only they match, with 405;
 * without those pages, or from a proxy, 404 `Not Found` or a 404 with no JSON. A route's own 404s
 * name what is missing (`Path not found`, `Server 'x' not found`).
 */
fun Reply.isAbsentRoute(): Boolean {
    val detail = detail()
    return status == 405 || (status == 404 && (detail == null || detail == "Not Found" || detail.startsWith("No such API endpoint")))
}

/** The error for a reply the caller did not expect. */
fun Reply.failure(): HermesException {
    val detail = detail()
    return when {
        status == 503 && detail?.startsWith("Auth provider") == true -> HermesException.ProviderUnavailable(detail)
        // Without a JSON `detail` the answer came from something other than Hermes (a proxy, a captive portal).
        detail == null && status == 403 -> HermesException.RefusedByProxy(status)
        detail == null && status !in 500..599 -> HermesException.NotHermes()
        else -> HermesException.Server(status, detail)
    }
}
