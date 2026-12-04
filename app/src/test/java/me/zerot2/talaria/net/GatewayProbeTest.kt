package me.zerot2.talaria.net

import kotlinx.coroutines.runBlocking
import me.zerot2.talaria.auth.HermesException
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class GatewayProbeTest {
    private val server = MockWebServer().apply { start() }
    private val probe = GatewayProbe(newHttpClient(), timeoutMillis = 500)
    private val address get() = ServerAddress.parse(server.url("/").toString())

    @After
    fun tearDown() = server.close()

    private fun gatewaySending(vararg frames: String) {
        server.enqueue(
            MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    frames.forEach(webSocket::send)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    webSocket.close(code, reason)
                }
            }).build(),
        )
    }

    @Test
    fun opensTheChatSocketWithTheTicketAndReadsGatewayReady() = runBlocking {
        gatewaySending(
            """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"skin":{},"heartbeat":true}}}""",
        )
        val ready = probe.check(address, "the ticket")

        assertFalse(ready.sessionAuthority)
        assertEquals("/api/ws?ticket=the%20ticket", server.takeRequest().target)
    }

    @Test
    fun reportsAGatewayHostedDashboard() = runBlocking {
        gatewaySending(
            """{"jsonrpc":"2.0","method":"event","params":{"type":"something.else","payload":{}}}""",
            "not json",
            """{"jsonrpc":"2.0","method":"event","params":{"type":"gateway.ready","payload":{"session_authority":true}}}""",
        )
        assertTrue(probe.check(address, "t").sessionAuthority)
    }

    @Test
    fun aRefusedUpgradeReportsTheHttpStatus() = runBlocking {
        server.enqueue(MockResponse.Builder().code(403).build())
        try {
            probe.check(address, "used")
            fail("Expected a refusal")
        } catch (e: HermesException.Server) {
            assertEquals(403, e.status)
        }
    }

    @Test
    fun aGatewayThatSaysNothingTimesOut() = runBlocking {
        gatewaySending()
        try {
            probe.check(address, "t")
            fail("Expected a timeout")
        } catch (_: HermesException.Unreachable) {
        }
    }
}
