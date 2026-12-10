package me.zerot2.talaria.ops

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import me.zerot2.talaria.auth.FakeDashboard
import mockwebserver3.MockResponse
import okio.Buffer

/**
 * A stand-in for the file routes of a dashboard, over a disk held in memory. It answers the way
 * docs/features/files-and-artifacts.md describes the real ones, refusals included.
 */
class FakeFiles(dashboard: FakeDashboard, private val root: String = "/data") {
    val files: MutableMap<String, ByteArray> = ConcurrentHashMap()
    val folders: MutableSet<String> = ConcurrentHashMap.newKeySet<String>().apply { add(root) }

    /** Links: where a name really leads. */
    val links: MutableMap<String, String> = ConcurrentHashMap()

    /** Every request, as `METHOD route what`, in order. */
    val log = CopyOnWriteArrayList<String>()
    var backend = "local"
    var lockedRoot: String? = root

    /** Range headers of the downloads asked for. */
    val ranges = CopyOnWriteArrayList<String?>()

    /** The server has its own rename, as Hermes 1.0.0 does; without it a POST there is answered as by 0.23.6, with 405. */
    var renameRoute = false

    /** What `/api/status` says of renaming in place (`fs_rename`); null leaves it out, as Hermes 0.23.6 does. */
    var announcesRename: Boolean? = null

    /** The code of a 501 the rename route answers with, as for a profile that works in a container. */
    var renameRefusal: String? = null

    init {
        dashboard.routes["/api/status"] = {
            json(200, """{"version":"1.0.0"${announcesRename?.let { ""","fs_rename":$it""" }.orEmpty()}}""")
        }
        dashboard.routes["/api/fs/rename"] = { asked -> rename(asked) }
        dashboard.routes["/api/fs/default-cwd"] = { json(200, """{"cwd":"$root","branch":""}""") }
        dashboard.routes["/api/tools/terminal/backends"] = { json(200, """{"active":"$backend","backends":[]}""") }
        dashboard.routes["/api/fs/list"] = { asked ->
            val path = asked.url.queryParameter("path").orEmpty()
            log += "GET list $path"
            if (path !in folders) {
                json(200, """{"entries":[],"error":"ENOENT"}""")
            } else {
                json(200, """{"entries":[${children(path).joinToString(",") { (name, folder) -> """{"name":"$name","path":"$path/$name","isDirectory":$folder}""" }}]}""")
            }
        }
        dashboard.routes["/api/files"] = { asked ->
            if (asked.method == "DELETE") {
                val body = Json.decodeFromString<JsonObject>(asked.body.utf8())
                val path = (body["path"] as JsonPrimitive).content
                val recursive = (body["recursive"] as? JsonPrimitive)?.booleanOrNull == true
                log += "DELETE $path recursive=$recursive"
                when {
                    path in files -> {
                        files.remove(path)
                        json(200, """{"ok":true,"path":"$path"}""")
                    }
                    path !in folders -> json(404, """{"detail":"Path not found"}""")
                    !recursive && children(path).isNotEmpty() -> json(409, """{"detail":"Could not delete path: [Errno 39] Directory not empty"}""")
                    else -> {
                        folders.removeAll { it == path || it.startsWith("$path/") }
                        files.keys.removeAll { it.startsWith("$path/") }
                        json(200, """{"ok":true,"path":"$path"}""")
                    }
                }
            } else {
                val path = asked.url.queryParameter("path") ?: root
                log += "GET details $path"
                val entries = children(path).joinToString(",") { (name, folder) ->
                    val real = links["$path/$name"] ?: "$path/$name"
                    """{"name":"$name","path":"$real","is_directory":$folder,"size":${if (folder) "null" else files[real]?.size ?: 0},"mtime":1796000000.5,"mime_type":null}"""
                }
                json(200, """{"path":"$path","entries":[$entries],"root":"$root","locked_root":${lockedRoot?.let { "\"$it\"" }}}""")
            }
        }
        dashboard.routes["/api/files/mkdir"] = { asked ->
            val path = (Json.decodeFromString<JsonObject>(asked.body.utf8())["path"] as JsonPrimitive).content
            log += "POST mkdir $path"
            if (path in files) json(409, """{"detail":"A file already exists at that path"}""") else json(200, """{"ok":true}""").also { folders += path }
        }
        dashboard.routes["/api/files/upload"] = { asked ->
            val body = Json.decodeFromString<JsonObject>(asked.body.utf8())
            val path = (body["path"] as JsonPrimitive).content
            log += "POST upload $path overwrite=${body["overwrite"]}"
            store(path, ByteArray(0), (body["overwrite"] as? JsonPrimitive)?.booleanOrNull != false)
        }
        dashboard.routes["/api/files/upload-stream"] = { asked ->
            val parts = parts(asked.headers["Content-Type"].orEmpty(), asked.body.toByteArray())
            val path = String(parts.getValue("path"))
            val overwrite = String(parts.getValue("overwrite"))
            log += "POST upload-stream $path overwrite=$overwrite"
            store(path, parts.getValue("file"), overwrite == "true")
        }
        dashboard.routes["/api/fs/read-text"] = { asked ->
            val path = asked.url.queryParameter("path").orEmpty()
            log += "GET read-text $path"
            when {
                path in folders -> json(400, """{"detail":"Path points to a directory"}""")
                path !in files -> json(404, """{"detail":"File not found"}""")
                else -> {
                    val bytes = files.getValue(path)
                    json(200, """{"text":${JsonPrimitive(String(bytes))},"truncated":false,"binary":${bytes.any { it == 0.toByte() }},"byteSize":${bytes.size}}""")
                }
            }
        }
        dashboard.routes["/api/fs/write-text"] = { asked ->
            val body = Json.decodeFromString<JsonObject>(asked.body.utf8())
            val path = (body["path"] as JsonPrimitive).content
            val content = (body["content"] as JsonPrimitive).content.toByteArray()
            log += "POST write-text $path"
            files[path] = content
            json(200, """{"ok":true,"path":"$path","byteSize":${content.size}}""")
        }
        dashboard.routes["/api/fs/download"] = { asked ->
            val path = asked.url.queryParameter("path").orEmpty()
            log += "${asked.method} download $path"
            val bytes = files[path]
            // An answer to HEAD has headers and nothing after them.
            fun refused(status: Int, detail: String) =
                if (asked.method == "HEAD") MockResponse.Builder().code(status).build() else json(status, """{"detail":"$detail"}""")
            when {
                path in folders -> refused(400, "Path points to a directory")
                bytes == null -> refused(404, "File not found")
                else -> {
                    val tag = "\"v${bytes.contentHashCode()}\""
                    val response = MockResponse.Builder().addHeader("Content-Type", "application/octet-stream").addHeader("ETag", tag)
                    val range = asked.headers["Range"]
                    if (asked.method == "HEAD") {
                        response.code(200).addHeader("Content-Length", bytes.size).build()
                    } else {
                        ranges += range
                        val from = range?.removePrefix("bytes=")?.substringBefore('-')?.toIntOrNull()
                        if (from != null && asked.headers["If-Range"] == tag) {
                            response.code(206).addHeader("Content-Range", "bytes $from-${bytes.size - 1}/${bytes.size}")
                                .body(Buffer().write(bytes, from, bytes.size - from)).build()
                        } else {
                            response.code(200).body(Buffer().write(bytes)).build()
                        }
                    }
                }
            }
        }
    }

