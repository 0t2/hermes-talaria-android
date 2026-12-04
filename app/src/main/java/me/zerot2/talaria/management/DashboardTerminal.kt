package me.zerot2.talaria.management

import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.net.BinarySocket
import okhttp3.OkHttpClient

internal class DashboardTerminal(private val session: Session, private val http: OkHttpClient, private val profile: String?) {
    suspend fun console(): BinarySocket = open("/api/console")
    suspend fun tui(): BinarySocket = open("/api/pty")

    private suspend fun open(path: String) = session.withTicket { server, ticket ->
        val address = server.url(path).addQueryParameter("ticket", ticket)
        if (profile != null) address.addQueryParameter("profile", profile)
        BinarySocket.open(http, address.build())
    }
}
