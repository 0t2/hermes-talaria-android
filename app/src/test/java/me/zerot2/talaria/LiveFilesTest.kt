package me.zerot2.talaria

import java.io.File
import java.nio.file.Files
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import me.zerot2.talaria.auth.AuthApi
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.MemoryStore
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.auth.SignInFlow
import me.zerot2.talaria.chat.MediaApi
import me.zerot2.talaria.chat.MessageRow
import me.zerot2.talaria.chat.storedPreview
import me.zerot2.talaria.chat.ToolCallRow
import me.zerot2.talaria.chat.ToolFunction
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.JsonPrimitive
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.ServerAddress
import me.zerot2.talaria.net.newHttpClient
import me.zerot2.talaria.ops.HostUploads
import me.zerot2.talaria.ui.LargeFile
import me.zerot2.talaria.ui.transcript.uploadBatch
import me.zerot2.talaria.ops.FileCache
import me.zerot2.talaria.ops.FilesApi
import me.zerot2.talaria.ops.RenameOutcome
import me.zerot2.talaria.ops.isLink
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The file routes on a real Hermes: everything happens in one new folder under the folder new
 * chats start in, and that folder is deleted at the end whatever happened. Skipped unless
 * TALARIA_LIVE_URL is set (see LiveDashboardTest). A few seconds; no model is involved.
 */
class LiveFilesTest {
    private val url = System.getenv("TALARIA_LIVE_URL").orEmpty()

    private suspend fun refusal(call: suspend () -> Unit): String = try {
        call()
        "accepted"
    } catch (e: HermesException.Server) {
        "${e.status} ${e.detail}"
    }

