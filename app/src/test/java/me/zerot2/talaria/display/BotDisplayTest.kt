package me.zerot2.talaria.display

import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.*
import me.zerot2.talaria.auth.SignedInFixture
import me.zerot2.talaria.chat.FakeGateway
import me.zerot2.talaria.net.newHttpClient
import mockwebserver3.MockResponse
import okhttp3.*
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.*
import org.junit.Test

class BotDisplayTest {
    private fun handshake(w: Int, h: Int) = Buffer().apply {
        writeUtf8("RFB 003.008\n")
        writeByte(1).writeByte(1).writeInt(0)
        writeShort(w).writeShort(h).write(ByteArray(16)).writeInt(0)
    }
    private fun rectangle(x: Int, color: Int) = Buffer().apply {
        writeByte(0).writeByte(0).writeShort(1)
        writeShort(x).writeShort(0).writeShort(1).writeShort(1).writeInt(0).writeIntLe(color)
    }

    @Test fun fragmentedRectanglesKeepUnaffectedPixelsAndRejectOutOfBoundsUpdates() = runBlocking {
        val source = handshake(2, 1).write(rectangle(0, 0x123456).readByteString())
            .write(rectangle(1, 0x654321).readByteString()).write(rectangle(2, 0xffffff).readByteString())
        val frames = mutableListOf<DesktopFrame>()
        val sent = mutableListOf<ByteString>()
        val reader = Rfb(read = { source.readByteString(minOf(3L, source.size)) }, send = sent::add)
        try { reader.observe(frames::add); fail() } catch (_: IOException) { }
        assertEquals(2, frames.size)
        assertArrayEquals(intArrayOf(0xff123456.toInt(), 0xff654321.toInt()), frames.last().pixels)
        assertEquals(1, sent[2][0].toInt()) // shared ClientInit
    }

    @Test fun observesInProfileAndSendsInputOnlyWithTheViewerLease() = runBlocking {
        val fixture = SignedInFixture()
        fixture.dashboard.use { dashboard ->
            val identity = "local-viewer"
            val hash = identity.encodeUtf8().sha256().hex().take(12)
            val gateway = FakeGateway()
            dashboard.gateway = gateway
            gateway.handler = { method, params ->
                assertEquals("\"bot\"", params["profile"].toString())
                when (method) {
                    "display.observe" -> """{"viewer_id":"$identity","ticket":"display-test","profile_key":"home"}"""
                    "display.lease.acquire" -> """{"lease":{"holder":"human","viewer_hash":"$hash","epoch":1}}"""
                    "display.lease.release" -> """{"lease":{"holder":"agent","epoch":2}}"""
                    else -> error(method)
                }
            }
            val input = CopyOnWriteArrayList<ByteString>()
            dashboard.sockets["/api/display/ws"] = { url ->
                assertEquals("display-test", url.queryParameter("display_ticket"))
                MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                    override fun onOpen(webSocket: WebSocket, response: Response) {
                        webSocket.send(handshake(1, 1).write(rectangle(0, 1).readByteString()).readByteString())
                    }
                    override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                        if (bytes.size > 0 && bytes[0].toInt() in 4..5) input += bytes
                    }
                }).build()
            }
            var viewer: BotDisplay.Viewer? = null
            val ready = CompletableDeferred<Unit>()
            val job = launch {
                BotDisplay(fixture.session, newHttpClient(), "bot").observe({ viewer = it }) { ready.complete(Unit) }
            }
            try {
                withTimeout(3000) { ready.await() }
                val handle = requireNotNull(viewer)
                handle.click(0, 0)
                handle.key(65)
                assertTrue(handle.control(true))
                handle.click(0, 0)
                handle.key(66)
                withTimeout(3000) { while (input.size < 2) delay(10) }
                assertEquals(listOf(5, 4), input.map { it[0].toInt() })
                gateway.event("display.lease", "", """{"profile_key":"other","lease":{"holder":"agent","epoch":2}}""")
                gateway.event("display.lease", "", """{"profile_key":"home","lease":{"holder":"agent","epoch":3}}""")
                withTimeout(3000) { while (handle.holding.value) delay(10) }
                handle.click(0, 0)
                assertEquals(2, input.size)
            } finally { job.cancelAndJoin() }
            assertEquals(1, gateway.connections.get())
            assertEquals("\"local-viewer\"", gateway.calls("display.lease.release").single()["viewer_id"].toString())
        }
    }
}
