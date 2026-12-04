package me.zerot2.talaria.management

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.zerot2.talaria.auth.FakeDashboard
import me.zerot2.talaria.auth.SignedInFixture
import me.zerot2.talaria.net.SocketFrame
import me.zerot2.talaria.net.newHttpClient
import mockwebserver3.MockResponse
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.Assert.*
import org.junit.Test

class HostTerminalTest {
    @Test fun terminalUsesItsOwnTicketAndClosesTheSameProfileShell() = runBlocking {
        val owner = SignedInFixture()
        owner.dashboard.use { dashboard ->
            val id = "x".repeat(43)
            val issued = AtomicInteger()
            dashboard.routes["/api/webapp/socket-ticket"] = { request ->
                assertEquals("POST", request.method)
                assertEquals("host-terminal", request.url.queryParameter("socket"))
                FakeDashboard.json(200, """{"ticket":"ticket-terminal-${issued.incrementAndGet()}"}""")
            }
            dashboard.sockets["/api/host-terminal"] = { url ->
                assertEquals("research", url.queryParameter("profile"))
                val closing = url.queryParameter("action") == "close"
                assertEquals(if (closing) id else null, url.queryParameter("attach"))
                assertEquals(if (closing) "ticket-terminal-2" else "ticket-terminal-1", url.queryParameter("ticket"))
                if (!closing) assertEquals("90", url.queryParameter("cols"))
                MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        webSocket.send("\u0000HERMES_TERMINAL_META:" + """{"terminalId":"$id","cwd":"/work","closed":$closing}""")
                        if (closing) webSocket.close(1000, null)
                    }
                }).build()
            }
            val service = HostTerminal(owner.session, newHttpClient(), "research")
            service.open(null, 90, 25).use { socket ->
                val frame = withTimeout(3000) { socket.incoming.receive() }
                assertEquals(id, HostTerminal.details(frame)?.terminalId)
                assertNull(HostTerminal.details(SocketFrame.Text("ordinary output")))
                assertTrue(service.end(id))
            }
            assertEquals(0, dashboard.count("/api/auth/ws-ticket"))
            assertEquals(2, issued.get())
        }
    }
}
