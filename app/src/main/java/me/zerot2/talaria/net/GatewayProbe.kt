package me.zerot2.talaria.net

import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.gateway.GatewaySocket
import okhttp3.OkHttpClient

/** What the chat gateway announces in its first frame. */
class GatewayReady(
    /**
     * True when the dashboard is hosted by `hermes gateway` and speaks the "session authority"
     * dialect instead of the stock one (docs/api/02-chat-streaming.md, section 1.7).
     */
    val sessionAuthority: Boolean,
)

/** Checks that the chat WebSocket can be opened: connects, waits for `gateway.ready`, disconnects. */
class GatewayProbe(private val http: OkHttpClient, private val timeoutMillis: Long = 10_000) {

    /**
     * @param ticket a fresh ticket from `POST /api/auth/ws-ticket`
     * @throws HermesException
     */
    suspend fun check(server: ServerAddress, ticket: String): GatewayReady {
        val socket = GatewaySocket.open(http, server, ticket, timeoutMillis)
        socket.close()
        return GatewayReady(socket.hello.sessionAuthority)
    }
}
