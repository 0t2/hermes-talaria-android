package me.zerot2.talaria.privateinbox

import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal const val MAX_ENVELOPE = 9 * 1024 * 1024
private val url64 = Base64.getUrlDecoder()
private val fileName = Regex("""([a-f0-9]{24})\.([0-9]{10})\.([a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12})\.jwe""")

internal fun digest(bytes: ByteArray) =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

internal fun pushCode(registration: String) = digest(registration.encodeToByteArray()).take(16)

internal class Device(val id: String, val key: SecretKey) {
    companion object {
        fun parse(code: String): Device {
            require(Regex("""talaria1\.[A-Za-z0-9_-]{42}[AEIMQUYcgkosw048]""").matches(code))
            val raw = url64.decode(code.substringAfter('.'))
            return try {
                Device(digest(raw).take(24), SecretKeySpec(raw, "AES"))
            } finally { raw.fill(0) }
        }
    }
}

internal class Row(val path: String, val exp: Long, val id: String, val time: Double) {
    companion object {
        fun parse(folder: String, device: String, name: String, time: Double = 0.0): Row? {
            val parts = fileName.matchEntire(name)?.groupValues ?: return null
            return if (parts[1] == device) Row("$folder/$name", parts[2].toLong(), parts[3], time) else null
        }
    }
}

@Serializable
internal class Letter(
    val title: String,
    val text: String? = null,
    val file: String? = null,
    val exp: Long,
    val iat: Long,
    val once: Boolean,
    val id: String,
) {
    fun bytes(): ByteArray = text?.encodeToByteArray() ?: Base64.getDecoder().decode(requireNotNull(file))
}

/** Compact JWE with direct AES-256-GCM. The filename must match the authenticated payload. */
internal fun decrypt(device: Device, row: Row, compact: String): Letter {
    require(compact.length <= MAX_ENVELOPE)
    val parts = compact.split('.', limit = 6)
    require(parts.size == 5 && parts[1].isEmpty() && parts[2].length == 16 && parts[4].length == 22)
    val header = """{"alg":"dir","enc":"A256GCM","kid":"${device.id}"}"""
    require(parts[0] == Base64.getUrlEncoder().withoutPadding().encodeToString(header.encodeToByteArray()))
    val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    cipher.init(Cipher.DECRYPT_MODE, device.key, GCMParameterSpec(128, url64.decode(parts[2])))
    cipher.updateAAD(parts[0].encodeToByteArray())
    val bytes = cipher.doFinal(url64.decode(parts[3]) + url64.decode(parts[4]))
    val letter = Json.decodeFromString<Letter>(bytes.decodeToString(throwOnInvalidSequence = true))
    require(letter.id == row.id && letter.exp == row.exp && letter.iat in (row.exp - 604800) until row.exp)
    require((letter.text == null) != (letter.file == null))
    require(letter.title.encodeToByteArray().size <= 160 && letter.bytes().size in 1..1048576)
    return letter
}

/** Accept one terminal line ending. Never join lines or trim spaces from a credential. */
internal fun inboxValue(text: String?): String? {
    val value = text?.let { if (it.endsWith("\r\n")) it.dropLast(2) else it.removeSuffix("\n") } ?: return null
    return value.takeIf { it.isNotEmpty() && me.zerot2.talaria.management.validEnvironmentValue(it) &&
        !me.zerot2.talaria.management.isEnvironmentMask(it) }
}
