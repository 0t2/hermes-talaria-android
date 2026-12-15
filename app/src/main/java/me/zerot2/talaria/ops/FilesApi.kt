package me.zerot2.talaria.ops

import java.io.File
import java.io.InputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.zerot2.talaria.chat.MAX_PAGE_BYTES
import me.zerot2.talaria.chat.MediaApi
import me.zerot2.talaria.chat.isWebPage
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.Reply
import me.zerot2.talaria.net.decodeOnDefault
import me.zerot2.talaria.net.failure
import me.zerot2.talaria.net.isAbsentRoute
import okhttp3.HttpUrl
import okhttp3.OkHttpClient

@Serializable
data class FileEntry(val name: String, val path: String, val isDirectory: Boolean = false)

/** A directory listing. [error] is the reason it could not be read (`ENOENT`, `EACCES`, ...), else null. */
@Serializable
data class FileListing(val entries: List<FileEntry> = emptyList(), val error: String? = null)

/** The start of a text file. */
@Serializable
data class TextFile(
    val text: String = "",
    /** The file is longer than what [text] holds (512 KiB). */
    val truncated: Boolean = false,
    /** The file does not look like text. */
    val binary: Boolean = false,
    val byteSize: Long = 0,
)

/** What the dashboard host's own listing says of an entry: more than the plain listing, and only for the host's disk. */
@Serializable
data class HostEntry(
    val name: String,
    /** The path with links followed: for a link, where it leads, not where it is. */
    val path: String,
    @SerialName("is_directory") val isDirectory: Boolean = false,
    val size: Long? = null,
    /** Unix seconds. */
    val mtime: Double? = null,
    @SerialName("mime_type") val mime: String? = null,
)

@Serializable
class HostListing(
    val path: String = "",
    val entries: List<HostEntry> = emptyList(),
    /** The one folder everything must stay under, on an install that has such a rule; else null. */
    @SerialName("locked_root") val lockedRoot: String? = null,
)

/** What the server says of a file before sending it. */
class RemoteInfo(val size: Long?, val type: String, val validator: String?)

/** What the server's own rename made of a request. */
sealed interface RenameOutcome {
    /** Renamed where it was; [path] is its path now. */
    data class Renamed(val path: String) : RenameOutcome

    /** This Hermes has no such route: it is older than the route. Remembered for the dashboard. */
    data object NoRoute : RenameOutcome

    /** The route is there but cannot rename for this profile or on this disk. Nothing was changed. */
    data object Unsupported : RenameOutcome
}

/**
 * Files on the Hermes host. Two families of routes do the work, and they do not cover the same
 * ground: `/api/fs` follows the profile (to another machine, for a profile that works over SSH)
 * and can read and save text; `/api/files` manages the dashboard host's own disk, and is the
 * only place with sizes and dates, upload, new folders and delete. See docs/features/files-and-artifacts.md.
 *
 * @param profile the profile requests are made for, or null for the dashboard's own
 */
class FilesApi(private val api: DashboardApi, private val profile: () -> String?) {

    /** The folder new chats start in. @throws HermesException */
    suspend fun defaultFolder(): String =
        api.get("/api/fs/default-cwd", "profile" to profile()).ok().string("cwd") ?: throw HermesException.NotHermes()

    /** The names in a folder. Works for every profile. @throws HermesException */
    suspend fun list(path: String): FileListing =
        api.get("/api/fs/list", "path" to path, "profile" to profile()).ok().decodeOnDefault<FileListing>() ?: throw HermesException.NotHermes()

    /**
     * Sizes, dates and types for a folder on the dashboard host, and the install's locked root.
     * With no [path], the folder the host starts in.
     *
     * @throws HermesException
     */
    suspend fun details(path: String? = null): HostListing =
        api.get("/api/files", "path" to path).ok().decodeOnDefault<HostListing>() ?: throw HermesException.NotHermes()

    /**
     * Where the profile's agent works: `local`, `docker`, `ssh`, ... For `ssh`, the `/api/files`
     * routes would touch the wrong machine.
     *
     * @throws HermesException
     */
    suspend fun backend(): String =
        api.get("/api/tools/terminal/backends", "profile" to profile()).ok().string("active") ?: throw HermesException.NotHermes()

    /**
     * @param sessionId the chat the path comes from, so that a relative path means that chat's folder
     * @throws HermesException `Server(400)` for a folder, `Server(413)` when too large to read as text
     */
    suspend fun readText(path: String, sessionId: String? = null): TextFile = readText(path, sessionId, profile())

