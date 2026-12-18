package me.zerot2.talaria.push

import java.security.MessageDigest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.Reply
import me.zerot2.talaria.net.failure
import me.zerot2.talaria.net.pathSegment

/** `GET …/setup`: the connector plugin as it runs on the Hermes host. */
@Serializable
internal class PluginSetup(
    @SerialName("plugin_version") val version: String = "",
    /** Every Hermes profile, by name; each is paired by itself. */
    val profiles: List<String> = emptyList(),
)

/** `POST …/pair`: what Hermes made, or kept, for one profile. */
@Serializable
internal class Paired(
    @SerialName("install_id") val installId: String = "",
    @SerialName("preview_key") val previewKey: String = "",
    /** Where the profile sends now: not what was asked for when the host's owner fixed it in the configuration. */
    @SerialName("relay_url") val relayUrl: String = "",
)

/** `GET …/pair`: where a profile sends its notifications, without its secrets. */
@Serializable
internal class PairStatus(
    val paired: Boolean = false,
    @SerialName("install_id") val installId: String? = null,
    @SerialName("relay_url") val relayUrl: String? = null,
)

/** `GET …/agents/{agent}/status` of Talaria Notify. */
@Serializable
internal class NotifyStatus(
    val protocol: Int = 0,
    val version: String = "",
    val relay: NotifyRelay = NotifyRelay(),
    /** What the profile is to be paired with, through the connector plugin. */
    @SerialName("relay_url") val relayUrl: String = "",
    /** Whether the plugin also sends to `http://` endpoints (a push server of one's own without TLS). */
    @SerialName("allow_http_endpoints") val allowHttp: Boolean = false,
    val devices: List<NotifyDevice> = emptyList(),
    val activity: Boolean = false,
)

/**
 * @param listening whether the plugin's relay answers on the Hermes host: it runs inside the gateway
 * @param restartNeeded the plugin was updated and Hermes still runs part of the old one
 */
@Serializable
internal class NotifyRelay(val listening: Boolean = false, @SerialName("restart_needed") val restartNeeded: Boolean = false)

@Serializable
internal class NotifyDevice(val id: String = "")

@Serializable
private class DeviceCount(val devices: Int = 0)

/**
 * The routes of Hermes's own mobile connector plugin (`hermes-mobile-app-connector`, bundled from
 * Hermes 0.23.6), through which a profile is told where to post its notifications.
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
     * Has [profile] post its notifications to [relayUrl]. A profile that was paired already keeps
     * its keys: every device paired with it opens its notifications alike.
     *
     * @throws HermesException
     */
    suspend fun pair(profile: String, relayUrl: String): Paired {
        val made = api.post("$ROOT/pair", buildJsonObject { put("relay_url", relayUrl) }, "profile" to profile).ok().decode<Paired>()
        if (made == null || made.installId.isEmpty() || made.previewKey.isEmpty()) throw HermesException.NotHermes()
        return made
    }

    /** @throws HermesException */
    suspend fun status(profile: String): PairStatus =
        api.get("$ROOT/pair", "profile" to profile).ok().decode<PairStatus>() ?: throw HermesException.NotHermes()

    /** @throws HermesException */
    suspend fun unpair(profile: String) {
        api.delete("$ROOT/pair", "profile" to profile).ok()
    }

    private companion object {
        const val ROOT = "/api/plugins/hermes-mobile-app-connector"
    }
}

/**
 * The routes of the Talaria Notify plugin (`talaria-notify`), which keeps, for each profile, the
 * devices its notifications are sent on to. It calls a profile an agent: Hermes takes a parameter
 * named `profile` as its own.
 */
internal class NotifyApi(private val api: DashboardApi) {
    /**
     * @return null on a Hermes without the plugin
     * @throws HermesException
     */
    suspend fun status(profile: String): NotifyStatus? {
        val reply = api.get("${agent(profile)}/status")
        if (reply.status == 404) return null
        return reply.ok().decode<NotifyStatus>() ?: throw HermesException.NotHermes()
    }

