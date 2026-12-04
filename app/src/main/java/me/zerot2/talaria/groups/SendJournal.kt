package me.zerot2.talaria.groups

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import me.zerot2.talaria.net.HermesJson

/**
 * A message the user sent to a room, kept until it is known what became of it.
 *
 * The server never posts the same [eventId] twice. So as long as this record exists and is sent
 * again exactly as it is, a lost answer cannot turn into a second message.
 */
@Serializable
data class SendIntent(
    val roomId: String,
    val eventId: String,
    val text: String,
    val threadId: String,
    /** Files already handed to the server, to go with the message. Sent again exactly as they are here. */
    val attachments: List<RoomAttachment> = emptyList(),
    /** Requests that may have posted it. 0: nothing has left the device, or the server proved it posted nothing. */
    val attempts: Int = 0,
    val createdAt: Long = 0,
)

/** What the journal holds for a room. */
sealed interface JournalEntry {
    data object None : JournalEntry
    data class Pending(val intent: SendIntent) : JournalEntry

    /** There is a record, and it cannot be read. Nothing may be sent until the user discards it. */
    data object Unreadable : JournalEntry
}

/**
 * Where send intents are kept, one per room at most. Unlike the cache this must not lose things
 * quietly: a failed write throws, and nothing is ever dropped to make room.
 */
interface SendJournal {
    suspend fun read(scope: String, roomId: String): JournalEntry

    /** @throws IOException when the intent could not be made durable; then nothing may be sent */
    suspend fun write(scope: String, intent: SendIntent)
    suspend fun clear(scope: String, roomId: String)

    /** Forgets everything, at sign-out. */
    suspend fun clearAll()
}

/** For tests. */
class MemorySendJournal : SendJournal {
    val entries = HashMap<String, JournalEntry>()
    var failWrites = false

    override suspend fun read(scope: String, roomId: String): JournalEntry = entries["$scope\n$roomId"] ?: JournalEntry.None
    override suspend fun write(scope: String, intent: SendIntent) {
        if (failWrites) throw IOException("disk full")
        entries["$scope\n${intent.roomId}"] = JournalEntry.Pending(intent)
    }

    override suspend fun clear(scope: String, roomId: String) {
        entries.remove("$scope\n$roomId")
    }

    override suspend fun clearAll() = entries.clear()
}

/**
 * The journal on the device: one file per room in a folder that is neither backed up nor emptied
 * by the system. A write goes to a temporary file, is forced to storage, and then replaces the old one.
 */
class FileSendJournal(private val directory: File, private val io: CoroutineDispatcher = Dispatchers.IO) : SendJournal {
    override suspend fun read(scope: String, roomId: String): JournalEntry = withContext(io) {
        val file = file(scope, roomId)
        if (!file.exists()) return@withContext JournalEntry.None
        try {
            val intent = HermesJson.decodeFromString(SendIntent.serializer(), file.readText())
            if (intent.roomId == roomId) JournalEntry.Pending(intent) else JournalEntry.Unreadable
        } catch (_: IOException) {
            JournalEntry.Unreadable
        } catch (_: SerializationException) {
            JournalEntry.Unreadable
        } catch (_: IllegalArgumentException) {
            JournalEntry.Unreadable
        }
    }

    override suspend fun write(scope: String, intent: SendIntent) = withContext(io) {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot create ${directory.name}")
        val file = file(scope, intent.roomId)
        val temp = File(directory, file.name + ".tmp")
        FileOutputStream(temp).use { out ->
            out.write(HermesJson.encodeToString(SendIntent.serializer(), intent).toByteArray())
            out.fd.sync()
        }
        if (!temp.renameTo(file)) {
            temp.delete()
            throw IOException("Cannot replace ${file.name}")
        }
    }

    override suspend fun clear(scope: String, roomId: String) = withContext(io) {
        file(scope, roomId).delete()
        Unit
    }

    override suspend fun clearAll() = withContext(io) {
        directory.listFiles()?.forEach { it.delete() }
        Unit
    }

    private fun file(scope: String, roomId: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest("$scope\n$roomId".toByteArray())
        return File(directory, digest.take(16).joinToString("") { "%02x".format(it) } + ".json")
    }
}
