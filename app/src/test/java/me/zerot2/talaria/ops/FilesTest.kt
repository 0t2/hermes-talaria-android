package me.zerot2.talaria.ops

import me.zerot2.talaria.ui.files.FileRow
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import me.zerot2.talaria.TestViewModels
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.FakeDashboard
import me.zerot2.talaria.net.TransferSizeExceeded
import me.zerot2.talaria.auth.SignedInFixture
import me.zerot2.talaria.ui.files.BadFileName
import me.zerot2.talaria.ui.files.FileNameTaken
import me.zerot2.talaria.ui.files.FilePrompt
import me.zerot2.talaria.ui.files.FilesViewModel
import me.zerot2.talaria.ui.files.RenameUnsupported
import me.zerot2.talaria.ui.files.UploadSource
import me.zerot2.talaria.ui.files.UploadTooLarge
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class FilesTest {
    private val fixture = SignedInFixture()
    private val disk = FakeFiles(fixture.dashboard)
    private val api = FilesApi(fixture.api) { null }
    private val models = TestViewModels()
    private val temp: File = Files.createTempDirectory("talaria-files").toFile()

    @Before
    fun setUp() = models.setUp()

    @After
    fun tearDown() {
        try {
            models.tearDown()
        } finally {
            fixture.dashboard.close()
            temp.deleteRecursively()
        }
    }

    @Test fun onlyCompleteHtmlIsRenderedAndBothReadsStayInTheSameChat() = runBlocking {
        val requests = mutableListOf<Pair<String?, String?>>()
        val dashboard = fixture.dashboard
        var profile = "design"
        var size = 600_000
        var payload = "<p>Complete</p>".toByteArray()
        val files = FilesApi(fixture.api) { profile }
        dashboard.routes["/api/fs/read-text"] = { req ->
            requests.add(req.url.queryParameter("profile") to req.url.queryParameter("session_id"))
            profile = "other"
            FakeDashboard.json(200, """{"text":"<p>partial","truncated":true,"byteSize":$size}""")
        }
        dashboard.routes["/api/fs/read-data-url"] = { req ->
            requests.add(req.url.queryParameter("profile") to req.url.queryParameter("session_id"))
            val data = java.util.Base64.getEncoder().encodeToString(payload)
            FakeDashboard.json(200, """{"dataUrl":"data:text/html;base64,$data"}""")
        }
        val read = files.readDocument("page.HTML", "chat")
        assertEquals("<p>Complete</p>", read.text)
        assertFalse(read.truncated)
        assertEquals(listOf("design" to "chat", "design" to "chat"), requests)
        payload = byteArrayOf(0, 1, 2)
        assertTrue(files.readDocument("page.xhtml", "chat").truncated)
        payload = byteArrayOf(0xff.toByte())
        assertTrue(files.readDocument("page.htm", "chat").truncated)
        requests.clear()
        assertTrue(files.readDocument("source.txt", "chat").truncated)
        size = 4 * 1024 * 1024 + 1
        assertTrue(files.readDocument("page.html", "chat").truncated)
        assertEquals(2, requests.size)
    }

    private fun waitUntil(what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) throw AssertionError("Timed out waiting until $what; requests: ${disk.log}")
            Thread.sleep(10)
        }
    }

    private fun onMain(action: () -> Unit) = runBlocking(Dispatchers.Main) { action() }

    private fun status(call: suspend () -> Unit): Int = try {
        runBlocking { call() }
        200
    } catch (e: HermesException.Server) {
        e.status
    }

    // ---- the routes

    @Test
    fun everyCallAsksTheRouteItShouldTheWayItShould() = runBlocking {
        assertEquals("/data", api.defaultFolder())
        assertEquals("local", api.backend())
        api.makeFolder("/data/notes")
        api.createFile("/data/notes/a.txt")
        assertEquals("a second file of the name is refused, not replaced", 409, status { api.createFile("/data/notes/a.txt") })
        assertEquals(11L, api.saveText("/data/notes/a.txt", "héllo wörld".take(9)))
        assertEquals("héllo wör", api.readText("/data/notes/a.txt").text)

        val bytes = ByteArray(300_000) { (it % 251).toByte() }
        var sent = 0L
        api.upload("/data/notes/big.bin", "application/octet-stream", bytes.size.toLong(), overwrite = false, open = { bytes.inputStream() }) { sent = it }
        assertTrue("the same bytes arrived", bytes.contentEquals(disk.files["/data/notes/big.bin"]))
        assertEquals(bytes.size.toLong(), sent)
        assertEquals(409, status { api.upload("/data/notes/big.bin", "application/octet-stream", 1, overwrite = false, open = { byteArrayOf(1).inputStream() }) })
        api.upload("/data/notes/big.bin", "application/octet-stream", 1, overwrite = true, open = { byteArrayOf(7).inputStream() })
        assertEquals(1, disk.files.getValue("/data/notes/big.bin").size)

        val listing = api.list("/data/notes")
        assertEquals(listOf("a.txt", "big.bin"), listing.entries.map { it.name })
        assertEquals("ENOENT", api.list("/data/nowhere").error)
        val details = api.details("/data/notes")
        assertEquals(listOf(11L, 1L), details.entries.map { it.size })
        assertEquals("/data", details.lockedRoot)

        val info = api.info("/data/notes/a.txt")
        assertEquals(11L, info.size)
        assertEquals("a folder is not a file", 400, status { api.info("/data/notes") })
        assertEquals(404, status { api.info("/data/notes/gone") })

        assertEquals("a folder with something in it does not go without saying so", 409, status { api.delete("/data/notes") })
        api.delete("/data/notes/a.txt")
        api.delete("/data/notes", recursive = true)
        assertTrue(disk.files.isEmpty() && disk.folders == setOf("/data"))
        assertTrue(disk.log.toString(), "DELETE /data/notes recursive=true" in disk.log && "POST upload-stream /data/notes/big.bin overwrite=false" in disk.log)
    }

    @Test
    fun aDownloadIsWrittenAsItArrivesAndCanGoOnFromWhereItStopped() = runBlocking {
        val bytes = ByteArray(200_000) { (it % 97).toByte() }
        disk.files["/data/movie.bin"] = bytes
        val target = File(temp, "movie.bin")
        var seen = 0L to (null as Long?)
        val whole = api.download("/data/movie.bin", target) { have, total -> seen = have to total }
        assertTrue(bytes.contentEquals(target.readBytes()))
        assertEquals(200_000L to 200_000L, seen)

        // Half of it is there from an attempt that broke off: only the rest is asked for.
        target.writeBytes(bytes.copyOf(120_000))
        api.download("/data/movie.bin", target, from = 120_000, validator = whole.validator)
        assertEquals("bytes=120000-", disk.ranges.last())
        assertTrue("the rest was added to what was there", bytes.contentEquals(target.readBytes()))

        // The file changed meanwhile: the server sends all of it, and it replaces the half.
        disk.files["/data/movie.bin"] = ByteArray(50) { 9 }
        target.writeBytes(bytes.copyOf(120_000))
        api.download("/data/movie.bin", target, from = 120_000, validator = whole.validator)
        assertEquals(50L, target.length())

        assertEquals(404, status { api.download("/data/none.bin", File(temp, "none.bin")) })
        assertFalse("nothing is written for a file that is not there", File(temp, "none.bin").exists())
    }

    @Test
    fun aRequestWithAnExpiredTokenIsRepeatedWithARenewedOne() = runBlocking {
        disk.files["/data/a.txt"] = "kept".toByteArray()
        fixture.dashboard.rejectAccessTokens()
        api.upload("/data/b.txt", "text/plain", 4, overwrite = false, open = { "sent".byteInputStream() })
        assertEquals("sent", String(disk.files.getValue("/data/b.txt")))
        fixture.dashboard.rejectAccessTokens()
        val target = File(temp, "a.txt")
        api.download("/data/a.txt", target)
        assertEquals("kept", target.readText())
    }

    // ---- the rules

    @Test
    fun aNameIsOnlyEverAName() {
        for (good in listOf("notes.txt", "a b", ".hidden", "報告.md", "x")) assertTrue(good, isValidFileName(good))
        for (bad in listOf("", "  ", ".", "..", "a/b", "a\\b", "a\u0000b", "x".repeat(256))) assertFalse(bad, isValidFileName(bad))
        assertEquals("/data/notes/a.txt", childPath("/data/notes/", "a.txt"))
        assertEquals("/data", parentOf("/data/notes"))
        assertEquals("/", parentOf("/data"))
        assertNull(parentOf("/"))
        assertNull(parentOf("relative"))
    }

    @Test
    fun upStopsAtTheRootAndAtTheFolderEverythingIsKeptUnder() {
        assertTrue(canGoUp("/data/notes", "/data"))
        assertFalse(canGoUp("/data", "/data"))
        assertFalse(canGoUp("/data/", "/data"))
        assertTrue("an install without such a folder goes up to the root", canGoUp("/data", null))
        assertFalse(canGoUp("/", null))
    }

    @Test
    fun aFileIsEditedOnlyWhenItWasReadWholeAndAsText() {
        assertTrue(canEdit(TextFile("plain text", byteSize = 10)))
        assertFalse("half of a long file would be saved over all of it", canEdit(TextFile("start", truncated = true)))
        assertFalse(canEdit(TextFile("", binary = true)))
        assertFalse("not UTF-8: saving would re-encode it", canEdit(TextFile("caf�")))
    }

    @Test
    fun aTransferAsksFirstWhenItIsLargeForTheConnection() {
        val mib = 1024L * 1024
        assertFalse(asksFirst(9 * mib, metered = true, upload = false))
        assertTrue(asksFirst(11 * mib, metered = true, upload = false))
        assertTrue(asksFirst(11 * mib, metered = true, upload = true))
        assertFalse(asksFirst(99 * mib, metered = false, upload = false))
        assertTrue(asksFirst(101 * mib, metered = false, upload = false))
        assertFalse("an upload is limited by the server anyway", asksFirst(99 * mib, metered = false, upload = true))
        assertTrue("size unknown, on a connection paid by the megabyte", asksFirst(null, metered = true, upload = false))
        assertFalse(asksFirst(null, metered = false, upload = false))
    }

    @Test
    fun aSecondCopyGetsANameOfItsOwn() {
        assertEquals("report (1).pdf", keepBothName("report.pdf", setOf("report.pdf")))
        assertEquals("report (3).pdf", keepBothName("report.pdf", setOf("report.pdf", "report (1).pdf", "report (2).pdf")))
        assertEquals("README (1)", keepBothName("README", setOf("README")))
        assertEquals(".env (1)", keepBothName(".env", setOf(".env")))
        assertEquals("a_b.txt", cleanName("a/b.txt"))
        assertEquals("passwd", cleanName("...passwd"))
        assertEquals("___", cleanName("///"))
        assertEquals("file", cleanName(" . "))
        assertEquals("part", cleanName("prefix" + ".".repeat(119) + "part"))
        assertTrue(cleanName("圖".repeat(120)).toByteArray().size <= 255)
    }

    // ---- the copies on the phone

    @Test
    fun aFileIsFetchedOnceAndAgainOnlyWhenItChanged() = runBlocking {
        val cache = FileCache(File(temp, "shared"))
        disk.files["/data/report.pdf"] = ByteArray(5_000) { 1 }
        val first = cache.fetch(api, "me", "/data/report.pdf")
        assertEquals("report.pdf", first.file.name)
        assertEquals(5_000L, first.file.length())
        val downloads = { disk.log.count { it == "GET download /data/report.pdf" } }
        assertEquals(1, downloads())
        assertEquals(first.file, cache.fetch(api, "me", "/data/report.pdf").file)
        assertEquals("held already: asked about, not fetched", 1, downloads())

        disk.files["/data/report.pdf"] = ByteArray(7_000) { 2 }
        assertEquals(7_000L, cache.fetch(api, "me", "/data/report.pdf").file.length())
        assertEquals(2, downloads())
        assertFalse("somebody else's file of the same path is another copy", cache.fileFor("you", "/data/report.pdf") == first.file)

        cache.clear()
        assertFalse(first.file.exists())
    }

    @Test
    fun filesFromDifferentChatsAndLaterSharesKeepTheirOwnBytes() = runBlocking {
        val cache = FileCache(File(temp, "download"))
        val path = "/workspace/report.txt"
        disk.files[path] = "first".toByteArray()
        val first = cache.fetch(api, "user", path, sessionId = "chat-a")
        val sent = cache.fetch(api, "user", path, sessionId = "chat-a", snapshot = true)
        disk.files[path] = "second".toByteArray()
        val second = cache.fetch(api, "user", path, sessionId = "chat-b")
        assertEquals("first", first.file.readText())
        assertEquals("second", second.file.readText())

        val later = cache.fetch(api, "user", path, sessionId = "chat-a", snapshot = true)
        assertEquals("report.txt", later.file.name)
        assertFalse(sent.file == later.file)
        assertEquals("first", sent.file.readText())
        assertEquals("second", later.file.readText())

        val other = FileCache(File(temp, "other")).share("report.txt") { it.writeText("other") }
        cache.clear()
        assertFalse(later.file.exists())
        assertFalse(first.file.exists())
        assertEquals("other", other.readText())
    }

    @Test
    fun signingOutDuringAShareDiscardsTheUnpublishedCopy() = runBlocking {
        var signedIn = true
        val shares = File(temp, "shares")
        val cache = FileCache(File(temp, "downloads"), shares = shares) { signedIn }
        val result = runCatching {
            cache.share("report.txt") { file ->
                file.writeText("draft")
                signedIn = false
            }
        }
        assertTrue(result.exceptionOrNull() is java.io.IOException)
        assertTrue(shares.listFiles().orEmpty().isEmpty())
        assertTrue(runCatching { cache.share("late.txt") { it.writeText("late") } }.isFailure)
    }

    @Test
    fun theCopiesUsedLongestAgoGoWhenThereAreTooMany() = runBlocking {
        val cache = FileCache(File(temp, "small"), maxBytes = 25_000)
        for (name in listOf("a", "b", "c")) {
            disk.files["/data/$name.bin"] = ByteArray(10_000) { 3 }
            cache.fetch(api, "me", "/data/$name.bin").file.parentFile!!.listFiles()!!.forEach { it.setLastModified(System.currentTimeMillis() - (100_000 - name[0].code * 1000L)) }
            // The one just fetched is always kept, whatever its date.
        }
        assertFalse("the oldest went", cache.fileFor("me", "/data/a.bin").exists())
        assertTrue(cache.fileFor("me", "/data/b.bin").exists() && cache.fileFor("me", "/data/c.bin").exists())
    }

    // ---- the browser

    private fun browser(start: String? = null): FilesViewModel {
        val model = models.track(FilesViewModel(api, start))
        waitUntil("the folder is listed") { model.loaded }
        return model
    }

    @Test
    fun filesWithoutManagedMetadataCanBeBrowsedButCannotBeRemovedOrMoved() {
        disk.files["/data/example.txt"] = "content".toByteArray()
        fixture.dashboard.routes["/api/files"] = { FakeDashboard.json(503, "{}") }
        val model = models.track(FilesViewModel(api, "/data", temp))
        waitUntil("file listing without metadata") { model.loaded }
        val row = model.rows.single()
        assertEquals("example.txt", row.name)
        assertFalse(model.canCarry(row))
        onMain { model.askDelete(row) }
        assertNull(model.prompt)
    }

    @Test
    fun theBrowserShowsSizesAndLinksAndGoesUpNoFurtherThanAllowed() {
        disk.folders += "/data/notes"
        disk.files["/data/notes/a.txt"] = ByteArray(42)
        disk.files["/elsewhere/real.txt"] = ByteArray(7)
        disk.links["/data/notes/shortcut.txt"] = "/elsewhere/real.txt"
        val model = browser()
        assertEquals("/data", model.path)
        assertFalse("everything is kept under /data here", model.canGoUp)
        onMain { model.open(model.rows.single { it.name == "notes" }) }
        waitUntil("the folder opened") { model.loaded && model.path == "/data/notes" }
        val byName = model.rows.associateBy { it.name }
        assertEquals(42L, byName.getValue("a.txt").size)
        assertNull(byName.getValue("a.txt").linkTo)
        assertEquals("/elsewhere/real.txt", byName.getValue("shortcut.txt").linkTo)
        onMain { model.filter = "SHORT" }
        assertEquals(listOf("shortcut.txt"), model.shown.map { it.name })
        assertTrue(model.canGoUp && model.canGoBack)
        onMain { model.goUp() }
        waitUntil("back at the top") { model.loaded && model.path == "/data" }

        // A link is never deleted: deleting it would delete what it leads to.
        onMain { model.askDelete(byName.getValue("shortcut.txt")) }
        assertTrue(model.prompt is FilePrompt.IsLink)
        onMain { model.confirm(model.prompt!!) }
        Thread.sleep(100)
        assertTrue(disk.log.none { it.startsWith("DELETE") })
        assertEquals("a browser opened at a folder starts there", "/data/notes", browser("/data/notes").path)
    }

    @Test
    fun deletingAsksAndAsksAgainForAFolderThatIsNotEmpty() {
        disk.folders += "/data/old"
        disk.files["/data/old/a.txt"] = ByteArray(1)
        disk.files["/data/b.txt"] = ByteArray(1)
        val model = browser()
        onMain { model.askDelete(model.rows.single { it.name == "b.txt" }) }
        assertTrue("nothing goes before a yes", disk.log.none { it.startsWith("DELETE") })
        onMain { model.confirm(model.prompt!!) }
        waitUntil("the file is gone") { "/data/b.txt" !in disk.files && model.rows.none { it.name == "b.txt" } }

        onMain { model.askDelete(model.rows.single { it.name == "old" }) }
        onMain { model.confirm(model.prompt!!) }
        waitUntil("the second question is asked") { model.prompt is FilePrompt.DeleteAll }
        assertEquals(listOf("DELETE /data/old recursive=false"), disk.log.filter { it.startsWith("DELETE /data/old") })
        assertTrue("/data/old" in disk.folders)
        onMain { model.confirm(model.prompt!!) }
        waitUntil("the folder is gone") { "/data/old" !in disk.folders && model.rows.isEmpty() }
    }

    @Test
    fun newFilesAndFoldersNeedANameThatIsFree() {
        disk.folders += "/data/taken"
        val model = browser()
        onMain { model.newFolder("taken") }
        waitUntil("the app said so itself") { model.actionError is FileNameTaken }
        assertTrue("the server would not have complained: it was not asked", disk.log.none { it.startsWith("POST mkdir") })
        for (bad in listOf("a/b", "..", " ")) {
            onMain { model.dismissError(); model.newFile(bad) }
            waitUntil("'$bad' is refused") { model.actionError is BadFileName }
        }
        assertTrue(disk.log.none { it.startsWith("POST upload") })
        onMain { model.dismissError(); model.newFolder(" fresh ") }
        waitUntil("the folder is listed") { model.rows.any { it.name == "fresh" && it.isDirectory } }
        onMain { model.newFile("todo.md") }
        waitUntil("the new file opens") { model.viewing == "/data/todo.md" }
        assertTrue("/data/todo.md" in disk.files)
    }

    @Test
    fun anUploadNeverReplacesAFileWithoutAYes() {
        disk.files["/data/photo.jpg"] = "old".toByteArray()
        val model = browser()
        fun source(name: String, text: String) = UploadSource(name, text.length.toLong(), "image/jpeg") { text.byteInputStream() }
        onMain { model.upload(listOf(source("photo.jpg", "new one"), source("other.jpg", "another")), metered = false) }
        waitUntil("the app asks about the name that is taken") { model.prompt is FilePrompt.Replace }
        assertEquals("old", String(disk.files.getValue("/data/photo.jpg")))
        onMain { model.keepBoth(model.prompt as FilePrompt.Replace) }
        waitUntil("both uploads are done") { model.transfer == null && "/data/other.jpg" in disk.files && model.rows.size == 3 }
        assertEquals("old", String(disk.files.getValue("/data/photo.jpg")))
        assertEquals("new one", String(disk.files.getValue("/data/photo (1).jpg")))

        onMain { model.upload(listOf(source("photo.jpg", "newest")), metered = false) }
        waitUntil("asked again") { model.prompt is FilePrompt.Replace }
        onMain { model.confirm(model.prompt!!) }
        waitUntil("replaced after the yes") { String(disk.files.getValue("/data/photo.jpg")) == "newest" }
        val sends = disk.log.filter { it.startsWith("POST upload-stream /data/photo.jpg") }
        assertEquals(listOf("overwrite=false", "overwrite=false", "overwrite=true"), sends.map { it.substringAfterLast(' ') })

        // Too large for the server, and a large one on a connection paid by the megabyte.
        onMain { model.upload(listOf(UploadSource("huge.iso", 200L * 1024 * 1024, "application/octet-stream") { fail("not read"); "".byteInputStream() }), metered = false) }
        assertTrue(model.actionError is UploadTooLarge)
        onMain { model.dismissError(); model.upload(listOf(UploadSource("clip.mp4", 20L * 1024 * 1024, "video/mp4") { "x".byteInputStream() }), metered = true) }
        assertTrue("asks before sending 20 MB over a metered connection", model.prompt is FilePrompt.Metered)
        onMain { model.dismissPrompt() }
        Thread.sleep(100)
        assertTrue("/data/clip.mp4" !in disk.files)
    }

    @Test
    fun uploadConsentStaysWithTheOriginalFolderAndUnknownSizeAsksFirst() {
        disk.folders += "/data/other"
        disk.files["/data/photo.txt"] = "old".toByteArray()
        disk.files["/data/other/photo.txt"] = "elsewhere".toByteArray()
        val model = browser()
        val source = UploadSource("photo.txt", -1, "text/plain") { "new".byteInputStream() }
        val second = UploadSource("next.txt", 1, "text/plain") { "2".byteInputStream() }
        onMain { model.upload(listOf(source, second), metered = true) }
        assertEquals(FilePrompt.Metered(null), model.prompt)
        onMain { model.confirm(model.prompt!!) }
        waitUntil("replace confirmation") { model.prompt is FilePrompt.Replace }
        onMain { model.openFolder("/data/other"); model.confirm(model.prompt!!) }
        waitUntil("uploads finished in original folder") { "/data/next.txt" in disk.files }
        assertEquals("new", String(disk.files.getValue("/data/photo.txt")))
        assertEquals("elsewhere", String(disk.files.getValue("/data/other/photo.txt")))
        assertFalse("/data/other/next.txt" in disk.files)
    }

    @Test
    fun unknownLengthStreamsStopAtTheTransferLimit() = runBlocking {
        val root = "/data/item"
        disk.files[root] = "12345".toByteArray()
        val target = File(temp, "item")
        val failure = runCatching { api.download(root, target, maxBytes = 4) }.exceptionOrNull()
        assertTrue(failure is TransferSizeExceeded)
        assertTrue(target.length() <= 4)
        // The upload body runs before any response. A chunk that exceeds the limit is never sent.
        val upload = runCatching {
            fixture.api.upload("/api/files/upload-stream", listOf("path" to "/data/new"), "new", "text/plain", -1,
                open = { "12345".byteInputStream() }, maxBytes = 4)
        }.exceptionOrNull()
        assertTrue(upload is TransferSizeExceeded)
        assertFalse("/data/new" in disk.files)
    }

    @Test
    fun theWorkspacePickerEntersTheFolderItCreates() {
        val model = browser()
        onMain { model.newFolder("Project A", openAfterCreate = true) }
        waitUntil("new folder opened") { model.path == "/data/Project A" && model.loaded }
        assertTrue("/data/Project A" in disk.folders)
        onMain { model.goBack() }
        waitUntil("parent refreshed") { model.loaded && model.rows.any { it.name == "Project A" } }
    }

    @Test
    fun aProfileThatWorksOnAnotherMachineIsBrowsedButNotManaged() {
        disk.backend = "ssh"
        disk.files["/data/a.txt"] = ByteArray(3)
        val model = browser()
        assertFalse(model.manageable)
        onMain { model.newFolder("must-stay-remote", openAfterCreate = true) }
        assertEquals(listOf("a.txt"), model.rows.map { it.name })
        assertNull("no sizes: they would be those of another machine's disk", model.rows.single().size)
        assertTrue(disk.log.none { it.startsWith("GET details") })
        onMain { model.upload(listOf(UploadSource("b.txt", 1, "text/plain") { "b".byteInputStream() }), metered = false) }
        Thread.sleep(100)
        assertTrue(disk.log.none { it.startsWith("POST") })
    }

    private fun carrier(start: String = "/data"): FilesViewModel {
        val model = models.track(FilesViewModel(api, start, File(temp, "carrying")))
        waitUntil("the folder is listed") { model.loaded }
        return model
    }

    @Test
    fun aFileIsRenamedByCarryingItThroughThePhone() {
        disk.files["/data/notes.md"] = "hello".toByteArray()
        val model = carrier()
        val row = model.rows.single { it.name == "notes.md" }
        assertTrue(model.canCarry(row))
        onMain { model.carry(row, "/data", "ideas.md", keepOriginal = false) }
        waitUntil("the file has its new name") { model.rows.any { it.name == "ideas.md" } && model.transfer == null }
        assertEquals("hello", String(disk.files.getValue("/data/ideas.md")))
        assertFalse("/data/notes.md" in disk.files)
        // Nothing of it stays on the phone.
        assertTrue(File(temp, "carrying").listFiles().orEmpty().isEmpty())
    }

    @Test
    fun aCopyKeepsTheOriginalAndAMoveGoesToAnotherFolder() {
        disk.files["/data/a.txt"] = "one".toByteArray()
        disk.folders += "/data/sub"
        val model = carrier()
        val row = model.rows.single { it.name == "a.txt" }
        assertEquals("a copy.txt", copyName("a.txt", setOf("a.txt")))
        assertEquals("a copy 2.txt", copyName("a.txt", setOf("a.txt", "a copy.txt")))
        assertEquals("Makefile copy", copyName("Makefile", emptySet()))
        assertEquals(".env copy", copyName(".env", emptySet()))
        onMain { model.carry(row, "/data", "a copy.txt", keepOriginal = true) }
        waitUntil("the copy is listed") { model.rows.any { it.name == "a copy.txt" } && model.transfer == null }
        assertEquals("one", String(disk.files.getValue("/data/a.txt")))
        onMain { model.carry(row, "/data/sub/", "a.txt", keepOriginal = false) }
        waitUntil("the file has moved") { "/data/sub/a.txt" in disk.files && model.transfer == null && model.rows.none { it.name == "a.txt" } }
        assertFalse("/data/a.txt" in disk.files)
    }

    @Test
    fun aRenameNeverReplacesWhatIsThereAndLeavesTheOriginal() {
        disk.files["/data/a.txt"] = "mine".toByteArray()
        disk.files["/data/b.txt"] = "other".toByteArray()
        val model = carrier()
        onMain { model.carry(model.rows.single { it.name == "a.txt" }, "/data", "b.txt", keepOriginal = false) }
        waitUntil("the refusal is shown") { model.actionError != null }
        assertTrue(model.actionError is FileNameTaken)
        assertEquals("mine", String(disk.files.getValue("/data/a.txt")))
        assertEquals("other", String(disk.files.getValue("/data/b.txt")))
        // A name that is not one is refused before anything travels.
        onMain { model.dismissError() }
        onMain { model.carry(model.rows.single { it.name == "a.txt" }, "/data", "x/y", keepOriginal = false) }
        waitUntil("the name is refused") { model.actionError is BadFileName }
        assertEquals(setOf("/data/a.txt", "/data/b.txt"), disk.files.keys.toSet())
    }

    @Test
    fun anIncompleteUploadedCopyPreservesTheOriginalAndClearsTheScratchFile() = runBlocking {
        val source = "/data/report.txt"
        val target = "/data/renamed.txt"
        val original = "complete contents".toByteArray()
        disk.files[source] = original
        val upload = fixture.dashboard.routes.getValue("/api/files/upload-stream")
        fixture.dashboard.routes["/api/files/upload-stream"] = { request ->
            upload(request).also { disk.files[target] = original.copyOf(2) }
        }

        val failure = runCatching { FileMover(api, temp).carry(source, target, keepOriginal = false) }.exceptionOrNull()

        assertTrue("a short upload must be reported", failure is CopyNotVerified)
        assertTrue(original.contentEquals(disk.files[source]))
        assertTrue("the temporary download must be removed", temp.listFiles()!!.isEmpty())
    }

    @Test
    fun foldersLinksAndWhatCannotBeManagedAreNotCarried() {
        disk.files["/data/a.txt"] = "x".toByteArray()
        disk.folders += "/data/sub"
        disk.links["/data/link.txt"] = "/elsewhere/real.txt"
        disk.files["/data/link.txt"] = "x".toByteArray()
        val model = carrier()
        assertTrue(model.canCarry(model.rows.single { it.name == "a.txt" }))
        assertFalse(model.canCarry(model.rows.single { it.name == "sub" }))
        assertFalse(model.canCarry(model.rows.single { it.name == "link.txt" }))
        assertFalse(model.canCarry(FileRow("big.bin", "/data/big.bin", isDirectory = false, size = MAX_UPLOAD_BYTES + 1)))
        // Without a place on the phone to hold the file, the three are not offered at all.
        assertFalse(browser().canCarry(model.rows.single { it.name == "a.txt" }))
    }

    // ---- the server's own rename (Hermes 1.0.0)

    /** A rename asked before the announcement is read waits for it. */
    private fun renamer(): FilesViewModel = carrier()

    @Test
    fun whereTheServerRenamesItselfFoldersAndLinksAreRenamedInPlaceAndNothingTravels() {
        disk.renameRoute = true
        disk.announcesRename = true
        disk.files["/data/a.txt"] = "mine".toByteArray()
        disk.folders += "/data/sub"
        disk.files["/data/sub/inside.txt"] = "in".toByteArray()
        disk.links["/data/link.txt"] = "/elsewhere/real.txt"
        val model = carrier()
        waitUntil("the server said it renames in place") { model.renamesInPlace }
        val byName = model.rows.associateBy { it.name }
        assertTrue(model.canRename(byName.getValue("sub")))
        assertTrue(model.canRename(byName.getValue("link.txt")))
        assertFalse("a folder is still not moved or copied through the phone", model.canCarry(byName.getValue("sub")))

        onMain { model.rename(byName.getValue("sub"), "  notes ") }
        waitUntil("the folder has its new name") { model.rows.any { it.name == "notes" } && model.rows.none { it.name == "sub" } }
        assertEquals("in", String(disk.files.getValue("/data/notes/inside.txt")))
        onMain { model.rename(byName.getValue("link.txt"), "shortcut.txt") }
        waitUntil("the link has its new name") { model.rows.any { it.name == "shortcut.txt" } }
        assertEquals("the link itself is renamed, not what it leads to", "/elsewhere/real.txt", disk.links["/data/shortcut.txt"])
        onMain { model.rename(byName.getValue("a.txt"), "b.txt") }
        waitUntil("the file has its new name") { model.rows.any { it.name == "b.txt" } }
        assertEquals("mine", String(disk.files.getValue("/data/b.txt")))
        assertTrue("nothing went through the phone", disk.log.none { it.startsWith("POST upload") || it.startsWith("DELETE") || it.startsWith("GET download") })

        // A name taken since the folder was listed is refused by the server and said as taken; nothing is replaced.
        disk.files["/data/late.txt"] = "theirs".toByteArray()
        onMain { model.rename(model.rows.single { it.name == "b.txt" }, "late.txt") }
        waitUntil("the refusal is shown") { model.actionError != null }
        assertTrue(model.actionError is FileNameTaken)
        assertEquals("theirs", String(disk.files.getValue("/data/late.txt")))
        assertEquals("mine", String(disk.files.getValue("/data/b.txt")))
        // One already in the list is refused before anything is asked.
        val asked = disk.log.count { it.startsWith("POST rename") }
        onMain { model.dismissError(); model.rename(model.rows.single { it.name == "b.txt" }, "notes") }
        waitUntil("the app said so itself") { model.actionError is FileNameTaken }
        assertEquals(asked, disk.log.count { it.startsWith("POST rename") })
    }

    @Test
    fun withoutTheRouteAFileIsCarriedAsBeforeAndTheServerIsNotAskedAgain() {
        disk.files["/data/a.txt"] = "one".toByteArray()
        disk.folders += "/data/sub"
        val model = renamer()
        assertFalse(model.renamesInPlace)
        assertTrue(model.canRename(model.rows.single { it.name == "a.txt" }))
        assertFalse("without the route a folder cannot be renamed", model.canRename(model.rows.single { it.name == "sub" }))

        onMain { model.rename(model.rows.single { it.name == "a.txt" }, "b.txt") }
        waitUntil("the file was carried to its new name") { model.rows.any { it.name == "b.txt" } && model.transfer == null }
        assertEquals("one", String(disk.files.getValue("/data/b.txt")))
        assertFalse("/data/a.txt" in disk.files)
        assertEquals(listOf("POST rename (no route)"), disk.log.filter { it.contains("rename") })
        assertTrue(disk.log.any { it.startsWith("POST upload-stream /data/b.txt") })

        // Known now for this dashboard: not asked again, here or on another screen.
        onMain { model.rename(model.rows.single { it.name == "b.txt" }, "c.txt") }
        waitUntil("carried again") { model.rows.any { it.name == "c.txt" } && model.transfer == null }
        val other = renamer()
        assertFalse(other.renamesInPlace)
        onMain { other.rename(other.rows.single { it.name == "c.txt" }, "d.txt") }
        waitUntil("carried on the other screen") { "/data/d.txt" in disk.files && other.transfer == null }
        assertEquals(1, disk.log.count { it.contains("rename") })
        assertTrue(api.renameRouteMissing)
    }

    @Test
    fun aServerThatCannotRenameForThisProfileFallsBackOrSaysSo() {
        disk.files["/data/a.txt"] = "one".toByteArray()
        disk.folders += "/data/sub"
        // The route is there, but not for a profile that works in a container: the file is carried.
        disk.renameRoute = true
        disk.renameRefusal = "rename_backend_unsupported"
        val model = renamer()
        onMain { model.rename(model.rows.single { it.name == "a.txt" }, "b.txt") }
        waitUntil("carried after the 501") { "/data/b.txt" in disk.files && model.transfer == null }
        assertFalse("/data/a.txt" in disk.files)
        assertFalse("a 501 is about this profile, not a missing route", api.renameRouteMissing)

        // Where the server says beforehand that it cannot, it is not asked at all.
        disk.announcesRename = false
        disk.log.clear()
        val told = renamer()
        assertFalse(told.renamesInPlace)
        onMain { told.rename(told.rows.single { it.name == "b.txt" }, "c.txt") }
        waitUntil("carried") { "/data/c.txt" in disk.files && told.transfer == null }
        assertTrue(disk.log.none { it.contains("rename") })

        // A folder that the server turns out unable to rename stays as it is, and the user is told.
        disk.announcesRename = true
        disk.renameRefusal = "atomic_rename_unsupported"
        val atomic = carrier()
        waitUntil("announced") { atomic.renamesInPlace }
        onMain { atomic.rename(atomic.rows.single { it.name == "sub" }, "other") }
        waitUntil("the refusal is shown") { atomic.actionError != null }
        assertTrue(atomic.actionError is RenameUnsupported)
        assertTrue("/data/sub" in disk.folders)
    }

    @Test
    fun aProfileThatWorksOverSshIsRenamedOnlyByTheServerOnTheMachineItLists() {
        disk.backend = "ssh"
        disk.files["/data/a.txt"] = "remote".toByteArray()
        disk.folders += "/data/sub"
        // Without the server's word, nothing can be renamed: carrying would touch the dashboard's own disk.
        val unknown = renamer()
        assertFalse(unknown.manageable)
        assertFalse(unknown.canRename(unknown.rows.single { it.name == "a.txt" }))

        disk.renameRoute = true
        disk.announcesRename = true
        val model = carrier()
        waitUntil("announced") { model.renamesInPlace }
        assertFalse(model.canCarry(model.rows.single { it.name == "a.txt" }))
        assertTrue(model.canRename(model.rows.single { it.name == "sub" }))
        onMain { model.rename(model.rows.single { it.name == "a.txt" }, "b.txt") }
        waitUntil("renamed on that machine") { model.rows.any { it.name == "b.txt" } }
        assertEquals("remote", String(disk.files.getValue("/data/b.txt")))
        assertTrue(disk.log.none { it.startsWith("POST upload") || it.startsWith("DELETE") || it.startsWith("GET details") })
    }

    @Test
    fun theRouteIsToldApartFromItsOwnRefusals() = runBlocking {
        disk.files["/data/a.txt"] = "x".toByteArray()
        disk.renameRoute = true
        assertEquals("its own 404 is about the path, not the route", 404, status { api.rename("/data/missing.txt", "b.txt") })
        assertEquals(400, status { api.rename("/data/a.txt", "x/y") })
        assertFalse(api.renameRouteMissing)
        assertEquals(RenameOutcome.Renamed("/data/b.txt"), api.rename("/data/a.txt", "b.txt"))
        // A Hermes that has no such page at all, or a proxy, answers 404 Not Found.
        fixture.dashboard.routes["/api/fs/rename"] = { FakeDashboard.json(404, """{"detail":"Not Found"}""") }
        assertEquals(RenameOutcome.NoRoute, api.rename("/data/b.txt", "c.txt"))
        assertTrue(api.renameRouteMissing)
    }
}
