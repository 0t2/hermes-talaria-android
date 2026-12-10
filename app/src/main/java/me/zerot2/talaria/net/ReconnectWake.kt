package me.zerot2.talaria.net

import android.net.ConnectivityManager
import android.net.Network
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Every collector owns its callback. A newly available default network can also be a local one. */
internal fun ConnectivityManager.networkAvailable(): Flow<Unit> = callbackFlow {
    val callback = object : ConnectivityManager.NetworkCallback() {
        private var current = activeNetwork

        override fun onAvailable(network: Network) {
            if (network != current) trySend(Unit)
            current = network
        }

        override fun onLost(network: Network) {
            if (network == current) current = null
        }
    }
    registerDefaultNetworkCallback(callback)
    awaitClose { unregisterNetworkCallback(callback) }
}

/** Lets a restored network or an explicit retry end one back-off wait early. */
internal class ReconnectWake {
    private val available = Channel<Unit>(Channel.CONFLATED)

    fun wake() {
        available.trySend(Unit)
    }

    fun attempting() {
        available.tryReceive()
    }

    suspend fun waitMillis(millis: Long) {
        withTimeoutOrNull(millis) { available.receive() }
    }

    suspend fun <T> observe(network: Flow<Unit>, connect: suspend () -> T): T = coroutineScope {
        val callback = launch { network.collect { wake() } }
        try {
            connect()
        } finally {
            callback.cancel()
        }
    }
}
