package me.zerot2.talaria

import androidx.lifecycle.viewModelScope
import java.util.concurrent.Executors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import me.zerot2.talaria.auth.AuthApi
import me.zerot2.talaria.auth.MemoryStore
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.auth.SignInFlow
import me.zerot2.talaria.chat.AssistantItem
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.chat.Link
import me.zerot2.talaria.chat.SettingsApi
import me.zerot2.talaria.chat.asSeed
import me.zerot2.talaria.chat.storedRowId
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.ServerAddress
import me.zerot2.talaria.net.newHttpClient
import me.zerot2.talaria.ui.transcript.TranscriptHistory
import me.zerot2.talaria.ui.transcript.TranscriptViewModel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LiveDeferredBranchTest {
    @Test
    fun savedCutSurvivesTheNextTurn() = runBlocking {
        val url = System.getenv("TALARIA_LIVE_URL").orEmpty()
        assumeTrue(url.isNotEmpty())
        val http = newHttpClient()
        val auth = AuthApi(http)
        val session = Session(auth, MemoryStore(), SignInFlow(auth), Dispatchers.Unconfined)
        session.restore()
        session.signIn(ServerAddress.parse(url), System.getenv("HERMES_DASHBOARD_BASIC_AUTH_USERNAME").orEmpty(),
            System.getenv("HERMES_DASHBOARD_BASIC_AUTH_PASSWORD").orEmpty())
        val api = DashboardApi(http, session)
        val chats = ChatApi(api)
        val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        Dispatchers.setMain(main)
        val models = mutableListOf<TranscriptViewModel>()
        suspend fun open(id: String?): TranscriptViewModel {
            val model = TranscriptViewModel(chats, SettingsApi(api) { null }, session, http, id, "Branch test")
            models.add(model)
            model.setActive(true)
            withTimeout(30_000) { while (!model.state.loaded || model.state.link != Link.Ready) delay(50) }
            return model
        }
        try {
            withContext(main) {
                val first = open(null)
                first.draft = "Reply with exactly: alpha"
                first.send()
                withTimeout(90_000) {
                    while (first.state.running || first.state.items.none { it is AssistantItem && it.text.isNotBlank() }) delay(50)
                }
                val parent = requireNotNull(first.storedId)
                first.setActive(false)
                val original = chats.messages(parent, 0).messages.mapNotNull { it.asSeed() }
                // A one-row window forces a complete overlap without requiring 120 model steps.
                val window = TranscriptHistory(chats, parent, null, "", pageSize = 1) { parent }
                assertTrue(window.readOlder(1, null).updated)
                val firstPage = window.oldestRow!!
                val chat = open(parent)
                val cut = chat.state.items.filterIsInstance<AssistantItem>().last()
                val row = requireNotNull(storedRowId(cut.key))
                chat.draft = "Use the terminal to run exactly: sleep 5 && echo bravo. Then reply with exactly: bravo"
                chat.send()
                withTimeout(30_000) { while (!chat.state.running) delay(50) }
                chat.branchFrom(cut.key)
                assertEquals(row, chat.state.pendingBranch)
                chat.cancelBranch()
                assertNull(chat.state.pendingBranch)
                chat.branchFrom(cut.key)
                assertEquals(row, chat.state.pendingBranch)
                assertNull(chat.state.branched)
                withTimeout(120_000) {
                    while (chat.state.branched == null) {
                        chat.state.actionError?.let { throw it }
                        delay(50)
                    }
                }
                val child = requireNotNull(chat.state.branched)
                assertNull(window.readOlder(20) { true }.error)
                assertTrue(window.oldestRow!! < firstPage)
                assertEquals(original.size, window.size)
                assertTrue(!window.hasOlder)
                assertNotEquals(parent, child)
                assertTrue(!chat.state.running)
                assertEquals(original, chats.messages(child, 0).messages.mapNotNull { it.asSeed() })
                val end = chats.messages(parent, 0).messages.mapNotNull { it.asSeed() }.last()
                assertTrue(end.first == "assistant" && end.second.contains("bravo", ignoreCase = true))
                chat.setActive(false)
                assertEquals(child, open(child).storedId)
            }
        } finally {
            withContext(main) {
                models.forEach { it.setActive(false); it.viewModelScope.coroutineContext.job.cancelAndJoin() }
            }
            Dispatchers.resetMain()
            main.close()
            models.flatMap { listOfNotNull(it.storedId, it.state.branched) }.distinct().reversed().forEach { chats.delete(it) }
            session.signOut()
        }
        Unit
    }
}
