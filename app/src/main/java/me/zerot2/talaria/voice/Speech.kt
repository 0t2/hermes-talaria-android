package me.zerot2.talaria.voice

import java.io.IOException
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.json.*
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.net.*
import okhttp3.OkHttpClient
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.decodeBase64

internal const val MIC_RATE = 16000
internal const val MAX_RECORDING_BYTES = MIC_RATE * 2 * 120

// The upload routes wait as long as the server works; a voice conversation should not.
private const val FALLBACK_MILLIS = 90_000L

/** A microphone stream is recorded once. If live recognition is unavailable, upload the same audio. */
internal class Speech(private val api: DashboardApi, private val session: Session, private val http: OkHttpClient, private val profile: String?) {
    val live = LiveVoiceApi(api, profile)

    private suspend fun stream(name: String) = session.withTicket { server, ticket ->
        val url = server.url("/api/audio/$name-stream").addQueryParameter("ticket", ticket)
        profile?.let { url.addQueryParameter("profile", it) }
        BinarySocket.open(http, url.build())
    }

    suspend fun transcribe(audio: Flow<ByteString>, partial: (String) -> Unit): String = coroutineScope {
        // No live stream (an older server, a refused ticket): the recording is uploaded at the end.
        val socket = try { stream("transcribe") } catch (_: IOException) { null } catch (_: HermesException) { null }
        val recording = Buffer()
        try {
            val answer = socket?.let { ws ->
                async {
                    try {
                        for (frame in ws.incoming) {
                            val msg = (frame as? SocketFrame.Text)?.value?.let { Json.parseToJsonElement(it) as? JsonObject } ?: continue
                            when (msg["type"]?.jsonPrimitive?.content) {
                                "partial" -> partial(msg["text"]?.jsonPrimitive?.content.orEmpty())
                                "final" -> return@async msg["transcript"]?.jsonPrimitive?.content
                                "error" -> return@async null
                            }
                        }
                    } catch (_: IOException) { }
                    null
                }
            }
            var streaming = socket != null
            fun transmit(write: (BinarySocket) -> Unit) {
                if (streaming && socket != null) try { write(socket) } catch (_: IOException) { streaming = false }
            }
            transmit { it.send("""{"sample_rate":16000}""") }
            audio.collect { chunk ->
                require(recording.size + chunk.size <= MAX_RECORDING_BYTES)
                recording.write(chunk)
                if (answer?.isCompleted == false) transmit { it.send(chunk) }
            }
            if (recording.size == 0L) return@coroutineScope ""
            transmit { it.send("""{"eos":true}""") }
            if (streaming) withTimeoutOrNull(30_000) { answer?.await() }?.let { return@coroutineScope it }
            answer?.cancel()
            val body = buildJsonObject {
                put("mime_type", "audio/wav")
                put("data_url", "data:audio/wav;base64," + wave(recording.readByteString()).base64())
            }
            val reply = withTimeoutOrNull(FALLBACK_MILLIS) { api.postSlow("/api/audio/transcribe", body, "profile" to profile) }
                ?: throw HermesException.Unreachable(IOException("Transcription timed out"))
            if (reply.status !in 200..299) throw reply.failure()
            reply.string("transcript") ?: throw HermesException.NotHermes()
        } finally { socket?.close() }
    }

    /** Once PCM has played, a broken stream must never restart the same sentence via HTTP. */
    suspend fun speak(text: String, pcm: suspend (Int, ByteString) -> Unit, file: suspend (ByteString) -> Unit) {
        var played = false
        try {
            stream("speak").use { ws ->
                ws.send(buildJsonObject { put("text", text); put("done", true) }.toString())
                var rate = 0
                while (true) {
                    val frame = withTimeoutOrNull(60_000) { ws.incoming.receiveCatching().getOrNull() } ?: break
                    when (frame) {
                        is SocketFrame.Text -> {
                            val msg = Json.parseToJsonElement(frame.value).jsonObject
                            when (msg["type"]?.jsonPrimitive?.content) {
                                "start" -> {
                                    rate = msg["sample_rate"]?.jsonPrimitive?.intOrNull ?: 0
                                    if (rate !in 8000..96000 || msg["channels"]?.jsonPrimitive?.intOrNull != 1) break
                                }
                                "end" -> return
                                "fallback", "error" -> break
                            }
                        }
                        is SocketFrame.Bytes -> {
                            if (rate == 0 || frame.value.size % 2 != 0) break
                            if (frame.value.size > 0) {
                                played = true
                                pcm(rate, frame.value)
                            }
                        }
                    }
                }
            }
        } catch (e: IOException) { if (played) throw e }
        if (played) throw IOException("Speech stream ended early")
        val reply = withTimeoutOrNull(FALLBACK_MILLIS) { api.postAudio("/api/audio/speak", buildJsonObject { put("text", text) }, profile) }
            ?: throw HermesException.Unreachable(IOException("Speech timed out"))
        if (reply.status !in 200..299) throw reply.failure()
        val url = reply.string("data_url").orEmpty()
        if (!url.startsWith("data:audio/") || ";base64," !in url) throw HermesException.NotHermes()
        file(url.substringAfter(";base64,").decodeBase64() ?: throw HermesException.NotHermes())
    }

    private fun wave(pcm: ByteString): ByteString = Buffer().apply {
        writeUtf8("RIFF").writeIntLe(36 + pcm.size).writeUtf8("WAVEfmt ").writeIntLe(16)
        writeShortLe(1).writeShortLe(1).writeIntLe(MIC_RATE).writeIntLe(MIC_RATE * 2)
        writeShortLe(2).writeShortLe(16).writeUtf8("data").writeIntLe(pcm.size).write(pcm)
    }.readByteString()
}
