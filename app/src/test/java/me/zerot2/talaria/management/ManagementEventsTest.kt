package me.zerot2.talaria.management

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.serialization.json.*
import me.zerot2.talaria.auth.SignedInFixture
import me.zerot2.talaria.chat.FakeGateway
import me.zerot2.talaria.gateway.Inbound
import me.zerot2.talaria.net.newHttpClient
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class ManagementEventsTest {
    private val fixture = SignedInFixture()
    private val gateway = FakeGateway().also { fixture.dashboard.gateway = it }
    private val service = Management(fixture.api, fixture.session, newHttpClient(), "work")
    @After fun close() = fixture.dashboard.close()

    @Test fun profileFilteredEventsReachTheMatchingManagementScreen() = runBlocking {
        val samples = listOf(
            Triple(ManagementArea.Display, "display.status", "running"),
            Triple(ManagementArea.Pets, "pet.hatch.progress", "detail"),
            Triple(ManagementArea.Pets, "pet.changed", "displayName"),
            Triple(ManagementArea.Profiles, "setup.ready", "inference_provider"),
            Triple(ManagementArea.Gateway, "onboarding.ended", "outcome"),
            Triple(ManagementArea.Projects, "projects.changed", ""),
            Triple(ManagementArea.Messaging, "platforms.changed", ""),
            Triple(ManagementArea.Pairing, "pairing.changed", ""),
            Triple(ManagementArea.Plugins, "skills.changed", ""),
        )
        val accepted = samples.flatMap { managementEvents(it.first) }.toSet()
        val reading = async { service.eventUpdates(accepted).take(samples.size * 2).toList() }
        withTimeout(5000) {
            while (gateway.connections.get() == 0) delay(10)
            for ((area, event, field) in samples) {
                assertTrue(event in managementEvents(area))
                for (profile in listOf("other", "work")) gateway.event(event, "",
                    """{"profile":"$profile","profile_key":"key","$field":"progress","unrelated":"hidden"}""")
            }
            val snapshot = buildJsonObject { put("profile_key", "key") }
            reading.await().chunked(2).zip(samples).forEach { (events, sample) ->
                assertNull(managementUpdate("work", snapshot, events.first()))
                val update = requireNotNull(managementUpdate("work", snapshot, events.last()))
                val wanted = if (sample.third.isEmpty()) emptyMap() else mapOf(sample.third to JsonPrimitive("progress"))
                assertEquals(sample.second, wanted, update.toMap())
            }
        }
    }

    @Test fun cronInvalidationArrivesOverTheScheduleSubscription() = runBlocking {
        val changed = async { service.changes(setOf("cron.changed")).first() }
        withTimeout(5000) {
            while (gateway.connections.get() == 0) delay(10)
            gateway.event("cron.changed", "")
            changed.await()
        }
    }

    @Test fun displayInstallChecksOwnershipBeforeShowingLogsOrRequestingInput() = runBlocking {
        gateway.handler = { method, _ -> if (method == "display.install") """{"profile_key":"owned"}""" else "{}" }
        val logs = mutableListOf<String>()
        var prompts = 0
        val installation = async { service.installDisplay({ logs += it }) { prompts++; "fixture-value" } }
        withTimeout(5000) {
            while (gateway.calls("display.install").isEmpty()) delay(10)
            gateway.event("display.install.log", "", """{"profile_key":"other","line":"ignore"}""")
            gateway.event("display.install.done", "", """{"profile_key":"other","ok":false}""")
            gateway.request("foreign", "display.install.sudo", """{"profile_key":"other"}""")
            gateway.request("ours", "display.install.sudo", """{"profile_key":"owned"}""")
            while (gateway.answers().size < 2) delay(10)
            gateway.event("display.install.log", "", """{"profile_key":"owned","line":"Installing"}""")
            gateway.event("display.install.done", "", """{"profile_key":"owned","ok":true}""")
            assertEquals(JsonPrimitive(true), installation.await()["ok"])
        }
        assertEquals(listOf("Installing"), logs)
        assertEquals(1, prompts)
        assertTrue("error" in gateway.answers().single { it["id"] == JsonPrimitive("foreign") })
        assertEquals("fixture-value", gateway.answers().single { it["id"] == JsonPrimitive("ours") }
            .getValue("result").jsonObject.getValue("value").jsonPrimitive.content)
    }
}
