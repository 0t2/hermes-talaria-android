package me.zerot2.talaria

import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import me.zerot2.talaria.integration.Launch
import me.zerot2.talaria.integration.parseLaunch
import me.zerot2.talaria.integration.recentLink
import me.zerot2.talaria.integration.widget.MAX_WIDGET_ROWS
import me.zerot2.talaria.integration.widget.RecentContent
import me.zerot2.talaria.integration.widget.recentContent
import me.zerot2.talaria.integration.widget.recentGlance
import me.zerot2.talaria.ops.IssueBadge
import me.zerot2.talaria.ops.Matter
import me.zerot2.talaria.ops.MatterState
import me.zerot2.talaria.ops.RecentSnapshot
import me.zerot2.talaria.ops.RecentStep
import me.zerot2.talaria.ops.StepKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentWidgetTest {
    private val zone = ZoneId.of("Asia/Taipei")
    private fun at(day: Int, hour: Int) = ZonedDateTime.of(2026, 11, day, hour, 0, 0, 0, zone).toEpochSecond()
    private val now = at(30, 15)

    private fun matter(key: String, state: MatterState, at: Long = now, vararg codes: String) = RecentStep(at, StepKind.Said).let { step ->
        Matter(key, "Title $key", state, at, step, listOf(step), true, null, codes.map { IssueBadge(it, "") }, null, null)
    }

    private fun shown(snapshot: RecentSnapshot, titles: Boolean = true, later: Long = 0) =
        recentContent(recentGlance(snapshot, now), titles, now + later, zone, Locale.US) as RecentContent.Work

    private val some = RecentSnapshot(listOf(
        matter("a", MatterState.Doing), matter("b", MatterState.Done, at(30, 9)), matter("c", MatterState.Stuck, now, "LAB-1", "LAB-2"),
        matter("d", MatterState.Done, at(29, 23)), matter("e", MatterState.Stuck),
    ), null, false)

    @Test fun whatIsStuckComesFirstAndOnlyTodaysFinishedOnesCount() {
        val got = shown(some)
        assertEquals(listOf(2, 1, 1), listOf(got.stuck, got.doing, got.doneToday))
        assertEquals(listOf("c", "e", "a"), got.rows.map { it.key })
        assertEquals(listOf("LAB-1", "", ""), got.rows.map { it.code })
        assertEquals("nothing was finished on the next day", 0, shown(some, later = 86_400).doneToday)
    }

    @Test fun theNumbersCountWhatHasNoRoomAndStayWhenTitlesAreHidden() {
        val many = RecentSnapshot(List(40) { matter("m$it", MatterState.Stuck) }, null, false)
        assertEquals(MAX_WIDGET_ROWS, shown(many).rows.size)
        assertEquals(40, shown(many).stuck)
        val hidden = shown(some, titles = false)
        assertEquals(2, hidden.stuck)
        assertTrue(hidden.rows.isEmpty())
    }

    @Test fun theTimeIsThatOfTheOldestPart() {
        assertTrue(shown(some).time.startsWith("3:00"))
        assertTrue("Multica was read a moment ago", shown(some.copy(issuesAt = now - 60)).time.startsWith("3:00"))
        assertTrue("Focus has stopped", shown(some.copy(issuesAt = at(30, 11))).time.startsWith("11:00"))
        assertEquals("Nov 30, 2026", shown(some, later = 86_400).time)
        assertEquals(RecentContent.OpenApp, recentContent(null, true, now, zone, Locale.US))
    }

    @Test fun onlyAnotherTimeIsNoChange() {
        val first = recentGlance(some, now)
        assertTrue(first.sameAs(recentGlance(some, now + 60)))
        assertFalse(first.sameAs(recentGlance(some.copy(partial = true), now)))
        assertFalse(first.sameAs(recentGlance(some.copy(matters = some.matters.drop(1)), now)))
    }

    @Test fun aLineOpensItsMatter() {
        fun link(data: String) = parseLaunch(null, data, emptyMap())
        assertEquals(Launch.Recent(), link(recentLink()))
        for (key in listOf("issue/0a-1", "main/t_1", "a b&c=d/字")) assertEquals(Launch.Recent(key), link(recentLink(key)))
        assertEquals(Launch.Recent(), link("talaria://recent?matter="))
        assertEquals(Launch.Recent(), link("talaria://recent?matter=${"x".repeat(201)}"))
        assertEquals(null, link("talaria://recent/more"))
    }
}
