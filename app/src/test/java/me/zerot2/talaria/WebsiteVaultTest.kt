package me.zerot2.talaria

import kotlinx.serialization.json.*
import me.zerot2.talaria.notify.*
import me.zerot2.talaria.providers.*
import org.junit.Assert.*
import org.junit.Test

class WebsiteVaultTest {
    @Test fun rejectsAmbiguousOriginsAndKeepsPromptSeparateFromManagementFields() {
        for (site in listOf("http://test", "https://example.com@elsewhere.org", "https://test/?x", "https://test/login", "")) {
            assertNull(websiteOrigin(site))
        }
        val data = loginParams("work", "https://EXAMPLE.invalid/", " me@example.org ", " x ")
        assertEquals("work", data.getValue("profile").jsonPrimitive.content)
        assertEquals("https://example.invalid", data.getValue("origin").jsonPrimitive.content)
        assertEquals("email", data.getValue("secret").jsonObject.getValue("identifier_type").jsonPrimitive.content)
        val prompt = loginSecret(" reader ", " x ")
        assertEquals(setOf("identifier", "password"), prompt.keys)
        assertEquals(" x ", prompt.getValue("password").jsonPrimitive.content)
        assertTrue(runCatching { loginParams("", "https://example.org", "reader", "a") }.isFailure)
    }

    @Test fun credentialsSupersedeOnlyTheSameChatAndNeverCarryPromptText() {
        val requests = CredentialRequests()
        val target = CredentialTarget("server", "work", "id")
        requests.set(1, target)
        requests.set(2, target)
        requests.set(3, target.copy(account = "other", chat = "foreign"))
        val reply = AttentionItem(NoteKind.Reply, "work", "id", "chat title", "preview")
        val unrelated = reply.copy(profile = "other")
        val report = reply.copy(kind = NoteKind.Report)
        val server = Attention(listOf(reply, unrelated, report))
        fun visible() = server.withCredentials(requests.pending.value.values, "server", "default", "Unlock")
        val now = visible().items
        assertEquals(3, now.size)
        assertEquals(NoteKind.Request, now.first().kind)
        assertEquals("Unlock", now.first().title)
        assertTrue(now.first().text.isEmpty())
        assertEquals(listOf(unrelated, report), now.drop(1))
        requests.set(1, null)
        assertEquals(now, visible().items)
        requests.set(2, null)
        assertEquals(server, visible())
    }
}
