package me.zerot2.talaria.push

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.Reply
import me.zerot2.talaria.net.failure

/** `GET …/setup`: the connector plugin as it runs on the Hermes host. */
@Serializable
data class PluginSetup(
    @SerialName("plugin_version") val version: String = "",
    val state: String = "",
    /** Every Hermes profile, by name; each is paired by itself. */
    val profiles: List<String> = emptyList(),
)

/** `POST …/pair`: what Hermes made for one profile. */
@Serializable
internal class Paired(
    @SerialName("install_id") val installId: String = "",
    @SerialName("preview_key") val previewKey: String = "",
)

/** `GET …/pair`: whose pairing a profile holds, without its secrets. */
@Serializable
internal class PairStatus(val paired: Boolean = false, @SerialName("install_id") val installId: String? = null)

/**
 * The routes of Hermes's own mobile connector plugin (`hermes-mobile-app-connector`, bundled from
 * Hermes 0.23.6), through which a phone asks to be sent notifications. The app talks to the
 * dashboard only: the relay that carries them is reached by Hermes, never from here.
 */
internal class PushApi(private val api: DashboardApi) {
    /**
     * @return null on a Hermes without the plugin
     * @throws HermesException
     */
    suspend fun setup(): PluginSetup? {
        val reply = api.get("$ROOT/setup")
        if (reply.status == 404) return null
        return reply.ok().decode<PluginSetup>() ?: throw HermesException.NotHermes()
    }

    /**
     * Has [profile] send its notifications to [relayUrl]. Whatever the profile was paired with
     * before, another phone or the Hermes Mobile app, is replaced.
     *
     * @throws HermesException
     */
    suspend fun pair(profile: String, relayUrl: String): PushPairing {
        val made = api.post("$ROOT/pair", buildJsonObject { put("relay_url", relayUrl) }, "profile" to profile).ok().decode<Paired>()
        if (made == null || made.installId.isEmpty() || made.previewKey.isEmpty()) throw HermesException.NotHermes()
        return PushPairing(made.installId, made.previewKey, relayUrl)
    }

    /** @throws HermesException */
    suspend fun status(profile: String): PairStatus =
        api.get("$ROOT/pair", "profile" to profile).ok().decode<PairStatus>() ?: throw HermesException.NotHermes()

    /** @throws HermesException */
    suspend fun unpair(profile: String) {
        api.delete("$ROOT/pair", "profile" to profile).ok()
    }

    private fun Reply.ok(): Reply = if (status in 200..299) this else throw failure()

    private companion object {
        const val ROOT = "/api/plugins/hermes-mobile-app-connector"
    }
}

/**
 * Where a phone receives: its push endpoint, the two Web Push keys of its registration, and the
 * relay the Hermes host sends through.
 */
internal class PushDestination(val endpoint: String, val p256dh: String, val auth: String, val relay: String)

/**
 * How one dashboard's Hermes is told to send this phone its notifications, and to stop. The one
 * place that knows how that is asked: [Push] only decides which profiles need it.
 */
internal interface PushPairer {
    /**
     * @return null on a Hermes that cannot push
     * @throws HermesException
     */
    suspend fun setup(): PluginSetup?

    /**
     * What a pairing made with [destination] is marked with ([PushPairing.relayUrl]): the same
     * mark means the profile need not be paired again.
     *
     * @return null when Hermes would refuse [destination]
     */
    fun mark(destination: PushDestination): String?

    /** @throws HermesException */
    suspend fun pair(profile: String, destination: PushDestination): PushPairing

    /** @throws HermesException */
    suspend fun status(profile: String): PairStatus

    /** @throws HermesException */
    suspend fun unpair(profile: String)
}

/**
 * Pairing through Hermes's own connector plugin and a relay beside it: the destination travels
 * inside the relay address each profile is paired with ([pushTarget], [relayUrl]).
 */
internal class RelayPairer(private val api: PushApi) : PushPairer {
    override suspend fun setup(): PluginSetup? = api.setup()

    override fun mark(destination: PushDestination): String? =
        relayUrl(destination.relay, pushTarget(destination.endpoint, destination.p256dh, destination.auth))

    override suspend fun pair(profile: String, destination: PushDestination): PushPairing =
        api.pair(profile, mark(destination) ?: throw HermesException.NotHermes())

    override suspend fun status(profile: String): PairStatus = api.status(profile)

    override suspend fun unpair(profile: String) = api.unpair(profile)
}
