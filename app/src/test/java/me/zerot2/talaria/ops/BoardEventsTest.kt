package me.zerot2.talaria.ops

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import me.zerot2.talaria.auth.SignedInFixture
import me.zerot2.talaria.net.newHttpClient
import mockwebserver3.MockResponse
import okhttp3.*
import org.junit.Assert.*
import org.junit.Test

class BoardEventsTest {
    @Test fun reconnectsToTheSameBoardFromTheNewestCursor() = runBlocking {
        val fixture = SignedInFixture()
        fixture.dashboard.use { dashboard ->
            val requests = AtomicInteger()
            val refreshed = CompletableDeferred<Unit>()
            val tickets = mutableListOf<String?>()
            dashboard.sockets["/api/plugins/kanban/events"] = { url ->
                val next = requests.incrementAndGet()
                tickets += url.queryParameter("ticket")
                assertEquals("ops", url.queryParameter("board"))
                assertEquals(if (next == 1) null else "9", url.queryParameter("since"))
                MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        if (next == 1) {
                            webSocket.send("""{"events":[{"id":9}],"cursor":9}""")
                            webSocket.close(1000, null)
                        }
                    }
                }).build()
            }
            var updates = 0
            val observer = launch {
                BoardEvents(fixture.session, newHttpClient()).observe("ops") {
                    if (++updates == 3) refreshed.complete(Unit)
                }
            }
            try { withTimeout(6000) { refreshed.await() } } finally { observer.cancelAndJoin() }
            assertEquals(2, tickets.size)
            assertEquals(2, dashboard.seen.count { it.path.endsWith("/ws-ticket") })
        }
    }
}
