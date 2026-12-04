package me.zerot2.talaria.management

import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.failure

internal class Archives(private val api: DashboardApi, val profile: String?) {
    suspend fun download(archive: String, target: File) {
        val reply = api.download("/api/ops/backup/download", listOf("archive" to archive, "profile" to profile), target)
        if (reply.status != 200) throw reply.failure()
        // A newly spawned backup already has a path while Hermes is still writing it.
        withContext(Dispatchers.IO) { ZipFile(target).use { it.size() } }
    }

    /** The action log name is reused across runs. Only report progress for the acknowledged process. */
    suspend fun progress(name: String, pid: Long): JsonObject? {
        require(name in setOf("backup", "import", "doctor", "checkpoints-prune"))
        val reply = api.get("/api/actions/$name/status", "lines" to "40")
        if (reply.status != 200) throw reply.failure()
        val status = reply.decode<JsonObject>() ?: throw HermesException.NotHermes()
        return status.takeIf { (it["pid"] as? JsonPrimitive)?.longOrNull == pid }
    }

    suspend fun restore(name: String, length: Long, open: () -> InputStream): JsonObject {
        val reply = api.upload("/api/ops/import-upload", listOf("force" to "true"), name, "application/zip", length, open,
            query = listOf("profile" to profile))
        if (reply.status !in 200..299) throw reply.failure()
        return reply.decode<JsonObject>() ?: throw HermesException.NotHermes()
    }
}
