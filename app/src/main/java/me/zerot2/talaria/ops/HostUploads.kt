package me.zerot2.talaria.ops

import java.io.InputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import me.zerot2.talaria.auth.HermesException

/**
 * A file too large to go with a chat message goes to the Hermes host instead, and the message
 * names where it is. A chat message travels over the chat connection, whose client holds at most
 * 16 MiB of a message at a time; an upload to the host is streamed and may be up to 100 MiB.
 *
 * @param config the profile's settings (`GET /api/config`), for an agent that works in Docker
 */
class HostUploads(private val files: FilesApi, private val config: suspend () -> JsonObject) {
    /** Where uploads go, or why they cannot. */
    sealed interface Plan {
        /**
         * Uploads go to [hostFolder] on the dashboard's disk, which the agent sees as [agentFolder]:
         * the same folder for an agent on that disk, the mounted path for one in Docker.
         */
        data class Ready(val hostFolder: String, val agentFolder: String) : Plan

        /** The agent works in Docker and no folder of the host is mounted in its container. */
        data object NeedsVolume : Plan

        /** The agent works on another machine (SSH and the like): it would not see the file. */
        data object Unsupported : Plan
    }

    /** A file sent to the host: [hostPath] to manage it, [agentPath] to name it to the agent. */
    data class Uploaded(val name: String, val hostPath: String, val agentPath: String)

    /**
     * @param chosen the folder on the host the user picked in Settings, or null for
     * `talaria-uploads` in the host's start folder (or in the mounted folder, for Docker)
     * @throws HermesException
     */
    suspend fun plan(chosen: String? = null): Plan = when (files.backend()) {
        "local" -> (chosen ?: files.details().path.takeIf { it.isNotBlank() }?.let { childPath(it, FOLDER) })
            ?.let { Plan.Ready(it, it) } ?: Plan.Unsupported
        "docker" -> {
            val mounts = dockerMounts(config())
            if (chosen != null) {
                // A folder of the user's: it reaches the agent only inside a mounted one.
                mounts.firstNotNullOfOrNull { (host, container) ->
                    when {
                        chosen == host -> Plan.Ready(chosen, container)
                        chosen.startsWith("$host/") -> Plan.Ready(chosen, container + chosen.removePrefix(host))
                        else -> null
                    }
                } ?: Plan.NeedsVolume
            } else {
                preferred(mounts)?.let { (host, container) -> Plan.Ready(childPath(host, FOLDER), childPath(container, FOLDER)) }
                    ?: Plan.NeedsVolume
            }
        }
        else -> Plan.Unsupported
    }

    /** Takes a file sent to the host away again, when it is left out of the message. @throws HermesException */
    suspend fun discard(file: Uploaded) = files.delete(file.hostPath)

    /** Makes sure [plan]'s folder is there, to open it in Files. @throws HermesException */
    suspend fun prepare(plan: Plan.Ready) = files.makeFolder(plan.hostFolder)

    /**
     * Sends a file into [plan]'s folder under [name], or a name beside it when that is taken.
     *
     * @throws HermesException `Server(413)` over 100 MiB
     */
    suspend fun upload(plan: Plan.Ready, name: String, mime: String, size: Long, open: () -> InputStream, onProgress: (Long) -> Unit = {}): Uploaded {
        val safe = name.takeIf(::isValidFileName) ?: "file"
        var attempt = safe
        val taken = HashSet<String>()
        while (true) {
            try {
                val host = files.upload(childPath(plan.hostFolder, attempt), mime, size, overwrite = false, open = open, onProgress = onProgress)
                return Uploaded(attempt, host, childPath(plan.agentFolder, attempt))
            } catch (e: HermesException.Server) {
                if (e.status != 409 || taken.size >= MAX_RENAMES) throw e
                taken += attempt
                attempt = keepBothName(safe, taken + safe)
            }
        }
    }

    companion object {
        const val FOLDER = "talaria-uploads"
        private const val MAX_RENAMES = 20

        /** What is put in the message for a file sent to the host: the agent reads it from there. */
        fun mention(path: String): String = "`$path`"

        /**
         * The host folder mounted in the agent's container to put uploads in, with its path inside
         * the container. Read from `terminal.docker_volumes`, entries `host:container[:mode]`, as
         * Hermes reads them. Named volumes and read-only mounts are left out; `/workspace` is
         * preferred, else the first that remains.
         */
        internal fun dockerMount(config: JsonObject): Pair<String, String>? = preferred(dockerMounts(config))

        private fun preferred(mounts: List<Pair<String, String>>): Pair<String, String>? =
            mounts.firstOrNull { it.second == "/workspace" } ?: mounts.firstOrNull()

        /** Every host folder mounted writable in the agent's container, with its path inside. */
        internal fun dockerMounts(config: JsonObject): List<Pair<String, String>> {
            val terminal = config["terminal"] as? JsonObject ?: return emptyList()
            val entries = when (val raw = terminal["docker_volumes"]) {
                is JsonArray -> raw.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                // Also seen as the JSON text the terminal environment carries.
                is JsonPrimitive -> raw.contentOrNull?.let { text ->
                    try {
                        (Json.parseToJsonElement(text) as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                    } catch (_: IllegalArgumentException) {
                        null
                    }
                }.orEmpty()
                else -> emptyList()
            }
            return entries.mapNotNull(::parseMount)
        }

        private val DRIVE = Regex("^[A-Za-z]:[/\\\\]")

        private fun parseMount(entry: String): Pair<String, String>? {
            val spec = entry.trim()
            // The first ':/' past a Windows drive's colon (`C:/data:/workspace`) splits host from container.
            val sep = spec.indexOf(":/", if (DRIVE.containsMatchIn(spec)) 2 else 0)
            if (sep <= 0) return null
            val host = spec.substring(0, sep)
            val rest = spec.substring(sep + 1).split(":")
            val container = rest[0]
            if (rest.drop(1).any { mode -> mode.split(",").any { it.trim() == "ro" } }) return null
            // A named volume has no folder on the host to upload into.
            val onDisk = host.startsWith("/") || host == "~" || host.startsWith("~/") || DRIVE.containsMatchIn(host)
            if (!onDisk || container.isBlank()) return null
            return host.trimEnd('/').ifEmpty { "/" } to container.trimEnd('/').ifEmpty { "/" }
        }
    }
}
