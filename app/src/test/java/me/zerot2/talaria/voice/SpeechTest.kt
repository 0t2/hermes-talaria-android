package me.zerot2.talaria.voice

import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.flowOf
import kotlinx.serialization.json.*
import me.zerot2.talaria.auth.*
import me.zerot2.talaria.net.newHttpClient
import mockwebserver3.MockResponse
import okhttp3.*
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.encodeUtf8
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class SpeechTest {
    private val fixture = SignedInFixture()
    private val speech = Speech(fixture.api, fixture.session, newHttpClient(), "bot")
    private val sample = "1234".encodeUtf8()
    @After fun close() = fixture.dashboard.close()

    @Test fun liveSignallingKeepsTheProfileAndExactSdp() = runBlocking {
        val offer = "v=0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\n"
        fixture.dashboard.routes["/api/audio/voice-live/status"] = { req ->
            assertEquals("bot", req.url.queryParameter("profile"))
            FakeDashboard.json(200, """{"ok":true,"mode":"gpt-live","available":true}""")
        }
        fixture.dashboard.routes["/api/audio/elevenlabs/voices"] = { req ->
            assertEquals("bot", req.url.queryParameter("profile"))
            FakeDashboard.json(200, """{"available":true,"voices":[{"voice_id":"v","label":"Reader"}]}""")
        }
        fixture.dashboard.routes["/api/audio/voice-live/session"] = { req ->
            assertEquals("bot", req.url.queryParameter("profile"))
            assertEquals("POST", req.method)
            assertEquals(offer, Json.parseToJsonElement(req.body.utf8()).jsonObject.getValue("sdp").jsonPrimitive.content)
            FakeDashboard.json(200, """{"ok":true,"transport":{"type":"webrtc","sdp":"answer\r\n"}}""")
        }
        assertTrue(speech.live.status().available)
        assertEquals("Reader", speech.live.voices().voices.single().label)
        assertEquals("answer\r\n", speech.live.connect(offer))
    }

    @Test fun partialAndFinalStayOnTheRecordingProfile() = runBlocking {
        val received = CompletableDeferred<ByteString>()
        fixture.dashboard.sockets["/api/audio/transcribe-stream"] = { url ->
            assertEquals("bot", url.queryParameter("profile"))
            MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, bytes: ByteString) { received.complete(bytes) }
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val message = Json.parseToJsonElement(text).jsonObject
                    if ("sample_rate" in message) {
                        assertEquals(16000, message.getValue("sample_rate").jsonPrimitive.int)
                        webSocket.send("""{"type":"partial","text":"hel"}""")
                    } else webSocket.send("""{"type":"final","transcript":"hello"}""")
                }
            }).build()
        }
        val partial = mutableListOf<String>()
        assertEquals("hello", speech.transcribe(flowOf(sample), partial::add))
        assertEquals(listOf("hel"), partial)
        assertEquals(sample, withTimeout(3000) { received.await() })
        assertEquals(0, fixture.dashboard.count("/api/audio/transcribe"))
    }

    @Test fun batchFallbackSendsTheOriginalWavAndAcceptsSilence() = runBlocking {
        fixture.dashboard.routes["/api/audio/transcribe"] = { call ->
            assertEquals("bot", call.url.queryParameter("profile"))
            val data = Json.parseToJsonElement(call.body.utf8()).jsonObject.getValue("data_url").jsonPrimitive.content
            val wave = Buffer().write(data.substringAfter("data:audio/wav;base64,").decodeBase64()!!)
            assertEquals("RIFF", wave.readUtf8(4))
            assertEquals(36 + sample.size, wave.readIntLe())
            wave.skip(16)
            assertEquals(16000, wave.readIntLe())
            wave.skip(16)
            assertEquals(sample, wave.readByteString())
            FakeDashboard.json(200, """{"transcript":""}""")
        }
        assertEquals("", speech.transcribe(flowOf(sample)) {})
    }

    @Test fun playbackFallbackUsesAudioDataAndNeverRepeatsPlayedFrames() = runBlocking {
        var output: ByteString? = null
        fixture.dashboard.routes["/api/audio/speak"] = { call ->
            assertEquals("bot", call.url.queryParameter("profile"))
            assertEquals("""{"text":"hello"}""", call.body.utf8())
            FakeDashboard.json(200, """{"data_url":"data:audio/mp3;base64,MTIzNA=="}""")
        }
        speech.speak("hello", { _, _ -> fail() }, { output = it })
        assertEquals(sample, output)
        fixture.dashboard.sockets["/api/audio/speak-stream"] = {
            MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    webSocket.send("""{"type":"start","sample_rate":24000,"channels":1}""")
                    webSocket.send(sample)
                    webSocket.send("""{"type":"fallback"}""")
                }
            }).build()
        }
        var rate = 0
        try { speech.speak("hello", { hz, bytes -> rate = hz; assertEquals(sample, bytes) }, { fail() }); fail() }
        catch (_: IOException) { }
        assertEquals(24000, rate)
        assertEquals(1, fixture.dashboard.count("/api/audio/speak"))
    }
}
