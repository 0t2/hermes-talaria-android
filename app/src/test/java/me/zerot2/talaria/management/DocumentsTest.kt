package me.zerot2.talaria.management

import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.zerot2.talaria.auth.FakeDashboard
import me.zerot2.talaria.auth.SignedInFixture
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class DocumentsTest {
    private val fixture = SignedInFixture()
    private val documents = Documents(fixture.api, "work")

    @Test fun allInboxesKeepEqualIdsSeparateAndUseDeliveryOrder() {
        val run = InboxEntry("same", "job", "Daily", null, 12.0, false, true)
        val pages = mapOf(
            "alice" to InboxPage(listOf(run, run), 7),
            "bob" to InboxPage(listOf(run.copy(deliveredAt = null, sessionId = "old"), run.copy(deliveredAt = 17.0)), null),
        )
        assertEquals(listOf("bob", "alice", "bob"), pages.reportsFor(null).map { it.first })
        assertEquals(listOf("alice" to run), pages.reportsFor("alice"))
        assertEquals(9, pages.values.sumOf { it.unreadTotal })
    }

    @Test fun reportLabelsUseTheInboxNameEvenForHostNotifications() {
        assertEquals("@default", reportProfileLabel(null))
        assertEquals("@default", reportProfileLabel(""))
        assertEquals("@ops-2", reportProfileLabel("ops-2"))
    }

    @Test fun scheduledInboxUsesBoundProfileAndServerLimit() = runBlocking {
        val gateway = me.zerot2.talaria.chat.FakeGateway()
        fixture.dashboard.gateway = gateway
        gateway.handler = { method, _ -> if (method == "inbox.list") """{"items":[{"session_id":"chat","job_name":"Nightly","delivered_at":123.5,"running":false,"unread":true}],"unread_count":7}""" else "{}" }
        val inbox = ScheduledInbox(fixture.session, me.zerot2.talaria.net.newHttpClient(), "work")
        val page = inbox.list(200)
        assertEquals(7, page.unreadCount)
        assertEquals(InboxEntry("chat", null, "Nightly", null, 123.5, false, true), page.items.single())
        try { inbox.list(201); fail("Above the server maximum") } catch (_: IllegalArgumentException) {}
        inbox.mark("job-chat", false)
        assertEquals(1, gateway.calls("inbox.list").size)
        assertEquals("""{"session_id":"job-chat","read":false,"profile":"work"}""", gateway.calls("inbox.read").single().toString())
    }

    @After fun release() = fixture.dashboard.close()

    @Test fun exportedChatImportsIntoBoundProfileWithNewRecordFence() = runBlocking {
        val record = """{"id":"room-7","messages":[]}"""
        fixture.dashboard.routes["/api/sessions/room-7/export"] = { call ->
            assertEquals("work", call.url.queryParameter("profile"))
            FakeDashboard.json(200, record)
        }
        fixture.dashboard.routes["/api/sessions/import"] = { call ->
            val body = Json.parseToJsonElement(call.body.utf8()).jsonObject
            assertEquals("work", body["profile"]?.jsonPrimitive?.content)
            assertEquals("same-request", body["request_id"]?.jsonPrimitive?.content)
            assertEquals(0, body["expected_revision"]?.jsonPrimitive?.int)
            assertEquals(Json.parseToJsonElement(record), body["sessions"]?.jsonArray?.single())
            FakeDashboard.json(200, """{"created":1}""")
        }
        val target = File.createTempFile("export", ".json")
        try {
            documents.exportChat("room-7", target)
            assertEquals(1, documents.importChat(target::inputStream, "same-request")["created"]?.jsonPrimitive?.int)
        } finally { target.delete() }
        Unit
    }

    @Test fun attachmentRetainsBoardProfileAndFileBytes() = runBlocking {
        fixture.dashboard.routes["/api/plugins/kanban/tasks/T1/attachments"] = { call ->
            assertEquals("work", call.url.queryParameter("profile"))
            assertEquals("Ideas & docs", call.url.queryParameter("board"))
            val data = call.body.utf8()
            assertTrue(data.contains("name=\"file\"; filename=\"notes.txt\""))
            assertTrue(data.contains("task attachment"))
            FakeDashboard.json(200, """{"attachment":{"id":8}}""")
        }
        documents.uploadAttachment("T1", "Ideas & docs", "notes.txt", "text/plain") { "task attachment".byteInputStream() }
        fixture.dashboard.routes["/api/plugins/kanban/attachments/8"] = { call ->
            assertEquals("work", call.url.queryParameter("profile"))
            assertEquals("Ideas & docs", call.url.queryParameter("board"))
            FakeDashboard.json(200, "task attachment")
        }
        val tmp = File.createTempFile("download", ".txt")
        try {
            documents.downloadAttachment("8", "Ideas & docs", tmp)
            assertEquals("task attachment", tmp.readText())
        } finally { tmp.delete() }
        Unit
    }
}
