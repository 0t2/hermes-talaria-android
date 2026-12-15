package me.zerot2.talaria.chat

import java.io.File
import java.io.IOException
import java.security.MessageDigest
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import me.zerot2.talaria.net.HermesJson

/** Shared draft slot for a new chat without an explicit project. */
internal const val NEW_CHAT = "new"

/** A file already sent to the Hermes host for the message being written: it is named in the message when sent. */
@Serializable
data class UnsentHostFile(val name: String, val hostPath: String, val agentPath: String)

/** A long paste that was turned into a file: its text is small enough to keep, and is what the file is made of. */
@Serializable
data class UnsentPaste(val name: String, val text: String)

/** A message that was waiting for a running reply when the app last wrote things down. */
@Serializable
data class UnsentMessage(
    val text: String,
    /** What the chat shows for it when [text] is not what the user typed. */
    val shownAs: String? = null,
    val pastes: List<UnsentPaste> = emptyList(),
    /** How many pictures and files it carried that were not kept. */
    val lost: Int = 0,
) {
    /** Nothing of it is left to send. */
    val isEmpty: Boolean get() = text.isBlank() && pastes.isEmpty()
}

/**
 * A message that left for the server and was not answered before the app wrote things down: the
 * server may have it or not. The chat's transcript, read again, says which.
 */
@Serializable
data class UnsentUnconfirmed(
    val message: UnsentMessage,
    /** What was submitted: the words and the references of their files. */
    val prompt: String,
    /** The id it was submitted under; the same words go under it when sent again. */
    val submission: String,
    /** The newest stored row held when it was sent: the server's copy, if any, is a later one. */
    val after: Long,
    /** The stored id of the chat it was sent in. */
    val chat: String,
)

/**
 * What the user wrote in one chat and did not send: the message being written, and the messages
 * waiting for a reply to end, and files already sent to the host. Pictures and other files are not part of it: they can be large, and
 * the app may no longer be allowed to read where they came from.
 */
@Serializable
data class Unsent(
    val draft: String = "",
    /** Pastes attached to the message being written. */
    val pastes: List<UnsentPaste> = emptyList(),
    val waiting: List<UnsentMessage> = emptyList(),
    /** Files on the host attached to the message being written: they are already there, so they are kept. */
    val hostFiles: List<UnsentHostFile> = emptyList(),
    /** A message that was sent and never answered. Not unsent for sure, so not in the field yet. */
    val unconfirmed: UnsentUnconfirmed? = null,
) {
    val isEmpty: Boolean
        get() = draft.isBlank() && pastes.isEmpty() && waiting.isEmpty() && hostFiles.isEmpty() && unconfirmed == null
}

/**
 * Where unsent writing is kept between visits to a chat, and across the app being ended.
 *
 * It is the user's own words and nothing the server has, so it does not live in the cache, which
 * the system may empty. Losing a write is a nuisance and no more: nothing here decides what is sent.
 */
interface UnsentStore {
    /** What was kept for [chat], or null. */
    suspend fun read(scope: String, chat: String): Unsent?

    /**
     * Keeps [unsent] for [chat], in place of what was kept before; forgets the chat when there is
     * nothing to keep. Returns at once: the write follows, also when the caller is gone by then.
     */
    fun keep(scope: String, chat: String, unsent: Unsent)

    /** Forgets everything, when the dashboard is removed or signed out of. */
    suspend fun clearAll()
}

/** For tests, and where nothing is to outlive the process. */
class MemoryUnsentStore : UnsentStore {
    val entries = HashMap<String, Unsent>()

    override suspend fun read(scope: String, chat: String): Unsent? = synchronized(entries) { entries["$scope\n$chat"] }

    override fun keep(scope: String, chat: String, unsent: Unsent) {
        synchronized(entries) {
            if (unsent.isEmpty) entries.remove("$scope\n$chat") else entries["$scope\n$chat"] = unsent
        }
    }

    override suspend fun clearAll() = synchronized(entries) { entries.clear() }
}

/**
 * One file per chat in a folder that is neither backed up nor emptied by the system. Writes are
 * made one after another on a thread of their own, and several for the same chat that pile up
 * while one is under way become one: the newest.
 */
class FileUnsentStore(private val directory: File, io: CoroutineDispatcher = Dispatchers.IO) : UnsentStore {
    private val writer = io.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + writer)

    /** What is yet to be written, by file. Read before the files are: it is newer than they are. */
    private val queued = HashMap<File, Unsent>()

    /** The files a write is under way for. Guarded by [queued]. */
    private val writing = HashSet<File>()

    override suspend fun read(scope: String, chat: String): Unsent? {
        val file = file(scope, chat)
        synchronized(queued) { queued[file] }?.let { return it.takeUnless(Unsent::isEmpty) }
        // On the writer's thread: after whatever was being written when this was asked.
        return withContext(writer) {
            synchronized(queued) { queued[file] }?.let { return@withContext it.takeUnless(Unsent::isEmpty) }
            if (!file.exists()) return@withContext null
            try {
                HermesJson.decodeFromString(Unsent.serializer(), file.readText()).takeUnless(Unsent::isEmpty)
            } catch (_: IOException) {
                null
            } catch (_: SerializationException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        }
    }

    override fun keep(scope: String, chat: String, unsent: Unsent) {
        val file = file(scope, chat)
        synchronized(queued) {
            queued[file] = unsent
            // A write for this chat is under way: it goes on until it has written the newest.
            if (!writing.add(file)) return
        }
        this.scope.launch {
            while (true) {
                val newest = synchronized(queued) { queued[file] ?: null.also { writing.remove(file) } } ?: return@launch
                write(file, newest)
                // Taken out only once written, so that a read in between still finds it.
                val done = synchronized(queued) {
                    if (queued[file] === newest) {
                        queued.remove(file)
                        writing.remove(file)
                        true
                    } else {
                        false
                    }
                }
                if (done) return@launch
            }
        }
    }

    /** Returns once everything that was asked to be kept before this call is on storage. */
    suspend fun written() = withContext(writer) {}

    private fun write(file: File, unsent: Unsent) {
        try {
            if (unsent.isEmpty) {
                file.delete()
                return
            }
            if (!directory.isDirectory && !directory.mkdirs()) return
            // Whole or not at all: a draft cut in half would be worse than the one before it.
            val temp = File(directory, file.name + ".tmp")
            temp.writeText(HermesJson.encodeToString(Unsent.serializer(), unsent))
            if (!temp.renameTo(file)) temp.delete()
        } catch (_: IOException) {
            // The draft stays in the app for as long as the app lives.
        }
    }

    override suspend fun clearAll() = withContext(writer) {
        synchronized(queued) {
            queued.clear()
            writing.clear()
        }
        directory.listFiles()?.forEach { it.delete() }
        Unit
    }

    private fun file(scope: String, chat: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest("$scope\n$chat".toByteArray())
        return File(directory, digest.take(16).joinToString("") { "%02x".format(it) } + ".json")
    }
}
