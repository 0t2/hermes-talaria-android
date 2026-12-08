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
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.zerot2.talaria.net.HermesJson
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Where the relay listens on the Hermes host unless the user says otherwise. */
const val DEFAULT_RELAY = "http://127.0.0.1:8377"

/**
 * Where the relay is to send what Hermes hands it, as it travels in the relay address the app
 * pairs with: this phone's push endpoint and the two Web Push keys of its registration.
 *
 * @param p256dh the registration's public key, unpadded base64url
 * @param auth the registration's auth secret, unpadded base64url
 * @return unpadded base64url of `{"v":1,"e":…,"p":…,"a":…}`
 */
fun pushTarget(endpoint: String, p256dh: String, auth: String): String =
    Base64.getUrlEncoder().withoutPadding().encodeToString(
        buildJsonObject {
            put("v", 1)
            put("e", endpoint)
            put("p", p256dh)
            put("a", auth)
        }.toString().encodeToByteArray(),
    )

/**
 * The address Hermes is given for the relay at [relay], carrying [target].
 *
 * @return null when Hermes would refuse [relay]: it takes `https://`, or `http://` on the host itself
 */
fun relayUrl(relay: String, target: String): String? {
    val base = relay.trim().trimEnd('/').toHttpUrlOrNull() ?: return null
    if (base.query != null || base.fragment != null || base.username.isNotEmpty() || base.password.isNotEmpty()) return null
    if (!base.isHttps && base.host !in LOOPBACK) return null
    return base.newBuilder().addPathSegment("t").addPathSegment(target).build().toString()
}

/** Whether Hermes would take [relay] as the relay's address. */
fun isUsableRelay(relay: String): Boolean = relayUrl(relay, "x") != null

private val LOOPBACK = setOf("127.0.0.1", "localhost", "::1")

/**
 * What one pairing of a profile left on the phone.
 *
 * @param installId names the pairing; part of what a preview is sealed with
 * @param previewKey opens the previews Hermes seals, base64
 * @param relayUrl the relay address the profile was paired with: another one means the endpoint changed since
 */
@Serializable
data class PushPairing(val installId: String, val previewKey: String, val relayUrl: String) {
    // The key and the address (which holds the endpoint) must never reach a log through string formatting.
    override fun toString(): String = "PushPairing(installId=${installId.take(8)}…)"
}

/**
 * A notification as Hermes sealed it for this phone.
 *
 * @param kind what the notification is about, as the relay was told: `delivery`, `reply`, `approval`, …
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
 * Only what was sealed is believed. The rest of the message could have been written by anyone
 * who knows the endpoint.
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

    /** Nothing: [why] is for the log, and holds no word of the notification. */
    data class Ignored(val why: String) : PushRoute
}

/**
 * Decides what a pushed notification becomes. A scheduled run goes where the app's own checks
 * put its report; a reply goes to its chat. A run that ended on a mark of silence had nothing to
 * say, and what waits for an answer (`approval`, `clarify`, …) is not acted on from a push yet.
 */
fun routePush(preview: PushPreview): PushRoute {
    val known = preview.kind == "reply" || (preview.kind == "delivery" && preview.source == "cron")
    if (!known) return PushRoute.Ignored(if (preview.kind == "delivery") "a delivery that no scheduled task made" else "kind ${preview.kind.take(24)}")
    if (preview.sessionId.isBlank() || preview.profile.isBlank()) return PushRoute.Ignored("no chat or profile named")
    if (isSilence(preview.body)) return PushRoute.Ignored("a silent run")
    return if (preview.kind == "reply") {
        PushRoute.Reply(preview.profile, preview.sessionId, preview.title, preview.body)
    } else {
        PushRoute.Report(preview.profile, preview.sessionId, preview.subtitle.ifBlank { preview.title }, preview.body)
    }
}

/** Whether a reply is one of Hermes's marks for "nothing to say". */
internal fun isSilence(body: String): Boolean {
    val said = body.trim().uppercase()
    return said.startsWith("[SILENT]") || said in SILENCE_MARKS
}

private val SILENCE_MARKS = setOf("SILENT", "NO_REPLY", "NO REPLY")

/**
 * Whether [pushed], the profile a notification names, is the one the dashboard is used as:
 * [selected], or the one Hermes itself runs as when none was picked.
 */
internal fun isProfileInUse(selected: String?, pushed: String): Boolean =
    if (selected.isNullOrEmpty()) pushed == "default" else pushed == selected
