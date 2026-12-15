package me.zerot2.talaria.chat

import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.failure

/** A file read from the Hermes host. */
class RemoteFile(val mime: String, val bytes: ByteArray, val tag: String? = null)

/** Reads files on the Hermes host: attached pictures and files the agent produced. */
class MediaApi(private val api: DashboardApi, private val profile: () -> String?) {

    /**
     * `GET /api/fs/read-data-url`: one file of up to 16 MiB.
     *
     * @throws HermesException `Server(404)` when the file is gone, `Server(413)` when it is too large
     */
    suspend fun read(path: String, sessionId: String? = null): RemoteFile =
        checkNotNull(readIfChanged(path, sessionId, null))

    /** A 304 reuses a decoded preview. The full file and its base64 body are never cached here. */
    internal suspend fun readIfChanged(path: String, sessionId: String?, tag: String?): RemoteFile? {
        val reply = api.getLarge("/api/fs/read-data-url", "path" to path, "profile" to profile(),
            "session_id" to sessionId, ifNoneMatch = tag)
        if (reply.status == 304 && tag != null) return null
        return withContext(Dispatchers.Default) {
            if (reply.status != 200) throw reply.failure()
            val url = reply.decode<DataUrl>()?.dataUrl ?: throw HermesException.NotHermes()
            val comma = url.indexOf(',')
            if (!url.startsWith("data:") || comma < 0) throw HermesException.NotHermes()
            val bytes = try {
                Base64.getDecoder().decode(url.substring(comma + 1))
            } catch (_: IllegalArgumentException) {
                throw HermesException.NotHermes()
            }
            RemoteFile(mime = url.substring(5, comma).substringBefore(';'), bytes = bytes,
                tag = reply.headers["ETag"]?.takeIf { it.isNotBlank() })
        }
    }
}

@Serializable
private class DataUrl(val dataUrl: String)