    @Test
    fun manageFilesInAFolderOfItsOwn() = runBlocking {
        assumeTrue("TALARIA_LIVE_URL is not set", url.isNotEmpty())
        val http = newHttpClient()
        val auth = AuthApi(http)
        val session = Session(auth, MemoryStore(), SignInFlow(auth), Dispatchers.Unconfined)
        session.restore()
        session.signIn(ServerAddress.parse(url), System.getenv("HERMES_DASHBOARD_BASIC_AUTH_USERNAME").orEmpty(), System.getenv("HERMES_DASHBOARD_BASIC_AUTH_PASSWORD").orEmpty())
        val dashboard = DashboardApi(http, session)
        val files = FilesApi(dashboard) { null }
        val media = MediaApi(dashboard) { null }
        val temp = Files.createTempDirectory("talaria-live-files").toFile()

        val home = files.defaultFolder()
        val folder = "$home/talaria-live-${Random.nextInt(100_000, 999_999)}"
        println("Backend: ${files.backend()}; locked root: ${files.details().lockedRoot}; working in $folder")
        try {
            // Folders and new files.
            files.makeFolder(folder)
            files.makeFolder(folder)
            files.makeFolder("$folder/inner")
            files.createFile("$folder/notes.md")
            assertEquals("a second file of the name is refused", "409 File already exists", refusal { files.createFile("$folder/notes.md") })
            println("A folder where a file is: ${refusal { files.makeFolder("$folder/notes.md") }}")

            // Text: saved, read back, to the byte.
            val text = "# Notes\n\nGrüße, 你好.\n"
            assertEquals(text.toByteArray().size.toLong(), files.saveText("$folder/notes.md", text))
            val read = files.readText("$folder/notes.md")
            assertEquals(text, read.text)
            assertFalse(read.binary || read.truncated)
            println("Saving into a folder that is not there: ${refusal { files.saveText("$folder/nowhere/a.txt", "x") }}")

            // A megabyte up, the same megabyte down; then only a part of it.
            val bytes = Random.nextBytes(1024 * 1024)
            var sent = 0L
            files.upload("$folder/inner/blob.bin", "application/octet-stream", bytes.size.toLong(), overwrite = false, open = { bytes.inputStream() }) { sent = it }
            assertEquals(bytes.size.toLong(), sent)
            assertEquals("409 File already exists", refusal { files.upload("$folder/inner/blob.bin", "application/octet-stream", 1, overwrite = false, open = { byteArrayOf(1).inputStream() }) })
            val info = files.info("$folder/inner/blob.bin")
            println("Before fetching: size=${info.size} type=${info.type} validator=${info.validator}")
            assertEquals(bytes.size.toLong(), info.size)
            val target = File(temp, "blob.bin")
            files.download("$folder/inner/blob.bin", target)
            assertTrue("what came down is what went up", bytes.contentEquals(target.readBytes()))
            target.writeBytes(bytes.copyOf(700_000))
            files.download("$folder/inner/blob.bin", target, from = 700_000, validator = info.validator)
            assertTrue("a fetch that broke off went on from where it stopped", bytes.contentEquals(target.readBytes()))

            // The phone's copies: fetched once, and again only when the file changed.
            val cache = FileCache(File(temp, "shared"))
            val first = cache.fetch(files, "live", "$folder/notes.md")
            assertEquals(text, first.file.readText())
            assertEquals(first.file.lastModified() > 0, cache.fetch(files, "live", "$folder/notes.md").file.exists())
            // The preview reader uses the data URL route, independently of the disk cache.
            val path = "$folder/notes.md"
            val original = media.read(path)
            assertEquals(text, original.bytes.decodeToString())
            val tag = requireNotNull(original.tag) { "The data URL route did not return an ETag" }
            assertNull("unchanged preview", media.readIfChanged(path, null, tag))
            files.saveText(path, "changed\n")
            val changed = requireNotNull(media.readIfChanged(path, null, tag))
            assertEquals("changed\n", changed.bytes.decodeToString())
            assertEquals("changed\n", cache.fetch(files, "live", "$folder/notes.md").file.readText())

            // The two listings agree, and the host's one knows sizes.
            assertEquals(listOf("inner", "notes.md"), files.list(folder).entries.map { it.name }.sorted())
            val details = files.details("$folder/inner").entries.single()
            assertEquals(bytes.size.toLong(), details.size)
            assertFalse(isLink(details, "$folder/inner"))
            println("Listed: ${details.name} size=${details.size} mtime=${details.mtime} type=${details.mime}")

            // The server's own rename. Hermes 1.0.0 announces it and renames in place, a folder
            // too, never over a name that is taken; 0.23.6 has no such route and changes nothing.
            val announced = files.renameAnnounced()
            val outcome = files.rename("$folder/inner", "renamed")
            println("Rename in place announced: $announced; renaming a folder: $outcome")
            when (outcome) {
                is RenameOutcome.Renamed -> {
                    assertEquals("a server with the route announces it", true, announced)
                    assertEquals("$folder/renamed", outcome.path)
                    assertEquals("what is in it came along", bytes.size.toLong(), files.details("$folder/renamed").entries.single().size)
                    assertEquals("409 Path already exists", refusal { files.rename("$folder/renamed", "notes.md") })
                    assertEquals(RenameOutcome.Renamed("$folder/inner"), files.rename("$folder/renamed", "inner"))
                }
                RenameOutcome.NoRoute -> {
                    assertEquals("a server without the route does not announce it", null, announced)
                    assertTrue(files.renameRouteMissing)
                    assertEquals("asked once per dashboard", RenameOutcome.NoRoute, files.rename("$folder/inner", "renamed"))
                }
                RenameOutcome.Unsupported -> assertEquals("a server that cannot rename here says so beforehand", false, announced)
            }
            assertEquals(listOf("inner", "notes.md"), files.list(folder).entries.map { it.name }.sorted())

            // What the server refuses, in its own words.
            assertEquals("a folder is not fetched", 400, try { files.info(folder); 200 } catch (e: HermesException.Server) { e.status })
            assertEquals(404, try { files.info("$folder/none"); 200 } catch (e: HermesException.Server) { e.status })
            println("Reading a folder as text: ${refusal { files.readText(folder) }}")
            println("A path with '..': ${refusal { files.makeFolder("$folder/../escaped") }}")
            println("A folder above the root: ${refusal { files.makeFolder("/talaria-outside") }}")
            println("A secret file: ${refusal { files.createFile("$folder/.env") }}")
            println("Listing above the root: ${refusal { files.list("/") }} / ${refusal { files.details("/") }}")

            // Original files go through the same sequential upload as a large mixed selection.
            val host = HostUploads(files) { kotlinx.serialization.json.JsonObject(emptyMap()) }
            val plan = HostUploads.Plan.Ready(folder, folder)
            val batch = List(12) { index ->
                val (name, mime) = listOf("photo.jpg" to "image/jpeg", "clip.mp4" to "video/mp4", "doc.txt" to "text/plain")[index % 3]
                LargeFile("fixture:$index", name, mime, -1)
            }
            val paths = mutableSetOf<String>()
            assertNull(uploadBatch(batch) { index, file ->
                val payload = "original $index".toByteArray()
                val uploaded = host.upload(plan, file.name, file.mime, file.size, open = { payload.inputStream() })
                assertTrue(paths.add(uploaded.agentPath))
                files.download(uploaded.hostPath, target)
                assertTrue(payload.contentEquals(target.readBytes()))
            })
            assertEquals(batch.size, paths.size)

            // The interactive part follows the ordinary 512 KiB excerpt.
            val page = "<!doctype html><!--" + " ".repeat(530_000) + "--><button>Try</button>"
            val article = "$folder/article.html"
            files.saveText(article, page)
            assertTrue(files.readText(article).truncated)
            val row = MessageRow(1, role = "assistant", content = JsonPrimitive("::preview{file=" + JsonPrimitive(article) + "}"))
            val offer = checkNotNull(storedPreview(listOf(row))?.offer())
            assertTrue(offer.replayed)
            val doc = files.readDocument(checkNotNull(offer.file))
            assertFalse(doc.truncated || doc.binary)
            assertEquals(page, doc.text)
            // Simulate a Desktop-only tool row targeting this test dashboard.
            val site = url.trimEnd('/') + "/"
            val call = ToolCallRow(function = ToolFunction("desktop_preview", buildJsonObject {
                put("action", "open")
                put("url", site)
                put("label", "Dashboard")
            }))
            val website = MessageRow(2, role = "assistant", toolCalls = listOf(call))
            val restored = checkNotNull(storedPreview(listOf(row, website))?.offer())
            assertEquals(site, restored.website.toString())
            assertTrue(restored.replayed)
            assertNull(restored.file)
            files.delete(article)

            // Deleting: a folder with something in it does not go without saying so.
            val notEmpty = refusal { files.delete(folder) }
            println("Deleting a folder that is not empty: $notEmpty")
            assertTrue(notEmpty, notEmpty.startsWith("409"))
            files.delete("$folder/notes.md")
            assertEquals("404 Path not found", refusal { files.delete("$folder/notes.md") })
        } finally {
            try {
                files.delete(folder, recursive = true)
            } catch (_: HermesException) {
            }
            assertEquals("the test's folder is gone", "ENOENT", files.list(folder).error)
            temp.deleteRecursively()
            assertTrue("the server was told", session.signOut())
        }
    }
}
