package me.zerot2.talaria.net

import java.io.Closeable
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.*
import okio.ByteString

/** Text control frames and binary media share a bounded queue in wire order. */
internal sealed interface SocketFrame {
    data class Text(val value: String) : SocketFrame
    data class Bytes(val value: ByteString) : SocketFrame
}

internal class BinarySocket private constructor() : Closeable {
    private val frames = Channel<SocketFrame>(8)
    private val ready = CompletableDeferred<Unit>()
    private lateinit var socket: WebSocket
    val incoming: ReceiveChannel<SocketFrame> get() = frames
    @Volatile var remoteCloseCode: Int? = null
        private set

    fun send(bytes: ByteString) { if (!socket.send(bytes)) throw IOException("Socket closed") }
    fun send(text: String) { if (!socket.send(text)) throw IOException("Socket closed") }
    override fun close() {
        frames.cancel()
        socket.cancel()
    }

    companion object {
        suspend fun open(http: OkHttpClient, url: HttpUrl): BinarySocket {
            val stream = BinarySocket()
            stream.socket = http.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) { stream.ready.complete(Unit) }
                override fun onMessage(webSocket: WebSocket, text: String) { stream.frames.trySendBlocking(SocketFrame.Text(text)) }
                override fun onMessage(webSocket: WebSocket, bytes: ByteString) { stream.frames.trySendBlocking(SocketFrame.Bytes(bytes)) }
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    stream.remoteCloseCode = code
                    webSocket.close(1000, null)
                    stream.frames.close()
                }
                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    // An OkHttp upgrade failure may contain the ticket URL. Keep it out of UI and logs.
                    val error = IOException("Socket connection failed" + (response?.let { " (HTTP ${it.code})" } ?: ""))
                    stream.ready.completeExceptionally(error)
                    stream.frames.close(error)
                }
            })
            try { withTimeoutOrNull(15_000) { stream.ready.await() } ?: throw IOException("Socket handshake timed out") }
            catch (e: Throwable) { stream.close(); throw e }
            return stream
        }
    }
}
