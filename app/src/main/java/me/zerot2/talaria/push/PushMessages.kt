package me.zerot2.talaria.push

import java.security.GeneralSecurityException
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.zerot2.talaria.net.HermesJson
import me.zerot2.talaria.notify.isSilence

/**
 * What one pairing of a profile left on the phone.
 *
 * @param installId names the profile's pairing; part of what a preview is sealed with
 * @param previewKey opens the previews Hermes seals, base64
 * @param relayUrl the relay on the Hermes host the profile was paired with
 * @param registration marks what the phone was registered with for the profile ([PushPairer.mark]): another mark means the endpoint changed since
 */
@Serializable
data class PushPairing(val installId: String, val previewKey: String, val relayUrl: String, val registration: String = "") {
    // The key must never reach a log through string formatting.
    override fun toString(): String = "PushPairing(installId=${installId.take(8)}…)"
}

/**
 * A notification as Hermes sealed it for this phone.
 *
 * @param kind what the notification is about, as the relay was told: `delivery`, `reply`, `approval`, …
 *   The one field that was not sealed: see [openPush]
 * @param subtitle for a scheduled run, the task's name
 * @param profile the Hermes profile it comes from; `default` for the one Hermes runs as
 * @param source where the turn began; `cron` for a scheduled run
 * @param sessionId the chat, or the run filed in the inbox
 */
data class PushPreview(val kind: String, val title: String, val subtitle: String, val body: String, val profile: String,
    val source: String, val sessionId: String) {
    // The words of a reply are not for a log.
    override fun toString(): String = "PushPreview(kind=$kind, source=$source)"
}

@Serializable
private class SealedPreview(val title: String = "", val subtitle: String = "", val body: String = "", val hermes: SealedMeta = SealedMeta())

@Serializable
private class SealedMeta(val profile: String = "", @SerialName("session_id") val sessionId: String = "", val source: String = "")

/**
 * Opens what the distributor handed over, once the Web Push layer is off: Hermes's notification
 * with its words sealed (AES-256-GCM; the first twelve bytes are the nonce, and the pairing's id
 * is bound in). Which profile it is from is inside, so each pairing is tried.
 *
 * The words, the profile, the chat and the source are believed because they were sealed. The
 * kind is not sealed: the connector puts it beside the seal, and it is taken from there. Whoever
 * can write to this registration could hand a sealed notification over under another kind, or
 * hand an old one over again, since nothing sealed says when it was made. [routePush] therefore
 * lets the kind decide no more than which of two notifications is shown, and a scheduled run
 * must also be named as one by the sealed source.
 *
 * @return null when [content] is not such a message, or none of [pairings] opens it
 */
fun openPush(content: ByteArray, pairings: Collection<PushPairing>): PushPreview? {
    val message = try {
        HermesJson.decodeFromString<JsonObject>(content.decodeToString())
    } catch (_: SerializationException) {
        return null
    } catch (_: IllegalArgumentException) {
        return null
    }
    val kind = (message["kind"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
    val data = (((message["hermes"] as? JsonObject)?.get("sealed") as? JsonObject)?.get("data") as? JsonPrimitive)?.content ?: return null
    val sealed = try {
        Base64.getDecoder().decode(data)
    } catch (_: IllegalArgumentException) {
        return null
    }
    if (sealed.size <= NONCE_BYTES) return null
    for (pairing in pairings.distinctBy { it.installId to it.previewKey }) {
        val plain = try {
            val key = Base64.getDecoder().decode(pairing.previewKey)
            if (key.size != KEY_BYTES) continue
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, sealed, 0, NONCE_BYTES))
            cipher.updateAAD((SEAL_LABEL + pairing.installId).encodeToByteArray())
            cipher.doFinal(sealed, NONCE_BYTES, sealed.size - NONCE_BYTES)
        } catch (_: GeneralSecurityException) {
            continue
        } catch (_: IllegalArgumentException) {
            continue
        }
        val preview = try {
            HermesJson.decodeFromString<SealedPreview>(plain.decodeToString())
        } catch (_: SerializationException) {
            return null
        } catch (_: IllegalArgumentException) {
            return null
        }
        return PushPreview(kind, preview.title, preview.subtitle, preview.body, preview.hermes.profile, preview.hermes.source, preview.hermes.sessionId)
    }
    return null
}

private const val NONCE_BYTES = 12
private const val KEY_BYTES = 32
private const val TAG_BITS = 128
private const val SEAL_LABEL = "hermes-preview-v1:"

