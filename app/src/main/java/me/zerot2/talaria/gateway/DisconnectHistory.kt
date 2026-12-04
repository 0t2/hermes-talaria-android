package me.zerot2.talaria.gateway

import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import me.zerot2.talaria.auth.HermesException

internal class SocketClosed(val status: Int) : IOException("WebSocket $status")

internal data class Disconnect(val atMillis: Long, val uptimeSeconds: Long, val reason: String)
internal data class Disconnects(val total: Int = 0, val recent: List<Disconnect> = emptyList())

/** Account-local diagnostics. Only protocol codes and error categories are retained. */
internal class DisconnectHistory {
    private val entries = MutableStateFlow(Disconnects())
    val state = entries.asStateFlow()

    fun record(error: Throwable, uptimeNanos: Long, atMillis: Long = System.currentTimeMillis()) {
        val reason = when (val cause = error.cause ?: error) {
            is SocketClosed -> "WebSocket ${cause.status}"
            is SocketTimeoutException -> "Timeout"
            is SSLException -> "TLS"
            is UnknownHostException -> "DNS"
            is HermesException.Server -> "HTTP ${cause.status}"
            is RpcException -> "RPC ${cause.code}"
            else -> "I/O"
        }
        val drop = Disconnect(atMillis, uptimeNanos.coerceAtLeast(0) / 1_000_000_000L, reason)
        entries.update { Disconnects(it.total + 1, (listOf(drop) + it.recent).take(10)) }
    }
}
