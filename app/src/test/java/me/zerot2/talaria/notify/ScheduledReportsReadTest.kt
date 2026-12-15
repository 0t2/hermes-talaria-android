package me.zerot2.talaria.notify

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import me.zerot2.talaria.auth.SignedInFixture
import me.zerot2.talaria.chat.FakeGateway
import me.zerot2.talaria.chat.FakeRpcError
import me.zerot2.talaria.gateway.GatewaySocket
import me.zerot2.talaria.net.newHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The inboxes one check reads, against a gateway that answers as Hermes does. */
class ScheduledReportsReadTest {
    private val fixture = SignedInFixture()
    private val gateway = FakeGateway().also { fixture.dashboard.gateway = it }

    private val roster = """{"profiles":[
        {"name":"default","display_name":"Hermes"},
        {"name":"alice","display_name":"Alice"},
        {"name":"bob","ui_meta":{"hermes-bots":{"hidden":true}}},
        {"name":"carol"}]}"""

    private fun inbox(vararg ids: String, unread: Int = ids.size) =
        """{"items":[${ids.joinToString(",") { """{"session_id":"$it","job_id":"j","job_name":"Brief","delivered_at":10,"preview":"Done","running":false,"unread":true}""" }}],"unread_count":$unread}"""

    private fun JsonObject.profile() = this["profile"]?.jsonPrimitive?.contentOrNull

    private fun read(selected: String?) = runBlocking {
        val socket = fixture.session.withTicket { server, ticket -> GatewaySocket.open(newHttpClient(), server, ticket) }
        try {
            ScheduledReports.read(socket, selected)
        } finally {
            socket.close()
        }
    }

    @After fun release() = fixture.dashboard.close()

    @Test
    fun theProfileInUseAndEveryBotShownAreReadOverOneConnection() {
        gateway.handler = { method, params ->
            when {
                method == "profiles.list" -> roster
                params.profile() == "alice" -> inbox("a-1", "a-2")
                params.profile() == "carol" -> throw FakeRpcError(-32000, "store unavailable")
                else -> inbox("w-1")
            }
        }
        val read = read("work")
        val asked = gateway.calls("inbox.list").map { it.profile() }
        assertEquals("the one in use first", "work", asked.first())
        assertEquals("then the bots shown, in the roster's order; a hidden bot is not asked", setOf("default", "alice", "carol"), asked.drop(1).toSet())
        // Identical run IDs from two named profiles do not make them aliases.
        assertEquals(mapOf("work" to 1, "alice" to 2, "default" to 1), read.inboxes!!.associate { it.profile to it.page.unreadCount })
        assertEquals("Alice", read.inboxes!!.single { it.profile == "alice" }.title)
        assertEquals(4, read.roster!!.size)
    }

    @Test
    fun withNoProfileChosenTheDashboardsOwnInboxIsNotCountedTwice() {
        gateway.handler = { method, params ->
            when {
                method == "profiles.list" -> roster
                params.profile() == null || params.profile() == "default" -> inbox("d-1", "d-2")
                else -> inbox()
            }
        }
        val read = read(null)
        assertEquals(listOf(null, "alice", "carol"), read.inboxes!!.map { it.profile })
        assertEquals(2, read.inboxes!!.sumOf { it.page.unreadCount ?: 0 })
    }

    @Test
    fun aServerWithoutAnInboxSaysSoOnce() {
        gateway.handler = { method, _ -> if (method == "profiles.list") roster else throw FakeRpcError(-32601, "Method not found") }
        val read = read(null)
        assertNull(read.inboxes)
        assertEquals(1, gateway.calls("inbox.list").size)
        assertEquals("the bots were read on the way, for the check of their chats", 4, read.roster!!.size)
    }

    @Test
    fun aServerWithoutBotsStillHasTheInboxOfTheProfileInUse() {
        gateway.handler = { method, _ -> if (method == "profiles.list") throw FakeRpcError(-32601, "Method not found") else inbox("x") }
        val read = read(null)
        assertNull(read.roster)
        assertEquals(listOf("x"), read.inboxes!!.single().page.items.map { it.sessionId })
    }
}
