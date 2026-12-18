package me.zerot2.talaria.push

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.zerot2.talaria.auth.FakeDashboard
import me.zerot2.talaria.auth.SignedInFixture
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** [NotifyPairer] against a stand-in for the two plugins: Hermes's connector and Talaria Notify. */
class NotifyPairerTest {
    private val owner = SignedInFixture()
    private val pairer = NotifyPairer(PushApi(owner.api), NotifyApi(owner.api))
    private val phone = PushDestination("device-AAAAAAAA", "https://ntfy.example.org/upAbc", "BPublicKey", "AuthSecret")

    private val connector = "/api/plugins/hermes-mobile-app-connector"
    private val notify = "/api/plugins/talaria-notify/agents"
    private val relay = "http://127.0.0.1:8377/p/work"

    /** What the stand-in holds: the devices of profile `work`, and where the connector sends for it. */
    private val devices = mutableSetOf<String>()
    private var pairedWith: String? = null
    private var installId = "install-1"
    private var allowHttp = false
    private val registered = mutableListOf<JsonObject>()
    private val asked = mutableListOf<String>()

    @After fun close() = owner.dashboard.close()

    private fun plugins(protocol: Int = 1, listening: Boolean = true) {
        owner.dashboard.api["$connector/setup"] = { FakeDashboard.json(200, """{"plugin_version":"2.0.2","profiles":["default","work"]}""") }
        owner.dashboard.api["$notify/default/status"] = {
            FakeDashboard.json(200, """{"protocol":$protocol,"version":"0.1.0","relay":{"listening":$listening,"restart_needed":false},"relay_url":"http://127.0.0.1:8377/p/default","devices":[]}""")
        }
        owner.dashboard.api["$notify/work/status"] = {
            val listed = devices.joinToString(",") { """{"id":"$it","host":"ntfy.example.org"}""" }
            FakeDashboard.json(200, """{"protocol":$protocol,"version":"0.1.0","relay":{"listening":$listening},"relay_url":"$relay","allow_http_endpoints":$allowHttp,"devices":[$listed]}""")
        }
        owner.dashboard.routes["$notify/work/devices/${phone.device}"] = { req ->
            asked += "${req.method} device"
            if (req.method == "PUT") {
                registered += Json.parseToJsonElement(req.body.utf8()).jsonObject
                devices += phone.device
            } else {
                devices -= phone.device
            }
            FakeDashboard.json(200, """{"devices":${devices.size},"relay_url":"$relay"}""")
        }
        owner.dashboard.routes["$connector/pair"] = { req ->
            assertEquals("work", req.url.queryParameter("profile"))
            asked += "${req.method} pair"
            when (req.method) {
                "POST" -> {
                    pairedWith = Json.parseToJsonElement(req.body.utf8()).jsonObject.getValue("relay_url").jsonPrimitive.content
                    FakeDashboard.json(200, """{"install_id":"$installId","preview_key":"a2V5","relay_url":"$pairedWith","notifications_ready":true}""")
                }
                "DELETE" -> {
                    pairedWith = null
                    FakeDashboard.json(200, """{"paired":false}""")
                }
                else -> FakeDashboard.json(200, if (pairedWith == null) """{"paired":false,"install_id":null,"relay_url":null}"""
                    else """{"paired":true,"install_id":"$installId","relay_url":"$pairedWith"}""")
            }
        }
    }

    @Test fun changingProgressOnlyUpdatesTheDevice() = runBlocking<Unit> {
        plugins()
        val pairing = pairer.pair("work", phone)
        asked.clear()
        pairer.updateDevice("work", PushDestination(phone.device, phone.endpoint, phone.p256dh, phone.auth, activity = true))
        assertEquals(listOf("PUT device"), asked)
        assertEquals("true", registered.last()["activity"]?.jsonPrimitive?.content)
        pairer.updateDevice("work", phone)
        assertNull(registered.last()["activity"])
        assertEquals(Held.Yes, pairer.holds("work", pairing, phone.device))
    }

    @Test fun theHostSaysWhichOfTheTwoPluginsIsMissing() = runBlocking<Unit> {
        assertEquals(PushHost.NoConnector, pairer.host())
        plugins()
        owner.dashboard.api.remove("$notify/default/status")
        assertEquals(PushHost.NoNotify, pairer.host())
        plugins()
        assertEquals(PushHost.Ready("0.1.0", listening = true, restartNeeded = false, profiles = listOf("default", "work")), pairer.host())
        plugins(listening = false)
        assertEquals(false, (pairer.host() as PushHost.Ready).listening)
    }

    @Test fun aPluginOfAnotherProtocolIsToldApartByWhichSideIsBehind() = runBlocking<Unit> {
        plugins(protocol = 2)
        assertEquals(PushHost.Mismatch("0.1.0", newer = true), pairer.host())
        plugins(protocol = 0)
        assertEquals(PushHost.Mismatch("0.1.0", newer = false), pairer.host())
    }

