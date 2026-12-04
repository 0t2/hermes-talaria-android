package me.zerot2.talaria.voice

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.Reply
import me.zerot2.talaria.net.failure

@Serializable internal data class VoiceList(val available: Boolean, val voices: List<Voice>) {
    @Serializable data class Voice(@SerialName("voice_id") val id: String, val label: String)
}
@Serializable internal data class LiveVoiceStatus(val available: Boolean, val mode: String, val reason: String? = null)
@Serializable private data class LiveAnswer(val ok: Boolean, val transport: Transport) {
    @Serializable data class Transport(val type: String, val sdp: String)
}

internal class LiveVoiceApi(private val api: DashboardApi, profile: String?) {
    private val scope = "profile" to profile

    suspend fun voices(): VoiceList = api.get("/api/audio/elevenlabs/voices", scope).read()
    suspend fun status(): LiveVoiceStatus = api.get("/api/audio/voice-live/status", scope).read()

    suspend fun connect(offer: String): String {
        require(offer.isNotBlank())
        // The SDP trailing CRLF is significant to the provider.
        val answer = api.postSlow("/api/audio/voice-live/session", buildJsonObject { put("sdp", offer) }, scope).read<LiveAnswer>()
        if (!answer.ok || answer.transport.type != "webrtc" || answer.transport.sdp.isBlank()) throw HermesException.NotHermes()
        return answer.transport.sdp
    }

    private inline fun <reified T> Reply.read(): T {
        if (status !in 200..299) throw failure()
        return decode<T>() ?: throw HermesException.NotHermes()
    }
}
