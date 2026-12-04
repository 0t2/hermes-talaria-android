package me.zerot2.talaria.voice

import java.util.Locale
import kotlinx.coroutines.runBlocking
import me.zerot2.talaria.auth.FakeDashboard.Companion.json
import me.zerot2.talaria.auth.SignedInFixture
import me.zerot2.talaria.capabilities.CapabilitiesApi
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

class SpeechSetupTest {
    private val fixture = SignedInFixture()
    private val server = fixture.dashboard
    private val api = CapabilitiesApi(fixture.api, "work")

    @After
    fun tearDown() = server.close()

    private fun toolsets(sttOn: Boolean) {
        server.routes["/api/tools/toolsets"] = { json(200, """[{"name":"stt","enabled":$sttOn},{"name":"tts","enabled":false}]""") }
    }

    private fun provider(toolset: String, status: String, name: String) {
        server.routes["/api/tools/toolsets/$toolset/config"] = {
            json(200, """{"providers":[{"name":"Other","status":"needs_keys","is_active":false},{"name":"$name","status":"$status","is_active":true}]}""")
        }
    }

    @Test
    fun onlyTheProvidersInUseAreJudged() = runBlocking {
        toolsets(sttOn = true)
        provider("stt", "ready", "Local Whisper")
        provider("tts", "needs_auth", "xAI TTS")
        assertEquals(listOf(SpeechIssue(hearing = false, SpeechFault.NeedsSignIn, "xAI TTS")), api.speechReport(Locale.US) { "" }.issues)
    }

    @Test
    fun speechToTextSwitchedOffIsSaidWhateverItsProvider() = runBlocking {
        toolsets(sttOn = false)
        provider("stt", "ready", "Local Whisper")
        provider("tts", "ready", "Microsoft Edge TTS")
        assertEquals(listOf(SpeechIssue(hearing = true, SpeechFault.Off)), api.speechReport(Locale.US) { "" }.issues)
    }

    @Test
    fun anEdgeVoiceForAnotherLanguageIsToldToWhoReadsChinese() = runBlocking {
        toolsets(sttOn = true)
        provider("stt", "ready", "Local Whisper")
        provider("tts", "ready", "Microsoft Edge TTS")
        val silent = listOf(SpeechIssue(hearing = false, SpeechFault.WrongVoice, "en-US-AriaNeural"))
        assertEquals(silent, api.speechReport(Locale.TAIWAN) { "" }.issues)
        assertEquals(emptyList<SpeechIssue>(), api.speechReport(Locale.TAIWAN) { "zh-TW-HsiaoChenNeural" }.issues)
        assertEquals(emptyList<SpeechIssue>(), api.speechReport(Locale.TAIWAN) { "en-US-AvaMultilingualNeural" }.issues)
        assertEquals(emptyList<SpeechIssue>(), api.speechReport(Locale.US) { "" }.issues)
    }

    @Test
    fun aLiveCallIsOfferedOnlyWhenTheDashboardSaysSo() = runBlocking {
        val calls = LiveVoiceApi(fixture.api, "work")
        assertEquals(LiveOffer.Unknown, calls.offer())
        server.routes["/api/audio/voice-live/status"] = { json(200, """{"ok":true,"mode":"chained","available":false,"reason":"no key"}""") }
        assertEquals(LiveOffer.NeedsKey, calls.offer())
        server.routes["/api/audio/voice-live/status"] = { json(200, """{"ok":true,"mode":"chained","available":true}""") }
        assertEquals(LiveOffer.Available, calls.offer())
    }

    @Test
    fun openAiSpeechRunsOnTheGeneralKeyToo() = runBlocking {
        toolsets(sttOn = true)
        provider("tts", "ready", "Local")
        server.routes["/api/tools/toolsets/stt/config"] = {
            json(200, """{"providers":[{"name":"OpenAI","status":"needs_keys","is_active":true,"env_vars":[{"key":"VOICE_TOOLS_OPENAI_KEY"}]}]}""")
        }
        assertEquals(emptyList<SpeechIssue>(), api.speechReport(Locale.US, { true }) { "" }.issues)
        assertEquals(listOf(SpeechIssue(hearing = true, SpeechFault.NeedsKey, "OpenAI")), api.speechReport(Locale.US, { false }) { "" }.issues)
    }

    @Test
    fun aDashboardThatCannotBeAskedReportsNothing() = runBlocking {
        assertEquals(emptyList<SpeechIssue>(), api.speechReport(Locale.US) { "" }.issues)
    }
}