/** What the app does with a notification that was pushed. */
sealed interface PushRoute {
    /** A scheduled task has reported: the run [sessionId] in the inbox of [profile]. */
    data class Report(val profile: String, val sessionId: String, val title: String, val text: String) : PushRoute

    /** A reply is there to read in chat [sessionId] of [profile]. */
    data class Reply(val profile: String, val sessionId: String, val title: String, val text: String) : PushRoute

    /** The agent waits for the user in chat [sessionId] of [profile]: a command to allow, a question to answer. */
    data class Request(val profile: String, val sessionId: String, val title: String, val text: String) : PushRoute

    /** Words sent to this phone by `hermes send`, a webhook or the agent: [sessionId] is the chat Hermes keeps them in, empty for none. */
    data class Message(val profile: String, val sessionId: String, val title: String, val text: String) : PushRoute

    /** Nothing: [why] is for the log, and holds no word of the notification. */
    data class Ignored(val why: String) : PushRoute
}

/**
 * Decides what a pushed notification becomes. A scheduled run goes where the app's own checks
 * put its report; a reply goes to its chat. A run that ended on a mark of silence had nothing to
 * say. Any other delivery was sent to this phone on purpose and is shown as it is. What waits
 * for an answer (`approval`, `clarify`) is told and opens its chat: it is answered there, where
 * all of the request can be read, never from the push itself.
 */
fun routePush(preview: PushPreview): PushRoute {
    val asks = preview.kind in REQUEST_KINDS
    if (preview.kind == "delivery" && preview.source != "cron") {
        if (preview.body.isBlank() || isSilence(preview.body)) return PushRoute.Ignored("a delivery with nothing to say")
        return PushRoute.Message(preview.profile, preview.sessionId, preview.title, preview.body)
    }
    val known = asks || preview.kind == "reply" || preview.kind == "delivery"
    if (!known) return PushRoute.Ignored("kind ${preview.kind.take(24)}")
    if (preview.sessionId.isBlank() || preview.profile.isBlank()) return PushRoute.Ignored("no chat or profile named")
    if (asks) return PushRoute.Request(preview.profile, preview.sessionId, preview.title, preview.body)
    if (isSilence(preview.body)) return PushRoute.Ignored("a silent run")
    return if (preview.kind == "reply") {
        PushRoute.Reply(preview.profile, preview.sessionId, preview.title, preview.body)
    } else {
        PushRoute.Report(preview.profile, preview.sessionId, preview.subtitle.ifBlank { preview.title }, preview.body)
    }
}

private val REQUEST_KINDS = setOf("approval", "clarify")

/**
 * The notification a chat shows when a push about that chat arrives.
 *
 * @param asks it says that the agent waits for the user
 * @param ageMillis how long ago it was shown, by this device's clock
 */
data class ShownChat(val asks: Boolean, val ageMillis: Long)

/**
 * Whether a pushed notification about a chat is shown over [shown], what the chat shows already
 * (null: nothing). It is kept back only where it would say the same thing a second time:
 *
 * - a reply, when a reply was announced within [twiceMillis]: the app itself was following that
 *   reply, or found it by its own check, and has just said so;
 * - a request, while a request is shown: the app's own watch shows one with its answers on it,
 *   and a push knows only that there is one.
 *
 * News of the other kind is always shown, however fresh the notification it replaces: the agent
 * has come to wait after a reply was announced, or the request still shown was answered
 * elsewhere and the reply to it is there.
 */
fun showsPush(needsAnswer: Boolean, shown: ShownChat?, twiceMillis: Long): Boolean = when {
    shown == null -> true
    needsAnswer -> !shown.asks
    shown.asks -> true
    else -> shown.ageMillis !in 0 until twiceMillis
}

/**
 * Whether [pushed], the profile a notification names, is the one the dashboard is used as:
 * [selected], or the one Hermes itself runs as when none was picked.
 */
internal fun isProfileInUse(selected: String?, pushed: String): Boolean =
    if (selected.isNullOrEmpty()) pushed == "default" else pushed == selected

/** The only payload understood outside the Mobile connector envelope, after Web Push decryption. */
internal fun privateReminder(bytes: ByteArray): String? {
    if (bytes.size != 41) return null
    return Regex("""talaria\.inbox\.v1\.([0-9a-f]{24})""").matchEntire(bytes.decodeToString())?.groupValues?.get(1)
}
