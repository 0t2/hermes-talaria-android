package me.zerot2.talaria.chat

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UnsentStoreTest {
    private val folder: File = Files.createTempDirectory("unsent").toFile()

    @After
    fun tearDown() {
        folder.deleteRecursively()
    }

    private fun files() = folder.listFiles().orEmpty().filter { it.name.endsWith(".json") }

    @Test
    fun whatWasWrittenIsThereForAnotherRunOfTheApp() = runBlocking {
        val unsent = Unsent(
            draft = "half a thought",
            pastes = listOf(UnsentPaste("pasted.txt", "long text")),
            waiting = listOf(UnsentMessage("later", shownAs = "/later", pastes = listOf(UnsentPaste("p.txt", "x")), lost = 2)),
            hostFiles = listOf(UnsentHostFile("clip.mp4", "/data/talaria-uploads/clip.mp4", "/workspace/talaria-uploads/clip.mp4")),
        )
        val store = FileUnsentStore(folder)
        store.keep("me", "K", unsent)
        assertEquals("readable at once, written or not", unsent, store.read("me", "K"))

        // Another process: nothing in memory, only the file.
        store.written()
        assertEquals(unsent, FileUnsentStore(folder).read("me", "K"))
        // A file already on the host is all a message needs to name it: on its own it is worth keeping.
        val onlyAFile = Unsent(hostFiles = unsent.hostFiles)
        store.keep("me", "F", onlyAFile)
        store.written()
        assertEquals(onlyAFile, FileUnsentStore(folder).read("me", "F"))
        assertNull("another chat", FileUnsentStore(folder).read("me", "other"))
        assertNull("the same chat id under another profile or account", FileUnsentStore(folder).read("you", "K"))
    }

    @Test
    fun theNewestOfManyWritesIsTheOneThatStays() = runBlocking {
        val store = FileUnsentStore(folder)
        repeat(300) { store.keep("me", "K", Unsent(draft = "typed $it")) }
        store.keep("me", "other", Unsent(draft = "elsewhere"))
        store.written()
        assertEquals("typed 299", FileUnsentStore(folder).read("me", "K")?.draft)
        assertEquals("elsewhere", FileUnsentStore(folder).read("me", "other")?.draft)
        assertEquals("one file per chat, and nothing left half written", 2, folder.listFiles().orEmpty().size)
    }

    @Test
    fun nothingToKeepLeavesNothingBehind() = runBlocking {
        val store = FileUnsentStore(folder)
        store.keep("me", "K", Unsent(draft = "something"))
        assertEquals("something", store.read("me", "K")?.draft)
        store.written()
        assertEquals(1, files().size)

        // Sent, or deleted by the user: blank text is no draft.
        store.keep("me", "K", Unsent(draft = "  \n"))
        assertNull(store.read("me", "K"))
        store.written()
        assertTrue("the file is gone too", files().isEmpty())
        assertTrue("a waiting message with nothing left of it is nothing", UnsentMessage("", lost = 3).isEmpty)
        assertTrue("its pastes are something", !UnsentMessage("", pastes = listOf(UnsentPaste("p.txt", "x"))).isEmpty)
    }

    @Test
    fun aFileThatCannotBeReadIsNoDraftAndEverythingCanBeForgotten() = runBlocking {
        val store = FileUnsentStore(folder)
        store.keep("me", "K", Unsent(draft = "kept"))
        store.keep("me", "L", Unsent(draft = "kept too"))
        assertEquals("kept", store.read("me", "K")?.draft)
        assertEquals("kept too", store.read("me", "L")?.draft)
        store.written()
        files().first().writeText("{ not json")
        val again = FileUnsentStore(folder)
        assertEquals("the damaged one reads as nothing, the other as it was", 1, listOf("K", "L").count { again.read("me", it) != null })

        again.clearAll()
        assertNull(again.read("me", "K"))
        assertNull(again.read("me", "L"))
        assertTrue(folder.listFiles().orEmpty().isEmpty())
    }

    @Test
    fun aMessageThatWasSentAndNeverAnsweredIsKeptWithWhatSettlesIt() = runBlocking {
        val sent = UnsentUnconfirmed(UnsentMessage("Are you there?"), "Are you there?", "sub-1", after = 7, chat = "K")
        val store = FileUnsentStore(folder)
        store.keep("me", "K", Unsent(unconfirmed = sent))
        store.written()
        assertEquals("worth keeping on its own", sent, FileUnsentStore(folder).read("me", "K")?.unconfirmed)
        assertNull("the same chat id under another profile or account", FileUnsentStore(folder).read("you", "K"))

        store.keep("me", "K", Unsent())
        store.written()
        assertTrue(files().isEmpty())
    }
}