    /**
     * Registers [device] for [profile], or replaces its registration.
     *
     * @throws HermesException
     */
    suspend fun register(profile: String, device: PushDestination) {
        api.put("${agent(profile)}/devices/${pathSegment(device.device)}", buildJsonObject {
            put("endpoint", device.endpoint)
            put("p256dh", device.p256dh)
            put("auth", device.auth)
            if (device.activity) put("activity", true)
        }).ok()
    }

    /**
     * @return how many devices [profile] still sends to; 0 too where the plugin is gone
     * @throws HermesException
     */
    suspend fun remove(profile: String, device: String): Int {
        val reply = api.delete("${agent(profile)}/devices/${pathSegment(device)}")
        if (reply.status == 404) return 0
        return reply.ok().decode<DeviceCount>()?.devices ?: throw HermesException.NotHermes()
    }

    private fun agent(profile: String) = "$ROOT/agents/${pathSegment(profile)}"

    private companion object {
        const val ROOT = "/api/plugins/talaria-notify"
    }
}

private fun Reply.ok(): Reply = if (status in 200..299) this else throw failure()

/**
 * Where a phone receives.
 *
 * @param device names this installation's registration on one Hermes; the app makes it up once
 * @param endpoint where the distributor takes messages for the phone
 * @param p256dh the registration's public key, unpadded base64url
 * @param auth the registration's auth secret, unpadded base64url
 */
internal class PushDestination(val device: String, val endpoint: String, val p256dh: String, val auth: String, val activity: Boolean = false)

/** What the Hermes behind a dashboard has for real-time notifications. */
sealed interface PushHost {
    /** No mobile connector plugin: a Hermes older than 0.23.6, or one with the plugin turned off. */
    data object NoConnector : PushHost

    /** The connector is there, Talaria Notify is not installed. */
    data object NoNotify : PushHost

    /** Talaria Notify speaks another protocol than this app: a later one when [newer], else an earlier one. */
    data class Mismatch(val version: String, val newer: Boolean) : PushHost

    /**
     * @param version of Talaria Notify
     * @param listening whether its relay runs; without it nothing is sent on
     * @param restartNeeded Hermes is to be restarted to finish the plugin's update
     * @param profiles every Hermes profile, by name
     */
    data class Ready(val version: String, val listening: Boolean, val restartNeeded: Boolean, val profiles: List<String>, val activity: Boolean = false) : PushHost
}

/** Whether a profile still sends this phone its notifications. */
internal enum class Held {
    /** As it was left. */
    Yes,

    /** The registration or the pairing is gone, or its keys were made anew: to be made again. */
    No,

    /** The profile sends somewhere else now: the Hermes Mobile app's relay, for one. */
    Elsewhere,
}

/** Hermes would not take a registration, for a reason the user can do something about. */
internal class PushRefused(val problem: PushProblem) : Exception()

/**
 * How one dashboard's Hermes is told to send this phone its notifications, and to stop. The one
 * place that knows how that is asked: [Push] only decides which profiles need it.
 */
internal interface PushPairer {
    /** @throws HermesException */
    suspend fun host(): PushHost

    /**
     * What a pairing made for [destination] is marked with ([PushPairing.registration]): the
     * same mark means the profile need not be asked again.
     */
    fun mark(destination: PushDestination): String

    /**
     * Has [profile] send to [destination] as well as to whatever other devices it sends to.
     *
     * @throws HermesException
     * @throws PushRefused
     */
    suspend fun pair(profile: String, destination: PushDestination): PushPairing

    /** Change only this device's options, leaving the profile's shared connector pairing alone. */
    suspend fun updateDevice(profile: String, destination: PushDestination)

    /** @throws HermesException */
    suspend fun holds(profile: String, pairing: PushPairing, device: String): Held

    /**
     * Has [profile] stop sending to [device]. Other devices of the profile go on receiving.
     *
     * @param pairing what pairing the profile left here, if one
     * @throws HermesException
     */
    suspend fun unpair(profile: String, pairing: PushPairing?, device: String)
}

