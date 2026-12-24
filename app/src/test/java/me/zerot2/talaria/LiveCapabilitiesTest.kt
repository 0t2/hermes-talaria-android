package me.zerot2.talaria

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import me.zerot2.talaria.auth.AuthApi
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.MemoryStore
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.auth.SignInFlow
import me.zerot2.talaria.capabilities.CapabilitiesApi
import me.zerot2.talaria.capabilities.Connectors
import me.zerot2.talaria.capabilities.PluginSettingsApi
import me.zerot2.talaria.chat.SettingsApi
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.ServerAddress
import me.zerot2.talaria.net.newHttpClient
import me.zerot2.talaria.ops.CronPins
import me.zerot2.talaria.ops.HostApi
import me.zerot2.talaria.ops.USAGE_PERIODS
import me.zerot2.talaria.ops.OpsApi
import me.zerot2.talaria.ops.pinUpdates
import me.zerot2.talaria.ops.pinsOf
import me.zerot2.talaria.providers.ProvidersApi
import me.zerot2.talaria.providers.keyProviders
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Against the test container of docs/dev-environment.md. Everything the app reads for the
 * management screens, and the writes a phone is allowed: every write is made in the `work`
 * profile and undone before the test ends.
 */
class LiveCapabilitiesTest {
    private val url = System.getenv("TALARIA_LIVE_URL").orEmpty()

