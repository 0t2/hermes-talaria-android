package me.zerot2.talaria

import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.zerot2.talaria.auth.*
import me.zerot2.talaria.gateway.GatewaySocket
import me.zerot2.talaria.gateway.RpcException
import me.zerot2.talaria.net.ServerAddress
import me.zerot2.talaria.net.newHttpClient
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** A real session but no third-party consent: verify the receipt for an operation that is no longer open. */
class LiveConnectorTest {
    @Test fun returningFromAClosedBrowserOperationIsRecognizable() = runBlocking {
        val url = System.getenv("TALARIA_LIVE_URL").orEmpty()
        assumeTrue(url.isNotEmpty())
        val http = newHttpClient()
        val auth = AuthApi(http)
        val session = Session(auth, MemoryStore(), SignInFlow(auth), Dispatchers.Unconfined)
        session.restore()
        session.signIn(ServerAddress.parse(url), System.getenv("HERMES_DASHBOARD_BASIC_AUTH_USERNAME").orEmpty(),
            System.getenv("HERMES_DASHBOARD_BASIC_AUTH_PASSWORD").orEmpty())
        val socket = session.withTicket { server, ticket -> GatewaySocket.open(http, server, ticket) }
        try {
            val created = socket.call("session.create", buildJsonObject {
                if (socket.hello.sessionAuthority) {
                    put("request_id", UUID.randomUUID().toString())
                    put("source", "gui")
                } else put("cols", 80)
            })
            val params = buildJsonObject {
                putJsonObject("owner") {
                    put("type", "session")
                    put("session_id", created.getValue("session_id"))
                }
                put("op_id", UUID.randomUUID().toString())
            }
            for (method in listOf("connectors.operation.wake", "connectors.operation.status", "connection.respond")) {
                val request = if (method != "connection.respond") params else buildJsonObject {
                    params.forEach { (key, value) -> put(key, value) }
                    putJsonObject("result") {
                        putJsonArray("targets") { addJsonObject { put("name", "qa"); put("status", "skipped") } }
                    }
                }
                try {
                    socket.call(method, request)
                    fail("A missing operation should be refused")
                } catch (e: RpcException) {
                    assertEquals(method, 4004, e.code)
                    assertEquals(method, JsonPrimitive("UNKNOWN_OPERATION"), e.data?.jsonObject?.get("reason"))
                }
            }
        } finally { socket.close() }
    }
}
