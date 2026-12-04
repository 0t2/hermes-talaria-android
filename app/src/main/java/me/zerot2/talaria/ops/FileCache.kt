package me.zerot2.talaria.ops

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.zerot2.talaria.auth.HermesException

/** A file fetched from the Hermes host, as the phone holds it. */
class Fetched(val file: File, val type: String)

/**
 * Copies of files from the Hermes host, kept so that opening one twice does not fetch it twice,
 * and so that another app can be handed a file. Each copy sits in a folder of its own, named
 * after whose file it is (dashboard, user, profile) and its path, under the file's own name:
 * that name is what another app shows.
 *
 * A fetch that broke off goes on from where it stopped. The folder holds at most [maxBytes];
 * the copies used longest ago go first. Everything goes at sign-out.
 *
 * @param folder private storage for downloads and resume metadata
 * @param shares the dashboard's FileProvider folder for immutable snapshots
 */
class FileCache(
    private val folder: File,
    private val maxBytes: Long = 256L * 1024 * 1024,
    private val shares: File = File(folder.parentFile, folder.name + "-shares"),
    private val signedIn: () -> Boolean = { true },
) {
    private val downloads = Mutex()
    private val snapshots = Mutex()

    /** Where the copy of [path] is kept, whether or not it has been fetched. */
    fun fileFor(scope: String, path: String, sessionId: String? = null): File =
        File(File(folder, key(scope, sessionId, path)), cleanName(path.substringAfterLast('/')))

    /**
     * The copy of [path], fetched if the phone does not hold the file as it is on the host now.
     *
     * @param sessionId the chat the path comes from, so that a relative path means that chat's folder
     * @param onProgress the bytes held and the file's size when known; on a background thread
     * @throws HermesException `Server(404)` when the file is not there, `Server(400)` for a folder
     */
    suspend fun fetch(
        files: FilesApi,
        scope: String,
        path: String,
        sessionId: String? = null,
        snapshot: Boolean = false,
        onProgress: (have: Long, total: Long?) -> Unit = { _, _ -> },
    ): Fetched = downloads.withLock {
        val info = files.info(path, sessionId)
        val target = fileFor(scope, path, sessionId)
        val mark = File(target.parentFile, MARK)
        val part = File(target.parentFile, PART)
        val held = withContext(Dispatchers.IO) {
            target.parentFile?.mkdirs()
            // The mark says which version of the file the bytes here belong to.
            val same = info.validator != null && mark.exists() && mark.readText() == info.validator
            if (!same) {
                part.delete()
                target.delete()
            }
            if (target.exists() && (info.size == null || target.length() == info.size)) {
                target.setLastModified(System.currentTimeMillis())
                true
            } else {
                info.validator?.let(mark::writeText) ?: mark.delete()
                false
            }
        }
        val type = if (held) info.type else {
            val got = files.download(path, part, sessionId, from = part.length(), validator = info.validator, onProgress = onProgress)
            withContext(Dispatchers.IO) {
                target.delete()
                if (!part.renameTo(target)) throw HermesException.Unreachable(IOException("Could not keep the file"))
                trim(keep = target.parentFile)
            }
            got.type.ifEmpty { info.type }
        }
        val copy = if (snapshot) share(target.name) { target.copyTo(it) } else target
        Fetched(copy, type)
    }

    /** Each grant names one immutable copy, even when two documents have the same display name. */
    suspend fun share(name: String, write: (File) -> Unit): File = snapshots.withLock {
        withContext(Dispatchers.IO) {
            if (!signedIn()) throw IOException("Session closed")
            Files.createDirectories(shares.toPath())
            pruneShares(shares)
            val directory = Files.createTempDirectory(shares.toPath(), "share-").toFile()
            try {
                val snapshot = File(directory, cleanName(name))
                write(snapshot)
                if (!signedIn()) throw IOException("Session closed")
                snapshot
            } catch (e: Throwable) {
                directory.deleteRecursively()
                throw e
            }
        }
    }

    /** Removes every download and every shared snapshot for this dashboard. */
    suspend fun clear() = downloads.withLock {
        snapshots.withLock {
            withContext(Dispatchers.IO) {
                folder.deleteRecursively()
                shares.deleteRecursively()
                Unit
            }
        }
    }

    private fun trim(keep: File?) {
        val copies = folder.listFiles()?.filter { it.isDirectory }.orEmpty()
        var total = copies.sumOf { size(it) }
        for (copy in copies.sortedBy { newest(it) }) {
            if (total <= maxBytes) break
            if (copy == keep) continue
            total -= size(copy)
            copy.deleteRecursively()
        }
    }

    private fun size(copy: File): Long = copy.listFiles()?.sumOf { it.length() } ?: 0
    private fun newest(copy: File): Long = copy.listFiles()?.maxOfOrNull { it.lastModified() } ?: 0

    private fun key(scope: String, sessionId: String?, path: String): String {
        val identity = "${scope.length}:$scope${sessionId?.length ?: -1}:${sessionId.orEmpty()}$path"
        return MessageDigest.getInstance("SHA-256").digest(identity.toByteArray()).take(12).joinToString("") { "%02x".format(it) }
    }

    companion object {
        /** Expired snapshots are removed at startup and before a new snapshot is created. */
        internal fun pruneShares(shares: File) {
            val cutoff = System.currentTimeMillis() - 60 * 60 * 1000
            shares.listFiles()?.filter { it.lastModified() < cutoff }?.forEach { it.deleteRecursively() }
        }

        private const val MARK = ".version"
        private const val PART = ".part"
    }
}

/** A file name from the server, made safe to be a file name on the phone: no folders, nothing hidden, not too long. */
fun cleanName(name: String): String {
    var leaf = name.replace(Regex("[^\\p{L}\\p{N} ._()\\[\\]-]"), "_").trim().takeLast(120)
    while (leaf.toByteArray().size > 255) leaf = leaf.drop(Character.charCount(leaf.codePointAt(0)))
    return leaf.trimStart('.').ifEmpty { "file" }
}
