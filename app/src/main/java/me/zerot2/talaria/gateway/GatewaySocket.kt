package me.zerot2.talaria.gateway

import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.net.HermesJson
import me.zerot2.talaria.net.ServerAddress
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/** The gateway answered a call with a JSON-RPC error. Codes: docs/api/02-chat-streaming.md, section 1.5. */
class RpcException(val code: Int, message: String, val data: JsonElement?) : Exception(message)

/** A frame the server sent on its own initiative. */
sealed interface Inbound {
    /**
     * [sessionId] is the runtime session id, or empty for a broadcast. [seq] numbers the events
     * of one runtime session, starting at 1; null for frames that are not numbered.
     */
    data class Event(val type: String, val sessionId: String, val payload: JsonObject, val seq: Long? = null, val generation: Long? = null, val replayEpoch: String? = null) : Inbound

    /** The server asks the client something and waits. Answer with [GatewaySocket.respond] or [GatewaySocket.decline]. */
    data class Request(val id: JsonPrimitive, val method: String, val params: JsonObject) : Inbound
}

/** What the gateway announces in its first frame, `gateway.ready`. */
class GatewayHello(
    /**
     * True when the dashboard is hosted by `hermes gateway` and speaks the "session authority"
     * dialect.
     */
    val sessionAuthority: Boolean,
    /** Identifies this server process; a different value after a reconnect means it restarted. */
    val replayEpoch: String,
    /** The server broadcasts `sessions.changed` and the like, so a list can wait for them instead of polling. */
    val changeEvents: Boolean = false,
)

/**
 * One connection to the chat gateway, `/api/ws`: JSON-RPC 2.0, one object per text frame.
 * Protocol reference: docs/api/02-chat-streaming.md, section 1.
 */
class GatewaySocket private constructor() {
    lateinit var hello: GatewayHello
        private set

    private lateinit var socket: WebSocket
    private val nextId = AtomicLong(1)
    private val calls = ConcurrentHashMap<Long, CompletableDeferred<JsonObject>>()
    private val frames = Channel<Inbound>(Channel.UNLIMITED)
    private val ready = CompletableDeferred<GatewayHello>()

    @Volatile
    private var closedBy: HermesException? = null

    /**
     * Events and server requests in the order they arrived. Reading fails with the
     * [HermesException] that ended the connection.
     */
    val inbound: ReceiveChannel<Inbound> get() = frames