    @Test fun pairingRegistersThePhoneThenPairsTheProfileWithThePluginsRelay() = runBlocking<Unit> {
        plugins()
        val pairing = pairer.pair("work", phone)
        assertEquals(listOf("PUT device", "POST pair"), asked)
        val sent = registered.single()
        assertEquals(setOf("endpoint", "p256dh", "auth"), sent.keys)
        assertEquals(phone.endpoint, sent.getValue("endpoint").jsonPrimitive.content)
        assertEquals(relay, pairedWith)
        assertEquals(PushPairing("install-1", "a2V5", relay, pairer.mark(phone)), pairing)
        assertEquals(Held.Yes, pairer.holds("work", pairing, phone.device))
    }

    @Test fun theMarkChangesWithTheEndpointAndNamesNoneOfIt() {
        val mark = pairer.mark(phone)
        assertEquals(mark, pairer.mark(PushDestination(phone.device, phone.endpoint, phone.p256dh, phone.auth)))
        assertNotEquals(mark, pairer.mark(PushDestination(phone.device, "https://ntfy.example.org/upOther", phone.p256dh, phone.auth)))
        assertNotEquals(mark, pairer.mark(PushDestination("device-BBBBBBBB", phone.endpoint, phone.p256dh, phone.auth)))
        assertTrue(mark.matches(Regex("[0-9a-f]{64}")))
    }

    @Test fun anEndpointWithoutTlsIsRefusedBeforeAnythingIsSentUnlessThePluginTakesIt() = runBlocking<Unit> {
        plugins()
        val plain = PushDestination(phone.device, "http://ntfy.lan:8090/upAbc", phone.p256dh, phone.auth)
        try {
            pairer.pair("work", plain)
            fail("expected a refusal")
        } catch (refused: PushRefused) {
            assertEquals(PushProblem.InsecureEndpoint, refused.problem)
        }
        assertEquals(emptyList<String>(), asked)
        allowHttp = true
        pairer.pair("work", plain)
        assertEquals(listOf("PUT device", "POST pair"), asked)
    }

    @Test fun aRegistrationIsTakenBackWhenTheProfileCannotBePaired() = runBlocking<Unit> {
        plugins()
        owner.dashboard.routes["$connector/pair"] = { FakeDashboard.json(503, """{"detail":"Could not save pairing state."}""") }
        try {
            pairer.pair("work", phone)
            fail("expected a failure")
        } catch (_: me.zerot2.talaria.auth.HermesException) {
        }
        assertEquals(listOf("PUT device", "DELETE device"), asked)
        assertTrue(devices.isEmpty())
    }

    @Test fun theLastDeviceToLeaveTakesTheProfilesPairingWithIt() = runBlocking<Unit> {
        plugins()
        val pairing = pairer.pair("work", phone)
        devices += "another-phone"
        pairer.unpair("work", pairing, phone.device)
        assertEquals("another device still receives", relay, pairedWith)

        pairer.pair("work", phone)
        devices -= "another-phone"
        asked.clear()
        pairer.unpair("work", pairing, phone.device)
        assertEquals(listOf("DELETE device", "GET pair", "DELETE pair"), asked)
        assertNull(pairedWith)
    }

    @Test fun aProfileThatSendsElsewhereByNowKeepsThatPairing() = runBlocking<Unit> {
        plugins()
        val pairing = pairer.pair("work", phone)
        pairedWith = "https://relay.hermes.example/v1"
        assertEquals(Held.Elsewhere, pairer.holds("work", pairing, phone.device))
        pairer.unpair("work", pairing, phone.device)
        assertEquals("https://relay.hermes.example/v1", pairedWith)
        assertTrue(devices.isEmpty())
    }

    @Test fun whatIsGoneOrWasMadeAnewIsToBePairedAgain() = runBlocking<Unit> {
        plugins()
        val pairing = pairer.pair("work", phone)
        devices.clear()
        assertEquals("the plugin dropped the registration", Held.No, pairer.holds("work", pairing, phone.device))
        devices += phone.device
        installId = "install-2"
        assertEquals("unpaired and paired again by another device: new keys", Held.No, pairer.holds("work", pairing, phone.device))
        installId = "install-1"
        pairedWith = null
        assertEquals(Held.No, pairer.holds("work", pairing, phone.device))
    }

    @Test fun removingFromAHermesWithoutThePluginStillUnpairsWhatPointedAtIt() = runBlocking<Unit> {
        plugins()
        val pairing = pairer.pair("work", phone)
        owner.dashboard.routes.remove("$notify/work/devices/${phone.device}")
        pairer.unpair("work", pairing, phone.device)
        assertNull(pairedWith)
    }
}
