package me.zerot2.talaria.chat

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.MockResponse
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener

/** A JSON-RPC error for [FakeGateway.handler] to throw. */
/** @param data the error's `data` member as JSON text, or null for none */
class FakeRpcError(val code: Int, message: String, val data: String? = null) : Exception(message)

/** A scripted stand-in for the chat gateway behind `/api/ws`. */
class FakeGateway {
    /** Every frame the client sent, as parsed JSON. */
    val received = CopyOnWriteArrayList<JsonObject>()
    val connections = AtomicInteger()
    var readyPayload = """{"skin":{},"change_events":true,"heartbeat":true,"replay_epoch":"E1"}"""

    /** Answers a call with a result object as JSON text, or throws [FakeRpcError]. */
    @Volatile
    var handler: (method: String, params: JsonObject) -> String = { _, _ -> "{}" }

    /** The connections that are open, oldest first. Events go out on the newest. */
    private val open = CopyOnWriteArrayList<WebSocket>()
    val openConnections get() = open.size
    private val socket: WebSocket? get() = open.lastOrNull()

    fun calls(method: String): List<JsonObject> =
        received.filter { (it["method"] as? JsonPrimitive)?.content == method }.map { it["params"] as JsonObject }

    /** Frames the client sent in answer to server requests (they carry an id and no method). */
    fun answers(): List<JsonObject> = received.filter { "method" !in it }

    /** @param seq the event's number within its session, or null for an unnumbered frame */
    fun event(type: String, sessionId: String, payload: String = "{}", seq: Long? = null, epoch: String? = null) {
        val number = if (seq == null) "" else ""","seq":$seq"""
        val journal = epoch?.let { ""","replay_epoch":"$it"""" }.orEmpty()
        socket!!.send("""{"jsonrpc":"2.0","method":"event","params":{"type":"$type","session_id":"$sessionId","payload":$payload$number$journal}}""")
    }

    fun request(id: String, method: String, params: String) {
        socket!!.send("""{"jsonrpc":"2.0","id":"$id","method":"$method","params":$params}""")
    }

    @Volatile var deferPetGeneration = false
    private var generating: Pair<WebSocket, JsonPrimitive>? = null
    @Volatile var deferOwnedCommands = false
    private val commands = ConcurrentHashMap<String, Pair<WebSocket, JsonPrimitive>>()
    @Volatile var deferUsage = false
    private val usageRequests = LinkedBlockingQueue<(String) -> Unit>()

    /** Hold a long-running usage call while the socket still carries events and later calls. */
    fun awaitUsageRequest(): (String) -> Unit =
        checkNotNull(usageRequests.poll(5, TimeUnit.SECONDS)) { "No session.usage request arrived" }

    fun finishCommand(owner: String) {
        val (viewer, id) = commands.remove(owner)!!
        viewer.send("""{"jsonrpc":"2.0","id":$id,"result":{"output":"done"}}""")
    }

    fun broadcastRequest(id: String, method: String, params: String) {
        open.forEach { it.send("""{"jsonrpc":"2.0","id":"$id","method":"$method","params":$params}""") }
    }

    /** Closes the connection from the server's side. */
    fun drop() {
        val dropped = socket ?: return
        open -= dropped
        dropped.close(1011, "dropped")
    }

    fun upgrade(): MockResponse = MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            open += webSocket
            connections.incrementAndGet()
            webSocket.send("""{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":$readyPayload}}""")
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            val frame = Json.decodeFromString<JsonObject>(text)
            received += frame
            val method = (frame["method"] as? JsonPrimitive)?.content ?: return
            val id = frame["id"]
            if (method == "session.usage" && deferUsage) {
                usageRequests.add { result -> check(webSocket.send("""{"jsonrpc":"2.0","id":$id,"result":$result}""")) }
                return
            }
            val owner = (frame["params"] as? JsonObject)?.string("ask_owner")
            if (method == "pet.generate" && deferPetGeneration) {
                generating = webSocket to id as JsonPrimitive
                event("pet.generate.progress", "", """{"token":"first-token","count":1}""")
                return
            }
            if (method == "slash.exec" && deferOwnedCommands && owner != null) {
                commands[owner] = webSocket to id as JsonPrimitive
                return
            }
            val reply = try {
                """{"jsonrpc":"2.0","id":$id,"result":${handler(method, frame["params"] as? JsonObject ?: JsonObject(emptyMap()))}}"""
            } catch (e: FakeRpcError) {
                val data = if (e.data == null) "" else ""","data":${e.data}"""
                webSocket.send("""{"jsonrpc":"2.0","id":$id,"error":{"code":${e.code},"message":"${e.message}"$data}}""")
                return
            }
            webSocket.send(reply)
            // Acknowledge cancel first. Finishing generate lets the client close this socket.
            if (method == "pet.cancel" && generating?.first === webSocket) {
                webSocket.send("""{"jsonrpc":"2.0","id":${generating!!.second},"result":{"stopped":true}}""")
                generating = null
            }
        }

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            // A short-lived second connection (a branch, a roster read) hands events back to the one before it.
            open -= webSocket
            webSocket.close(code, reason)
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            open -= webSocket
        }
    }).build()
}
