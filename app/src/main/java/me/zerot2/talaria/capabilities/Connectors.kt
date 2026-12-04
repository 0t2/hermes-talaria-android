package me.zerot2.talaria.capabilities

import kotlinx.serialization.json.JsonObject
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.gateway.GatewaySocket
import me.zerot2.talaria.gateway.RpcException
import me.zerot2.talaria.groups.flag
import me.zerot2.talaria.groups.list
import me.zerot2.talaria.groups.text
import okhttp3.OkHttpClient

/** An app that can be connected through Nous Portal. */
data class Connector(val slug: String, val name: String, val description: String, val category: String)

/** An account of such an app that is connected on this host. */
data class ConnectorAccount(val connector: String, val label: String, val status: String, val active: Boolean)

/**
 * The apps connected through Nous Portal, as far as the app shows them: read-only.
 *
 * @param needsNous the host is not signed in to Nous Portal, which these need
 */
data class ConnectorsView(val catalog: List<Connector> = emptyList(), val accounts: List<ConnectorAccount> = emptyList(), val needsNous: Boolean = false)

fun parseConnectors(catalog: JsonObject, accounts: JsonObject): ConnectorsView = ConnectorsView(
    catalog = catalog.list("connectors").mapNotNull { row -> row.text("slug").takeIf { it.isNotEmpty() }?.let { Connector(it, row.text("name").ifBlank { it }, row.text("description"), row.text("category")) } },
    accounts = accounts.list("accounts").filterNot { it.flag("disabled") }.map { row ->
        ConnectorAccount(row.text("connector"), row.text("label").ifBlank { row.text("alias") }, row.text("status"), row.flag("active"))
    },
)

/**
 * Connectors are served only on the chat connection: one short connection per read, as the Bots
 * screen opens for its roster.
 *
 * Only the catalog and the accounts are asked for. The other calls (tools, rename, remove,
 * policy) can make the host create an identity at Nous as a side effect, and are left alone.
 */
class Connectors(private val session: Session, private val http: OkHttpClient) {
    /** What there is, or null where the host has connectors switched off, or does not know them at all. */
    suspend fun read(): ConnectorsView? {
        val socket = try {
            session.withTicket { server, ticket -> GatewaySocket.open(http, server, ticket) }
        } catch (_: HermesException) {
            return null
        }
        return try {
            parseConnectors(socket.call("connectors.catalog"), socket.call("connectors.accounts"))
        } catch (e: RpcException) {
            if (e.code == NEEDS_NOUS) ConnectorsView(needsNous = true) else null
        } catch (_: HermesException) {
            null
        } finally {
            socket.close()
        }
    }

    private companion object {
        const val NEEDS_NOUS = 4032
    }
}
