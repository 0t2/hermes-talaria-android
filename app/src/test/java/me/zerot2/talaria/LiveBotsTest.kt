package me.zerot2.talaria

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.zerot2.talaria.auth.AuthApi
import me.zerot2.talaria.auth.MemoryStore
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.auth.SignInFlow
import me.zerot2.talaria.bots.BOT_CHAT_TITLE
import me.zerot2.talaria.bots.BotChats
import me.zerot2.talaria.bots.parseRoster
import me.zerot2.talaria.chat.AssistantItem
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.chat.ChatConnection
import me.zerot2.talaria.chat.Link
import me.zerot2.talaria.chat.MessageRow
import me.zerot2.talaria.chat.UserItem
import me.zerot2.talaria.chat.buildTranscript
import me.zerot2.talaria.gateway.GatewaySocket
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.ServerAddress
import me.zerot2.talaria.notify.attention
import me.zerot2.talaria.net.newHttpClient
import me.zerot2.talaria.ops.FilesApi
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

// The Bot Chat survives test runs. Once the latest page fills, a new row displaces an old one.
internal fun assertNewBotTurn(before: List<MessageRow>, after: List<MessageRow>, prompt: String, expected: String) {
    val previous = before.mapTo(hashSetOf()) { it.id }
    val added = buildTranscript(after.filterNot { it.id in previous })
    assertEquals("new stored prompt", prompt, added.filterIsInstance<UserItem>().lastOrNull()?.text)
    val reply = added.lastOrNull() as? AssistantItem
    assertTrue("new stored bot reply", reply != null && !reply.failed && expected in reply.text)
}

/**
 * Bots against a real Hermes dashboard: the roster, finding or creating a bot's own chat, and a
 * conversation in it. Skipped unless TALARIA_LIVE_URL is set (see LiveDashboardTest). Uses the
 * profile named by TALARIA_LIVE_BOT, or `alice` of docs/dev-environment.md; that profile needs a
 * working model. The bot's chat it leaves behind is the bot's one chat and is meant to stay.
 */
class LiveBotsTest {
    private val url = System.getenv("TALARIA_LIVE_URL").orEmpty()
    private val profile = System.getenv("TALARIA_LIVE_BOT").orEmpty().ifEmpty { "alice" }

    @Test
    fun rosterBotChatAndAConversationInIt() = runBlocking {
        assumeTrue("TALARIA_LIVE_URL is not set", url.isNotEmpty())
        val http = newHttpClient()
        val api = AuthApi(http)
        val session = Session(api, MemoryStore(), SignInFlow(api), Dispatchers.Unconfined)
        session.restore()
        session.signIn(ServerAddress.parse(url), System.getenv("HERMES_DASHBOARD_BASIC_AUTH_USERNAME").orEmpty(), System.getenv("HERMES_DASHBOARD_BASIC_AUTH_PASSWORD").orEmpty())
        val dashboard = DashboardApi(http, session)
        val socketHttp = http.newBuilder().pingInterval(20, TimeUnit.SECONDS).build()

        suspend fun roster() = session.withTicket { server, ticket -> GatewaySocket.open(http, server, ticket) }.let { socket ->
            try {
                parseRoster(socket.call("profiles.list"))
            } finally {
                socket.close()
            }
        }

        var bots = roster()
        println("Roster: ${bots.map { "${it.profile}(${it.title}, chat=${it.chat?.messageCount})" }}")
        val bot = bots.firstOrNull { it.profile == profile }
        assumeTrue("No profile named $profile on this dashboard", bot != null)

        // The bot's chat is found by name: the same one every time, also when it had to be created.
        val botChats = BotChats(session, http) { name -> ChatApi(dashboard) { name } }
        val id = botChats.open(profile, bot!!.chat?.id)
        assertEquals("opening again finds the same chat", id, botChats.open(profile, id))
        assertEquals("and so does opening with nothing remembered", id, botChats.open(profile, null))
        val chats = ChatApi(dashboard) { profile }
        val row = chats.row(id)
        println("Bot chat of $profile: $id, title='${row?.title}', messages=${row?.messageCount}, was listed=${bot.chat?.id == id}")
        assertEquals(BOT_CHAT_TITLE, row?.title)
        assertTrue("a bot's chat stays out of the ordinary chat list", chats.sessions(0).sessions.none { it.id == id })
        assertEquals("the chat belongs to the bot's profile and is not found without naming it", null, ChatApi(dashboard) { null }.row(id))

        // A conversation in it, through the app's own connection code with the bot's profile.
        val before = chats.messages(id, 0).messages
        val reloads = ArrayList<String>()
        val chat = ChatConnection(session, socketHttp, storedId = id, reload = { reloads += it; true }, profile = { profile })
        val running = launch { chat.run() }
        withTimeout(30_000) { chat.state.first { it.link == Link.Ready } }
        val prompt = "Reply with exactly: bot-pong"
        chat.send(prompt)
        val state = withTimeout(120_000) { chat.state.first { it.link == Link.Ready && !it.live.running && it.live.items.lastOrNull() is AssistantItem } }
        println("Reply from $profile: ${(state.live.items.last() as AssistantItem).text.take(60)}; chat model ${state.live.provider}/${state.live.model}")
        assertTrue((state.live.items.last() as AssistantItem).text.contains("bot-pong"))
        assertEquals("the chat keeps its stored id", id, chat.storedId)
        running.cancelAndJoin()

        val afterRows = chats.messages(id, 0).messages
        println("Latest page sizes: ${before.size} -> ${afterRows.size}")
        assertNewBotTurn(before, afterRows, prompt, "bot-pong")

        // The roster now shows that chat for the bot, with what was last said.
        bots = roster()
        val after = bots.first { it.profile == profile }
        println("Roster row afterwards: chat=${after.chat}")
        assertNotNull(after.chat)
        assertEquals(id, after.chat!!.id)
        assertTrue(after.chat!!.messageCount >= 2)
        assertFalse(after.hidden)

        // The hidden chat gets its unread mark from the roster, not the ordinary session list.
        fun shelf(lastSeen: Double) = attention(emptyList(), emptyList(), emptySet(), listOf(after),
            mapOf(profile to lastSeen), selected = null)
        val notification = shelf(0.0).single()
        assertTrue(notification.ownChat)
        assertEquals(id, notification.target)
        assertTrue(chats.messages(notification.target, 0).messages.isNotEmpty())
        chats.markRead(notification.target)
        assertTrue(shelf(notification.at!!).isEmpty())

        // The same agent's plus opens a separate topic, with a folder chosen after connecting.
        val files = FilesApi(dashboard) { profile }
        val folder = files.defaultFolder()
        assertTrue(folder.isNotBlank())
        files.list(folder)
        val topic = ChatConnection(session, socketHttp, storedId = null, reload = { true }, profile = { profile })
        val watching = launch { topic.run() }
        try {
            withTimeout(30_000) { topic.state.first { it.link == Link.Ready } }
            topic.startFolder = folder
            topic.send("Reply with exactly: topic-pong")
            withTimeout(120_000) { topic.state.first { !it.live.running && it.live.items.lastOrNull() is AssistantItem } }
            val newId = requireNotNull(topic.storedId)
            assertTrue(newId != id)
            assertNotNull("the topic belongs to the chosen agent", chats.row(newId))
            assertEquals(null, ChatApi(dashboard) { null }.row(newId))
        } finally {
            watching.cancelAndJoin()
            topic.storedId?.takeIf { it != id }?.let { chats.delete(it) }
        }
        assertTrue("the server was told", session.signOut())
    }
}
