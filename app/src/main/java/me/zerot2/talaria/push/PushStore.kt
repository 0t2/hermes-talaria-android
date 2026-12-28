package me.zerot2.talaria.push

import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import me.zerot2.talaria.auth.Sealer
import me.zerot2.talaria.auth.SealerUnavailable
import me.zerot2.talaria.net.HermesJson

/** Why real-time notifications do not work on a dashboard just now. */
enum class PushProblem {
    /** No distributor app is installed, or the one chosen is gone. */
    NoDistributor,

    /** The distributor could not register the app; trying again may work. */
    RegistrationFailed,

    /** The distributor wants something of the user first: to sign in, to be set up. */
    DistributorNeedsUser,

    /** The distributor gave an endpoint without the keys a message is encrypted with. */
    NoKeys,

    /** Hermes has no mobile connector plugin (it comes with Hermes 0.23.6). */
    PluginMissing,

    /** The Talaria Notify plugin is not installed on Hermes. */
    NotifyMissing,

    /** Talaria Notify is older than this app can talk to. */
    NotifyOutdated,

    /** Talaria Notify is newer than this app can talk to. */
    AppOutdated,

    /** Talaria Notify is installed and its relay does not run: nothing is sent on until the gateway runs. */
    RelayDown,

    /** The distributor's endpoint is not `https://`, and Talaria Notify was not told to send to such. */
    InsecureEndpoint,

    /** The dashboard could not be reached, or refused. */
    Unreachable,

    /** Hermes refused to pair one profile or more. */
    PairingFailed,
}

/**
 * Real-time notifications for one dashboard, as kept on the phone.
 *
 * @param device names this installation to the dashboard's Hermes; made once, and kept while the feature is off
 * @param endpoint where the distributor takes messages for this dashboard; null until it has said
 * @param pairings by Hermes profile, what pairing it left here
 * @param elsewhere profiles whose pairing was found replaced by another device's: left alone until the user says otherwise
 */
@Serializable
data class PushSetup(
    val enabled: Boolean = false,
    val device: String = "",
    val endpoint: String? = null,
    val p256dh: String? = null,
    val auth: String? = null,
    val pairings: Map<String, PushPairing> = emptyMap(),
    val elsewhere: Set<String> = emptySet(),
    val problem: PushProblem? = null,
    val checkedAtMillis: Long = 0,
    val activity: Boolean = false,
) {
    // The endpoint is where anyone could send this phone a message: not for a log.
    override fun toString(): String = "PushSetup(enabled=$enabled, registered=${endpoint != null}, paired=${pairings.keys}, problem=$problem)"
}

/** A recent successful check covers the same registration and every profile now known. */
internal fun PushSetup.pairingsAreCurrent(mark: String, now: Long, profiles: Set<String>? = null): Boolean {
    if (problem != null || checkedAtMillis <= 0 || now - checkedAtMillis !in 0 until 86_400_000L) return false
    val covered = pairings.keys + elsewhere
    return covered.isNotEmpty() && (profiles == null || profiles == covered) &&
        pairings.values.all { it.registration == mark }
}

/**
 * Every profile of this dashboard sends here, as far as is known. A Hermes this phone cannot reach
 * just now (no Tailscale) still sends through the distributor, so that alone changes nothing.
 */
internal fun PushSetup.covers(): Boolean =
    enabled && endpoint != null && checkedAtMillis > 0 && pairings.isNotEmpty() && elsewhere.isEmpty() &&
        (problem == null || problem == PushProblem.Unreachable)

/** The file the app keeps: [PushSetup] by dashboard id. */
@Serializable
data class PushFile(val dashboards: Map<String, PushSetup> = emptyMap())

/**
 * Keeps [PushFile] in app-private storage that is excluded from backups, sealed as the saved
 * dashboards are: what opens a notification's words is a secret of the same rank as a token.
 * Both calls do blocking I/O.
 */
class PushStore(private val file: File, private val sealer: Sealer) {
    /**
     * The file is there and the last [read] could not open it. Until one can, [write] leaves it
     * alone: what the caller holds does not have what the file has.
     */
    @Volatile
    var unread = false
        private set

    /** @return what is kept; null when the Keystore did not answer, and the file is left for a later read */
    fun read(): PushFile? {
        if (!file.exists()) return PushFile().also { unread = false }
        return try {
            HermesJson.decodeFromString<PushFile>(sealer.open(file.readBytes()).decodeToString()).also { unread = false }
        } catch (_: SealerUnavailable) {
            unread = true
            null
        } catch (e: Exception) {
            // A lost key (device restore, cleared credentials) or a damaged file: start with nothing.
            if (e is GeneralSecurityException || e is IOException || e is SerializationException ||
                e is IllegalArgumentException || e is IndexOutOfBoundsException
            ) {
                file.delete()
                unread = false
                PushFile()
            } else {
                throw e
            }
        }
    }

    /**
     * @return false when storage or the Keystore failed, or the file was not read yet ([unread]):
     *   what is kept in memory still works until the app is closed
     */
    fun write(all: PushFile): Boolean =
        if (unread) false else try {
            val sealed = sealer.seal(HermesJson.encodeToString(PushFile.serializer(), all).encodeToByteArray())
            // Write beside the file and rename, so a crash never leaves half a file.
            val temp = File(file.parentFile, file.name + ".tmp")
            temp.writeBytes(sealed)
            temp.renameTo(file)
        } catch (_: IOException) {
            false
        } catch (_: GeneralSecurityException) {
            false
        } catch (_: SealerUnavailable) {
            false
        }
}
