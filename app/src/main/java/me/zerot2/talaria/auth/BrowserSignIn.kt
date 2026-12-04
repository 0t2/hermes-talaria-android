package me.zerot2.talaria.auth

import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import me.zerot2.talaria.net.ServerAddress
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.buffer
import okio.source

/** The user closed the sign-in page, or the identity provider refused; [reason] is the provider's word for it. */
class BrowserSignInRefused(val reason: String) : Exception("Sign-in was refused: $reason")

/** The device has no app that can open a web page. */
class NoBrowserApp : Exception("No browser on this device")

/** Nobody completed the sign-in in the browser in time. */
class BrowserSignInTimedOut : Exception("Sign-in in the browser was not completed in time")

/**
 * A sign-in the user completes in a browser, for dashboards that sign in through an identity
 * provider (docs/api/01-auth-connection.md, `/auth/native/authorize` with an OAuth provider).
 *
 * The browser is sent to the dashboard, which sends it on to the provider and, after the user has
 * signed in, back to [redirectUri]: a one-off listener on this device, which is how the result
 * reaches the app. The listener only ever accepts connections from this device itself.
 *
 * Create with [open]; always [close].
 */
class BrowserSignIn private constructor(
    val server: ServerAddress,
    val verifier: String,
    private val state: String,
    private val listener: ServerSocket,
    /** The page to show the user. */
    val url: String,
) : AutoCloseable {
    val redirectUri: String get() = "http://127.0.0.1:${listener.localPort}$CALLBACK_PATH"

    /**
     * Waits for the browser to come back, and answers it with a page saying so.
     *
     * @return the authorization code to redeem
     * @throws BrowserSignInRefused
     * @throws BrowserSignInTimedOut
     */
    suspend fun awaitCode(timeoutMillis: Long = 10 * 60 * 1000L): String = withContext(Dispatchers.IO) {
        val deadline = System.currentTimeMillis() + timeoutMillis
        var code: String? = null
        while (code == null) {
            // A blocked accept() cannot be cancelled, so it waits in short turns.
            ensureActive()
            if (System.currentTimeMillis() >= deadline) throw BrowserSignInTimedOut()
            listener.soTimeout = ACCEPT_TURN_MILLIS
            val socket = try {
                listener.accept()
            } catch (_: SocketTimeoutException) {
                continue
            } catch (_: SocketException) {
                throw BrowserSignInTimedOut() // the listener was closed under us
            }
            code = socket.use(::answer)?.getOrThrow()
        }
        code
    }

    /** Reads one request. Null for anything that is not the sign-in coming back (a favicon, a probe). */
    private fun answer(socket: Socket): Result<String>? {
        val requestLine = try {
            val input = socket.source().buffer()
            input.timeout().deadline(5, TimeUnit.SECONDS)
            input.readUtf8LineStrict(limit = 8192)
        } catch (_: IOException) {
            null
        }
        val target = requestLine?.split(' ')?.getOrNull(1)
        val url = target?.let { "http://127.0.0.1$it".toHttpUrlOrNull() }
        if (url == null || url.encodedPath != CALLBACK_PATH) {
            respond(socket, 404, "Not found")
            return null
        }
        val error = url.queryParameter("error")
        val code = url.queryParameter("code")
        return when {
            // Something else on this device guessing the port cannot know the state.
            url.queryParameter("state") != state -> {
                respond(socket, 400, "This sign-in does not belong to the one Talaria started.")
                null
            }
            error != null -> {
                respond(socket, 200, "Sign-in was not completed. You can close this page and return to Talaria.")
                Result.failure(BrowserSignInRefused(error))
            }
            code.isNullOrEmpty() -> {
                respond(socket, 400, "The sign-in came back without a code.")
                null
            }
            else -> {
                respond(socket, 200, "Signed in. You can close this page and return to Talaria.")
                Result.success(code)
            }
        }
    }

    private fun respond(socket: Socket, status: Int, message: String) {
        val body = """<!doctype html><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">""" +
            """<title>Talaria</title><body style="font-family:sans-serif;margin:2em"><p>$message</p>"""
        val bytes = body.toByteArray()
        try {
            socket.getOutputStream().apply {
                write("HTTP/1.1 $status OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n".toByteArray())
                write(bytes)
                flush()
            }
        } catch (_: IOException) {
            // The browser went away; the code, if any, was read already.
        }
    }

    override fun close() {
        try {
            listener.close()
        } catch (_: IOException) {
        }
    }

    companion object {
        private const val CALLBACK_PATH = "/callback"
        private const val ACCEPT_TURN_MILLIS = 500

        /**
         * Starts listening and builds the page address.
         *
         * @param provider the dashboard's name for the identity provider to use
         */
        fun open(server: ServerAddress, provider: String): BrowserSignIn {
            // Port 0: any free port. Bound to the loopback address: unreachable from other devices.
            val listener = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
            val verifier = Pkce.newVerifier()
            val state = Pkce.newState()
            val url = server.url("/auth/native/authorize")
                .addQueryParameter("code_challenge", Pkce.challenge(verifier))
                .addQueryParameter("code_challenge_method", "S256")
                .addQueryParameter("redirect_uri", "http://127.0.0.1:${listener.localPort}$CALLBACK_PATH")
                .addQueryParameter("state", state)
                .addQueryParameter("provider", provider)
                .build()
            return BrowserSignIn(server, verifier, state, listener, url.toString())
        }
    }
}
