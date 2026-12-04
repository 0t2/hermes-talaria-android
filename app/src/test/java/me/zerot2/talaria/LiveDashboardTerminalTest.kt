package me.zerot2.talaria

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import me.zerot2.talaria.auth.AuthApi
import me.zerot2.talaria.auth.MemoryStore
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.auth.SignInFlow
import me.zerot2.talaria.chat.string
import me.zerot2.talaria.management.DashboardTerminal
import me.zerot2.talaria.net.BinarySocket
import me.zerot2.talaria.net.HermesJson
import me.zerot2.talaria.net.ServerAddress
import me.zerot2.talaria.net.SocketFrame
import me.zerot2.talaria.net.newHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class LiveDashboardTerminalTest {
    @Test fun authenticatedDashboardRunsConsoleAndStartsItsTui() = runBlocking {
        val url = System.getenv("TALARIA_LIVE_URL").orEmpty()
        assumeTrue("TALARIA_LIVE_URL is not set", url.isNotEmpty())
        val http = newHttpClient()
        val auth = AuthApi(http)
        val session = Session(auth, MemoryStore(), SignInFlow(auth))
        session.restore()
        session.signIn(ServerAddress.parse(url), System.getenv("HERMES_DASHBOARD_BASIC_AUTH_USERNAME").orEmpty(),
            System.getenv("HERMES_DASHBOARD_BASIC_AUTH_PASSWORD").orEmpty())
        try {
            val service = DashboardTerminal(session, http, "default")
            service.console().use { socket ->
                assertEquals("default", socket.frame("ready").string("profile"))
                socket.send("""{"type":"command","line":"help"}""")
                assertTrue(socket.frame("output").string("data").orEmpty().contains("Supported commands"))
                assertEquals("ok", socket.frame("complete").string("status"))
                socket.send("""{"type":"command","line":"config set display.busy_input_mode queue"}""")
                assertEquals("config set display.busy_input_mode queue", socket.frame("confirm_required").string("command"))
                assertEquals("confirm_required", socket.frame("complete").string("status"))
                socket.send("""{"type":"cancel"}""")
                assertEquals("cancelled", socket.frame("complete").string("status"))
            }
            service.tui().use { socket ->
                socket.send("\u001b[RESIZE:74;28]")
                val rendered = StringBuilder()
                var requestedHelp = false
                withTimeout(30_000) {
                    for (frame in socket.incoming) {
                        rendered.append(frame.text())
                        val text = ANSI.replace(rendered, "")
                        if (!requestedHelp && text.contains("hermes", ignoreCase = true)) {
                            requestedHelp = true
                            delay(750)
                            socket.send("/help\r")
                        }
                        if (requestedHelp && text.contains("Hotkeys", ignoreCase = true)) break
                    }
                }
                assertTrue("The embedded TUI rendered its interactive help", requestedHelp &&
                    rendered.contains("\u001b[") && ANSI.replace(rendered, "").contains("Hotkeys", ignoreCase = true))
            }
        } finally {
            session.signOut()
        }
    }

    private suspend fun BinarySocket.frame(type: String): JsonObject = withTimeout(6000) {
        for (frame in incoming) {
            val payload = HermesJson.decodeFromString<JsonObject>(frame.text())
            if (payload.string("type") == type) return@withTimeout payload
        }
        error("Console closed before $type")
    }

    private val ANSI = Regex("\u001b\\[[0-?]*[ -/]*[@-~]")

    private fun SocketFrame.text() = when (this) {
        is SocketFrame.Text -> value
        is SocketFrame.Bytes -> value.utf8()
    }
}
