package me.zerot2.talaria.ops

import java.io.IOException
import kotlinx.coroutines.delay
import kotlinx.serialization.json.*
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.net.BinarySocket
import me.zerot2.talaria.net.SocketFrame
import okhttp3.OkHttpClient

internal class BoardEvents(private val session: Session, private val http: OkHttpClient) {
    /** The first snapshot after each handshake also covers changes made while the socket was down. */
    suspend fun observe(board: String, refresh: suspend () -> Unit) {
        var cursor: Long? = null
        var delayMs = 1_000L
        while (true) {
            try {
                val socket = session.withTicket { server, ticket ->
                    val url = server.url("/api/plugins/kanban/events").addQueryParameter("ticket", ticket).addQueryParameter("board", board)
                    cursor?.let { url.addQueryParameter("since", it.toString()) }
                    BinarySocket.open(http, url.build())
                }
                socket.use {
                    refresh()
                    delayMs = 1_000L
                    for (frame in socket.incoming) {
                        val text = (frame as? SocketFrame.Text)?.value ?: continue
                        val packet = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: continue
                        cursor = (packet["cursor"] as? JsonPrimitive)?.longOrNull ?: cursor
                        if ((packet["events"] as? JsonArray)?.isNotEmpty() == true) refresh()
                    }
                }
            } catch (_: HermesException.SessionExpired) { return }
            catch (_: HermesException) { /* REST remains available between attempts. */ }
            catch (_: IOException) { /* Reconnect with a fresh single-use ticket. */ }
            delay(delayMs)
            delayMs = (delayMs * 2).coerceAtMost(30_000L)
        }
    }
}
