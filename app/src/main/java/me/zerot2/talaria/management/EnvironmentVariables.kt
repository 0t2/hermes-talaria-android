package me.zerot2.talaria.management

import java.io.IOException
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.zerot2.talaria.auth.SessionState
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.Reply

/** Metadata the Dashboard returns for one key. Discard its value preview at decode time. */
@Serializable
internal data class EnvironmentVariable(
    @SerialName("is_set") val isSet: Boolean = false,
    val custom: Boolean = false,
) {
    val configured: Boolean get() = isSet || custom
}

internal class EnvironmentRequestFailed(val status: Int, val uncertain: Boolean = false) :
    IOException("Environment request failed (HTTP $status)")

/** The caller must pin the login, its selected profile and the Dashboard's resolved profile. */
internal class EnvironmentVariables(
    private val api: DashboardApi,
    private val owner: SessionState.SignedIn,
    private val profile: String?,
) {
    suspend fun list(): Map<String, EnvironmentVariable> =
        request("GET", ENV).read<Map<String, EnvironmentVariable>>()
            .filterKeys { it.matches(EXISTING_KEY) }

    suspend fun save(key: String, value: String, adding: Boolean) {
        require(key.matches(if (adding) NEW_KEY else EXISTING_KEY))
        require(validEnvironmentValue(value) && !isEnvironmentMask(value))
        val reply = request("PUT", ENV, key, value).read<WriteReceipt>(mutation = true)
        if (!reply.ok || (reply.key != null && reply.key != key)) throw EnvironmentRequestFailed(200, uncertain = true)
    }

    suspend fun remove(key: String) {
        require(key.matches(EXISTING_KEY))
        val reply = request("DELETE", ENV, key).read<WriteReceipt>(mutation = true)
        if (!reply.ok || (reply.key != null && reply.key != key)) throw EnvironmentRequestFailed(200, uncertain = true)
    }

    suspend fun reveal(key: String): String {
        require(key.matches(EXISTING_KEY))
        val response = request("POST", "$ENV/reveal", key).read<Revealed>()
        if (response.key != key) throw EnvironmentRequestFailed(200)
        return response.value
    }

    private suspend fun request(method: String, route: String, key: String? = null, value: String? = null): Reply {
        val body = key?.let {
            buildJsonObject {
                put("key", key)
                if (value != null) put("value", value)
            }
        }
        return api.environmentRequest(owner, method, route, profile, body)
    }

    private inline fun <reified T> Reply.read(mutation: Boolean = false): T {
        if (status !in 200..299) throw EnvironmentRequestFailed(status, mutation && (status >= 500 || status == 408))
        return decode<T>() ?: throw EnvironmentRequestFailed(status, uncertain = mutation)
    }

    @Serializable private class Revealed(val key: String, val value: String)
    @Serializable private class WriteReceipt(val ok: Boolean = false, val key: String? = null)

    private companion object { const val ENV = "/api/env" }
}

private val NEW_KEY = Regex("[A-Z_][A-Z0-9_]*")
private val EXISTING_KEY = Regex("[A-Za-z_][A-Za-z0-9_]*")
private val LEGACY_MASK = Regex(".{4}\\.\\.\\..{4}")

/** Leave invalid characters visible so a paste cannot silently be written under another name. */
internal fun uppercaseEnvironmentName(text: String): String = buildString(text.length) {
    for (char in text.replace("\r\n", "\n")) append(when {
        char.isWhitespace() -> '_'
        char in 'a'..'z' -> char.uppercaseChar()
        else -> char
    })
}

internal fun validNewEnvironmentName(text: String): Boolean = text.matches(NEW_KEY)

internal fun validEnvironmentValue(value: CharSequence): Boolean =
    value.none { it == '\r' || it == '\n' || it == '\u0000' }

internal fun isEnvironmentMask(value: CharSequence): Boolean =
    value.startsWith("«redacted") || value.contentEquals("***") || LEGACY_MASK.matches(value)
