package me.zerot2.talaria.chat

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import me.zerot2.talaria.gateway.Inbound
import org.junit.Assert.*
import org.junit.Test

class GatewayNoticesTest {
    private var clock = 10L
    private val notices = GatewayNotices { clock }

    private fun event(session: String, action: String, fields: String, seq: Long? = null, profile: String = "default") =
        notices.apply(profile, "epoch", Inbound.Event("notification.$action", session,
            Json.parseToJsonElement("""{"key":"disk",$fields}""").jsonObject, seq))

    @Test fun clearsReleaseOnlyTheNamedOwnersAndPreserveOtherProfiles() = runBlocking {
        event("A", "show", """"text":"first"""", 1)
        event("B", "show", """"text":"replacement"""", 1)
        event("C", "show", """"text":"elsewhere"""", 1, "work")
        event("", "clear", """"scope":"session"""")
        event("B", "clear", """"scope":"session"""", 2)
        assertEquals("replacement", notices.observe("default").first().single().text)
        event("B", "show", """"text":"replayed old show"""", 1)
        event("A", "clear", """"scope":"session"""", 3)
        assertTrue(notices.observe("default").first().isEmpty())
        event("", "show", """"text":"broadcast"""")
        event("A", "clear", """"scope":"session"""", 4)
        assertEquals("broadcast", notices.observe("default").first().single().text)
        event("A", "clear", """"scope":"account"""", 5)
        assertTrue(notices.observe("default").first().isEmpty())
        assertEquals("elsewhere", notices.observe("work").first().single().text)
        event("", "clear", """"scope":null""", profile = "work")
        assertTrue(notices.observe("work").first().isEmpty())
    }

    @Test fun dismissingAStickyNoticeKeepsOtherKeysAndProfiles() = runBlocking {
        event("A", "show", """"text":"Low disk space"""", 1)
        val update = Inbound.Event("notification.show", "A",
            Json.parseToJsonElement("""{"key":"plugins","kind":"sticky","text":"Plugins updated"}""").jsonObject, 2)
        notices.apply("default", "epoch", update)
        notices.apply("work", "epoch", update)
        notices.dismiss("default", notices.observe("default").first().single { it.key == "plugins" })
        notices.apply("default", "epoch", update)
        assertEquals("disk", notices.observe("default").first().single().key)
        assertEquals("plugins", notices.observe("work").first().single().key)
    }

    @Test fun expiryAndDismissalApplyToTheDisplayedRevisionOnly() = runBlocking {
        event("A", "show", """"text":"temporary","kind":"ttl","ttl_ms":20""", 1)
        val old = notices.observe("default").first().single()
        clock += 21L
        assertTrue(notices.observe("default").first().isEmpty())
        event("B", "show", """"text":"replacement","detail":"details"""", 1)
        notices.dismiss("default", old)
        val current = notices.observe("default").first().single()
        assertEquals("details", current.detail)
        notices.dismiss("default", current)
        event("B", "show", """"text":"replacement"""", 1)
        assertTrue(notices.observe("default").first().isEmpty())
    }
}
