package me.zerot2.talaria.providers

import kotlinx.serialization.json.*
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.gateway.GatewaySocket
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient

private val httpsOrigin = Regex("""https://[^/\\?#@\s]+/?""", RegexOption.IGNORE_CASE)
private val phoneNumber = Regex("""\+[\d ()-]+""")

internal fun websiteOrigin(raw: String): String? {
    if (!httpsOrigin.matches(raw)) return null
    return raw.toHttpUrlOrNull()?.toString()?.removeSuffix("/")
}

internal fun loginSecret(identifier: String, password: String): JsonObject = buildJsonObject {
    require(identifier.isNotBlank() && password.isNotEmpty())
    put("identifier", identifier.trim())
    put("password", password)
}

internal fun loginParams(profile: String, site: String, identifier: String, password: String): JsonObject {
    val origin = requireNotNull(websiteOrigin(site.trim()))
    require(profile.isNotBlank())
    val user = identifier.trim()
    val type = when {
        '@' in user -> "email"
        phoneNumber.matches(user) -> "phone"
        else -> "username"
    }
    return buildJsonObject {
        put("profile", profile)
        put("kind", "login")
        put("label", origin.removePrefix("https://"))
        put("origin", origin)
        put("secret", JsonObject(loginSecret(user, password) + ("identifier_type" to JsonPrimitive(type))))
    }
}

internal class WebsiteLogin(val id: String, val origin: String)

internal class WebsiteVault(private val session: Session, private val http: OkHttpClient, val profile: String) {
    private val owner = session.accountScope

    private suspend fun call(method: String, params: JsonObject): JsonObject {
        check(profile.isNotBlank() && owner.isNotBlank() && session.accountScope == owner)
        val socket = session.withTicket { server, ticket -> GatewaySocket.open(http, server, ticket) }
        try {
            check(session.accountScope == owner)
            return socket.call(method, params).also { check(session.accountScope == owner) }
        } finally { socket.close() }
    }

    suspend fun list(): List<WebsiteLogin> {
        val reply = call("vault.list", buildJsonObject { put("profile", profile) })
        return reply.getValue("items").jsonArray.mapNotNull {
            val row = it.jsonObject
            if (row["kind"]?.jsonPrimitive?.content != "login") return@mapNotNull null
            val id = row["id"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            val origin = row["origin"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
            WebsiteLogin(id, origin)
        }
    }

    suspend fun add(site: String, identifier: String, password: String) {
        val reply = call("vault.add", loginParams(profile, site, identifier, password))
        check(!reply["id"]?.jsonPrimitive?.contentOrNull.isNullOrBlank())
    }

    suspend fun remove(login: WebsiteLogin) {
        val reply = call("vault.remove", buildJsonObject { put("profile", profile); put("id", login.id) })
        check(reply["removed"]?.jsonPrimitive?.booleanOrNull == true)
    }
}
