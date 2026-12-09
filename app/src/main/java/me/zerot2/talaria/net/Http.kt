package me.zerot2.talaria.net

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.zerot2.talaria.auth.HermesException
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** JSON settings for everything the dashboard sends: unknown keys are expected and ignored. */
val HermesJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    // A null where the app has a default (a title-less chat, a row from an older server) takes the default.
    coerceInputValues = true
}

/**
 * The app's HTTP client. Redirects are never followed (the sign-in flow reads them itself, and a
 * bearer token must not travel to another host) and there is no cookie jar.
 */
fun newHttpClient(): OkHttpClient = OkHttpClient.Builder()
    .followRedirects(false)
    .followSslRedirects(false)
    .connectTimeout(10, TimeUnit.SECONDS)
    .readTimeout(20, TimeUnit.SECONDS)
    .writeTimeout(20, TimeUnit.SECONDS)
    .build()

/** An HTTP response with its body already read as text. */
class Reply(val status: Int, val headers: Headers, val text: String) {
    /** The body decoded as [T], or null when it is not that. */
    inline fun <reified T> decode(): T? =
        try {
            HermesJson.decodeFromString<T>(text)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

    /** A top-level string field of a JSON object body. */
    fun string(key: String): String? =
        (decode<JsonObject>()?.get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

    /** The `detail` of a FastAPI error body, if the body is one. */
    fun detail(): String? {
        val detail = decode<JsonObject>()?.get("detail") ?: return null
        return if (detail is JsonPrimitive && detail.isString) detail.content else detail.toString()
    }
}

/** Decodes a potentially large body without tying up the caller's thread. */
internal suspend inline fun <reified T> Reply.decodeOnDefault(): T? =
    withContext(Dispatchers.Default) { decode<T>() }

/**
 * What a 401 means. Hermes's own says so in a JSON `detail`: the session is renewed, or over.
 * Any other came from something in front of the dashboard, a proxy that wants a credential of
 * its own, and must not cost the user their Hermes session. One with no body at all (the answer
 * to a `HEAD`, or a proxy that says nothing) cannot be told apart and is taken for Hermes's,
 * marked as such: that only leads to a renewal, and when Hermes renews the session and the same
 * answer comes again, [me.zerot2.talaria.auth.Session.authorized] takes it for the proxy's.
 */
fun Reply.unauthorized(): HermesException = when {
    detail() != null -> HermesException.SessionExpired()
    text.isEmpty() -> HermesException.SessionExpired(unsaid = true)
    else -> HermesException.RefusedByProxy(status)
}

/** Largest response body the JSON API calls will read. */
private const val MAX_BODY_BYTES = 4L * 1024 * 1024

/**
 * Runs [request] and reads the body off the calling thread.
 *
 * @param maxBodyBytes a longer body is cut off, which makes it undecodable
 * @throws IOException when the server cannot be reached or the response cannot be read.
 */
suspend fun OkHttpClient.fetch(request: Request, maxBodyBytes: Long = MAX_BODY_BYTES): Reply = suspendCancellableCoroutine { continuation ->
    val call = newCall(request)
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            val reply = try {
                response.use { Reply(it.code, it.headers, it.peekBody(maxBodyBytes).string()) }
            } catch (e: IOException) {
                continuation.resumeWithException(e)
                return
            }
            continuation.resume(reply)
        }
    })
}

/**
 * Runs [request] and hands the response, body unread, to [use] on a background thread. For
 * bodies too large to hold as text: [use] reads the stream. Cancelling the caller cancels the
 * request, which makes a read under way fail.
 *
 * @throws IOException when the server cannot be reached, or [use] throws it
 */
suspend fun <T> OkHttpClient.stream(request: Request, use: (Response) -> T): T = suspendCancellableCoroutine { continuation ->
    val call = newCall(request)
    continuation.invokeOnCancellation { call.cancel() }
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            val result = try {
                response.use(use)
            } catch (e: IOException) {
                continuation.resumeWithException(e)
                return
            }
            continuation.resume(result)
        }
    })
}