    private suspend fun readText(path: String, sessionId: String?, owner: String?): TextFile =
        api.get("/api/fs/read-text", "path" to path, "profile" to owner, "session_id" to sessionId)
            .ok().decodeOnDefault<TextFile>() ?: throw HermesException.NotHermes()

    /** Only complete, bounded HTML can run. Keep the source excerpt if a second read fails. */
    internal suspend fun readDocument(path: String, sessionId: String? = null): TextFile {
        val owner = profile()
        val file = readText(path, sessionId, owner)
        if (!isWebPage(path) || !file.truncated || file.binary || file.byteSize !in 1..MAX_PAGE_BYTES.toLong()) return file
        val bytes = try {
            MediaApi(api) { owner }.read(path, sessionId).bytes
        } catch (_: HermesException) {
            return file
        }
        if (bytes.size > MAX_PAGE_BYTES) return file
        return withContext(Dispatchers.Default) {
            val html = bytes.decodeToString()
            if ('\u0000' in html || '�' in html) file else TextFile(html, byteSize = bytes.size.toLong())
        }
    }

    /**
     * Writes [content] as the whole of the file, replacing what was there without asking:
     * checking that nobody changed it meanwhile is the caller's job.
     *
     * @return how many bytes the server wrote
     * @throws HermesException
     */
    suspend fun saveText(path: String, content: String, sessionId: String? = null): Long {
        val body = buildJsonObject {
            put("path", path)
            put("content", content)
            sessionId?.let { put("session_id", it) }
        }
        val saved = api.post("/api/fs/write-text", body, "profile" to profile()).ok().decode<JsonObject>()
        return (saved?.get("byteSize") as? JsonPrimitive)?.longOrNull ?: throw HermesException.NotHermes()
    }