/**
 * Pairing through the Talaria Notify plugin: the phone is registered with the plugin, for each
 * profile, and the profile is paired, through Hermes's own connector plugin, with the plugin's
 * relay on the Hermes host. Several devices share a profile; the profile's pairing is theirs
 * together, and goes with the last of them.
 */
internal class NotifyPairer(private val connector: PushApi, private val notify: NotifyApi) : PushPairer {
    override suspend fun host(): PushHost {
        val setup = connector.setup() ?: return PushHost.NoConnector
        val status = notify.status(DEFAULT_PROFILE) ?: return PushHost.NoNotify
        if (status.protocol != PROTOCOL) return PushHost.Mismatch(status.version, newer = status.protocol > PROTOCOL)
        return PushHost.Ready(status.version, status.relay.listening, status.relay.restartNeeded, setup.profiles,
            activity = status.activity && status.relay.listening && !status.relay.restartNeeded)
    }

    override fun mark(destination: PushDestination): String =
        MessageDigest.getInstance("SHA-256")
            .digest(listOf(destination.device, destination.endpoint, destination.p256dh, destination.auth).joinToString("\n")
                .let { if (destination.activity) "$it\nactivity" else it }.encodeToByteArray())
            .joinToString("") { "%02x".format(it) }

    override suspend fun pair(profile: String, destination: PushDestination): PushPairing {
        val status = notify.status(profile) ?: throw PushRefused(PushProblem.NotifyMissing)
        // Said here, in words of the app's own: the plugin's refusal names the rule in English only.
        if (!destination.endpoint.startsWith("https://", ignoreCase = true) && !status.allowHttp) throw PushRefused(PushProblem.InsecureEndpoint)
        notify.register(profile, destination)
        val made = try {
            connector.pair(profile, status.relayUrl)
        } catch (e: HermesException) {
            forget(profile, destination.device)
            throw e
        }
        if (!sameAddress(made.relayUrl, status.relayUrl)) {
            // The host's owner fixed this profile's relay in the configuration: it does not send through the plugin.
            forget(profile, destination.device)
            throw PushRefused(PushProblem.PairingFailed)
        }
        return PushPairing(made.installId, made.previewKey, status.relayUrl, mark(destination))
    }

    /** A registration that leads nowhere is not left behind; one that cannot be removed now does no harm. */
    private suspend fun forget(profile: String, device: String) {
        try {
            notify.remove(profile, device)
        } catch (_: HermesException) {
        }
    }

    override suspend fun updateDevice(profile: String, destination: PushDestination) {
        notify.register(profile, destination)
    }

    override suspend fun holds(profile: String, pairing: PushPairing, device: String): Held {
        val paired = connector.status(profile)
        if (paired.paired && !sameAddress(paired.relayUrl, pairing.relayUrl)) {
            // The relay may only have moved to another port of the same host.
            val now = notify.status(profile)?.relayUrl
            return if (sameAddress(paired.relayUrl, now)) Held.No else Held.Elsewhere
        }
        if (!paired.paired || paired.installId != pairing.installId) return Held.No
        val status = notify.status(profile) ?: return Held.No
        // The plugin drops a registration its push server no longer knows.
        return if (sameAddress(status.relayUrl, pairing.relayUrl) && status.devices.any { it.id == device }) Held.Yes else Held.No
    }

    override suspend fun unpair(profile: String, pairing: PushPairing?, device: String) {
        if (notify.remove(profile, device) > 0 || pairing == null) return
        // The last device is gone. The pairing goes too, unless the profile sends somewhere else by now.
        val paired = connector.status(profile)
        if (paired.paired && sameAddress(paired.relayUrl, pairing.relayUrl)) connector.unpair(profile)
    }

    private fun sameAddress(one: String?, other: String?): Boolean =
        !one.isNullOrEmpty() && one.trimEnd('/') == other?.trimEnd('/')

    private companion object {
        /** The version of the plugin's protocol this app speaks. */
        const val PROTOCOL = 1

        /** The profile every Hermes has. */
        const val DEFAULT_PROFILE = "default"
    }
}
