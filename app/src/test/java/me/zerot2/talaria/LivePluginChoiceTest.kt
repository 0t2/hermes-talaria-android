package me.zerot2.talaria

import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.*
import me.zerot2.talaria.chat.*
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class LivePluginChoiceTest {
    @Test fun interactivePluginUsesOnlyItsIssuingAndroidViewer() = runBlocking {
        assumeTrue(!System.getenv("TALARIA_PLUGIN_CHOICE_TEST").isNullOrEmpty())
        val host = AuthorityTestHost.login("home")
        val result = host.rpc("session.create", buildJsonObject {
            put("request_id", UUID.randomUUID().toString())
            put("source", "gui")
        })
        val id = (result["stored_session_id"] ?: result.getValue("session_id")).jsonPrimitive.content
        fun viewer() = ChatConnection(host.session, host.http, id, reload = { true }, profile = { "default" })
        val owner = viewer()
        val peer = viewer()
        val loops = listOf(owner, peer).map { launch { it.run() } }
        try {
            withTimeout(30_000) {
                owner.state.first { it.link == Link.Ready }
                peer.state.first { it.link == Link.Ready }
                val command = async { owner.runCommand("/talaria-pick") }
                val request = owner.state.first { it.live.pending.isNotEmpty() }.live.pending.single() as ClarifyRequest
                assertTrue(request.owner?.isNotBlank() == true)
                assertEquals("Talaria fixture question", request.questions.single().question)
                assertTrue(peer.state.value.live.pending.isEmpty())
                peer.answer(request, mapOf("q0" to "Red"))
                owner.answer(request, mapOf("q0" to "Blue"))
                assertEquals("Talaria choice Blue", (command.await() as CommandResult.Output).text)
                assertTrue(peer.state.value.live.pending.isEmpty())
            }
        } finally {
            loops.forEach { it.cancelAndJoin() }
            ChatApi(host.api) { "default" }.delete(id)
        }
    }
}
