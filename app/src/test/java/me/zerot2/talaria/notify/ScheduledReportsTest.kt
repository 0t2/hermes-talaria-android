package me.zerot2.talaria.notify

import me.zerot2.talaria.chat.SessionRow
import me.zerot2.talaria.management.InboxEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduledReportsTest {
    private fun report(id: String, unread: Boolean = true, running: Boolean? = false, at: Double = 1_000.0) =
        InboxEntry(sessionId = id, jobId = "job", title = "Morning brief", preview = "All quiet.", deliveredAt = at, running = running, unread = unread)

    @Test
    fun whatWasInTheInboxBeforeWatchingBeganIsNotAnnounced() {
        val (news, marks) = newReports(null, listOf(report("a"), report("b", unread = false)))
        assertTrue(news.isEmpty())
        assertEquals(setOf("a", "b"), marks.known.keys)
        // Still unread at the next check, and still no news.
        assertTrue(newReports(marks, listOf(report("a"), report("b", unread = false))).first.isEmpty())
    }

    @Test
    fun anUnreadFinishedReportIsAnnouncedOnce() {
        val marks = ReportMarks(mapOf("a" to 1_000.0))
        val inbox = listOf(report("b", at = 2_000.0), report("a"))
        val (news, after) = newReports(marks, inbox)
        assertEquals(listOf("b"), news.map { it.sessionId })
        assertEquals(mapOf("a" to 1_000.0, "b" to 2_000.0), after.known)
        val (again, same) = newReports(after, inbox)
        assertTrue(again.isEmpty())
        assertSame("nothing new, nothing to write", after, same)
    }

    @Test
    fun aReportReadOnAnotherClientIsNotAnnouncedHere() {
        val marks = ReportMarks()
        val (news, after) = newReports(marks, listOf(report("a", unread = false)))
        assertTrue(news.isEmpty())
        // Marked unread again later, by the user, on any client: their own doing, not news.
        assertTrue(newReports(after, listOf(report("a", unread = true))).first.isEmpty())
    }

    @Test
    fun aRunningReportIsAnnouncedWhenItShowsFinished() {
        val running = listOf(report("a", running = true))
        val (news, marks) = newReports(ReportMarks(), running)
        assertTrue(news.isEmpty())
        assertTrue("not recorded, so it is found once finished", marks.known.isEmpty())
        assertEquals(listOf("a"), newReports(marks, listOf(report("a"))).first.map { it.sessionId })

        // Also one that was running when watching began: it finished since.
        val (_, first) = newReports(null, running)
        assertEquals(listOf("a"), newReports(first, listOf(report("a"))).first.map { it.sessionId })
    }

    @Test
    fun aServerThatDoesNotSayWhetherARunIsRunningTakesItAsFinished() {
        assertEquals(listOf("a"), newReports(ReportMarks(), listOf(report("a", running = null))).first.map { it.sessionId })
    }

    @Test
    fun onlyTheNewestReportsAreRemembered() {
        val many = (1..450).map { report("r$it", unread = false, at = it.toDouble()) }
        val marks = newReports(ReportMarks(), many).second
        assertEquals(400, marks.known.size)
        assertTrue("r450" in marks.known && "r51" in marks.known && "r50" !in marks.known)
    }

    @Test
    fun aSilentRunFiledInTheInboxIsRecordedAndNotAnnounced() {
        fun entry(id: String, preview: String?) = InboxEntry(id, "job", "Watch", preview, 100.0, running = false, unread = true)
        val items = listOf(entry("quiet", "[SILENT]"), entry("noted", "[SILENT] nothing new"), entry("bare", "NO_REPLY"),
            entry("news", "Silent night: nothing failed."), entry("empty", null))
        val (news, marks) = newReports(ReportMarks(), items)
        assertEquals(listOf("news", "empty"), news.map { it.sessionId })
        assertEquals("known all the same, so never mentioned later", setOf("quiet", "noted", "bare", "news", "empty"), marks.known.keys)
        assertTrue(newReports(marks, items).first.isEmpty())
    }

    @Test
    fun aScheduledRunsOwnChatIsNotAnnouncedWhenItEndedOnSilenceAndAnyOtherChatIs() {
        val run = SessionRow(id = "run", source = "cron")
        assertFalse(isAnnounced(run, "[SILENT]"))
        assertFalse(isAnnounced(run, "no_reply"))
        assertTrue(isAnnounced(run, "Three new issues since yesterday."))
        assertTrue("unread: told without its words", isAnnounced(run, null))
        // What a person was told in a chat is theirs to read, whatever it says.
        assertTrue(isAnnounced(SessionRow(id = "chat", source = "tui"), "[SILENT]"))
        assertTrue(isAnnounced(SessionRow(id = "chat"), "SILENT"))
    }
}