    @Test
    fun readEverythingAndUndoEveryWrite() = runBlocking {
        assumeTrue("set TALARIA_LIVE_URL to run", url.isNotEmpty())
        val http = newHttpClient()
        val auth = AuthApi(http)
        val session = Session(auth, MemoryStore(), SignInFlow(auth), Dispatchers.Unconfined)
        session.restore()
        session.signIn(ServerAddress.parse(url), System.getenv("HERMES_DASHBOARD_BASIC_AUTH_USERNAME").orEmpty(), System.getenv("HERMES_DASHBOARD_BASIC_AUTH_PASSWORD").orEmpty())
        val api = DashboardApi(http, session)
        val caps = CapabilitiesApi(api, "work")
        val providers = ProvidersApi(api, "work")
        val settings = SettingsApi(api) { "work" }
        val ops = OpsApi(api) { "work" }
        try {
            // ---- every read decodes
            val skills = caps.skills()
            assertTrue(skills.isNotEmpty())
            assertTrue(caps.skillContent(skills.first().name).isNotBlank())
            assertTrue(caps.toolsets().isNotEmpty())
            caps.mcpServers()
            // Hermes 1.0 took the built-in MCP catalog out: the route stays and answers with no entries.
            println("MCP catalog entries: ${caps.mcpCatalog().size}")
            assertTrue(caps.plugins().isNotEmpty())
            val pluginSettings = PluginSettingsApi(session, http, "work").read()
            assertNotNull("the settings plugins declare are read over the gateway", pluginSettings)
            println("Plugins with on/off settings: ${pluginSettings!!.map { it.key }}")
            val env = providers.env()
            assertTrue(keyProviders(env).isNotEmpty())
            assertTrue(providers.accounts().isNotEmpty())
            providers.customEndpoints()
            // The activation route answers on both versions; an endpoint that does not exist changes nothing.
            val missing = runCatching { providers.activateEndpoint("talaria-live-test-no-such-endpoint") }.exceptionOrNull()
            assertTrue(missing.toString(), missing is HermesException.Server && missing.status == 404)
            providers.pool()
            // ---- the host's status and the work profile's usage, as the screens under Settings read them
            val host = HostApi(api)
            val status = host.status()
            assertTrue(status.version.isNotBlank())
            println("host: ${status.version}, gateway running=${status.gatewayRunning} state=${status.gatewayState} mode=${status.gatewayMode}, " +
                "platforms=${status.platforms.map { it.name + "/" + it.state }}, attention=${status.degradedParts}, disk=${status.disk?.usedPercent}%")
            for (days in USAGE_PERIODS) {
                val usage = host.usage(days, "work")
                assertEquals(days, usage.periodDays)
                println("work over $days days: ${usage.totals.sessions} chats, ${usage.totals.input + usage.totals.output} tokens, ${usage.byModel.size} models")
            }
            assertNull(host.actionStatus("no-such-action"))
            assertTrue(settings.auxiliaryModels().tasks.isNotEmpty())
            settings.memoryStatus()
            assertNotNull(settings.soul("work"))
            assertTrue(settings.modelInfo().model.isNotBlank())
            assertTrue(settings.modelOptions().providers.isNotEmpty())
            assertEquals("local", ops.deliveryTargets().first().id)
            assertTrue(caps.actionStatus("no-such-action") == null)
            println("connectors: " + Connectors(session, http).read()?.let { "${it.catalog.size} in the catalog, ${it.accounts.size} accounts, needsNous=${it.needsNous}" })

            // ---- a skill switched off and on again: in this profile, and in no other
            val skill = skills.first { it.enabled }
            val elsewhere = CapabilitiesApi(api, "default").skills().first { it.name == skill.name }.enabled
            caps.setSkillEnabled(skill.name, false)
            try {
                assertFalse(caps.skills().first { it.name == skill.name }.enabled)
                assertEquals(elsewhere, CapabilitiesApi(api, "default").skills().first { it.name == skill.name }.enabled)
            } finally {
                caps.setSkillEnabled(skill.name, true)
            }
            assertTrue(caps.skills().first { it.name == skill.name }.enabled)

            // ---- a key that belongs to no provider in use, set and removed again
            val spare = keyProviders(env).first { !it.isSet }
            providers.setKey(spare.variable, "talaria-live-test-not-a-real-key")
            try {
                assertTrue(providers.env().getValue(spare.variable).isSet)
            } finally {
                providers.removeKey(spare.variable)
            }
            assertFalse(providers.env().getValue(spare.variable).isSet)
            println("a try of that key said: " + providers.checkKey(spare.variable, "talaria-live-test-not-a-real-key").let { "ok=${it.ok} reachable=${it.reachable}" })

            // ---- an MCP server at an address nothing listens on: added, tried, removed
            val name = "talaria-live-test"
            runCatching { caps.removeMcpServer(name) }
            caps.addMcpServer(name, "http://127.0.0.1:9/mcp", null, emptyList(), "none", null)
            try {
                val added = caps.mcpServers().first { it.name == name }
                assertEquals("http", added.transport)
                assertFalse(added.fromPlugin)
                val tried = caps.testMcpServer(name)
                assertFalse(tried.ok)
                println("the test of a dead server said: ${tried.error}")
                caps.setMcpServerEnabled(name, false)
                assertFalse(caps.mcpServers().first { it.name == name }.enabled)
            } finally {
                caps.removeMcpServer(name)
            }
            assertTrue(caps.mcpServers().none { it.name == name })

            // ---- one helper model pinned and put back
            val main = settings.auxiliaryModels().main
            val pinned = settings.setAuxiliaryModel("title_generation", main.provider, main.model)
            try {
                if (pinned.ok) {
                    val slot = settings.auxiliaryModels().tasks.first { it.task == "title_generation" }
                    assertEquals(main.provider to main.model, slot.provider to slot.model)
                } else {
                    println("pinning a helper model needs a confirmation here: ${pinned.confirmMessage}")
                }
            } finally {
                settings.setAuxiliaryModel("title_generation", SettingsApi.AUTOMATIC, "")
            }
            assertTrue(settings.auxiliaryModels().tasks.first { it.task == "title_generation" }.automatic)

            // ---- a key shared from the default profile reaches a profile that has none of its own
            val label = "talaria-live-test"
            for (stale in providers.sharedKeys().filter { it.label == label }) providers.removeSharedKey(stale)
            val before = providers.pool().firstOrNull { it.provider == spare.slug }?.entries.orEmpty().size
            providers.addSharedKey(spare.slug, "talaria-live-test-not-a-real-key", label)
            try {
                val shared = providers.sharedKeys().single { it.label == label }
                assertEquals(spare.slug, shared.provider)
                val seenFromWork = providers.pool().firstOrNull { it.provider == spare.slug }?.entries.orEmpty()
                println("a key shared from default: work had $before of its own for ${spare.slug}, and now lists ${seenFromWork.map { it.label + "/" + it.source }}")
                assertTrue("work falls back to the default profile's key", seenFromWork.any { it.label == label })
                println("work's models now include ${spare.slug}: " + settings.modelOptions().providers.any { it.slug == spare.slug })
            } finally {
                for (mine in providers.sharedKeys().filter { it.label == label }) providers.removeSharedKey(mine)
            }
            assertTrue(providers.sharedKeys().none { it.label == label })
            assertEquals(before, providers.pool().firstOrNull { it.provider == spare.slug }?.entries.orEmpty().size)

            // ---- a task that never runs: made with pins, changed, deleted
            val wanted = CronPins(main.provider, main.model, "low", listOf("bot-chat:work"))
            val job = ops.createCronJob("talaria live test", "say hi", "every 30d", wanted)
            try {
                ops.setCronJobEnabled(job.id, false)
                val read = ops.cronJobs().first { it.id == job.id }
                println("a task comes back as: profile=${read.profile} model=${read.model} provider=${read.provider} level=${read.reasoningEffort} deliver=${read.deliver}")
                assertEquals(wanted, pinsOf(read))
                val plain = ops.updateCronJob(job.id, read.name, read.prompt, "every 30d", pinUpdates(wanted, CronPins()), read.profile)
                assertEquals(CronPins(), pinsOf(ops.cronJobs().first { it.id == plain.id }))
                // A level the server does not know is refused in words.
                val refused = runCatching { ops.updateCronJob(job.id, read.name, read.prompt, "every 30d", mapOf("reasoning_effort" to "enormous"), read.profile) }.exceptionOrNull()
                assertTrue(refused.toString(), refused is HermesException.Server && refused.status == 400)
            } finally {
                ops.deleteCronJob(job.id)
            }
            assertTrue(ops.cronJobs().none { it.id == job.id })
        } finally {
            assertTrue("the server was told", session.signOut())
        }
    }

