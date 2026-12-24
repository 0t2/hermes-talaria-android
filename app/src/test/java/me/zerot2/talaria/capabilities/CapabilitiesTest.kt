package me.zerot2.talaria.capabilities

import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import me.zerot2.talaria.TestViewModels
import me.zerot2.talaria.auth.FakeDashboard
import me.zerot2.talaria.auth.FakeDashboard.Companion.json
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.SignedInFixture
import me.zerot2.talaria.chat.FakeGateway
import me.zerot2.talaria.chat.FakeRpcError
import me.zerot2.talaria.chat.ModelProvider
import me.zerot2.talaria.chat.SettingsApi
import me.zerot2.talaria.chat.ConfigIssue
import me.zerot2.talaria.chat.quotaOf
import me.zerot2.talaria.gateway.RpcException
import me.zerot2.talaria.net.HermesJson
import me.zerot2.talaria.net.newHttpClient
import me.zerot2.talaria.ops.CronJob
import me.zerot2.talaria.ops.CronPins
import me.zerot2.talaria.ops.DeliveryTarget
import me.zerot2.talaria.ops.OpsApi
import me.zerot2.talaria.ops.deliverRows
import me.zerot2.talaria.ops.pinUpdates
import me.zerot2.talaria.ops.pinsOf
import me.zerot2.talaria.ops.toggleDeliver
import me.zerot2.talaria.providers.CustomEndpoint
import me.zerot2.talaria.providers.EnvVar
import me.zerot2.talaria.providers.ProvidersApi
import me.zerot2.talaria.providers.keyProviders
import me.zerot2.talaria.ui.capabilities.CapabilitiesViewModel
import me.zerot2.talaria.ui.capabilities.HubViewModel
import me.zerot2.talaria.ui.more.CronViewModel
import me.zerot2.talaria.ui.providers.HelperModelsViewModel
import me.zerot2.talaria.ui.providers.ProvidersViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class CapabilitiesTest {
    private val fixture = SignedInFixture()
    private val server = fixture.dashboard
    private val caps = CapabilitiesApi(fixture.api, "work")
    private val providers = ProvidersApi(fixture.api, "work")
    private val settings = SettingsApi(fixture.api) { "work" }
    private val models = TestViewModels()

    /** Every request to a route registered with [on], as method, path, query and body. */
    private class Call(val method: String, val path: String, val profile: String?, val body: JsonObject?)

    private val calls = CopyOnWriteArrayList<Call>()

    private fun on(path: String, answer: (FakeDashboard.Asked) -> mockwebserver3.MockResponse) {
        server.routes[path] = { asked ->
            val text = asked.body.utf8()
            calls += Call(asked.method, path, asked.url.queryParameter("profile"), if (text.startsWith("{")) Json.parseToJsonElement(text).jsonObject else null)
            answer(asked)
        }
    }

    @Test
    fun testingAnMcpServerRequestsAFreshProbeAndAcceptsMissingCounts() = runBlocking {
        on("/api/mcp/servers/fixture/test") { request ->
            if (request.url.queryParameter("refresh") == "true") {
                json(200, """{"ok":true,"tools":[{"name":"list","description":"Lists items"}]}""")
            } else {
                json(400, """{"detail":"Expected refresh=true"}""")
            }
        }
        val result = caps.testMcpServer("fixture")
        assertTrue(result.ok)
        assertEquals("list", result.tools.single().name)
        val request = calls.single()
        assertEquals("POST", request.method)
        assertEquals("work", request.profile)
    }

    @Test
    fun aServerToolFilterIsOfferedOnlyWhereTheRouteAnswersAndSavedAsTheServerTakesIt() = runBlocking {
        // Hermes 1.0.0 turns down an empty name before it looks at anything.
        on("/api/mcp/servers/git/tools") { asked ->
            val body = Json.parseToJsonElement(asked.body.utf8()).jsonObject
            when {
                body["include"].toString() == "[\"\"]" -> json(400, """{"detail":"tools.include entries must be non-empty strings"}""")
                else -> json(200, """{"ok":true,"name":"git","tools":{"exclude":["write"]}}""")
            }
        }
        assertTrue(caps.mcpToolsOffered("git"))
        assertFalse(caps.mcpToolsRouteMissing)

        val saved = caps.setMcpTools("git", McpToolFilter().with("write", on = false))
        assertEquals(McpToolFilter(exclude = listOf("write")), saved)
        val put = calls.last()
        assertEquals("PUT", put.method)
        assertEquals("work", put.profile)
        assertEquals("""{"exclude":["write"],"profile":"work"}""", put.body.toString())

        // An include list is sent as one, even when empty.
        caps.setMcpTools("git", McpToolFilter(include = emptyList()))
        assertEquals("""{"include":[],"profile":"work"}""", calls.last().body.toString())
    }

    @Test
    fun anOlderHermesIsAskedAboutTheToolFilterOnce() = runBlocking {
        // Hermes 0.23.6: only its web pages match the path, and only for GET.
        on("/api/mcp/servers/git/tools") { json(405, """{"detail":"Method Not Allowed"}""") }
        assertFalse(caps.mcpToolsOffered("git"))
        assertTrue(caps.mcpToolsRouteMissing)
        assertFalse(caps.mcpToolsOffered("other"))
        assertEquals("remembered for the sign-in", 1, calls.size)
    }

    @Test
    fun aManagedToolSettingIsRefusedInWords() = runBlocking {
        on("/api/mcp/servers/git/tools") { json(403, """{"detail":"MCP tool setting 'mcp_servers.git.tools' is administrator-managed"}""") }
        try {
            caps.setMcpTools("git", McpToolFilter(exclude = listOf("write")))
            throw AssertionError("expected a refusal")
        } catch (_: McpToolsManaged) {
        }
    }

    @Test
    fun theServerListCarriesEachServersToolFilter() = runBlocking {
        on("/api/mcp/servers") {
            json(200, """{"servers":[{"name":"a","tools":{"exclude":["x"],"prompts":false}},{"name":"b","tools":null},{"name":"c","plugin":"p","source":"plugin","tools":{"include":["y"]}}]}""")
        }
        val servers = caps.mcpServers().associateBy { it.name }
        assertEquals(McpToolFilter(exclude = listOf("x")), servers.getValue("a").toolFilter)
        assertNull(servers.getValue("b").toolFilter)
        assertEquals(McpToolFilter(include = listOf("y")), servers.getValue("c").toolFilter)
    }

    @Test
    fun configIssuesAreReadErrorsFirstAndNothingWhereTheServerHasNoSuchCheck() = runBlocking {
        on("/api/config/issues") {
            json(200, """{"issues":[{"severity":"warning","message":"Unknown timezone","hint":"Use an IANA name"},{"severity":"error","message":"custom_providers[0] has no base_url","hint":""},{"severity":"warning","message":" ","hint":"x"}]}""")
        }
        val issues = settings.configIssues()
        assertEquals(listOf("custom_providers[0] has no base_url", "Unknown timezone"), issues.map { it.message })
        assertTrue(issues[0].isError)
        assertEquals("Use an IANA name", issues[1].hint)
        assertEquals("work", calls.last().profile)

        on("/api/config/issues") { json(503, """{"detail":"config backend unavailable"}""") }
        assertEquals(emptyList<ConfigIssue>(), settings.configIssues())
    }

    @Test
    fun anOlderHermesHasNoConfigIssuesAndIsAskedOnce() = runBlocking {
        on("/api/config/issues") { json(404, """{"detail":"No such API endpoint: /api/config/issues"}""") }
        assertTrue(settings.configIssues().isEmpty())
        assertTrue(settings.configIssues().isEmpty())
        assertEquals(1, calls.size)
    }

    private fun waitUntil(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) throw AssertionError("Timed out waiting until $what")
            Thread.sleep(10)
        }
    }

    @Before
    fun setUp() = models.setUp()

    @After
    fun tearDown() {
        try {
            models.tearDown()
        } finally {
            server.close()
        }
    }

    @Test
    fun theListsAreReadAsTheServerSendsThem() = runBlocking {
        // Bare arrays and wrapped lists, with keys the app has no use for.
        on("/api/skills") { json(200, """[{"name":"codex","description":"Delegate","category":"agents","locked":false,"enabled":true,"usage":0,"provenance":"bundled","new_key":1}]""") }
        on("/api/tools/toolsets") { json(200, """[{"name":"web","label":"Web","description":"d","platform":"cli","platform_label":"CLI","enabled":true,"available":true,"configured":false,"tools":["web_search"]}]""") }
        on("/api/mcp/servers") { json(200, """{"servers":[{"name":"git","transport":"http","url":"https://mcp.example","command":null,"args":[],"auth":"oauth","enabled":true,"tools":null,"source":"config","plugin":null,"env":{"TOKEN":"s3cret"}},{"name":"pl","transport":"stdio","command":"x","plugin":"kanban"}]}""") }
        on("/api/dashboard/plugins/hub") { json(200, """{"plugins":[{"name":"a","version":"1.0","runtime_status":"enabled","user_hidden":false},{"name":"h","user_hidden":true}],"providers":{}}""") }
        assertEquals("bundled", caps.skills().single().provenance)
        assertFalse(caps.toolsets().single().configured)
        val servers = caps.mcpServers()
        assertEquals(listOf(false, true), servers.map { it.fromPlugin })
        // A server's env can hold secrets: it is not read, and so not there to be shown.
        assertFalse(servers.toString(), "s3cret" in servers.toString())
        assertEquals(listOf("a"), caps.plugins().map { it.name })
        assertTrue(calls.all { it.profile == "work" })
    }

    @Test
    fun everyCallNamesItsProfileInTheAddressAndInTheBody() = runBlocking {
        on("/api/skills/toggle") { json(200, """{"ok":true}""") }
        on("/api/tools/toolsets/web") { json(200, """{"ok":true,"post_setup_started":null}""") }
        on("/api/mcp/servers/git/enabled") { json(200, """{"ok":true}""") }
        on("/api/mcp/servers") { json(200, """{"name":"new"}""") }
        on("/api/env") { json(200, """{"ok":true}""") }
        on("/api/providers/custom-endpoints") { json(200, """{"ok":true}""") }
        caps.setSkillEnabled("codex", false)
        assertFalse(caps.setToolsetEnabled("web", true).setupStarted)
        caps.setMcpServerEnabled("git", false)
        caps.addMcpServer("new", "https://mcp.example", null, emptyList(), "header", "tok")
        providers.setKey("OPENROUTER_API_KEY", "sk-1")
        providers.removeKey("OPENROUTER_API_KEY")
        providers.addEndpoint("Local", "http://localhost:1234/v1", "m", "")
        assertEquals(7, calls.size)
        for (call in calls) {
            assertEquals(call.path, "work", (call.body!!["profile"] as JsonPrimitive).content)
            // Removing a key takes what to remove in a body; everything else also says it in the address.
            if (call.method != "DELETE") assertEquals(call.path, "work", call.profile)
        }
        val removal = calls.single { it.method == "DELETE" }
        assertEquals("OPENROUTER_API_KEY", (removal.body!!["key"] as JsonPrimitive).content)
        val added = calls.single { it.path == "/api/mcp/servers" }.body!!
        assertEquals("tok", (added["bearer_token"] as JsonPrimitive).content)
        assertNull(added["command"])
        assertTrue((calls.single { it.method == "PUT" && it.path == "/api/env" }.body!!["provider_setup"] as JsonPrimitive).content.toBoolean())
    }

    @Test
    fun aPluginSwitchNamesNoProfileBecauseTheServerWouldIgnoreIt() = runBlocking {
        on("/api/dashboard/agent-plugins/browser/use/enable") { json(200, """{"ok":true}""") }
        caps.setPluginEnabled("browser/use", true)
        assertNull(calls.single().profile)
        assertNull(calls.single().body?.get("profile"))
        // And the screen offers the switch only for the profile the dashboard itself runs as.
        assertTrue(models.track(CapabilitiesViewModel(CapabilitiesApi(fixture.api, "default"), ownProfile = "default")).pluginsWritable)
        assertFalse(models.track(CapabilitiesViewModel(caps, ownProfile = "default")).pluginsWritable)
        assertTrue(models.track(CapabilitiesViewModel(CapabilitiesApi(fixture.api, null), ownProfile = "custom")).pluginsWritable)
    }

    /** A row of `plugins.manage`, with two on/off settings and one of another kind. */
    private fun pluginRow(key: String, status: String = "enabled", sounds: Boolean = true, badge: Boolean = false) =
        """{"key":"$key","name":"demo-plugin","status":"$status","install_dir":"/plugins/$key","settings_schema":[
            {"key":"sounds","type":"boolean","label":"Sounds","description":"Plays a sound","required":false,"value":$sounds,"default":true},
            {"key":"badge","type":"boolean","label":"","description":"","required":false,"value":$badge},
            {"key":"limit","type":"number","label":"Limit","description":"","required":false,"value":3}]}"""

    /** The Plugins tab of the profile `work`, with the plugins the REST list has. */
    private fun pluginsModel(ownProfile: String, plugins: () -> String): CapabilitiesViewModel {
        on("/api/skills") { json(200, "[]") }
        on("/api/tools/toolsets") { json(200, "[]") }
        on("/api/mcp/servers") { json(200, """{"servers":[]}""") }
        on("/api/dashboard/plugins/hub") { json(200, """{"plugins":[${plugins()}]}""") }
        return models.track(CapabilitiesViewModel(caps, ownProfile, settingsApi = PluginSettingsApi(fixture.session, newHttpClient(), "work")))
    }

    private fun hubRow(key: String, status: String = "enabled") = """{"name":"demo-plugin","path":"/plugins/$key","runtime_status":"$status"}"""

    @Test
    fun pluginsFromARepositoryComeFirstAndTheBundledOnesLast() = runBlocking {
        on("/api/dashboard/plugins/hub") {
            json(200, """{"plugins":[{"name":"web-exa","source":"bundled"},{"name":"basic","source":"bundled"},{"name":"zeta","source":"user"},{"name":"demo-plugin","source":"git"}]}""")
        }
        assertEquals(listOf("demo-plugin", "zeta", "web-exa", "basic"), caps.plugins().map { it.name })
    }

    @Test
    fun onlyTheOnOffSettingsOfEnabledPluginsAreRead() = runBlocking {
        val gateway = FakeGateway().also { server.gateway = it }
        gateway.handler = { _, _ ->
            """{"plugins":[${pluginRow("demo-plugin")},${pluginRow("tools/demo-plugin", status = "disabled")},{"key":"plain","name":"plain","status":"enabled","install_dir":"/plugins/plain"},
                {"key":"example","name":"example","status":"enabled","install_dir":"/plugins/example","settings_schema":[{"key":"a","type":"boolean","value":null,"default":true},{"key":"b","type":"boolean"}]}]}"""
        }
        val read = PluginSettingsApi(fixture.session, newHttpClient(), "work").read()!!
        assertEquals(listOf("demo-plugin", "example"), read.map { it.key })
        assertEquals(listOf(PluginSwitch("sounds", "Sounds", "Plays a sound", true), PluginSwitch("badge", "badge", "", false)), read[0].switches)
        assertEquals("the default stands in for a missing value", listOf(true, false), read[1].switches.map { it.on })
        assertEquals("""{"action":"list","profile":"work"}""", gateway.calls("plugins.manage").single().toString())
        PluginSettingsApi(fixture.session, newHttpClient(), null).read()
        assertEquals("""{"action":"list"}""", gateway.calls("plugins.manage").last().toString())
    }

    @Test
    fun aPluginSettingIsSavedInTheShownProfileAndGoesBackWhenRefused() {
        val gateway = FakeGateway().also { server.gateway = it }
        val answer = CountDownLatch(1)
        gateway.handler = { _, params ->
            when {
                params["action"].toString() == "\"list\"" -> """{"plugins":[${pluginRow("demo-plugin")},${pluginRow("tools/demo-plugin")}]}"""
                "sounds" in params["values"].toString() -> {
                    answer.await(5, TimeUnit.SECONDS)
                    throw FakeRpcError(4021, "administrator-managed")
                }
                else -> """{"ok":true,"name":"tools/demo-plugin","written":["badge"],"plugin":${pluginRow("tools/demo-plugin", badge = true)}}"""
            }
        }
        // Another profile than the dashboard's own: the plugin itself cannot be switched there, its settings can.
        val model = pluginsModel(ownProfile = "default") { hubRow("tools/demo-plugin") }
        waitUntil("the settings are read") { model.plugins.isNotEmpty() && model.settingsOf(model.plugins.single()) != null }
        assertFalse(model.pluginsWritable)
        fun settings() = model.settingsOf(model.plugins.single())!!
        assertEquals("found by its folder, not by its name", "tools/demo-plugin", settings().key)
        val (sounds, badge) = settings().switches

        model.setPluginSetting(settings(), sounds, false)
        model.setPluginSetting(settings(), badge, true)
        model.setPluginSetting(settings(), badge, false)
        assertEquals("shown at once", false, model.saving(settings(), sounds))
        assertEquals("a switch being saved takes no second change", true, model.saving(settings(), badge))
        answer.countDown()
        waitUntil("the refused one goes back") { model.saving(settings(), sounds) == null }
        assertTrue(settings().switches[0].on)
        waitUntil("the other one is saved") { model.saving(settings(), badge) == null }
        assertEquals(listOf(true, true), settings().switches.map { it.on })
        assertEquals(
            listOf("sounds" to false, "badge" to true).map { (key, on) -> """{"action":"settings","profile":"work","key":"tools/demo-plugin","values":{"$key":$on}}""" },
            gateway.calls("plugins.manage").drop(1).map { it.toString() },
        )
    }

    @Test
    fun aRefusedPluginSettingShowsTheReason() {
        val gateway = FakeGateway().also { server.gateway = it }
        gateway.handler = { _, params ->
            if (params["action"].toString() == "\"list\"") """{"plugins":[${pluginRow("demo-plugin")}]}""" else throw FakeRpcError(4021, "administrator-managed")
        }
        val model = pluginsModel(ownProfile = "work") { hubRow("demo-plugin") }
        waitUntil("the settings are read") { model.plugins.isNotEmpty() && model.settingsOf(model.plugins.single()) != null }
        val settings = model.settingsOf(model.plugins.single())!!
        model.setPluginSetting(settings, settings.switches[0], false)
        waitUntil("the refusal is shown") { model.actionError != null }
        assertEquals("administrator-managed", (model.actionError as RpcException).message)
    }

    @Test
    fun aHermesWithoutPluginSettingsShowsNoneAndNoError() = runBlocking {
        val gateway = FakeGateway().also { server.gateway = it }
        gateway.handler = { _, _ -> throw FakeRpcError(-32601, "unknown method: plugins.manage") }
        assertEquals(emptyList<PluginSettings>(), PluginSettingsApi(fixture.session, newHttpClient(), "work").read())
        val model = pluginsModel(ownProfile = "work") { hubRow("demo-plugin") }
        waitUntil("the settings were asked for") { model.loaded && gateway.calls("plugins.manage").size == 2 && gateway.openConnections == 0 }
        assertNull(model.settingsOf(model.plugins.single()))
        assertNull(model.error)
        assertNull(model.actionError)
    }

    @Test
    fun aPluginSwitchedOffSaysThatTheGatewayHasToRestartAndLosesItsSettings() {
        val gateway = FakeGateway().also { server.gateway = it }
        var status = "enabled"
        var unchanged = false
        gateway.handler = { _, _ -> """{"plugins":[${pluginRow("demo-plugin", status)}]}""" }
        on("/api/dashboard/agent-plugins/demo-plugin/disable") {
            status = "disabled"
            json(200, """{"ok":true,"name":"demo-plugin","unchanged":$unchanged,"restart_required":${!unchanged}}""")
        }
        on("/api/dashboard/agent-plugins/demo-plugin/enable") {
            status = "enabled"
            json(200, """{"ok":true,"name":"demo-plugin","unchanged":false,"restart_required":false}""")
        }
        val model = pluginsModel(ownProfile = "work") { hubRow("demo-plugin", status) }
        fun settings() = model.plugins.singleOrNull()?.let(model::settingsOf)
        waitUntil("the settings are read") { settings() != null }
        assertEquals(emptySet<String>(), model.restartNeeded)

        model.setPlugin(model.plugins.single(), false)
        waitUntil("it is off") { model.plugins.single().runtimeStatus == "disabled" }
        assertEquals(setOf("demo-plugin"), model.restartNeeded)
        assertNull(settings())

        // Switched off twice: the second answer says that nothing changed, and the restart is still to come.
        unchanged = true
        val before = calls.count { it.path == "/api/dashboard/plugins/hub" }
        model.setPlugin(model.plugins.single(), false)
        waitUntil("the list is read again") { calls.count { it.path == "/api/dashboard/plugins/hub" } > before }
        assertEquals(setOf("demo-plugin"), model.restartNeeded)

        val reads = gateway.calls("plugins.manage").size
        model.setPlugin(model.plugins.single(), true)
        waitUntil("its settings are read again") { settings() != null && gateway.calls("plugins.manage").size > reads }
        assertEquals(emptySet<String>(), model.restartNeeded)
    }

    @Test
    fun aStoredKeyIsNeverPartOfWhatTheAppHolds() = runBlocking {
        on("/api/env") { json(200, """{"OPENROUTER_API_KEY":{"is_set":true,"redacted_value":"sk-or…9f2c","description":"d","url":"https://openrouter.ai","category":"provider","is_password":true,"provider":"openrouter","provider_label":"OpenRouter","provider_primary":true},"OPENROUTER_BASE_URL":{"is_set":false,"redacted_value":null,"category":"provider","provider":"openrouter","provider_primary":false},"TELEGRAM_TOKEN":{"is_set":true,"category":"messaging","provider":"","provider_primary":false},"GLM_API_KEY":{"is_set":false,"category":"provider","provider":"zai","provider_label":"Z.AI","provider_primary":true}}""") }
        val env = providers.env()
        assertFalse(env.toString(), "9f2c" in env.toString())
        assertTrue(EnvVar::class.java.declaredFields.none { "redacted" in it.name.lowercase() || "value" in it.name.lowercase() })
        // One row per provider that takes a key: the key itself, not its other settings; those with a key first.
        val keys = keyProviders(env)
        assertEquals(listOf("OPENROUTER_API_KEY", "GLM_API_KEY"), keys.map { it.variable })
        assertEquals(listOf(true, false), keys.map { it.isSet })
        assertEquals("OpenRouter", keys[0].label)
    }

    @Test
    fun aCustomEndpointIsMadeTheDefaultModelOfTheProfileTheScreenIsFor() {
        // The same route and answer in Hermes 0.23.6 and 1.0.0: the profile's model setting changes.
        on("/api/providers/custom-endpoints/local-box/activate") { json(200, """{"ok":true,"provider":"local-box","model":"qwen3"}""") }
        on("/api/providers/custom-endpoints/gone/activate") { json(404, """{"detail":"custom endpoint not found"}""") }
        val endpoint = CustomEndpoint("local-box", "Local box", "http://localhost:8080/v1", "qwen3")
        val model = models.track(ProvidersViewModel(providers, settings))
        model.activateEndpoint(endpoint)
        waitUntil("the endpoint is the default") { model.activated != null }
        assertEquals(endpoint, model.activated)
        val call = calls.single { it.path.endsWith("/activate") }
        assertEquals("POST", call.method)
        assertEquals("work", call.profile)
        model.dismissActivated()
        assertNull(model.activated)

        model.activateEndpoint(endpoint.copy(id = "gone"))
        waitUntil("the refusal is shown") { model.actionError != null }
        assertEquals(404, (model.actionError as HermesException.Server).status)
        assertNull(model.activated)
    }

    @Test
    fun aRefusalOfARequestThatCarriedAKeyDoesNotRepeatTheKey() = runBlocking {
        // A validation error can echo what was sent.
        on("/api/env") { json(422, """{"detail":[{"type":"string_too_long","loc":["body","value"],"msg":"too long","input":"sk-very-secret"}]}""") }
        on("/api/providers/validate") { json(422, """{"detail":[{"input":"sk-very-secret"}]}""") }
        val failed = runCatching { providers.setKey("OPENROUTER_API_KEY", "sk-very-secret") }.exceptionOrNull()
        assertTrue(failed is SecretRefused)
        assertFalse("sk-very-secret" in failed.toString() + failed?.message)
        assertTrue(runCatching { providers.checkKey("OPENROUTER_API_KEY", "sk-very-secret") }.exceptionOrNull() is SecretRefused)
        // The screen shows a message of its own.
        val model = models.track(ProvidersViewModel(providers, settings))
        model.saveKey("OPENROUTER_API_KEY", "sk-very-secret")
        waitUntil("the refusal is shown") { model.actionError != null }
        val shown = model.actionError as HermesException.Server
        assertEquals(422, shown.status)
        assertNull(shown.detail)
        assertFalse("sk-very-secret" in shown.toString() + shown.message)
    }

    @Test
    fun aHelperModelIsSetForOneNamedSlotAndNeverForAllByAccident() = runBlocking {
        on("/api/model/set") { json(200, """{"ok":true,"scope":"auxiliary","tasks":["title_generation"],"stale_aux":[]}""") }
        // To the server an empty slot name means every slot: it never gets one.
        for (blank in listOf("", "  ", "__reset__")) assertTrue(runCatching { settings.setAuxiliaryModel(blank, "zai", "glm") }.exceptionOrNull() is IllegalArgumentException)
        assertTrue(calls.isEmpty())
        settings.setAuxiliaryModel("title_generation", "zai", "glm-5.3-flash")
        settings.setAuxiliaryModel("title_generation", SettingsApi.AUTOMATIC, "")
        settings.resetAuxiliaryModels()
        val (pin, automatic, reset) = calls.map { it.body!! }
        assertEquals("title_generation", (pin["task"] as JsonPrimitive).content)
        assertEquals("auxiliary", (pin["scope"] as JsonPrimitive).content)
        assertEquals("auto", (automatic["provider"] as JsonPrimitive).content)
        assertEquals("", (automatic["model"] as JsonPrimitive).content)
        assertTrue("reasoning_effort" in automatic)
        // A reset still names a provider and a model: both are required in every body.
        assertEquals("__reset__", (reset["task"] as JsonPrimitive).content)
        assertTrue("provider" in reset && "model" in reset)
        assertTrue(calls.all { it.profile == "work" && (it.body!!["profile"] as JsonPrimitive).content == "work" })
    }

    @Test
    fun anExpensiveHelperModelIsConfirmedAsTheMainOneIs() {
        on("/api/model/auxiliary") { json(200, """{"tasks":[{"task":"vision","provider":"auto","model":"","base_url":"","reasoning_effort":null,"local_endpoint":false},{"task":"x_plugin","provider":"zai","model":"glm","label":"Plugin slot","hint":"h"}],"main":{"provider":"zai","model":"glm"}}""") }
        on("/api/model/options") { json(200, """{"providers":[{"slug":"zai","name":"Z.AI","models":["glm","glm-big"]}],"model":"glm","provider":"zai"}""") }
        on("/api/model/set") { asked ->
            val confirmed = "confirm_expensive_model" in asked.body.utf8()
            json(200, if (confirmed) """{"ok":true}""" else """{"ok":false,"confirm_required":true,"confirm_message":"This model is expensive."}""")
        }
        val model = models.track(HelperModelsViewModel(settings))
        waitUntil("the slots are read") { model.tasks.size == 2 }
        assertTrue(model.tasks[0].automatic)
        assertFalse(model.tasks[1].automatic)
        model.open(model.tasks[0])
        waitUntil("the models are offered") { model.picking?.second?.options != null }
        model.pick("zai", "glm-big")
        waitUntil("the server asks first") { model.picking?.second?.confirm != null }
        assertEquals("This model is expensive.", model.picking!!.second.confirm!!.message)
        model.pick("zai", "glm-big", confirmed = true)
        waitUntil("the pick is applied") { model.picking == null }
    }

    @Test
    fun aChangeOfMainModelSaysWhichHelpersStillUseAnotherProvider() = runBlocking {
        on("/api/model/set") { json(200, """{"ok":true,"provider":"zai","model":"glm","stale_aux":[{"task":"vision","provider":"openrouter"},{"task":"compression","provider":"openrouter"}]}""") }
        assertEquals(2, settings.setDefaultModel("zai", "glm").staleAux.size)
    }

    @Test
    fun aTestedServersToolsAreSwitchedOneByOneOnlyWhereTheServerCanSaveThem() {
        var filter = "null"
        on("/api/skills") { json(200, "[]") }
        on("/api/tools/toolsets") { json(200, "[]") }
        on("/api/mcp/servers") { json(200, """{"servers":[{"name":"git","transport":"http","tools":$filter}]}""") }
        on("/api/dashboard/plugins/hub") { json(200, """{"plugins":[]}""") }
        on("/api/mcp/servers/git/test") { json(200, """{"ok":true,"tools":[{"name":"read"},{"name":"write"}]}""") }
        on("/api/mcp/servers/git/tools") { asked ->
            val body = Json.parseToJsonElement(asked.body.utf8()).jsonObject
            if (body["include"].toString() == "[\"\"]") {
                json(400, """{"detail":"tools.include entries must be non-empty strings"}""")
            } else {
                filter = """{"exclude":["write"]}"""
                json(200, """{"ok":true,"name":"git","tools":{"exclude":["write"]}}""")
            }
        }
        val model = models.track(CapabilitiesViewModel(caps, ownProfile = "default"))
        waitUntil("the lists are read") { model.loaded && model.servers.isNotEmpty() }
        model.test(model.servers.single())
        waitUntil("the test is over") { model.test?.second != null }
        assertEquals("git", model.toolSwitches)

        model.setTool(model.servers.single(), "write", on = false)
        waitUntil("the servers are read again") { model.servers.single().toolFilter != null }
        assertEquals("""{"exclude":["write"],"profile":"work"}""", calls.last { it.method == "PUT" }.body.toString())
        assertFalse(model.servers.single().toolFilter!!.allows("write"))
        assertNull(model.toolError)
        model.closeTest()
        assertNull(model.toolSwitches)
    }

    @Test
    fun anOlderHermesShowsATestedServersToolsWithoutSwitches() {
        on("/api/skills") { json(200, "[]") }
        on("/api/tools/toolsets") { json(200, "[]") }
        on("/api/mcp/servers") { json(200, """{"servers":[{"name":"git","transport":"http"}]}""") }
        on("/api/dashboard/plugins/hub") { json(200, """{"plugins":[]}""") }
        on("/api/mcp/servers/git/test") { json(200, """{"ok":true,"tools":[{"name":"read"}]}""") }
        on("/api/mcp/servers/git/tools") { json(405, """{"detail":"Method Not Allowed"}""") }
        val model = models.track(CapabilitiesViewModel(caps, ownProfile = "default"))
        waitUntil("the lists are read") { model.loaded && model.servers.isNotEmpty() }
        model.test(model.servers.single())
        waitUntil("the test is over") { model.test?.second != null }
        assertNull(model.toolSwitches)
        assertTrue(model.test!!.second!!.ok)
        assertNull("nothing to show the user", model.actionError)
    }

    @Test
    fun aJobOnTheHostIsFollowedUntilItEndsAndTheListIsReadAgain() {
        var asked = 0
        var lists = 0
        on("/api/skills") { lists++; json(200, "[]") }
        on("/api/tools/toolsets") { json(200, """[{"name":"browser","enabled":false}]""") }
        on("/api/mcp/servers") { json(200, """{"servers":[]}""") }
        on("/api/dashboard/plugins/hub") { json(200, """{"plugins":[]}""") }
        on("/api/tools/toolsets/browser") { json(200, """{"ok":true,"post_setup_started":"tools-post-setup"}""") }
        on("/api/actions/tools-post-setup/status") {
            asked++
            json(200, """{"name":"tools-post-setup","running":${asked < 3},"exit_code":${if (asked < 3) "null" else "0"},"pid":1,"lines":["step $asked"]}""")
        }
        val model = models.track(CapabilitiesViewModel(caps, ownProfile = "default", pollMillis = 5))
        waitUntil("the lists are read") { model.loaded }
        model.setToolset(model.toolsets.single(), true, "Setting up")
        waitUntil("the job is over") { model.jobs.job?.running == false }
        assertEquals(listOf("step 3"), model.jobs.job!!.lines)
        assertEquals("Setting up", model.jobs.job!!.title)
        waitUntil("the lists are read again") { lists >= 3 }
        model.jobs.dismiss()
        assertNull(model.jobs.job)
    }

    @Test
    fun aJobTheServerNoLongerKnowsIsOverWithItsOutcomeUnknown() = runBlocking {
        // After a restart of the dashboard the name is gone.
        on("/api/actions/skills-install-x-1/status") { json(404, """{"detail":"Unknown action: skills-install-x-1"}""") }
        assertNull(caps.actionStatus("skills-install-x-1"))
        on("/api/skills/hub/sources") { json(200, """{"sources":[],"featured":[],"installed":{}}""") }
        on("/api/skills/hub/preview") { json(200, """{"name":"x","identifier":"official/x","skill_md":"# X"}""") }
        on("/api/skills/hub/scan") { json(200, """{"verdict":"safe","policy":"allow","findings":[]}""") }
        on("/api/skills/hub/install") { json(200, """{"ok":true,"pid":7,"name":"skills-install-x-1"}""") }
        val hub = models.track(HubViewModel(caps, pollMillis = 5))
        hub.open(HubSkill(name = "x", identifier = "official/x"))
        waitUntil("the scan is in") { hub.detail?.scan != null }
        hub.install("Installing")
        waitUntil("the wait ends") { hub.jobs.job?.running == false }
        // And the front page was read again, to learn what happened.
        waitUntil("the front is read again") { calls.count { it.path == "/api/skills/hub/sources" } >= 2 }
    }

    @Test
    fun onlyASkillTheHostsScanAllowsOutrightIsInstalledFromThePhone() {
        on("/api/skills/hub/sources") { json(200, """{"sources":[{"id":"official","label":"Official","searchable":true}],"index_available":true,"featured":[{"name":"f","identifier":"official/f","trust_level":"builtin","tags":["a"]}],"installed":{"official/old":{"name":"old","trust_level":"builtin","scan_verdict":"safe"}}}""") }
        on("/api/skills/hub/preview") { json(200, """{"name":"risky","identifier":"gh/risky","skill_md":"# R","files":["SKILL.md"]}""") }
        var policy = "block"
        on("/api/skills/hub/scan") { json(200, """{"verdict":"caution","summary":"s","policy":"$policy","policy_reason":"community + caution","findings":[{"severity":"high","category":"exec","file":"run.sh","line":3,"description":"curl | sh"}],"severity_counts":{"high":1},"tier1":{}}""") }
        on("/api/skills/hub/install") { json(200, """{"ok":true,"pid":7,"name":"n"}""") }
        on("/api/actions/n/status") { json(200, """{"running":false,"exit_code":0,"lines":[]}""") }
        val hub = models.track(HubViewModel(caps, pollMillis = 5))
        waitUntil("the front is read") { hub.loaded }
        assertEquals(mapOf("official/old" to "old"), hub.installed)
        for (refused in listOf("block", "ask", "")) {
            policy = refused
            hub.open(HubSkill(name = "risky", identifier = "gh/risky"))
            waitUntil("the scan is in") { hub.detail?.scan != null }
            assertFalse(refused, hub.detail!!.scan!!.installable)
            assertEquals("curl | sh", hub.detail!!.scan!!.findings.single().description)
            hub.install("Installing")
            assertNotNull("still open: nothing was started", hub.detail)
            hub.close()
        }
        assertTrue(calls.none { it.path == "/api/skills/hub/install" })
        policy = "allow"
        hub.open(HubSkill(name = "risky", identifier = "gh/risky"))
        waitUntil("the scan is in") { hub.detail?.scan != null }
        hub.install("Installing")
        waitUntil("the install is asked for") { calls.any { it.path == "/api/skills/hub/install" } }
        assertEquals("gh/risky", (calls.last { it.path == "/api/skills/hub/install" }.body!!["identifier"] as JsonPrimitive).content)
    }

    @Test
    fun aSearchOfTheHubWaitsForTheTypingToStopAndSaysWhenSourcesWereSilent() {
        on("/api/skills/hub/sources") { json(200, """{"featured":[],"installed":{}}""") }
        on("/api/skills/hub/search") { asked -> json(200, """{"results":[{"name":"${asked.url.queryParameter("q")}","identifier":"a/b"}],"source_counts":{},"timed_out":["github"],"installed":{}}""") }
        val hub = models.track(HubViewModel(caps, searchDelayMillis = 60))
        for (typed in listOf("g", "gi", "git", "gith")) hub.onQuery(typed)
        waitUntil("the results are in") { hub.results != null && !hub.searching }
        assertEquals(1, calls.count { it.path == "/api/skills/hub/search" })
        assertEquals("gith", hub.results!!.single().name)
        assertTrue(hub.incomplete)
        hub.onQuery("")
        assertNull(hub.results)
    }

    @Test
    fun aSignInToAnMcpServerIsFollowedAndGivenUpWhenTheScreenCloses() {
        on("/api/skills") { json(200, "[]") }
        on("/api/tools/toolsets") { json(200, "[]") }
        on("/api/mcp/servers") { json(200, """{"servers":[{"name":"git","transport":"http","url":"https://mcp.example","auth":"oauth"}]}""") }
        on("/api/dashboard/plugins/hub") { json(200, """{"plugins":[]}""") }
        var approve = false
        on("/api/mcp/servers/git/auth") { json(200, """{"flow_id":"f1","server_name":"git","status":"authorization_required","authorization_url":"https://id.example/authorize?x=1","error":null}""") }
        on("/api/mcp/oauth/flows/f1") { asked ->
            if (asked.method == "DELETE") json(200, """{"ok":true}""") else json(200, """{"flow_id":"f1","status":"${if (approve) "approved" else "pending"}","authorization_url":null}""")
        }
        val model = models.track(CapabilitiesViewModel(caps, ownProfile = "default", pollMillis = 5))
        waitUntil("the lists are read") { model.loaded }
        model.signIn(model.servers.single())
        waitUntil("there is a page to open") { model.signInUrl != null }
        assertEquals("https://id.example/authorize?x=1", model.signInUrl)
        model.signInShown()
        assertNull(model.signInUrl)
        // Closed while it still waits: given up on the server, or the next try would be refused.
        waitUntil("it is being followed") { model.signIn?.status == "pending" }
        model.closeSignIn()
        waitUntil("the sign-in is given up") { calls.any { it.method == "DELETE" && it.path == "/api/mcp/oauth/flows/f1" } }
        // The next one is seen through.
        approve = true
        model.signIn(model.servers.single())
        waitUntil("it is approved") { model.signIn?.status == "approved" }
        model.closeSignIn()
        Thread.sleep(50)
        assertEquals(1, calls.count { it.method == "DELETE" })
        // Hermes 1.0.0 finds a flow only under the profile it was started for.
        val flowCalls = calls.filter { it.path.startsWith("/api/mcp/oauth/flows/") || it.path == "/api/mcp/servers/git/auth" }
        assertTrue(flowCalls.any { it.method == "GET" } && flowCalls.any { it.method == "DELETE" })
        assertEquals(listOf("work"), flowCalls.map { it.profile }.distinct())
    }

    @Test
    fun aSecondSignInToTheSameServerSaysWhyItCannotStart() {
        on("/api/skills") { json(200, "[]") }
        on("/api/tools/toolsets") { json(200, "[]") }
        on("/api/mcp/servers") { json(200, """{"servers":[{"name":"git","transport":"http","auth":"oauth"}]}""") }
        on("/api/dashboard/plugins/hub") { json(200, """{"plugins":[]}""") }
        on("/api/mcp/servers/git/auth") { json(409, """{"detail":"An OAuth flow for 'git' is already in progress"}""") }
        val model = models.track(CapabilitiesViewModel(caps, ownProfile = "default", pollMillis = 5))
        waitUntil("the lists are read") { model.loaded }
        model.signIn(model.servers.single())
        waitUntil("the refusal is shown") { model.signIn?.status == "error" }
        assertTrue("already in progress" in model.signIn!!.error.orEmpty())
    }

    @Test
    fun aTaskCreatedWithAThinkingLevelIsMadeAndThenChanged() = runBlocking {
        val ops = OpsApi(fixture.api) { "work" }
        on("/api/cron/jobs") { json(200, """{"id":"j1","name":"n","prompt":"p","profile":"work","deliver":"local"}""") }
        on("/api/cron/jobs/j1") { json(200, """{"id":"j1","reasoning_effort":"low","model":"glm","provider":"zai","deliver":["local","bot-chat:work"]}""") }
        // Creating takes a model and a destination, and no thinking level.
        val made = ops.createCronJob("n", "p", "every 1d", CronPins(provider = "zai", model = "glm", level = "low", deliver = listOf("bot-chat:work")))
        assertEquals(listOf("POST", "PUT"), calls.map { it.method })
        val create = calls[0].body!!
        assertEquals("glm", (create["model"] as JsonPrimitive).content)
        assertEquals("zai", (create["provider"] as JsonPrimitive).content)
        assertEquals("bot-chat:work", (create["deliver"] as JsonPrimitive).content)
        assertFalse("reasoning_effort" in create)
        assertEquals("""{"updates":{"reasoning_effort":"low"}}""", calls[1].body.toString())
        assertEquals(CronPins("zai", "glm", "low", listOf("local", "bot-chat:work")), pinsOf(made))
        // Nothing pinned: one request, with no pin in it.
        calls.clear()
        ops.createCronJob("n", "p", "every 1d")
        assertEquals(setOf("name", "prompt", "schedule"), calls.single().body!!.keys)
    }

    @Test
    fun savingATaskSendsOnlyWhatWasChanged() {
        // A destination no picker lists (the chat the task was made in) is not rewritten by an edit of something else.
        val job = HermesJson.decodeFromString<CronJob>("""{"id":"j1","model":"glm","provider":"zai","reasoning_effort":"high","deliver":"origin,telegram:-100"}""")
        val before = pinsOf(job)
        assertEquals(listOf("origin", "telegram:-100"), before.deliver)
        assertTrue(pinUpdates(before, before).isEmpty())
        assertEquals(mapOf("reasoning_effort" to ""), pinUpdates(before, before.copy(level = "")))
        // The model is always sent as the pair, with the address beside it; empty puts the task back on its profile.
        assertEquals(mapOf("model" to "", "provider" to "", "base_url" to ""), pinUpdates(before, before.copy(provider = "", model = "")))
        assertEquals(mapOf("deliver" to "origin,telegram:-100,bot-chat:work"), pinUpdates(before, before.copy(deliver = before.deliver + "bot-chat:work")))
        // A task that pins nothing.
        assertEquals(CronPins(), pinsOf(HermesJson.decodeFromString<CronJob>("""{"id":"j2","deliver":null}""")))
        assertEquals(CronPins(), pinsOf(null))
    }

    @Test
    fun theDeliverListKeepsWhatTheServerDoesNotList() {
        val targets = listOf(DeliveryTarget("local", "Local (save only)"), DeliveryTarget("telegram", "Telegram", homeTargetSet = false, homeEnvVar = "TELEGRAM_HOME_CHANNEL"), DeliveryTarget("bot-chat:work", "Bot Chat (work)"))
        val rows = deliverRows(targets, listOf("origin", "bot-chat:work"))
        assertEquals(listOf("local", "telegram", "bot-chat:work", "origin"), rows.map { it.id })
        assertEquals(listOf(false, false, true, true), rows.map { it.checked })
        // A platform with no home channel cannot be chosen, and says what it lacks.
        assertFalse(rows[1].enabled)
        assertEquals("TELEGRAM_HOME_CHANNEL", rows[1].hint)
        assertNull(rows[2].hint)
        // "Save only" and a real destination exclude each other; nothing chosen is "save only".
        assertEquals(listOf("bot-chat:work"), toggleDeliver(listOf("local"), "bot-chat:work"))
        assertEquals(listOf("local"), toggleDeliver(listOf("bot-chat:work"), "bot-chat:work"))
        assertEquals(listOf("local"), toggleDeliver(listOf("origin", "bot-chat:work"), "local"))
        assertEquals(listOf("origin"), toggleDeliver(listOf("origin", "bot-chat:work"), "bot-chat:work"))
    }

    @Test
    fun theTaskEditorAsksForTheTasksOwnProfile() {
        val asked = CopyOnWriteArrayList<String?>()
        on("/api/cron/jobs") { json(200, "[]") }
        on("/api/cron/delivery-targets") { json(200, """{"targets":[{"id":"local","name":"Local","home_target_set":true,"home_env_var":null}]}""") }
        // With no profile chosen the list holds every profile's tasks.
        val model = models.track(CronViewModel(OpsApi(fixture.api) { null }) { profile ->
            asked += profile
            me.zerot2.talaria.chat.ModelOptions()
        })
        model.openEditor(HermesJson.decodeFromString<CronJob>("""{"id":"j1","profile":"alice"}"""))
        waitUntil("the choices are read") { model.choices != null }
        assertEquals(listOf<String?>("alice"), asked.toList())
        assertEquals("alice", calls.single { it.path == "/api/cron/delivery-targets" }.profile)
        assertEquals(listOf("local"), model.choices!!.targets.map { it.id })
    }

    @Test
    fun aProvidersQuotaIsShownOnlyWhenTheServerReportsOne() {
        fun provider(extra: String) = HermesJson.decodeFromString<ModelProvider>("""{"slug":"p","name":"P","models":["m"]$extra}""")
        assertNull(quotaOf(provider("")))
        val used = quotaOf(provider(""","usage":{"windows":[{"label":"5h","used_percent":42.7,"resets_at":1,"scope":"account"},{"label":"week","used_percent":140}]}"""))!!
        assertEquals(listOf("5h" to 42, "week" to 100), used.windows)
        assertFalse(used.limited)
        val nous = provider(""","usage":{"windows":[{"label":"month","used_percent":75}]}""").copy(slug = "nous")
        assertNull(quotaOf(nous))
        assertTrue(quotaOf(provider(""","limit":{"scope":"account","resets_at":123}"""))!!.limited)
        assertNull(quotaOf(provider(""","plan_usage":{"plan":"Pro","gauges":[{"label":"month","left_fraction":0.25}]}""")))
        // Several accounts in one pool.
        assertEquals(listOf("a" to 10, "b" to 20), quotaOf(provider(""","usage":{"accounts":[{"id":"1","windows":[{"label":"a","used_percent":10}]},{"id":"2","windows":[{"label":"b","used_percent":20}]}]}"""))!!.windows)
    }

    @Test
    fun connectorsAreReadAsAListOfAppsAndAccountsAndNothingElse() {
        val catalog = Json.parseToJsonElement("""{"connectors":[{"slug":"ahrefs_mcp","name":"Ahrefs","description":"Use Ahrefs","category":"Developer","logo_url":"https://x"},{"name":"no slug"}]}""").jsonObject
        val accounts = Json.parseToJsonElement("""{"accounts":[{"connection_id":"c1","connector":"ahrefs_mcp","status":"active","label":"","alias":"work","active":true,"disabled":false},{"connector":"x","disabled":true}]}""").jsonObject
        val view = parseConnectors(catalog, accounts)
        assertEquals(listOf("ahrefs_mcp"), view.catalog.map { it.slug })
        assertEquals(ConnectorAccount("ahrefs_mcp", "work", "active", true), view.accounts.single())
        assertFalse(view.needsNous)
    }
}
