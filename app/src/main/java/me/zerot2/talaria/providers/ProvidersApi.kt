package me.zerot2.talaria.providers

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.capabilities.SecretRefused
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.Reply
import me.zerot2.talaria.net.failure
import me.zerot2.talaria.net.pathSegment

/**
 * One variable of a profile's `.env`, as far as the app looks: whether it is set, and what it is
 * for. The server also sends a preview of the value; this class has no field for it, so it never
 * becomes part of what the app holds.
 */
@Serializable
data class EnvVar(
    @SerialName("is_set") val isSet: Boolean = false,
    val description: String = "",
    val url: String? = null,
    val category: String = "",
    /** The provider this variable belongs to, by slug; empty for none. */
    val provider: String = "",
    @SerialName("provider_label") val providerLabel: String = "",
    /** This is the provider's API key itself, not one of its settings. */
    @SerialName("provider_primary") val primary: Boolean = false,
)

/** A provider that takes an API key: its name and the variable the key goes in. */
data class KeyProvider(val slug: String, val label: String, val variable: String, val isSet: Boolean, val url: String?)

/** The providers that take an API key, those with a key first. */
fun keyProviders(env: Map<String, EnvVar>): List<KeyProvider> =
    env.filter { (_, row) -> row.category == "provider" && row.primary && row.provider.isNotEmpty() }
        .map { (name, row) -> KeyProvider(row.provider, row.providerLabel.ifBlank { row.provider }, name, row.isSet, row.url) }
        .sortedWith(compareByDescending<KeyProvider> { it.isSet }.thenBy { it.label.lowercase() })

/** What a try of a key said. [reachable] false with [ok] true means it could not be checked, not that it is wrong. */
@Serializable
class Checked(val ok: Boolean = false, val reachable: Boolean = false, val message: String = "", val models: List<String> = emptyList(), @SerialName("resolved_base_url") val resolvedBaseUrl: String? = null)

@Serializable
class AccountStatus(@SerialName("logged_in") val loggedIn: Boolean = false, @SerialName("source_label") val sourceLabel: String? = null)

/** A provider signed in to with an account rather than a key. */
@Serializable
data class AccountProvider(
    val id: String,
    val name: String = "",
    /** `device_code`, `pkce`, or `external` for a provider managed on the host. */
    val flow: String = "",
    @SerialName("cli_command") val cliCommand: String = "",
    val disconnectable: Boolean = false,
    @SerialName("split_sign_out") val splitSignOut: Boolean = false,
    val status: AccountStatus = AccountStatus(),
)

@Serializable
private class AccountProviders(val providers: List<AccountProvider> = emptyList())

/** A device-code or browser PKCE sign-in issued by the provider's Dashboard. */
@Serializable
class ProviderSignIn(
    @SerialName("session_id") val sessionId: String = "",
    val flow: String = "device_code",
    @SerialName("user_code") val userCode: String = "",
    @SerialName("verification_url") val verificationUrl: String = "",
    @SerialName("auth_url") val authUrl: String = "",
) {
    val browserPkce get() = flow == "pkce"
    val browserUrl get() = if (browserPkce) authUrl else verificationUrl
}

enum class ProviderDisconnect(val wire: String) { SignOut("sign_out"), Revoke("disconnect") }

@Serializable
class ProviderDisconnectResult(
    val ok: Boolean = true,
    val revoked: Boolean? = null,
    @SerialName("connections_url") val connectionsUrl: String? = null,
)

@Serializable
private class Polled(val status: String = "", val error: String? = null)

@Serializable
data class CustomEndpoint(
    val id: String,
    val name: String = "",
    @SerialName("base_url") val baseUrl: String = "",
    val model: String = "",
    @SerialName("has_api_key") val hasKey: Boolean = false,
    @SerialName("is_current") val current: Boolean = false,
)

@Serializable
private class CustomEndpoints(val endpoints: List<CustomEndpoint> = emptyList())

