package me.zerot2.talaria.push

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.auth.Dashboards
import me.zerot2.talaria.auth.FakeDashboard
import me.zerot2.talaria.auth.MemoryDashboardStore
import me.zerot2.talaria.auth.Sealer
import me.zerot2.talaria.net.newHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PushTest {
    private val server = FakeDashboard()
    private val folder = Files.createTempDirectory("push-start").toFile()
    private val http = newHttpClient()
    private val dashboards = Dashboards(
        store = MemoryDashboardStore(),
        baseHttp = http,
        make = { record, store -> Dashboard(record, store, http, File(folder, "cache"), File(folder, "sends")) },
    )
    private val store = PushStore(File(folder, "push.bin"), object : Sealer {
        override fun seal(plain: ByteArray) = plain
        override fun open(sealed: ByteArray) = sealed
    })
    private val endpoint = "https://push.example/phone"
    private val relay = "http://localhost:1234"
    private val connector = "/api/plugins/hermes-mobile-app-connector"
    private val agent = "/api/plugins/talaria-notify/agents/default"

    init {
        server.api["$connector/setup"] = { FakeDashboard.json(200, """{"profiles":["default"]}""") }
        server.api["$agent/status"] = {
            FakeDashboard.json(200, """{"protocol":1,"relay_url":"$relay","relay":{"listening":true}}""")
        }
        server.api["$agent/devices/phone"] = { FakeDashboard.json(200, "{}") }
        server.api["$connector/pair"] = {
            FakeDashboard.json(200, """{"relay_url":"$relay","install_id":"install","preview_key":"preview"}""")
        }
    }

    @After
    fun close() {
        server.close()
        folder.deleteRecursively()
    }

    private class FakeDistributor(private val present: Boolean) : PushDistributor {
        val registrations = mutableListOf<String>()
        override fun installed() = if (present) listOf("test.distributor") else emptyList()
        override fun saved() = "test.distributor"
        override fun register(instance: String) { registrations += instance }
        override fun save(packageName: String) = error("Unexpected save")
        override fun remove() = error("Unexpected removal")
        override fun unregister(instance: String) = error("Unexpected unregister")
    }

    private suspend fun CoroutineScope.start(
        ageMillis: Long = 60_000,
        distributor: FakeDistributor = FakeDistributor(present = true),
        answer: String = endpoint,
    ): PushSetup {
        dashboards.restore()
        val on = dashboards.signIn(server.address, server.username, server.password)
        val destination = PushDestination("phone", endpoint, "public", "auth")
        val pairer = NotifyPairer(PushApi(on.dashboard), NotifyApi(on.dashboard))
        val saved = PushSetup(enabled = true, device = destination.device, endpoint = destination.endpoint,
            p256dh = destination.p256dh, auth = destination.auth,
            pairings = mapOf("default" to PushPairing("install", "preview", relay, pairer.mark(destination))),
            checkedAtMillis = System.currentTimeMillis() - ageMillis)
        assertTrue(store.write(PushFile(mapOf(on.id to saved))))
        val push = Push({ error("Unexpected Android notification") }, dashboards, store, this, { false },
            Dispatchers.Unconfined, distributor)
        push.start().join()
        // UnifiedPush answers for the instance it was asked to register.
        assertEquals(if (distributor.installed().isEmpty()) emptyList() else listOf(on.id), distributor.registrations)
        distributor.registrations.forEach { push.onEndpoint(it, answer, "public", "auth").join() }
        return push.state.value!!.dashboards.getValue(on.id)
    }

    @Test
    fun activityRequiresExplicitAgreementAndKeepsLegacyRegistrationUnchanged() = runBlocking {
        dashboards.restore()
        val on = dashboards.signIn(server.address, server.username, server.password)
        val pairer = NotifyPairer(PushApi(on.dashboard), NotifyApi(on.dashboard))
        val plain = PushDestination("phone", endpoint, "public", "auth")
        val opted = PushDestination("phone", endpoint, "public", "auth", activity = true)
        assertTrue(pairer.mark(plain) != pairer.mark(opted))
        assertTrue(!(pairer.host() as PushHost.Ready).activity)
        val api = NotifyApi(on.dashboard)
        var body = ""
        server.routes["$agent/devices/phone"] = {
            body = it.body.utf8()
            FakeDashboard.json(200, "{}")
        }
        api.register("default", plain)
        assertTrue("activity" !in body)
        server.api["$agent/status"] = {
            FakeDashboard.json(200, """{"protocol":1,"activity":true,"relay_url":"$relay","relay":{"listening":true}}""")
        }
        assertTrue((pairer.host() as PushHost.Ready).activity)
        api.register("default", opted)
        assertTrue("\"activity\":true" in body)
    }

    private fun pluginRequests() = server.seen.filter { it.path.startsWith("/api/plugins/") }.map { it.method to it.path }

    @Test
    fun aCurrentPairingStillAsksTheDistributorAndSkipsDashboardRequestsForTheSameEndpoint() = runBlocking {
        val setup = start()
        assertEquals(endpoint, setup.endpoint)
        assertNull(setup.problem)
        assertTrue(pluginRequests().isEmpty())
    }

    @Test
    fun anExpiredPairingChecksTheDashboardWhenTheDistributorAnswers() = runBlocking {
        val setup = start(ageMillis = 25 * 60 * 60 * 1000L)
        assertNull(setup.problem)
        assertEquals(listOf("GET" to "$connector/setup", "GET" to "$agent/status"), pluginRequests())
    }

    @Test
    fun aChangedEndpointPairsImmediatelyEvenWhenTheOldCheckWasRecent() = runBlocking {
        val changed = "$endpoint-new"
        val setup = start(answer = changed)
        assertEquals(changed, setup.endpoint)
        assertNull(setup.problem)
        assertEquals(listOf("GET" to "$connector/setup", "GET" to "$agent/status", "GET" to "$agent/status",
            "PUT" to "$agent/devices/phone", "POST" to "$connector/pair"), pluginRequests())
    }

    @Test
    fun anUninstalledDistributorShowsTheMissingDistributorProblem() = runBlocking {
        val setup = start(distributor = FakeDistributor(present = false))
        assertEquals(PushProblem.NoDistributor, setup.problem)
        assertNull(setup.endpoint)
        assertTrue(pluginRequests().isEmpty())
    }

    @Test
    fun aFailedBackgroundSyncShowsTheDashboardProblem() = runBlocking {
        server.api["$connector/setup"] = { FakeDashboard.json(503, """{"detail":"Dashboard unavailable"}""") }
        val setup = start(ageMillis = 25 * 60 * 60 * 1000L)
        assertEquals(PushProblem.Unreachable, setup.problem)
        assertEquals(listOf("GET" to "$connector/setup"), pluginRequests())
    }
}
