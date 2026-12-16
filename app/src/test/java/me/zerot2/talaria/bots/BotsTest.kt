package me.zerot2.talaria.bots

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import me.zerot2.talaria.auth.FakeDashboard
import me.zerot2.talaria.auth.SignedInFixture
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.chat.FakeGateway
import me.zerot2.talaria.chat.FakeRpcError
import me.zerot2.talaria.gateway.RpcException
import me.zerot2.talaria.net.HermesJson
import me.zerot2.talaria.net.newHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BotsTest {
    private val fixture = SignedInFixture()
    private val gateway = FakeGateway().also { fixture.dashboard.gateway = it }
    private val botChats = BotChats(fixture.session, newHttpClient()) { profile -> ChatApi(fixture.api) { profile } }

    @After
    fun tearDown() = fixture.dashboard.close()

    private fun methods() = gateway.received.mapNotNull { it["method"]?.toString()?.trim('"') }

    private val found = """{"sessions":[{"id":"root","resolved_id":"tip","title":"Bot Chat","source":"desktop"}]}"""
    private val none = """{"sessions":[]}"""

    @Test
    fun theRosterShowsEachProfileAsABotWithItsOwnChat() {
        val roster = HermesJson.decodeFromString<JsonObject>(
            """{"bot_mode_protocol":true,"profiles":[
                {"name":"default","display_name":"","is_default":true,"model":"m1","has_avatar":false,"canonical_session":null},
                {"name":"alice","display_name":"Alice A.","description":"From the profile","has_avatar":true,
                 "ui_meta":{"hermes-bots":{"title":"Alice","description":"Research","color":"#3366cc","pinned":false}},
                 "canonical_session":{"id":"root","resolved_id":"tip","title":"Bot Chat","preview":"hello","started_at":123.5,"last_active":2000.5,"message_count":4,"live_message_count":6}},
                {"name":"bob","canonical_session":{"id":"b1","resolved_id":"b1","preview":"","last_active":9000,"message_count":0}},
                {"name":"carol","ui_meta":{"hermes-bots":{"pinned":true,"hidden":true}}},
                {"name":"dave","canonical_session":{"id":"d1","preview":"older","last_active":1000,"message_count":2}},
                {"display_name":"no name"}
            ]}""",
        )
        val bots = parseRoster(roster)
        // Pinned first; then by when they last spoke; bots never spoken to last, by name.
        assertEquals(listOf("carol", "alice", "dave", "bob", "default"), bots.map { it.profile })
        val alice = bots.first { it.profile == "alice" }
        assertEquals("the name given on another client wins", "Alice", alice.title)
        // The profile's own description is the one every client edits, and the only one shown: a
        // cleared one stays cleared, whatever an older Desktop kept in ui_meta.
        assertEquals("From the profile", alice.description)
        val metaOnly = parseRoster(HermesJson.decodeFromString<JsonObject>(
            """{"profiles":[{"name":"eve","description":"","ui_meta":{"hermes-bots":{"description":"Kept by an older Desktop"}}}]}""",
        )).single()
        assertEquals("", metaOnly.description)
        // Portraits elsewhere take each bot's name, and its colour only where one was chosen.
        val looks = ProfileLooks.of(bots)
        assertEquals("Alice", looks.titles["alice"])
        assertEquals("#3366cc", looks.colors["alice"])
        assertTrue(bots.filter { it.color.isBlank() }.none { it.profile in looks.colors })
        assertEquals("#3366cc", alice.color)
        assertTrue(alice.hasAvatar)
        assertEquals(BotChat("tip", "hello", 2000.5, 6, startedAt = 123.5), alice.chat)
        assertEquals("default", bots.first { it.profile == "default" }.title)
        assertNull(bots.first { it.profile == "default" }.chat)
        assertTrue(bots.first { it.profile == "carol" }.hidden)
        assertEquals("d1", bots.first { it.profile == "dave" }.chat!!.id)
    }

    @Test
    fun anExistingChatIsFoundByItsNameAndNothingIsCreated() = runBlocking {
        gateway.handler = { method, _ -> if (method == "session.list") found else "{}" }
        // Whatever id the roster showed, the answer to the lookup is what counts.
        assertEquals("tip", botChats.open("alice", listed = "stale-id"))
        assertEquals(listOf("session.list"), methods())
        assertEquals(
            """{"profile":"alice","title":"Bot Chat","include_hidden":true,"limit":200}""",
            gateway.calls("session.list").single().toString(),
        )
    }

    @Test
    fun aBotWithoutAChatGetsOneCreatedHiddenAndNamedAtOnce() = runBlocking {
        var lookups = 0
        gateway.handler = { method, _ ->
            when (method) {
                "session.list" -> if (lookups++ == 0) none else """{"sessions":[{"id":"new","resolved_id":"new","title":"Bot Chat"}]}"""
                "session.create" -> """{"session_id":"R1","stored_session_id":"new","info":{"lazy":true}}"""
                "session.title" -> """{"title":"Bot Chat","pending":false}"""
                else -> "{}"
            }
        }
        assertEquals("new", botChats.open("bob", listed = null))
        assertEquals(listOf("session.list", "session.create", "session.title", "session.list"), methods())
        assertEquals(
            """{"profile":"bob","title":"Bot Chat","hidden":true,"follow_profile_config":true,"cols":80}""",
            gateway.calls("session.create").single().toString(),
        )
        assertEquals("""{"session_id":"R1","title":"Bot Chat"}""", gateway.calls("session.title").single().toString())
        assertTrue("no message is sent to bring the chat into being", gateway.calls("prompt.submit").isEmpty())
    }

    @Test
    fun whenSomebodyElseCreatesItFirstTheirsIsOpened() = runBlocking {
        var lookups = 0
        gateway.handler = { method, _ ->
            when (method) {
                "session.list" -> if (lookups++ == 0) none else """{"sessions":[{"id":"theirs","resolved_id":"theirs","title":"Bot Chat"}]}"""
                "session.create" -> """{"session_id":"R1","stored_session_id":"mine"}"""
                "session.title" -> throw FakeRpcError(4022, "Title 'Bot Chat' is already in use by session theirs")
                else -> "{}"
            }
        }
        assertEquals("theirs", botChats.open("bob", listed = null))
    }

    @Test
    fun aChatThatCouldNotBeNamedIsNotUsed() = runBlocking {
        gateway.handler = { method, _ ->
            when (method) {
                "session.list" -> none
                "session.create" -> """{"session_id":"R1","stored_session_id":"mine"}"""
                "session.title" -> throw FakeRpcError(5007, "store failure")
                else -> "{}"
            }
        }
        try {
            botChats.open("bob", listed = null)
            fail("A session without the name is not the bot's chat")
        } catch (e: RpcException) {
            assertEquals(5007, e.code)
        }
    }

    @Test
    fun aLookupThatFailsIsNotTakenForNoChat() = runBlocking {
        gateway.handler = { method, _ -> if (method == "session.list") throw FakeRpcError(5006, "store failure") else "{}" }
        try {
            botChats.open("alice", listed = null)
            fail("The lookup failed")
        } catch (e: RpcException) {
            assertEquals(5006, e.code)
        }
        assertTrue("nothing may be created on a failed lookup", gateway.calls("session.create").isEmpty())
    }

    @Test
    fun aChatTheRosterKnewButTheLookupMissesIsOnlyReplacedWhenItIsReallyGone() = runBlocking {
        gateway.handler = { method, _ ->
            when (method) {
                "session.list" -> none
                "session.create" -> """{"session_id":"R1","stored_session_id":"new"}"""
                else -> "{}"
            }
        }
        // Still there and still the bot's chat: the server is in the middle of something. Create nothing.
        fixture.dashboard.api["/api/sessions/known"] = { url ->
            assertEquals("alice", url.queryParameter("profile"))
            FakeDashboard.json(200, """{"id":"known","title":"Bot Chat","archived":0}""")
        }
        try {
            botChats.open("alice", listed = "known")
            fail("The bot may still have its chat")
        } catch (_: BotChatUnclear) {
        }
        assertTrue(gateway.calls("session.create").isEmpty())

        // Archived on purpose, renamed, or gone: the bot has no chat, so it gets one.
        fixture.dashboard.api["/api/sessions/known"] = { FakeDashboard.json(200, """{"id":"known","title":"Bot Chat","archived":1}""") }
        assertEquals("new", botChats.open("alice", listed = "known"))
        fixture.dashboard.api["/api/sessions/known"] = { FakeDashboard.json(404, """{"detail":"Session not found"}""") }
        assertEquals("new", botChats.open("alice", listed = "known"))
        assertEquals(2, gateway.calls("session.create").size)
    }

    @Test
    fun authorityOpensOrCreatesTheCanonicalBotChatInItsOwnProfile() = runBlocking {
        gateway.readyPayload = """{"session_authority":true}"""
        gateway.handler = { method, _ ->
            if (method == "session.create") """{"session_id":"R","stored_session_id":"bot"}""" else "{}"
        }
        assertEquals("bot", botChats.open("alice", listed = "stale"))
        val create = gateway.calls("session.create").single()
        assertEquals("alice", create["profile"].toString().trim('"'))
        assertEquals("Bot Chat", create["title"].toString().trim('"'))
        assertEquals("true", create["hidden"].toString())
        assertTrue("request_id" in create && "cols" !in create)
        assertTrue(gateway.calls("session.title").isEmpty())
    }
}