/** One credential of a provider, without any of its key material. */
@Serializable
class PoolEntry(
    /** Its place in the provider's list, counted from 1: what a removal names. It shifts when an earlier one is removed. */
    val index: Int = 0,
    val label: String = "",
    @SerialName("auth_type") val authType: String = "",
    /** Where it comes from: `manual` for one added by hand, `env:<VARIABLE>` for one read from `.env`. */
    val source: String = "",
    @SerialName("last_status") val lastStatus: String? = null,
)

/** A key kept in the default profile for every profile that has none of its own. */
data class SharedKey(val provider: String, val index: Int, val label: String)

/** The keys added by hand to the default profile's pool: those are the ones other profiles fall back to. */
fun sharedKeys(pool: List<PoolProvider>): List<SharedKey> =
    pool.flatMap { provider -> provider.entries.filter { it.source == "manual" && it.authType == "api_key" }.map { SharedKey(provider.provider, it.index, it.label) } }

@Serializable
class PoolProvider(val provider: String = "", val entries: List<PoolEntry> = emptyList())

@Serializable
private class Pool(val providers: List<PoolProvider> = emptyList())

/**
 * A profile's model providers: keys, accounts, custom endpoints. Protocol reference:
 * docs/features/capabilities-and-providers.md.
 *
 * Nothing here reads a stored key back, in whole or in part.
 *
 * @param profile the one profile every call is for; see `CapabilitiesApi`
 */
class ProvidersApi(private val api: DashboardApi, val profile: String?) {
    private val whose get() = "profile" to profile

    private fun body(build: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): JsonObject = buildJsonObject {
        build()
        if (profile != null) put("profile", profile)
    }

    private fun Reply.ok(): Reply = if (status in 200..299) this else throw failure()

    /** A request that carried a key: a refusal's own words may repeat it, so they are not passed on. */
    private fun Reply.secret(): Reply = if (status == 422) throw SecretRefused() else ok()

    private inline fun <reified T> Reply.read(): T = ok().decode<T>() ?: throw HermesException.NotHermes()

    suspend fun env(): Map<String, EnvVar> = api.get("/api/env", whose).read()

    /** Tries a key without saving it. Only a few providers can be tried: never a reason to refuse a key. */
    suspend fun checkKey(variable: String, value: String): Checked =
        api.post("/api/providers/validate", body { put("key", variable); put("value", value) }).secret().decode<Checked>() ?: Checked(ok = true)

    /** Saves [value] as this profile's [variable]. */
    suspend fun setKey(variable: String, value: String) {
        api.put("/api/env", body { put("key", variable); put("value", value); put("provider_setup", true) }, whose).secret()
    }

    /** Removes this profile's [variable]. A server that read it at start goes on using it until it restarts. */
    suspend fun removeKey(variable: String) {
        api.deleteWith("/api/env", body { put("key", variable) }).ok()
    }

    suspend fun accounts(): List<AccountProvider> =
        api.get("/api/providers/oauth", whose).read<AccountProviders>().providers.filterNot { it.id.equals("nous", ignoreCase = true) }

    /** @throws HermesException `Server(504)` when the provider did not answer */
    suspend fun startAccountSignIn(id: String): ProviderSignIn =
        api.post("/api/providers/oauth/${pathSegment(id)}/start", body {}, whose).read<ProviderSignIn>().also {
            if (it.sessionId.isBlank() || (it.browserPkce && it.authUrl.isBlank())) throw HermesException.NotHermes()
        }

    suspend fun submitAccountSignIn(id: String, sessionId: String, code: String): String {
        val reply = api.post("/api/providers/oauth/${pathSegment(id)}/submit", body {
            put("session_id", sessionId)
            put("code", code)
        }, whose)
        // A provider may echo a pasted callback or code in its error detail.
        if (reply.status !in 200..299) throw HermesException.Server(reply.status, null)
        return reply.read<Polled>().status.takeIf { it.isNotBlank() } ?: throw HermesException.NotHermes()
    }

