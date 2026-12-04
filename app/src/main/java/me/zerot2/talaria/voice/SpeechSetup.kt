package me.zerot2.talaria.voice

import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import me.zerot2.talaria.capabilities.CapabilitiesApi
import me.zerot2.talaria.capabilities.ToolsetProvider

internal enum class SpeechFault {
    /** Speech-to-text is switched off for the profile. */
    Off,
    NeedsKey,
    NeedsSignIn,
    NotInstalled,

    /** The voice that reads out is for another language, and would stay silent on this one. */
    WrongVoice,
}

/** What stands in the way of one half of a spoken conversation: hearing the user, or reading replies out. */
internal data class SpeechIssue(val hearing: Boolean, val fault: SpeechFault, val provider: String = "")

/** How taking turns stands for a profile: what is wrong, and the services in use where the dashboard names them. */
internal data class SpeechReport(val issues: List<SpeechIssue> = emptyList(), val hearing: String = "", val speaking: String = "")

private const val EDGE = "Microsoft Edge TTS"
private const val EDGE_DEFAULT_VOICE = "en-US-AriaNeural"
private val OWN_SCRIPT = setOf("zh", "ja", "ko")
private const val OPENAI_VOICE_KEY = "VOICE_TOOLS_OPENAI_KEY"

/** An Edge voice that reads [language], for the languages whose script other voices cannot read at all. */
internal fun edgeVoiceFor(language: Locale): String = when (language.language) {
    "ja" -> "ja-JP-NanamiNeural"
    "ko" -> "ko-KR-SunHiNeural"
    else -> if (language.country == "CN" || language.script == "Hans") "zh-CN-XiaoxiaoNeural" else "zh-TW-HsiaoChenNeural"
}

/** Whether the dashboard can hold a live call for the profile. */
internal enum class LiveOffer {
    Asking,
    Available,
    NeedsKey,

    /** The dashboard did not answer the question: an older server, or no connection. */
    Unknown,
}

internal suspend fun LiveVoiceApi.offer(): LiveOffer = try {
    if (status().available) LiveOffer.Available else LiveOffer.NeedsKey
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    LiveOffer.Unknown
}

/**
 * What the dashboard already knows about the profile's speech services. It only reads: nothing is
 * recorded, spoken or billed. What cannot be asked (an older server, a provider the dashboard does
 * not list) is not reported, so a report without issues is no promise that speech works.
 *
 * @param language the language the user reads, which the voice that reads out has to manage
 * @param edgeVoice the profile's Edge voice, empty when none is set; asked only when Edge reads out
 * @param openAiKey whether the host finds an OpenAI key by any of its names; asked only when the
 * list says OpenAI's voice key is missing, since speech also runs on the general one
 */
internal suspend fun CapabilitiesApi.speechReport(
    language: Locale,
    openAiKey: suspend () -> Boolean = { false },
    edgeVoice: suspend () -> String,
): SpeechReport {
    suspend fun <T> ask(question: suspend () -> T): T? = try {
        question()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    suspend fun active(name: String) = ask { toolsetConfig(name) }?.providers?.firstOrNull { it.active }

    suspend fun issue(provider: ToolsetProvider?, hearing: Boolean): SpeechIssue? {
        val fault = when (provider?.status) {
            "needs_keys" -> SpeechFault.NeedsKey
            "needs_auth" -> SpeechFault.NeedsSignIn
            "needs_setup" -> SpeechFault.NotInstalled
            else -> return null
        }
        val onlyVoiceKey = provider.envVars.map { it.key } == listOf(OPENAI_VOICE_KEY)
        if (fault == SpeechFault.NeedsKey && onlyVoiceKey && ask { openAiKey() } == true) return null
        return SpeechIssue(hearing, fault, provider.name)
    }

    val off = ask { toolsets() }?.any { it.name == "stt" && !it.enabled } == true
    val hearing = if (off) null else active("stt")
    val speaking = active("tts")
    var speakingIssue = issue(speaking, hearing = false)
    if (speakingIssue == null && speaking?.name == EDGE && language.language in OWN_SCRIPT) {
        val voice = ask { edgeVoice() }?.ifEmpty { EDGE_DEFAULT_VOICE }
        if (voice != null && !voice.startsWith(language.language + "-") && "Multilingual" !in voice) {
            speakingIssue = SpeechIssue(hearing = false, SpeechFault.WrongVoice, voice)
        }
    }
    return SpeechReport(
        listOfNotNull(if (off) SpeechIssue(hearing = true, SpeechFault.Off) else issue(hearing, hearing = true), speakingIssue),
        hearing?.name.orEmpty(),
        speaking?.name.orEmpty(),
    )
}