    /** The hub reaches the internet from the host, and installs for real: behind a switch of its own. */
    @Test
    fun browseTheHubAndInstallOneOfficialSkill() = runBlocking {
        assumeTrue("set TALARIA_LIVE_URL and TALARIA_LIVE_NETWORK=1 to run", url.isNotEmpty() && System.getenv("TALARIA_LIVE_NETWORK") == "1")
        val http = newHttpClient()
        val auth = AuthApi(http)
        val session = Session(auth, MemoryStore(), SignInFlow(auth), Dispatchers.Unconfined)
        session.restore()
        session.signIn(ServerAddress.parse(url), System.getenv("HERMES_DASHBOARD_BASIC_AUTH_USERNAME").orEmpty(), System.getenv("HERMES_DASHBOARD_BASIC_AUTH_PASSWORD").orEmpty())
        val caps = CapabilitiesApi(DashboardApi(http, session), "work")
        try {
            val front = caps.hubFront()
            val pick = front.featured.first { it.identifier !in front.installed }
            assertTrue(caps.hubSearch(pick.name).results.isNotEmpty())
            assertTrue(caps.hubPreview(pick.identifier).skillMd.isNotBlank())
            val scan = caps.hubScan(pick.identifier)
            println("scan of ${pick.identifier}: verdict=${scan.verdict} policy=${scan.policy} findings=${scan.findings.size}")
            assumeTrue("the scan does not allow this one", scan.installable)
            suspend fun wait(action: String?) {
                while (action != null && caps.actionStatus(action)?.running == true) kotlinx.coroutines.delay(1_000)
            }
            wait(caps.hubInstall(pick.identifier).follow)
            val installed = caps.hubFront().installed[pick.identifier]
            assertNotNull("installed", installed)
            wait(caps.hubUninstall(installed!!.name).follow)
            assertTrue(pick.identifier !in caps.hubFront().installed)
        } finally {
            session.signOut()
        }
    }
}
