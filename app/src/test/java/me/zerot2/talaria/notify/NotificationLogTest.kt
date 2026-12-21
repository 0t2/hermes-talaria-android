package me.zerot2.talaria.notify

import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import me.zerot2.talaria.auth.Sealer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NotificationLogTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val day = 24L * 60 * 60 * 1000

    private fun note(target: String, at: Long, kind: NoteKind = NoteKind.Reply, dashboard: String = "d-1", room: Boolean = false, text: String = "words") =
        Note(kind, dashboard, target = target, room = room, title = "Title $target", text = text, at = at)

    @Test
    fun aLaterNoteAboutTheSameChatReplacesTheEarlierOne() {
        val first = logged(emptyList(), note("c-1", 10), now = 10)
        val both = logged(first, note("c-2", 20), now = 20)
        val again = logged(both, note("c-1", 30, kind = NoteKind.Request), now = 30)
        assertEquals("newest first, one per chat", listOf("c-1" to NoteKind.Request, "c-2" to NoteKind.Reply), again.map { it.target to it.kind })
    }

    @Test
    fun aReportARoomAndAChatOfOneIdAreDifferentThings() {
        var all = logged(emptyList(), note("x", 1), now = 1)
        all = logged(all, note("x", 2, kind = NoteKind.Report), now = 2)
        all = logged(all, note("x", 3, kind = NoteKind.Room, room = true), now = 3)
        all = logged(all, note("x", 4, dashboard = "d-2"), now = 4)
        assertEquals(4, all.size)
    }

    @Test
    fun oldNotesAndThoseBeyondTheLimitAreDropped() {
        val now = 100 * day
        val old = note("old", now - NOTE_DAYS * day)
        val fresh = note("fresh", now - NOTE_DAYS * day + 1)
        assertEquals(listOf("fresh"), trimmed(listOf(old, fresh), now).map { it.target })
        val many = (1..MAX_NOTES + 20).map { note("c-$it", now - it) }
        val kept = trimmed(many.shuffled(java.util.Random(1)), now)
        assertEquals(MAX_NOTES, kept.size)
        assertEquals("the newest are the ones kept", "c-1", kept.first().target)
        assertEquals("c-$MAX_NOTES", kept.last().target)
    }

    @Test
    fun hidingWordsKeepsWhatEachNoteWasAbout() {
        val bare = withoutWords(listOf(note("c-1", 1), note("c-2", 2, text = "")))
        assertTrue(bare.all { it.text.isEmpty() })
        assertEquals(listOf("Title c-1", "Title c-2"), bare.map { it.title })
        assertFalse("a note's words stay out of a log", note("c-1", 1, text = "secret-project").toString().contains("secret-project"))
    }

    /** Stands in for the Keystore: the bytes reversed, so that a file is not readable as it lies. */
    private object Reversing : Sealer {
        override fun seal(plain: ByteArray) = plain.reversedArray()
        override fun open(sealed: ByteArray) = sealed.reversedArray()
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun whatIsRecordedIsKeptSealedAndForgottenWithItsDashboard() = runTest {
        val file = File(folder.root, "notifications.bin")
        val io = UnconfinedTestDispatcher(testScheduler)
        var clock = 1_000L
        val log = NotificationLog(NotificationLogStore(file, Reversing), backgroundScope, io) { clock }
        log.start()
        log.record(note("c-1", 0, text = "secret-project"))
        clock = 2_000
        log.record(note("run-1", 0, kind = NoteKind.Report, dashboard = "d-2"))
        testScheduler.runCurrent()
        assertEquals("stamped here, newest first", listOf(2_000L, 1_000L), log.notes.value.map { it.at })
        assertFalse("not readable as it lies", file.readBytes().decodeToString().contains("secret-project"))

        val again = NotificationLog(NotificationLogStore(file, Reversing), backgroundScope, io) { clock }
        again.start()
        testScheduler.runCurrent()
        assertEquals(listOf("run-1", "c-1"), again.notes.value.map { it.target })

        again.forget("d-2")
        again.remove(setOf(noteSubject("d-1", report = false, room = false, target = "nothing")))
        testScheduler.runCurrent()
        assertEquals(listOf("c-1"), NotificationLogStore(file, Reversing).read()?.map { it.target })
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun roomActivityIsLocalToOneDashboardAndBecomesNewAgain() = runTest {
        val io = UnconfinedTestDispatcher(testScheduler)
        val log = NotificationLog(NotificationLogStore(File(folder.root, "rooms.bin"), Reversing), backgroundScope, io)
        val next = note("room", 0, NoteKind.Room, room = true)
        log.record(next)
        log.record(next.copy(dashboard = "d-2"))
        log.sawRoom("d-1", "room")
        testScheduler.runCurrent()
        assertEquals(setOf("d-1"), log.notes.value.filter { it.roomSeen }.map { it.dashboard }.toSet())
        log.record(next)
        testScheduler.runCurrent()
        assertEquals(2, log.notes.value.size)
        assertFalse(log.notes.value.any { it.roomSeen })
    }

    /** A Keystore that does not answer the first [failures] times it is asked to open something. */
    private class Late(var failures: Int) : Sealer {
        override fun seal(plain: ByteArray) = plain.reversedArray()
        override fun open(sealed: ByteArray): ByteArray {
            if (failures > 0) {
                failures--
                throw me.zerot2.talaria.auth.SealerUnavailable(IllegalStateException("The Keystore did not answer"))
            }
            return sealed.reversedArray()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun whatWasForgottenOrHiddenBeforeTheFileCouldBeReadStaysSoOnceItIsRead() = runTest {
        val file = File(folder.root, "notifications.bin")
        val io = UnconfinedTestDispatcher(testScheduler)
        NotificationLogStore(file, Reversing).write(listOf(
            note("gone", 900, dashboard = "d-2", text = "of a dashboard signed out of"),
            note("cleared", 800, text = "taken off the list"),
            note("stays", 700, text = "secret-project"),
        ))
        // The start, forgetting a dashboard, hiding the words and clearing a note all find the Keystore silent.
        val log = NotificationLog(NotificationLogStore(file, Late(failures = 4)), backgroundScope, io) { 1_000L }
        log.start()
        log.forget("d-2")
        log.hideWords()
        log.remove(setOf(noteSubject("d-1", report = false, room = false, target = "cleared")))
        testScheduler.runCurrent()
        assertTrue(log.notes.value.isEmpty())

        // The next note finds the file readable: what it holds joins in, without what was asked to go meanwhile.
        log.record(note("new", 0, text = "fresh"))
        testScheduler.runCurrent()
        assertEquals(listOf("new" to "fresh", "stays" to ""), log.notes.value.map { it.target to it.text })
        assertEquals(listOf("new" to "fresh", "stays" to ""), NotificationLogStore(file, Reversing).read()?.map { it.target to it.text })
    }

    @Test
    fun aDamagedFileStartsWithNothing() {
        val file = File(folder.root, "notifications.bin").apply { writeText("not what was sealed") }
        assertEquals(emptyList<Note>(), NotificationLogStore(file, Reversing).read())
        assertFalse(file.exists())
    }
}
