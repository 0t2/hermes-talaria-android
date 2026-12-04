package me.zerot2.talaria.management

import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import me.zerot2.talaria.net.HermesJson
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.net.BinarySocket
import me.zerot2.talaria.net.SocketFrame
import okhttp3.OkHttpClient

/** Terminal tickets belong to the authenticated Hermes Webapp listener and to this socket kind. */
internal class HostTerminal(private val session: Session, private val http: OkHttpClient, private val profile: String?) {
    suspend fun open(attach: String?, cols: Int, rows: Int): BinarySocket = dial(attach) {
        addQueryParameter("cols", cols.toString())
        addQueryParameter("rows", rows.toString())
    }

    suspend fun end(id: String): Boolean =
        withTimeoutOrNull(5_000) {
            dial(id) { addQueryParameter("action", "close") }.use { socket ->
                for (frame in socket.incoming) {
                    val receipt = details(frame)
                    if (receipt?.closed == true && receipt.terminalId == id) return@withTimeoutOrNull true
                }
            }
            false
        } == true

    private suspend fun dial(id: String?, query: okhttp3.HttpUrl.Builder.() -> Unit) =
        session.withHostTerminalTicket { server, ticket ->
            val address = server.url("/api/host-terminal").addQueryParameter("ticket", ticket)
            if (profile != null) address.addQueryParameter("profile", profile)
            if (id != null) address.addQueryParameter("attach", id)
            BinarySocket.open(http, address.apply(query).build())
        }

    @Serializable
    data class Details(val terminalId: String? = null, val cwd: String = "", val closed: Boolean = false)

    companion object {
        const val SHELL_EXPIRED = 4410
        private const val META = "\u0000HERMES_TERMINAL_META:"
        private val id = Regex("[A-Za-z0-9_-]{43}")

        fun isMetadata(text: String): Boolean = text.startsWith(META)

        fun details(frame: SocketFrame): Details? {
            val text = (frame as? SocketFrame.Text)?.value?.takeIf(::isMetadata) ?: return null
            val parsed = runCatching { HermesJson.decodeFromString<Details>(text.removePrefix(META)) }.getOrNull()
            return parsed?.takeIf { it.terminalId?.matches(id) == true }
        }
    }
}
