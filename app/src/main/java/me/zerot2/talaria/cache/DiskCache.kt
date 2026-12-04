package me.zerot2.talaria.cache

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import me.zerot2.talaria.net.HermesJson

/**
 * Keeps recent dashboard data on the device so the app opens with content at once and can show
 * it without a connection. One JSON file per entry.
 *
 * Nothing here is authoritative: every entry is replaced by what the server says, and a missing
 * or unreadable entry is simply absent.
 *
 * @param directory an app-private folder the system may empty when storage runs low
 */
class DiskCache(
    private val directory: File,
    io: CoroutineDispatcher = Dispatchers.IO,
    private val maxEntries: Int = 200,
) {
    private val disk = io.limitedParallelism(1)
    private val writes = CoroutineScope(SupervisorJob() + disk)

    /**
     * @param scope what the entry belongs to: the account and profile. Entries of other scopes are never returned.
     */
    suspend fun <T> read(scope: String, key: String, serializer: KSerializer<T>): T? = withContext(disk) {
        try {
            val file = file(scope, key)
            if (file.exists()) HermesJson.decodeFromString(serializer, file.readText()) else null
        } catch (_: IOException) {
            null
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    suspend fun <T> write(scope: String, key: String, serializer: KSerializer<T>, value: T) = withContext(disk) {
        store(scope, key, serializer, value)
    }

    /** Queues a write that can finish after the screen that requested it is closed. */
    internal fun <T> keep(scope: String, key: String, serializer: KSerializer<T>, value: T) {
        writes.launch { store(scope, key, serializer, value) }
    }

    private fun <T> store(scope: String, key: String, serializer: KSerializer<T>, value: T) {
        try {
            directory.mkdirs()
            val file = file(scope, key)
            val temp = File(directory, file.name + ".tmp")
            temp.writeText(HermesJson.encodeToString(serializer, value))
            if (!temp.renameTo(file)) temp.delete()
            trim()
        } catch (_: IOException) {
            // A cache that cannot be written is only a slower start next time.
        }
    }

    /** Forgets one entry. */
    suspend fun remove(scope: String, key: String) = withContext(disk) {
        file(scope, key).delete()
        Unit
    }

    /** Forgets everything, at sign-out. */
    suspend fun clear() = withContext(disk) {
        directory.listFiles()?.forEach { it.delete() }
        Unit
    }

    /** Drops the entries not written for the longest time once there are too many. */
    private fun trim() {
        val files = directory.listFiles() ?: return
        if (files.size <= maxEntries) return
        files.sortedBy { it.lastModified() }.take(files.size - maxEntries).forEach { it.delete() }
    }

    /** File names are hashes: keys contain addresses and chat ids, which are not valid file names. */
    private fun file(scope: String, key: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest("$scope\n$key".toByteArray())
        return File(directory, digest.take(16).joinToString("") { "%02x".format(it) } + ".json")
    }
}