    /** Renames in place the way `hermes_cli/web_fs_rename.py` does: never over a name that is taken; a link itself, not its target. */
    private fun rename(asked: FakeDashboard.Asked): MockResponse {
        if (!renameRoute || asked.method != "POST") {
            log += "${asked.method} rename (no route)"
            return json(405, """{"detail":"Method Not Allowed"}""")
        }
        val body = Json.decodeFromString<JsonObject>(asked.body.utf8())
        val path = (body["path"] as JsonPrimitive).content
        val name = (body["name"] as JsonPrimitive).content.trim()
        log += "POST rename $path -> $name profile=${asked.url.queryParameter("profile")}"
        renameRefusal?.let { return json(501, """{"code":"$it","detail":"Filesystem rename is not supported"}""") }
        if (name.isEmpty() || name == "." || name == ".." || '/' in name) return json(400, """{"detail":"Invalid name"}""")
        val target = path.substringBeforeLast('/') + "/" + name
        fun exists(p: String) = p in files || p in folders || p in links
        return when {
            !exists(path) -> json(404, """{"detail":"Path not found"}""")
            target == path -> json(200, """{"ok":true,"path":"$path"}""")
            exists(target) -> json(409, """{"detail":"Path already exists"}""")
            else -> {
                links.remove(path)?.let { links[target] = it }
                files.remove(path)?.let { files[target] = it }
                if (path in folders) {
                    for (folder in folders.filter { it == path || it.startsWith("$path/") }) {
                        folders.remove(folder)
                        folders += target + folder.removePrefix(path)
                    }
                    for (file in files.keys.filter { it.startsWith("$path/") }) files[target + file.removePrefix(path)] = files.remove(file)!!
                }
                json(200, """{"ok":true,"path":"$target"}""")
            }
        }
    }

    private fun store(path: String, bytes: ByteArray, overwrite: Boolean): MockResponse = when {
        path in folders -> json(409, """{"detail":"A directory already exists at that path"}""")
        path in files && !overwrite -> json(409, """{"detail":"File already exists"}""")
        bytes.size > 100 * 1024 * 1024 -> json(413, """{"detail":"File is too large"}""")
        else -> json(200, """{"ok":true,"path":"$path"}""").also { files[path] = bytes }
    }

    /** The names directly in [path], folders first, each with whether it is a folder. */
    private fun children(path: String): List<Pair<String, Boolean>> {
        val prefix = "$path/"
        fun direct(all: Collection<String>) = all.filter { it.startsWith(prefix) && '/' !in it.removePrefix(prefix) }.map { it.removePrefix(prefix) }
        return direct(folders).sorted().map { it to true } + direct(files.keys + links.keys).sorted().map { it to false }
    }

    /** The parts of a multipart form, by field name. */
    private fun parts(contentType: String, body: ByteArray): Map<String, ByteArray> {
        val boundary = "--" + contentType.substringAfter("boundary=")
        val text = String(body, Charsets.ISO_8859_1)
        return text.split(boundary).drop(1).dropLast(1).associate { part ->
            val head = part.substringBefore("\r\n\r\n")
            val name = Regex("name=\"([^\"]+)\"").find(head)!!.groupValues[1]
            name to part.substringAfter("\r\n\r\n").removeSuffix("\r\n").toByteArray(Charsets.ISO_8859_1)
        }
    }

    private fun json(status: Int, body: String) = FakeDashboard.json(status, body)
}
