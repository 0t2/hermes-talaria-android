package me.zerot2.talaria.bots

import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import me.zerot2.talaria.auth.FakeDashboard.Companion.json
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.SignedInFixture
import me.zerot2.talaria.capabilities.CapabilitiesApi
import me.zerot2.talaria.capabilities.SecretRefused
import me.zerot2.talaria.chat.FakeGateway
import me.zerot2.talaria.net.HermesJson
import me.zerot2.talaria.net.newHttpClient
import me.zerot2.talaria.providers.PoolProvider
import me.zerot2.talaria.providers.ProvidersApi
import me.zerot2.talaria.providers.SharedKey
import me.zerot2.talaria.providers.sharedKeys
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BotAdminTest {
    private val fixture = SignedInFixture()
    private val server = fixture.dashboard
    private val gateway = FakeGateway().also { server.gateway = it }
    private val admin = BotAdmin(fixture.api, fixture.session, newHttpClient())

    private class Call(val method: String, val path: String, val profile: String?, val body: JsonObject?)

    private val calls = CopyOnWriteArrayList<Call>()

    private fun on(path: String, answer: (String) -> mockwebserver3.MockResponse) {
        server.routes[path] = { asked ->
            val text = asked.body.utf8()
            calls += Call(asked.method, path, asked.url.queryParameter("profile"), if (text.startsWith("{")) Json.parseToJsonElement(text).jsonObject else null)
            answer(asked.method)
        }
    }

    @After
    fun close() = server.close()

    @Test
    fun aBotsIdIsWhatTheServerWouldTakeAsAProfileName() {
        for (good in listOf("alice", "research-bot", "a", "bot_2", "9lives")) assertTrue(good, isValidBotId(good))
        for (bad in listOf("", "Alice", "my bot", "-lead", "_x", "bot!", "résumé", "a".repeat(65), "default", "hermes", "test", "tmp", "root", "sudo", "a/b", "..")) assertFalse(bad, isValidBotId(bad))
        // The id offered for a name is one that passes.
        assertEquals("research-bot", botIdFrom("Research Bot"))
        assertEquals("r-sum-writer", botIdFrom("  Résumé writer!  "))
        assertEquals("bot", botIdFrom("研究助理"))
        assertEquals("test-bot", botIdFrom("Test"))
        for (name in listOf("Research Bot", "研究助理", "Test", "  ", "A".repeat(90), "--x--")) assertTrue(name, isValidBotId(botIdFrom(name)))
    }

    @Test
    fun aBotIsMadeAsACopyOfTheDefaultProfile() = runBlocking {
        on("/api/profiles") { json(200, """{"ok":true,"name":"scout","path":"/opt/data/profiles/scout","soul_set":true,"warnings":[]}""") }
        admin.create("scout", "You are Scout.")
        admin.create("plain", "  ")
        val (first, second) = calls.map { it.body!! }
        assertEquals("scout", (first["name"] as JsonPrimitive).content)
        assertEquals("default", (first["clone_from"] as JsonPrimitive).content)
        assertEquals("You are Scout.", (first["soul"] as JsonPrimitive).content)
        // No personality typed: the copy keeps the default profile's.
        assertFalse("soul" in second)
    }

    @Test
    fun aRefusedBotSaysWhyInTheServersWords() = runBlocking {
        on("/api/profiles") { json(400, """{"detail":"Profile 'scout' already exists."}""") }
        val failed = runCatching { admin.create("scout", "") }.exceptionOrNull() as HermesException.Server
        assertEquals(400, failed.status)
        assertEquals("Profile 'scout' already exists.", failed.detail)
    }

    @Test
    fun aRenameChangesTheNameAndKeepsEverythingElseOtherClientsStored() {
        val row = Json.parseToJsonElement(
            """{"name":"alice","ui_meta_revisions":{"hermes-bots":4},"ui_meta":{"hermes-bots":{"title":"Alice","color":"#aa3355","pinned":true,"sectionId":"s1"},"other-client":{"x":1}}}""",
        ).jsonObject
        val change = titleChange(row, "  Alice the Second ")
        assertEquals("alice", (change["name"] as JsonPrimitive).content)
        val meta = (change["ui_meta"] as JsonObject)["hermes-bots"] as JsonObject
        assertEquals("Alice the Second", (meta["title"] as JsonPrimitive).content)
        assertEquals("#aa3355", (meta["color"] as JsonPrimitive).content)
        assertEquals("true", (meta["pinned"] as JsonPrimitive).content)
        assertEquals("s1", (meta["sectionId"] as JsonPrimitive).content)
        // Only the bots' own part is written, at the revision it was read at.
        assertEquals(setOf("hermes-bots"), (change["ui_meta"] as JsonObject).keys)
        assertEquals("4", (((change["ui_meta_expected_revisions"] as JsonObject)["hermes-bots"]) as JsonPrimitive).content)
        // A bot nobody has named yet.
        val fresh = titleChange(Json.parseToJsonElement("""{"name":"bob","ui_meta_revisions":{}}""").jsonObject, "Bob")
        assertEquals("""{"title":"Bob"}""", ((fresh["ui_meta"] as JsonObject)["hermes-bots"]).toString())
        assertEquals("0", (((fresh["ui_meta_expected_revisions"] as JsonObject)["hermes-bots"]) as JsonPrimitive).content)
    }

    @Test
    fun aRenameThatLosesARaceIsReadAndTriedAgain() = runBlocking {
        var revision = 1
        var writes = 0
        gateway.handler = { method, params ->
            when (method) {
                "profiles.list" -> """{"profiles":[{"name":"alice","ui_meta_revisions":{"hermes-bots":$revision},"ui_meta":{"hermes-bots":{"title":"Alice","color":"#123456"}}}]}"""
                "profiles.configure" -> {
                    writes++
                    val expected = (((params["ui_meta_expected_revisions"] as JsonObject)["hermes-bots"]) as JsonPrimitive).content.toInt()
                    // Somebody else wrote once in between.
                    if (writes == 1) {
                        revision = 2
                        """{"ok":true,"applied":{"ui_meta":false,"ui_meta_conflicts":{"hermes-bots":{"expected":$expected,"actual":2}}}}"""
                    } else {
                        assertEquals(2, expected)
                        """{"ok":true,"applied":{"ui_meta":true,"ui_meta_revisions":{"hermes-bots":3}}}"""
                    }
                }
                else -> "{}"
            }
        }
        admin.setTitle("alice", "Alicia")
        assertEquals(2, writes)
        assertEquals(2, gateway.calls("profiles.list").size)
        assertEquals("false", (gateway.calls("profiles.list").first()["include_sessions"] as JsonPrimitive).content)
        // One that keeps losing gives up and says so, rather than writing over the others.
        gateway.handler = { method, _ ->
            if (method == "profiles.list") """{"profiles":[{"name":"alice","ui_meta_revisions":{"hermes-bots":9}}]}""" else """{"ok":true,"applied":{"ui_meta":false}}"""
        }
        assertTrue(runCatching { admin.setTitle("alice", "Alicia") }.exceptionOrNull() is BotNameNotSaved)
        // And a bot that is not there is said to be not there.
        assertTrue(runCatching { admin.setTitle("nobody", "X") }.exceptionOrNull() is HermesException.Server)
    }

    @Test
    fun replacingAndClearingAnAvatarBothTargetTheNamedBot() = runBlocking {
        gateway.handler = { _, _ -> """{"ok":true,"asset":"avatar"}""" }
        admin.setAvatar("alice", "aW1hZ2U=")
        admin.setAvatar("alice", null)
        val writes = gateway.calls("profiles.set_asset")
        assertEquals(listOf(
            """{"name":"alice","asset":"avatar","data":"aW1hZ2U="}""",
            """{"name":"alice","asset":"avatar","clear":true}""",
        ).map(Json::parseToJsonElement), writes)
    }

    @Test
    fun aBotsPersonalityIsReadAndReplacedAndTheBotDeletedByItsProfile() = runBlocking {
        on("/api/profiles/alice/soul") { method -> if (method == "GET") json(200, """{"content":"You are Alice.","exists":true}""") else json(200, """{"ok":true}""") }
        on("/api/profiles/alice") { json(200, """{"ok":true,"path":"/opt/data/profiles/alice"}""") }
        on("/api/profiles/default") { json(400, """{"detail":"Cannot delete the default profile"}""") }
        assertEquals("You are Alice.", admin.soul("alice"))
        admin.setSoul("alice", "You are Alice, and brief.")
        assertEquals("You are Alice, and brief.", (calls.single { it.method == "PUT" }.body!!["content"] as JsonPrimitive).content)
        admin.delete("alice")
        assertEquals("DELETE", calls.last().method)
        assertEquals("Cannot delete the default profile", (runCatching { admin.delete("default") }.exceptionOrNull() as HermesException.Server).detail)
    }

    @Test
    fun aToolsetIsSetUpForItsProfileAndItsKeysAreNeverRead() = runBlocking {
        val caps = CapabilitiesApi(fixture.api, "work")
        on("/api/tools/toolsets/web/config") {
            json(200, """{"name":"web","has_category":true,"providers":[{"name":"Brave Search (Free)","badge":"free","tag":"Search only.","env_vars":[{"key":"BRAVE_SEARCH_API_KEY","prompt":"Brave key","url":"https://brave.com","default":null,"is_set":true,"redacted_value":"BSA…9f"}],"post_setup":null,"requires_nous_auth":false,"is_active":true,"status":"ready","capabilities":["search"]},{"name":"DuckDuckGo (ddgs)","env_vars":[],"post_setup":"ddgs","status":"needs_setup"}],"active_provider":"Brave Search (Free)"}""")
        }
        on("/api/tools/toolsets/web/provider") { json(200, """{"ok":true}""") }
        on("/api/tools/toolsets/web/env") { json(200, """{"ok":true,"saved":["BRAVE_SEARCH_API_KEY"]}""") }
        on("/api/tools/toolsets/web/post-setup") { json(200, """{"ok":true,"pid":3,"name":"tools-post-setup","key":"ddgs"}""") }
        val config = caps.toolsetConfig("web")
        assertEquals(listOf(true, false), config.providers.map { it.active })
        assertTrue(config.providers[0].envVars.single().isSet)
        assertFalse(config.toString() + config.providers, "9f" in config.providers.toString())
        assertEquals("ddgs", config.providers[1].postSetup)
        caps.chooseToolsetProvider("web", "DuckDuckGo (ddgs)")
        caps.saveToolsetEnv("web", mapOf("BRAVE_SEARCH_API_KEY" to "BSA-new"))
        assertEquals("tools-post-setup", caps.runToolsetSetup("web", "ddgs").follow)
        val writes = calls.filter { it.method != "GET" }
        assertTrue(writes.all { it.profile == "work" && (it.body!!["profile"] as JsonPrimitive).content == "work" })
        assertEquals("BSA-new", ((writes[1].body!!["env"] as JsonObject)["BRAVE_SEARCH_API_KEY"] as JsonPrimitive).content)
        // A refusal of a request that carried a key is not passed on in the server's words.
        on("/api/tools/toolsets/web/env") { json(422, """{"detail":[{"input":"BSA-new"}]}""") }
        assertTrue(runCatching { caps.saveToolsetEnv("web", mapOf("BRAVE_SEARCH_API_KEY" to "BSA-new")) }.exceptionOrNull() is SecretRefused)
    }

    @Test
    fun aSharedKeyIsKeptInTheDefaultProfileWhateverProfileIsOnScreen() = runBlocking {
        val providers = ProvidersApi(fixture.api, "work")
        on("/api/credentials/pool") { method ->
            if (method == "POST") json(200, """{"ok":true}""") else json(200, """{"providers":[{"provider":"zai","entries":[{"index":1,"id":"a","label":"GLM_API_KEY","auth_type":"api_key","source":"env:GLM_API_KEY","token_preview":"sk-…1"},{"index":2,"id":"b","label":"Added from Talaria","auth_type":"api_key","source":"manual","token_preview":"sk-…2"}]},{"provider":"nous","entries":[{"index":1,"label":"device","auth_type":"oauth","source":"manual"}]}]}""")
        }
        on("/api/credentials/pool/zai/2") { json(200, """{"ok":true}""") }
        providers.addSharedKey("zai", "sk-shared", "Added from Talaria")
        val added = calls.single()
        assertEquals("default", added.profile)
        assertEquals("zai", (added.body!!["provider"] as JsonPrimitive).content)
        // Only keys added by hand are shared ones: not what a profile reads from its own .env, and not an account.
        val shared = providers.sharedKeys()
        assertEquals(listOf(SharedKey("zai", 2, "Added from Talaria")), shared)
        assertEquals("default", calls.last().profile)
        providers.removeSharedKey(shared.single())
        assertEquals("DELETE", calls.last().method)
        assertEquals("default", calls.last().profile)
        assertTrue(sharedKeys(HermesJson.decodeFromString<List<PoolProvider>>("[]")).isEmpty())
        assertNull(shared.firstOrNull { it.provider == "nous" })
    }

    @Test
    fun aColourOrHidingIsWrittenBesideTheOtherSettingsAndAClearedOneIsTakenAway() {
        val row = Json.parseToJsonElement(
            """{"name":"alice","ui_meta_revisions":{"hermes-bots":3},"ui_meta":{"hermes-bots":{"title":"Alice","color":"#123456","hidden":true,"shape":"squircle"}}}""",
        ).jsonObject
        fun meta(change: JsonObject) = (change["ui_meta"] as JsonObject)["hermes-bots"] as JsonObject
        val parse = { text: String -> Json.parseToJsonElement(text) }
        // A colour from the palette, marked as the user's own as Hermes Desktop marks it.
        assertEquals(parse("""{"title":"Alice","color":"#4b94dd","hidden":true,"shape":"squircle","custom":true}"""), meta(metaChange(row, colorChanges("#4b94dd"))))
        // Automatic: a null colour, as Hermes Desktop resets one, so that every client makes one from
        // the name; a removed key would leave the old colour on a Desktop that keeps it locally.
        assertEquals(parse("""{"title":"Alice","color":null,"hidden":true,"shape":"squircle","custom":true}"""), meta(metaChange(row, colorChanges(null))))
        // Shown again: false, as Desktop writes it, for the same reason.
        assertEquals(parse("""{"title":"Alice","color":"#123456","hidden":false,"shape":"squircle"}"""), meta(metaChange(row, hiddenChanges(false))))
        // Read back, null and false are Automatic and shown.
        val cleared = parseRoster(parse("""{"profiles":[{"name":"alice","ui_meta":{"hermes-bots":{"color":null,"hidden":false,"pinned":false}}}]}""").jsonObject).single()
        assertEquals("", cleared.color)
        assertFalse(cleared.hidden)
        assertFalse(cleared.pinned)
        assertEquals("true", (meta(metaChange(row, hiddenChanges(true)))["hidden"] as JsonPrimitive).content)
        assertEquals("3", ((metaChange(row, hiddenChanges(true))["ui_meta_expected_revisions"] as JsonObject)["hermes-bots"] as JsonPrimitive).content)
    }

    @Test
    fun thePaletteIsHermesDesktopsTwelveSwatchesWrittenInHex() {
        // PROFILE_SWATCHES in apps/desktop/src/lib/profile-color.ts: hsl(i * 30, 68%, 58%), by CSS's own formula.
        fun hsl(h: Double, s: Double, l: Double): String {
            val a = s * minOf(l, 1 - l)
            fun f(n: Int): Int {
                val k = (n + h / 30) % 12
                return Math.round((l - a * maxOf(-1.0, minOf(k - 3, 9 - k, 1.0))) * 255).toInt()
            }
            return "#%02x%02x%02x".format(f(0), f(8), f(4))
        }
        assertEquals((0 until 12).map { hsl(it * 30.0, .68, .58) }, BOT_COLORS)
        // Each is a colour Talaria web reads (bots.ts: /^#[0-9a-f]{3,8}$/i).
        assertTrue(BOT_COLORS.all { Regex("#[0-9a-f]{6}").matches(it) })
    }

    @Test
    fun aColourHidingAndADescriptionReachTheServerForTheNamedBot() = runBlocking {
        var stored = """{"title":"Alice"}"""
        var refuse = false
        gateway.handler = { method, params ->
            when (method) {
                "profiles.list" -> """{"profiles":[{"name":"alice","description":"Old","ui_meta_revisions":{"hermes-bots":1},"ui_meta":{"hermes-bots":$stored}}]}"""
                "profiles.configure" -> if (refuse) """{"ok":true,"applied":{"ui_meta":false}}""" else {
                    assertEquals("alice", (params["name"] as JsonPrimitive).content)
                    stored = ((params["ui_meta"] as JsonObject)["hermes-bots"]).toString()
                    """{"ok":true,"applied":{"ui_meta":true}}"""
                }
                else -> "{}"
            }
        }
        admin.setColor("alice", "#dd4b4b")
        assertEquals(Json.parseToJsonElement("""{"title":"Alice","color":"#dd4b4b","custom":true}"""), Json.parseToJsonElement(stored))
        admin.setHidden("alice", true)
        admin.setColor("alice", null)
        assertEquals(Json.parseToJsonElement("""{"title":"Alice","color":null,"custom":true,"hidden":true}"""), Json.parseToJsonElement(stored))
        val bot = admin.bot("alice")!!
        assertTrue(bot.hidden)
        assertEquals("", bot.color)
        assertEquals("Old", bot.description)
        assertNull(admin.bot("nobody"))
        admin.setHidden("alice", false)
        assertFalse(admin.bot("alice")!!.hidden)
        assertEquals(Json.parseToJsonElement("""{"title":"Alice","color":null,"custom":true,"hidden":false}"""), Json.parseToJsonElement(stored))

        // The description is the profile's own, through the dashboard (hermes_cli/web_routers/profiles.py).
        on("/api/profiles/alice/description") { json(200, """{"ok":true,"description":"Reads papers","description_auto":false}""") }
        assertEquals("Reads papers", admin.setDescription("alice", "  Reads papers \n"))
        val put = calls.single()
        assertEquals("PUT", put.method)
        assertEquals(Json.parseToJsonElement("""{"description":"Reads papers"}"""), put.body)

        // A change that keeps losing to another client says so, and not as a lost name.
        refuse = true
        val lost = runCatching { admin.setHidden("alice", true) }.exceptionOrNull()
        assertTrue(lost is BotMetaNotSaved && lost !is BotNameNotSaved)
    }

    @Test
    fun unpinningKeepsTheNameAndTheOtherSettings() {
        val row = Json.parseToJsonElement(
            """{"name":"alice","ui_meta_revisions":{"hermes-bots":2},"ui_meta":{"hermes-bots":{"title":"Alice","pinned":true}}}""",
        ).jsonObject
        val change = metaChange(row, "pinned", JsonPrimitive(false))
        val meta = (change["ui_meta"] as JsonObject)["hermes-bots"] as JsonObject
        assertEquals("false", (meta["pinned"] as JsonPrimitive).content)
        assertEquals("Alice", (meta["title"] as JsonPrimitive).content)
        assertEquals("2", ((change["ui_meta_expected_revisions"] as JsonObject)["hermes-bots"] as JsonPrimitive).content)
    }
}
