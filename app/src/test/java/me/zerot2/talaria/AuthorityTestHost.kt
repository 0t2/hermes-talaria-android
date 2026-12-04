package me.zerot2.talaria

import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.zerot2.talaria.auth.*
import me.zerot2.talaria.gateway.GatewaySocket
import me.zerot2.talaria.management.Management
import me.zerot2.talaria.management.ManagementArea
import me.zerot2.talaria.management.ScheduledInbox
import me.zerot2.talaria.net.*
import okhttp3.OkHttpClient
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue

internal class AuthorityTestHost(val session: Session, val http: OkHttpClient) {
    val api = DashboardApi(http, session)
    val inbox = ScheduledInbox(session, http, "default")
    private val management = Management(api, session, http, "default")

    suspend fun room(method: String, vararg fields: Pair<String, String>): JsonObject {
        val operation = ManagementArea.Rooms.operations.single { it.route == method }
        return management.execute(operation, fields.toMap()).jsonObject
    }

    suspend fun rpc(method: String, params: JsonObject, requireAuthority: Boolean = true): JsonObject {
        val socket = session.withTicket { server, ticket -> GatewaySocket.open(http, server, ticket) }
        try {
            if (requireAuthority) assertTrue("Requires a stock Gateway session authority", socket.hello.sessionAuthority)
            return socket.call(method, params)
        } finally { socket.close() }
    }

    companion object {
        suspend fun login(which: String): AuthorityTestHost {
            val path = System.getenv("TALARIA_AUTHORITY_TEST_CONFIG").orEmpty()
            assumeTrue("Requires a disposable authority Gateway", path.isNotBlank())
            val row = Json.parseToJsonElement(File(path).readText()).jsonObject.getValue(which).jsonObject
            return login(row.getValue("url").jsonPrimitive.content,
                row.getValue("HERMES_DASHBOARD_BASIC_AUTH_USERNAME").jsonPrimitive.content,
                row.getValue("HERMES_DASHBOARD_BASIC_AUTH_PASSWORD").jsonPrimitive.content)
        }

        suspend fun login(url: String, username: String, password: String): AuthorityTestHost {
            val http = newHttpClient()
            val auth = AuthApi(http)
            val session = Session(auth, MemoryStore(), SignInFlow(auth), Dispatchers.IO)
            session.restore()
            session.signIn(ServerAddress.parse(url), username, password)
            return AuthorityTestHost(session, http)
        }
    }
}