    /**
     * Whether the profile's files can be renamed in place, as the server announces it in
     * `/api/status` (`fs_rename`, Hermes 1.0.0 and later): true for a profile that works on this
     * host or over SSH where that machine can do it, false for one that works elsewhere. Null when
     * the server does not say: an older Hermes, or one still finding out about its SSH machine.
     *
     * @throws HermesException
     */
    suspend fun renameAnnounced(): Boolean? {
        val reply = api.get("/api/status", "profile" to profile())
        if (reply.status != 200) return null
        return (reply.decode<JsonObject>()?.get("fs_rename") as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
    }

    /** This dashboard already answered that it has no rename route. */
    val renameRouteMissing: Boolean get() = RENAME in api.absentRoutes

    /**
     * Renames a file, a folder or a link in place with the server's own route: on the machine
     * the listing shows, so for a profile that works over SSH on that machine. A link itself is
     * renamed, not what it leads to. Date, owner and permissions stay, and nothing travels.
     * Nothing is ever replaced: a name that is taken is refused.
     *
     * @param path the absolute path, as the listing gives it
     * @param name the new name alone, without a folder
     * @return [RenameOutcome.NoRoute] or [RenameOutcome.Unsupported] when the server cannot do it, so another way may be tried
     * @throws HermesException `Server(409)` with `Path already exists` when the name is taken; `Server(400)`, `Server(403)`, `Server(404)` or another `Server(409)` with the server's reason
     */
    suspend fun rename(path: String, name: String): RenameOutcome {
        if (renameRouteMissing) return RenameOutcome.NoRoute
        val body = buildJsonObject {
            put("path", path)
            put("name", name)
        }
        val reply = api.post(RENAME, body, "profile" to profile())
        return when {
            reply.status == 200 -> RenameOutcome.Renamed(reply.string("path")?.takeIf { it.isNotBlank() } ?: childPath(parentOf(path) ?: "/", name))
            reply.isAbsentRoute() -> {
                api.absentRoutes += RENAME
                RenameOutcome.NoRoute
            }
            reply.status == 501 && reply.string("code") in RENAME_UNSUPPORTED -> RenameOutcome.Unsupported
            else -> throw reply.failure()
        }
    }

    /** Makes an empty file. @throws HermesException `Server(409)` when the name is taken */
    suspend fun createFile(path: String) {
        val body = buildJsonObject {
            put("path", path)
            put("data_url", "data:text/plain;base64,")
            put("overwrite", false)
        }
        api.post("/api/files/upload", body).ok()
    }

    /**
     * Makes a folder, and its parents. A folder that is already there is not an error.
     *
     * @throws HermesException `Server(409)` when a file has the name
     */
    suspend fun makeFolder(path: String) {
        api.post("/api/files/mkdir", buildJsonObject { put("path", path) }).ok()
    }

    /**
     * Sends a file to [path] on the dashboard host, read from [open] as it goes.
     *
     * @param overwrite false to be refused when the name is taken
     * @return where the file now is, as the server writes the path
     * @throws HermesException `Server(409)` when the name is taken, `Server(413)` over 100 MiB
     */
    suspend fun upload(path: String, mime: String, length: Long, overwrite: Boolean, open: () -> InputStream, onProgress: (Long) -> Unit = {}): String =
        api.upload(
            route = "/api/files/upload-stream",
            fields = listOf("path" to path, "overwrite" to overwrite.toString()),
            fileName = path.substringAfterLast('/'),
            mime = mime,
            length = length,
            open = open,
            maxBytes = MAX_UPLOAD_BYTES,
            onProgress = onProgress,
        ).ok().string("path")?.takeIf { it.isNotBlank() } ?: path

    /**
     * Deletes a file, or a folder. Nothing is kept. A link is followed: its target is what goes.
     *
     * @param recursive for a folder: with everything in it
     * @throws HermesException `Server(409)` for a folder that is not empty when [recursive] is false
     */
    suspend fun delete(path: String, recursive: Boolean = false) {
        val body = buildJsonObject {
            put("path", path)
            put("recursive", recursive)
        }
        api.deleteWith("/api/files", body).ok()
    }

    /**
     * Whether a path is a file that can be fetched, how large it is and of what type.
     *
     * @throws HermesException `Server(400)` for a folder, `Server(404)` when it is not there
     */
    suspend fun info(path: String, sessionId: String? = null): RemoteInfo {
        val reply = api.head("/api/fs/download", "path" to path, "profile" to profile(), "session_id" to sessionId)
        // An answer to HEAD has no body to carry the server's reason.
        if (reply.status != 200) throw HermesException.Server(reply.status, null)
        return RemoteInfo(
            size = reply.headers["Content-Length"]?.toLongOrNull(),
            type = reply.headers["Content-Type"].orEmpty().substringBefore(';').trim(),
            validator = reply.headers["ETag"],
        )
    }

    /**
     * Fetches a file into [target]. A fetch that broke off can go on from where it stopped:
     * pass how much [target] holds and the validator it was started with.
     *
     * @return what the server said of the file it sent; `resumed` tells whether it added to [target]
     * @throws HermesException `Server(409)` for a database in use
     */
    suspend fun download(
        path: String,
        target: File,
        sessionId: String? = null,
        from: Long = 0,
        validator: String? = null,
        maxBytes: Long = Long.MAX_VALUE,
        onProgress: (have: Long, total: Long?) -> Unit = { _, _ -> },
    ): RemoteInfo {
        val reply = api.download(
            "/api/fs/download",
            listOf("path" to path, "profile" to profile(), "session_id" to sessionId),
            target, from, validator, maxBytes, onProgress,
        )
        if (reply.status != 200 && reply.status != 206) throw reply.failure()
        return RemoteInfo(target.length(), reply.headers["Content-Type"].orEmpty().substringBefore(';').trim(), reply.headers["ETag"])
    }

    /**
     * Where a player fetches an audio or video file from, piece by piece, with [player].
     * The server plays only the kinds in [STREAMED].
     *
     * @throws HermesException
     */
    suspend fun streamAddress(path: String, sessionId: String? = null): HttpUrl =
        api.address("/api/files/stream", "path" to path, "profile" to profile(), "session_id" to sessionId)

    /** The client a player uses for [streamAddress]: it signs each request as the session. */
    val player: OkHttpClient get() = api.streaming

    private fun Reply.ok(): Reply = if (status == 200) this else throw failure()

    companion object {
        private const val RENAME = "/api/fs/rename"

        /** The codes of a 501 from the rename route: not for this profile's machine, or not on this disk. */
        private val RENAME_UNSUPPORTED = setOf("rename_backend_unsupported", "atomic_rename_unsupported")

        /** The file types `/api/files/stream` serves. */
        val VIDEO = setOf("avi", "mkv", "mov", "mp4", "webm")
        val STREAMED = VIDEO + setOf("flac", "m4a", "mp3", "ogg", "opus", "wav")
    }
}
