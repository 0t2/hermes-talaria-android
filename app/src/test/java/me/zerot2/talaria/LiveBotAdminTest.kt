package me.zerot2.talaria

import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.zerot2.talaria.auth.AuthApi
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.MemoryStore
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.auth.SignInFlow
import me.zerot2.talaria.bots.BOT_COLORS
import me.zerot2.talaria.bots.BotAdmin
import me.zerot2.talaria.bots.parseRoster
import me.zerot2.talaria.bots.readAvatar
import me.zerot2.talaria.capabilities.CapabilitiesApi
import me.zerot2.talaria.chat.SettingsApi
import me.zerot2.talaria.gateway.GatewaySocket
import me.zerot2.talaria.management.QuestionTimeout
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.ServerAddress
import me.zerot2.talaria.net.newHttpClient
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Exercises the native bot editor against the test dashboard using disposable profiles.
 */
class LiveBotAdminTest {
    private val url = System.getenv("TALARIA_LIVE_URL").orEmpty()

    @Test
    fun aBotAvatarIsSavedToItsOwnProfile() = runBlocking {
        assumeTrue("set TALARIA_LIVE_URL to run", url.isNotEmpty())
        val http = newHttpClient()
        val auth = AuthApi(http)
        val session = Session(auth, MemoryStore(), SignInFlow(auth), Dispatchers.Unconfined)
        session.restore()
        session.signIn(ServerAddress.parse(url), System.getenv("HERMES_DASHBOARD_BASIC_AUTH_USERNAME").orEmpty(),
            System.getenv("HERMES_DASHBOARD_BASIC_AUTH_PASSWORD").orEmpty())
        val api = DashboardApi(http, session)
        val admin = BotAdmin(api, session, http)
        val id = "talaria-avatar-" + UUID.randomUUID().toString().take(8)
        suspend fun avatar() = session.withTicket { server, ticket -> GatewaySocket.open(http, server, ticket) }.let { socket ->
            try { socket.readAvatar(id) } finally { socket.close() }
        }
        try {
            admin.create(id, "")
            try {
                val png = "iVBORw0KGgoAAAANSUhEUgAAACgAAAAoCAIAAAADnC86AAAAMUlEQVR4nO3NQQkAAAgEsOti/yI2sYUlBD+D/ZfqeRGxWCwWi8VisVgsFovFYrH4zgImjnomly9ooAAAAABJRU5ErkJggg=="
                admin.setAvatar(id, png)
                assertArrayEquals(Base64.getDecoder().decode(png), avatar())
                admin.setAvatar(id, null)
                assertNull(avatar())
            } finally {
                admin.delete(id)
            }
        } finally {
            session.signOut()
        }
    }

    @Test
    fun aBotIsMadeNamedDescribedAndDeleted() = runBlocking {
        assumeTrue("set TALARIA_LIVE_URL to run", url.isNotEmpty())
        val http = newHttpClient()
        val auth = AuthApi(http)
        val session = Session(auth, MemoryStore(), SignInFlow(auth), Dispatchers.Unconfined)
        session.restore()
        session.signIn(ServerAddress.parse(url), System.getenv("HERMES_DASHBOARD_BASIC_AUTH_USERNAME").orEmpty(), System.getenv("HERMES_DASHBOARD_BASIC_AUTH_PASSWORD").orEmpty())
        val api = DashboardApi(http, session)
        val admin = BotAdmin(api, session, http)
        val id = "talaria-live-bot"
        suspend fun roster() = session.withTicket { server, ticket -> GatewaySocket.open(http, server, ticket) }.let { socket ->
            try {
                parseRoster(socket.call("profiles.list", buildJsonObject { put("include_sessions", false) }))
            } finally {
                socket.close()
            }
        }
        try {
            // Left behind by a run that was cut short.
            if (roster().any { it.profile == id }) admin.delete(id)
            val before = roster().map { it.profile }.toSet()

            admin.create(id, "You are a test bot. Answer in one word.")
            try {
                val field = QuestionTimeout(api, id)
                val default = QuestionTimeout(api, "default")
                val original = default.read()
                assertTrue("Disposable profile advertises question timeout", field.read() != null)
                val seconds = if (original == 37) 38 else 37
                field.save(seconds)
                assertEquals(seconds, field.read())
                assertEquals("Changing the test profile leaves the default intact", original, default.read())

                val made = roster().single { it.profile == id }
                assertEquals("until it is named, a bot goes by its id", id, made.title)
                assertEquals("You are a test bot. Answer in one word.", admin.soul(id).trim())

                admin.setTitle(id, "Live Test Bot")
                assertEquals("Live Test Bot", roster().single { it.profile == id }.title)
                // A second rename builds on the first: the revision moved on.
                admin.setTitle(id, "Renamed Bot")
                assertEquals("Renamed Bot", roster().single { it.profile == id }.title)

                admin.setSoul(id, "You are a test bot. Answer in two words.")
                assertEquals("You are a test bot. Answer in two words.", admin.soul(id).trim())

                // The bot settings on its details page: a colour, hiding, and the profile's description.
                admin.setColor(id, BOT_COLORS[3])
                admin.setHidden(id, true)
                roster().single { it.profile == id }.let { bot ->
                    assertEquals(BOT_COLORS[3], bot.color)
                    assertTrue(bot.hidden)
                    assertEquals("the name survives the other writes", "Renamed Bot", bot.title)
                }
                admin.setColor(id, null)
                admin.setHidden(id, false)
                roster().single { it.profile == id }.let { bot ->
                    assertEquals("", bot.color)
                    assertFalse(bot.hidden)
                }
                assertEquals("Reads papers", admin.setDescription(id, "  Reads papers "))
                assertEquals("Reads papers", roster().single { it.profile == id }.description)
                assertEquals("", admin.setDescription(id, ""))
                assertEquals("", roster().single { it.profile == id }.description)

                // The pages about a profile open for it as for any other.
                assertTrue(CapabilitiesApi(api, id).skills().isNotEmpty())
                println("the new bot's model: " + SettingsApi(api) { id }.modelInfo().let { "${it.provider} ${it.model}" })

                // A name that is taken is refused in words.
                val taken = runCatching { admin.create(id, "") }.exceptionOrNull()
                println("making it twice says: " + (taken as? HermesException.Server)?.detail)
                assertTrue(taken is HermesException.Server && taken.status == 400)
            } finally {
                admin.delete(id)
            }
            assertEquals(before, roster().map { it.profile }.toSet())
            assertFalse(roster().any { it.profile == id })
            // The default profile cannot be deleted.
            assertTrue(runCatching { admin.delete("default") }.exceptionOrNull() is HermesException.Server)
        } finally {
            assertTrue("the server was told", session.signOut())
        }
    }
}
