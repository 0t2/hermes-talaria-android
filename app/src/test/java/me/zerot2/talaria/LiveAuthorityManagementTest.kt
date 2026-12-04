package me.zerot2.talaria

import java.util.UUID
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import me.zerot2.talaria.AuthorityTestHost.Companion.login
import me.zerot2.talaria.gateway.RpcException
import me.zerot2.talaria.groups.GroupConnection
import me.zerot2.talaria.groups.MemorySendJournal
import me.zerot2.talaria.groups.RoomMessage
import me.zerot2.talaria.groups.buildRoomItems
import me.zerot2.talaria.ops.CronPins
import me.zerot2.talaria.ops.OpsApi
import org.junit.Assert.*
import org.junit.Test

/** Opt-in, disposable home and lender. All mutations belong to uniquely named test rooms and jobs. */
class LiveAuthorityManagementTest {
    @Test fun scheduledResultIsDeliveredAndItsReadStateTravelsBetweenViewers() = runBlocking {
        val home = login("home")
        val otherViewer = login("home")
        val ops = OpsApi(home.api) { "default" }
        val name = "Talaria inbox ${UUID.randomUUID()}"
        val confirmation = "Talaria scheduled inbox delivery verified."
        val job = ops.createCronJob(name, "Reply with exactly: $confirmation", "0 0 1 1 *", CronPins(deliver = listOf("inbox")))
        suspend fun item(host: AuthorityTestHost) = host.inbox.list(200).items.firstOrNull { it.jobId == job.id }
        try {
            ops.runCronJob(job.id)
            val delivered = withTimeout(240_000) {
                var row = item(home)
                while (row == null) { delay(2_000); row = item(home) }
                row
            }
            assertEquals(name, delivered.title)
            assertTrue("Inbox preview contains the scheduled reply", delivered.preview?.contains(confirmation) == true)
            assertTrue(delivered.unread)
            assertTrue((delivered.deliveredAt ?: 0.0) > 0)
            assertNotNull(delivered.running)
            assertTrue((home.inbox.list(1).unreadCount ?: 0) >= 1)
            val id = delivered.sessionId
            val chat = me.zerot2.talaria.chat.ChatApi(home.api) { "default" }
            assertTrue("Expanded report contains the delivered reply", home.inbox.report(id, chat::scheduledReport)?.contains(confirmation) == true)
            home.inbox.mark(id, true)
            assertFalse(item(otherViewer)!!.unread)
            otherViewer.inbox.mark(id, false)
            assertTrue(item(home)!!.unread)
            assertNull(item(login("peer")))
        } finally { ops.deleteCronJob(job.id) }
    }

    @Test fun lenderGrantIsBoundToTheHomeRoomAndRejectedAfterRevocation() = runBlocking {
        val home = login("home")
        val lender = login("peer")
        val room = UUID.randomUUID().toString()
        val link = lender.room("groups.capabilities").getValue("room_link").jsonObject
        assertTrue("RoomLink requires a durable API server and advertised endpoint", link["enabled"]?.jsonPrimitive?.boolean == true)
        val catalog = link.getValue("catalog").jsonObject
        val endpoint = link.getValue("endpoint").jsonObject.getValue("url").jsonPrimitive.content
        val profile = link.getValue("profile").jsonPrimitive.content
        val members = buildJsonArray {
            addJsonObject { put("member_id", "host"); put("profile", "default"); put("handle", "host") }
            addJsonObject {
                put("member_id", "reviewer"); put("profile", profile); put("handle", "reviewer")
                putJsonObject("target") { put("kind", "peer"); put("peer_id", "lender"); put("installation_id", catalog.getValue("installation_id"));
                    put("profile", profile); put("capability_digest", catalog.getValue("catalog_digest")) }
            }
        }
        val created = home.room("groups.create", "room_id" to room, "name" to "Talaria room $room", "members" to members.toString()).getValue("room").jsonObject
        try {
            val authority = created.getValue("authority_gateway_id").jsonPrimitive.content
            val granted = lender.room("groups.peer.invite", "room_id" to room, "member_id" to "reviewer", "home_install_id" to authority,
                "authority_gateway_id" to authority, "authority_epoch" to created.getValue("authority_epoch").jsonPrimitive.content)
            val grant = granted.getValue("grant").jsonPrimitive.content
            suspend fun register() = home.room("groups.peer.register", "room_id" to room, "member_id" to "reviewer", "target_url" to endpoint,
                "target_profile" to profile, "grant" to grant, "catalog" to catalog.toString())
            try {
                assertTrue(register().getValue("registered").jsonPrimitive.boolean)
                verifyRemoteReply(home, room)
            }
            finally { assertTrue(lender.room("groups.peer.revoke", "grant" to grant).getValue("revoked").jsonPrimitive.boolean) }
            try { register(); fail("Revoked grant was accepted") } catch (error: RpcException) {
                assertTrue("Expected a grant refusal", listOf("invalid_room_grant", "room_reauthorization_required").any { it == error.message || it == (error.data as? JsonObject)?.get("reason")?.jsonPrimitive?.content })
            }
        } finally {
            home.rpc("groups.disband", buildJsonObject {
                put("room_id", room)
                put("cancel_id", UUID.randomUUID().toString())
            })
        }
    }

    /** Reopen with a fresh client so the second read cannot reuse the first viewer's transcript. */
    private suspend fun verifyRemoteReply(home: AuthorityTestHost, roomId: String) {
        suspend fun read(host: AuthorityTestHost, send: Boolean): RoomMessage = coroutineScope {
            val chat = GroupConnection(host.session, host.http, roomId, MemorySendJournal())
            val loop = launch { chat.run() }
            try {
                withTimeout(120_000) {
                    chat.state.first { it.canSend }
                    if (send) chat.send("@reviewer Reply with exactly: Talaria remote member verified.")
                    val state = chat.state.first { state ->
                        state.events.any { it.kind == "message.member" || it.kind == "turn.failed" } && state.driver?.busy == false
                    }
                    val replies = buildRoomItems(state.room, state.events).filterIsInstance<RoomMessage>().filterNot { it.mine }
                    assertEquals("Room events: " + state.events.map { it.kind }, listOf("reviewer"), replies.map { it.memberId })
                    replies.single().also { assertEquals("Talaria remote member verified.", it.text.trim()) }
                }
            } finally { loop.cancelAndJoin() }
        }
        val live = read(home, send = true)
        assertEquals(live.eventId, read(login("home"), send = false).eventId)
    }
}
