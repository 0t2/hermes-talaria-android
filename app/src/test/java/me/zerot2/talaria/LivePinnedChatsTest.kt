package me.zerot2.talaria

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
import me.zerot2.talaria.bots.Bot
import me.zerot2.talaria.chat.AssistantItem
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.chat.ChatConnection
import me.zerot2.talaria.chat.Link
import me.zerot2.talaria.chat.SessionRow
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.ServerAddress
import me.zerot2.talaria.net.newHttpClient
import me.zerot2.talaria.ui.bots.Topic
import me.zerot2.talaria.ui.bots.topicOrder
import me.zerot2.talaria.ui.bots.agentActivityTimes
import me.zerot2.talaria.ui.bots.agentsByActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class LivePinnedChatsTest {
    @Test fun replyingToTheOlderPinDoesNotMoveIt() = runBlocking {
        val url = System.getenv("TALARIA_LIVE_URL").orEmpty()
        assumeTrue("TALARIA_LIVE_URL is not set", url.isNotEmpty())
        val http = newHttpClient()
        val auth = AuthApi(http)
        val session = Session(auth, MemoryStore(), SignInFlow(auth), Dispatchers.Unconfined)
        session.restore()
        session.signIn(ServerAddress.parse(url), System.getenv("HERMES_DASHBOARD_BASIC_AUTH_USERNAME").orEmpty(),
            System.getenv("HERMES_DASHBOARD_BASIC_AUTH_PASSWORD").orEmpty())
        val chats = ChatApi(DashboardApi(http, session))
        val agent = Bot("default", "Default")
        val pair = List(2) { ChatConnection(session, http, storedId = null, reload = { true }) }
        val loops = pair.map { launch { it.run() } }
        suspend fun turn(chat: ChatConnection, word: String) = withTimeout(60_000) {
            chat.state.first { it.link == Link.Ready }
            val before = chat.state.value.live.items.filterIsInstance<AssistantItem>().size
            chat.send("Reply with exactly: $word")
            chat.state.first { !it.live.running && it.live.items.filterIsInstance<AssistantItem>().size > before }
        }
        try {
            turn(pair[0], "alpha")
            turn(pair[1], "bravo")
            val ids = pair.map { checkNotNull(it.storedId) }
            ids.forEach { chats.setPinned(it, true) }
            suspend fun pins() = chats.sessions(0).sessions.filter { it.pinned && it.id in ids }
            fun order(rows: List<SessionRow>) =
                rows.map { Topic(agent, it) }.sortedWith(topicOrder).map { it.row.id }
            val before = pins()
            assertEquals(ids.reversed(), order(before))
            turn(pair[0], "charlie")
            val after = pins()
            assertTrue(after.single { it.id == ids[0] }.lastActive!! > after.single { it.id == ids[1] }.lastActive!!)
            assertEquals(ids.reversed(), order(after))
            // Reuse real activity revisions as two profiles with the same relative history.
            val other = Bot("other", "Other")
            val bots = listOf(agent, other)
            fun ranked(rows: List<SessionRow>): List<Bot> {
                val topics = rows.map { Topic(if (it.id == ids[0]) agent else other, it) }
                val times = agentActivityTimes(bots, topics)
                for (topic in topics) assertEquals(topic.row.lastActive, times[topic.bot.profile])
                return agentsByActivity(bots, times)
            }
            assertEquals(listOf(other, agent), ranked(before))
            assertEquals(listOf(agent, other), ranked(after))
        } finally {
            loops.forEach { it.cancelAndJoin() }
            pair.mapNotNull { it.storedId }.forEach { chats.delete(it) }
            session.signOut()
        }
    }
}