    /**
     * Waits a while for the user to finish on the provider's page.
     *
     * @return `pending`, `approved`, `denied`, `expired` or `error`
     * @throws HermesException `Server(404)` when the server no longer knows the sign-in
     */
    suspend fun pollAccountSignIn(id: String, sessionId: String): String =
        api.getSlow("/api/providers/oauth/${pathSegment(id)}/poll/${pathSegment(sessionId)}", "wait" to "15", whose).read<Polled>().status

    suspend fun cancelAccountSignIn(sessionId: String) {
        api.delete("/api/providers/oauth/sessions/${pathSegment(sessionId)}", whose).ok()
    }

    suspend fun disconnectAccount(id: String, mode: ProviderDisconnect? = null, subject: String? = null): ProviderDisconnectResult =
        api.delete("/api/providers/oauth/${pathSegment(id)}", whose, "mode" to mode?.wire, "sub" to subject).ok().let {
            // Old Dashboards use the default disconnect and may return an empty success body.
            if (mode == null && it.text.isBlank()) ProviderDisconnectResult() else it.read()
        }

    suspend fun customEndpoints(): List<CustomEndpoint> = api.get("/api/providers/custom-endpoints", whose).read<CustomEndpoints>().endpoints

    /** Has the **server** try the endpoint: `localhost` in [baseUrl] means the Hermes host, not the phone. */
    suspend fun checkEndpoint(name: String, baseUrl: String, model: String, key: String): Checked =
        api.postSlow("/api/providers/custom-endpoints/validate", endpoint(name, baseUrl, model, key)).secret().decode<Checked>() ?: throw HermesException.NotHermes()

    suspend fun addEndpoint(name: String, baseUrl: String, model: String, key: String) {
        api.post(
            "/api/providers/custom-endpoints",
            buildJsonObject {
                endpoint(name, baseUrl, model, key).forEach { (field, value) -> put(field, value) }
                put("id", "")
                put("discover_models", true)
                put("make_default", false)
                if (profile != null) put("profile", profile)
            },
            whose,
        ).secret()
    }

    /**
     * Makes the endpoint this profile's default model: its provider and model become the
     * profile's `model` setting, as Hermes's own dashboard does. The same on 0.23.6 and 1.0.0.
     *
     * @throws HermesException `Server(404)` for an endpoint that is gone, `Server(400)` for one with no model or address
     */
    suspend fun activateEndpoint(id: String) {
        api.post("/api/providers/custom-endpoints/${pathSegment(id)}/activate", JsonObject(emptyMap()), whose).ok()
    }

    suspend fun removeEndpoint(id: String) {
        api.delete("/api/providers/custom-endpoints/${pathSegment(id)}", whose).ok()
    }

    /** How many credentials each provider has, and how the last use of each went. No key material. */
    suspend fun pool(): List<PoolProvider> = api.get("/api/credentials/pool", whose).read<Pool>().providers

    /**
     * Keeps a key in the **default profile's** pool. A profile with no credential of its own for
     * [provider] then uses it; a profile that has one keeps using its own, and is not reached by
     * this. There is no call that sets a key in every profile at once.
     */
    suspend fun addSharedKey(provider: String, key: String, label: String) {
        api.post(
            "/api/credentials/pool",
            buildJsonObject {
                put("provider", provider)
                put("api_key", key)
                put("label", label)
            },
            "profile" to SHARED_PROFILE,
        ).secret()
    }

    /** The keys shared from the default profile. */
    suspend fun sharedKeys(): List<SharedKey> = sharedKeys(api.get("/api/credentials/pool", "profile" to SHARED_PROFILE).read<Pool>().providers)

    /** Removes one shared key. The places of the provider's later keys shift: read the list again before removing another. */
    suspend fun removeSharedKey(key: SharedKey) {
        api.delete("/api/credentials/pool/${pathSegment(key.provider)}/${key.index}", "profile" to SHARED_PROFILE).ok()
    }

    private fun endpoint(name: String, baseUrl: String, model: String, key: String) = buildJsonObject {
        put("name", name)
        put("base_url", baseUrl)
        put("model", model)
        put("api_key", key)
    }

    private companion object {
        /** The profile whose pool the others fall back to. */
        const val SHARED_PROFILE = "default"
    }
}