    /**
     * Calls [method] and waits for its reply. Replies can arrive out of order; this matches by id.
     *
     * @param onSent told once the call is on its way: a failure after that says nothing about whether the server took it
     * @throws RpcException when the server answers with an error
     * @throws HermesException.Unreachable when the connection is gone or no reply came in time
     */
    suspend fun call(method: String, params: JsonObject = EMPTY, timeoutMillis: Long = 30_000, onSent: () -> Unit = {}): JsonObject {
        val id = nextId.getAndIncrement()
        val reply = CompletableDeferred<JsonObject>()
        calls[id] = reply
        try {
            closedBy?.let { throw it }
            val frame = buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", id)
                put("method", method)
                put("params", params)
            }
            if (!socket.send(frame.toString())) throw closedBy ?: gone("The chat connection is closed")
            onSent()
            return withTimeoutOrNull(timeoutMillis) { reply.await() }
                ?: throw gone("No reply to $method in time")
        } finally {
            calls.remove(id)
        }
    }

    /** Answers a server request. No reply comes back. */
    fun respond(id: JsonPrimitive, result: JsonObject): Boolean {
        return socket.send(buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("result", result)
        }.toString())
    }

    /** Refuses a server request, so the waiting tool fails at once instead of timing out. */
    fun decline(id: JsonPrimitive, code: Int, message: String) {
        socket.send(buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("error", buildJsonObject {
                put("code", code)
                put("message", message)
            })
        }.toString())
    }

    fun close() {
        finish(gone("The chat connection was closed"))
        socket.close(1000, null)
    }

    private fun finish(cause: HermesException) {
        if (closedBy == null) closedBy = cause
        val reason = closedBy!!
        ready.completeExceptionally(reason)
        frames.close(reason)
        calls.values.forEach { it.completeExceptionally(reason) }
    }

    private fun onText(text: String) {
        val frame = try {
            HermesJson.decodeFromString<JsonObject>(text)
        } catch (_: SerializationException) {
            return
        }
        val id = frame["id"] as? JsonPrimitive
        val method = (frame["method"] as? JsonPrimitive)?.content
        when {
            method == "event" -> {
                val params = frame["params"] as? JsonObject ?: return
                val type = (params["type"] as? JsonPrimitive)?.content ?: return
                val payload = params["payload"] as? JsonObject ?: EMPTY
                if (type == "gateway.ready" && !ready.isCompleted) {
                    ready.complete(
                        GatewayHello(
                            sessionAuthority = (payload["session_authority"] as? JsonPrimitive)?.booleanOrNull == true,
                            replayEpoch = (payload["replay_epoch"] as? JsonPrimitive)?.content.orEmpty(),
                            changeEvents = (payload["change_events"] as? JsonPrimitive)?.booleanOrNull == true,
                        ),
                    )
                    return
                }
                frames.trySend(
                    Inbound.Event(
                        type = type,
                        sessionId = (params["session_id"] as? JsonPrimitive)?.content.orEmpty(),
                        payload = payload,
                        seq = (params["seq"] as? JsonPrimitive)?.longOrNull,
                        generation = (params["execution_generation"] as? JsonPrimitive)?.longOrNull,
                        replayEpoch = (params["replay_epoch"] as? JsonPrimitive)?.contentOrNull,
                    ),
                )
            }
            method != null && id != null && id !is JsonNull ->
                frames.trySend(Inbound.Request(id, method, frame["params"] as? JsonObject ?: EMPTY))
            method == null && id != null -> {
                val reply = calls[id.content.toLongOrNull() ?: return] ?: return
                val error = frame["error"] as? JsonObject
                if (error != null) {
                    reply.completeExceptionally(
                        RpcException(
                            code = (error["code"] as? JsonPrimitive)?.intOrNull ?: 0,
                            message = (error["message"] as? JsonPrimitive)?.content.orEmpty(),
                            data = error["data"],
                        ),
                    )
                } else {
                    reply.complete(frame["result"] as? JsonObject ?: EMPTY)
                }
            }
        }
    }

    companion object {
        private val EMPTY = JsonObject(emptyMap())

        private fun gone(message: String) = HermesException.Unreachable(IOException(message))

        /**
         * Opens the socket and waits for `gateway.ready`.
         *
         * @param http a client with a ping interval, so a dead connection is noticed
         * @param ticket a fresh ticket from `POST /api/auth/ws-ticket`; each opens one socket
         * @throws HermesException `Server(403)` when the server refuses the upgrade (a used or
         * expired ticket, or a host it does not accept)
         */
        suspend fun open(
            http: OkHttpClient,
            server: ServerAddress,
            ticket: String,
            timeoutMillis: Long = 15_000,
            onOpened: () -> Unit = {},
        ): GatewaySocket {
            val gateway = GatewaySocket()
            val request = Request.Builder()
                .url(server.url("/api/ws").addQueryParameter("ticket", ticket).build())
                .build()
            gateway.socket = http.newWebSocket(request, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) = onOpened()
                override fun onMessage(webSocket: WebSocket, text: String) = gateway.onText(text)

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(1000, null)
                    gateway.finish(HermesException.Unreachable(SocketClosed(code)))
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    // The server refuses a bad ticket or host by failing the upgrade with an HTTP status.
                    gateway.finish(
                        if (response != null) HermesException.Server(response.code, null) else HermesException.Unreachable(t),
                    )
                }
            })
            try {
                gateway.hello = withTimeoutOrNull(timeoutMillis) { gateway.ready.await() }
                    ?: throw gone("The chat gateway did not answer in time")
            } catch (e: Throwable) {
                gateway.socket.cancel()
                throw e
            }
            return gateway
        }
    }
}
