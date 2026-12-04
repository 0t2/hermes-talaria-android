package me.zerot2.talaria.display

import java.io.EOFException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import me.zerot2.talaria.gateway.Inbound
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.*
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.gateway.GatewaySocket
import me.zerot2.talaria.net.BinarySocket
import me.zerot2.talaria.net.SocketFrame
import okhttp3.OkHttpClient
import okio.ByteString.Companion.encodeUtf8

/** Each observation owns its RPC connection, display ticket and viewer id for the whole lease. */
internal class BotDisplay(private val session: Session, private val http: OkHttpClient, private val profile: String?) {
    private val scope = buildJsonObject { profile?.let { put("profile", it) } }

    suspend fun observe(ready: (Viewer?) -> Unit, picture: suspend (DesktopFrame) -> Unit) {
        val gateway = session.withTicket { server, ticket -> GatewaySocket.open(http, server, ticket) }
        try {
            val grant = gateway.call("display.observe", scope)
            val id = grant["viewer_id"]?.jsonPrimitive?.contentOrNull ?: throw HermesException.NotHermes()
            val profileKey = grant["profile_key"]?.jsonPrimitive?.contentOrNull
            val ticket = grant["ticket"]?.jsonPrimitive?.contentOrNull ?: throw HermesException.NotHermes()
            val stream = session.authorized { address, _ ->
                BinarySocket.open(http, address.url("/api/display/ws").addQueryParameter("display_ticket", ticket).build())
            }
            stream.use {
                val rfb = Rfb(read = {
                    (stream.incoming.receiveCatching().getOrNull() as? SocketFrame.Bytes)?.value ?: throw EOFException("Display closed")
                }, send = stream::send)
                val viewer = Viewer(gateway, scope, id, rfb)
                try {
                    ready(viewer)
                    coroutineScope {
                        val changes = launch {
                            for (event in gateway.inbound) if (event is Inbound.Event && event.type == "display.lease" &&
                                (profileKey != null && event.payload["profile_key"]?.jsonPrimitive?.content == profileKey)) {
                                viewer.update(event.payload["lease"] as? JsonObject)
                            }
                        }
                        try { rfb.observe(picture) } finally { changes.cancel() }
                    }
                } finally {
                    ready(null)
                    withContext(NonCancellable) { viewer.detach() }
                }
            }
        } finally { gateway.close() }
    }

    internal class Viewer(private val gateway: GatewaySocket, scope: JsonObject, id: String, private val rfb: Rfb) {
        private val params = JsonObject(scope + ("viewer_id" to JsonPrimitive(id)))
        private val hash = id.encodeUtf8().sha256().hex().take(12)
        private val mutex = Mutex()
        private val held = MutableStateFlow(false)
        val holding = held.asStateFlow()
        private var epoch = -1L

        @Synchronized fun update(lease: JsonObject?) {
            val next = lease?.get("epoch")?.jsonPrimitive?.longOrNull ?: return
            if (next < epoch) return
            epoch = next
            held.value = !closed && lease["holder"]?.jsonPrimitive?.content == "human" && lease["viewer_hash"]?.jsonPrimitive?.content == hash
        }
        private var asked = false
        @Volatile private var closed = false

        suspend fun control(acquire: Boolean): Boolean = mutex.withLock {
            if (closed) return@withLock false
            held.value = false
            if (acquire) asked = true
            val answer = if (acquire) gateway.call("display.lease.acquire", JsonObject(params + ("reason" to JsonPrimitive("Talaria"))))
                else gateway.call("display.lease.release", params)
            val lease = answer["lease"] as? JsonObject
            update(lease)
            asked = held.value
            held.value
        }

        suspend fun detach() = mutex.withLock {
            closed = true
            held.value = false
            if (asked) try { gateway.call("display.lease.release", params, timeoutMillis = 3000) } catch (_: Exception) { }
        }

        fun click(x: Int, y: Int) { if (held.value) rfb.click(x, y) }
        fun key(symbol: Int) { if (held.value) rfb.key(symbol) }
    }
}
