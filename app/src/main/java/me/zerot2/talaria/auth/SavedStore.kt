package me.zerot2.talaria.auth

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.serialization.SerializationException
import me.zerot2.talaria.net.AddressException
import me.zerot2.talaria.net.HermesJson
import me.zerot2.talaria.net.ServerAddress

/** Where one dashboard's [Saved] lives between launches. Both calls do blocking I/O. */
interface SavedStore {
    /** Returns what was last written, or an empty [Saved] when there is nothing readable. */
    fun read(): Saved

    fun write(saved: Saved)
}

/** Where the list of dashboards lives between launches. Both calls do blocking I/O. */
interface DashboardStore {
    /** Returns what was last written, or an empty list when there is nothing readable. */
    fun read(): SavedDashboards

    fun write(all: SavedDashboards)
}

/** Turns the file's content into bytes nobody else can read, and back. */
interface Sealer {
    fun seal(plain: ByteArray): ByteArray

    /** @throws GeneralSecurityException when [sealed] was not made by [seal] with the same key */
    fun open(sealed: ByteArray): ByteArray
}

/**
 * Keeps the dashboards in one file in app-private storage that is excluded from backups.
 *
 * It also brings an older install along: before there could be several dashboards the app kept
 * one [Saved] in [legacy]. That becomes the first dashboard, the one in use.
 */
class FileDashboardStore(
    private val file: File,
    private val legacy: File,
    private val sealer: Sealer,
    private val newId: () -> String,
) : DashboardStore {
    override fun read(): SavedDashboards {
        if (file.exists()) {
            // Both present: the app stopped between writing the new file and deleting the old one.
            legacy.delete()
            return open<SavedDashboards>(file) ?: SavedDashboards()
        }
        if (!legacy.exists()) return SavedDashboards()
        val old = open<Saved>(legacy)
        // A signed-out one is kept too, so that the form is still filled in.
        val all = if (old == null || old.address.isBlank()) {
            SavedDashboards()
        } else {
            val id = newId()
            SavedDashboards(activeId = id, dashboards = listOf(old.copy(id = id, name = hostOf(old.address))))
        }
        try {
            if (all.dashboards.isNotEmpty()) write(all)
            legacy.delete()
        } catch (_: IOException) {
            // Not written: the old file stays, and the next start tries again.
        } catch (_: GeneralSecurityException) {
        } catch (_: SealerUnavailable) {
        }
        return all
    }

    override fun write(all: SavedDashboards) {
        val sealed = sealer.seal(HermesJson.encodeToString(SavedDashboards.serializer(), all).encodeToByteArray())
        // Write beside the file and rename, so a crash never leaves half a file.
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeBytes(sealed)
        if (!temp.renameTo(file)) throw IOException("Could not replace ${file.name}")
    }

    private inline fun <reified T> open(from: File): T? =
        try {
            HermesJson.decodeFromString<T>(sealer.open(from.readBytes()).decodeToString())
        } catch (e: Exception) {
            // A lost key (device restore, cleared credentials) or a damaged file: start with nothing.
            if (e is GeneralSecurityException || e is IOException || e is SerializationException ||
                e is IllegalArgumentException || e is IndexOutOfBoundsException
            ) {
                from.delete()
                null
            } else {
                throw e
            }
        }
}

/** The name a dashboard goes by until the user gives it one: its host. */
fun hostOf(address: String): String =
    try {
        ServerAddress.parse(address).host
    } catch (_: AddressException) {
        address
    }

/**
 * The Keystore failed in a way that says nothing about the file, which some devices do for a
 * moment: what is saved is left alone.
 */
class SealerUnavailable(cause: Throwable) : Exception(cause)

/** AES-256-GCM with a key that never leaves the Android Keystore. */
class KeystoreSealer : Sealer {
    override fun seal(plain: ByteArray): ByteArray = guarded {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.iv + cipher.doFinal(plain)
    }

    override fun open(sealed: ByteArray): ByteArray = guarded {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, sealed, 0, IV_BYTES))
        cipher.doFinal(sealed, IV_BYTES, sealed.size - IV_BYTES)
    }

    // ProviderException is what the Keystore throws when its service is briefly unreachable.
    private inline fun <T> guarded(block: () -> T): T =
        try {
            block()
        } catch (_: java.security.ProviderException) {
            try {
                block()
            } catch (e: java.security.ProviderException) {
                throw SealerUnavailable(e)
            }
        }

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        // Every sealer shares the one key. Two that find none at the same moment, on the app's first
        // start, must not each make one: the second would replace the first, and what was sealed with
        // the first could never be opened again.
        synchronized(MAKING) {
            (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
            generator.init(
                KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            return generator.generateKey()
        }
    }

    private companion object {
        /** Held while the key is made. */
        val MAKING = Any()
        const val KEYSTORE = "AndroidKeyStore"

        // The key the single-dashboard version used: what it wrote must still be readable.
        const val KEY_ALIAS = "talaria.session.v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}
