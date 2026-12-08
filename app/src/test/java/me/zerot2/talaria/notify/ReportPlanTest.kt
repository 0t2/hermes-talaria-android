package me.zerot2.talaria.notify

import java.time.ZoneId
import kotlinx.serialization.json.JsonPrimitive
import me.zerot2.talaria.bots.Bot
import me.zerot2.talaria.ops.CronJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportPlanTest {
    private val minute = 60_000L

    /** 2026-12-08T09:00:00+08:00 */
    private val nine = 1_796_691_600_000L

    private fun iso(at: Long) = java.time.Instant.ofEpochMilli(at).atOffset(java.time.ZoneOffset.ofHours(8)).toString()

    private fun job(id: String, at: Long?, enabled: Boolean = true, state: String = "scheduled", profile: String? = "default", running: Boolean = false) =
        CronJob(id = id, enabled = enabled, state = state, nextRunAt = at?.let(::iso), profile = profile,
            liveExecution = if (running) JsonPrimitive("run") else null)

    @Test
    fun readsTheTimesHermesWrites() {
        assertEquals(nine, parseRunTime("2026-12-08T09:00:00+08:00"))
        assertEquals(nine, parseRunTime("2026-12-08T01:00:00.000000+00:00"))
        assertEquals(nine + 123, parseRunTime("2026-12-08T01:00:00.123456Z"))
        assertEquals("a time without an offset is the given zone's", nine, parseRunTime("2026-12-08T09:00:00", ZoneId.of("Asia/Taipei")))
        assertNull(parseRunTime(null))
        assertNull(parseRunTime(""))
        assertNull(parseRunTime("tomorrow"))
    }

    @Test
    fun theNextRunIsTheEarliestOfTheTasksThatWillRun() {
        val now = nine - 30 * minute
        val next = upcoming(
            listOf(
                job("later", nine + 60 * minute),
                job("next", nine),
                job("off", nine - 10 * minute, enabled = false),
                job("paused", nine - 5 * minute, state = "paused"),
                job("done", null, state = "completed"),
            ),
            now,
        )
        assertEquals(nine, next.nextRun)
        assertFalse(next.unsettled)
        assertNull(upcoming(listOf(job("off", nine, enabled = false)), now).nextRun)
        assertNull(upcoming(emptyList(), now).nextRun)
    }

    @Test
    fun tasksDueWithinAMinuteOfEachOtherAreWaitedForTogether() {
        val next = upcoming(listOf(job("a", nine), job("b", nine + 30_000), job("c", nine + 5 * minute)), nine - minute)
        assertEquals(nine + 30_000, next.nextRun)
    }

    @Test
    fun aRunAlreadyLookedForIsNotTheNextRun() {
        // Due two minutes ago and not advanced: a one-off that is running, or a scheduler that is late.
        val next = upcoming(listOf(job("late", nine - 2 * minute), job("next", nine + 20 * minute)), nine)
        assertEquals(nine + 20 * minute, next.nextRun)
        assertTrue("its report is still to come", next.unsettled)
        // Due half a minute ago: the look a minute after it is still ahead.
        assertEquals(nine - 30_000, upcoming(listOf(job("just", nine - 30_000)), nine).nextRun)
        // Due an hour ago and never started: nobody is running it.
        assertFalse(upcoming(listOf(job("stuck", nine - 60 * minute)), nine).unsettled)
    }

    @Test
    fun aRunUnderWayIsUnsettled() {
        assertTrue(upcoming(listOf(job("a", nine + 60 * minute, running = true)), nine).unsettled)
        assertFalse("of a bot the check does not read", upcoming(listOf(job("a", nine + 60 * minute, running = true, profile = "x")), nine) { it.profile != "x" }.unsettled)
    }

    @Test
    fun onlyTheProfilesTheCheckReadsCount() {
        val roster = listOf(Bot("default", "Hermes"), Bot("alice", "Alice"), Bot("hid", "Hidden", hidden = true))
        val jobs = listOf(job("d", nine + 9 * minute), job("a", nine + 5 * minute, profile = "alice"), job("h", nine + minute, profile = "hid"))
        val now = nine - minute
        assertEquals("a hidden bot's inbox is not read", nine + 5 * minute, upcoming(jobs, now, covers = coveredBy(null, roster, true)).nextRun)
        assertEquals("unless it is the profile in use", nine + minute, upcoming(jobs, now, covers = coveredBy("hid", roster, true)).nextRun)
        assertEquals("without an inbox only the profile in use is looked at", nine + 5 * minute, upcoming(jobs, now, covers = coveredBy("alice", roster, false)).nextRun)
        assertEquals("bots not read: no task is left out", nine + minute, upcoming(jobs, now, covers = coveredBy(null, null, null)).nextRun)
    }

    @Test
    fun theWakeUpIsAMinuteAfterTheEarliestRunOverAllDashboards() {
        val plans = listOf(ReportPlan(nextRun = nine + 30 * minute), ReportPlan(nextRun = nine), ReportPlan())
        assertEquals(nine + RUN_MARGIN_MILLIS, nextWake(plans, nine - 10 * minute, lastWake = 0))
        assertNull(nextWake(listOf(ReportPlan()), nine, lastWake = 0))
        assertNull(nextWake(emptyList(), nine, lastWake = 0))
    }

    @Test
    fun dashboardsDueCloseTogetherShareOneWakeUp() {
        val plans = mapOf("a" to ReportPlan(nextRun = nine), "b" to ReportPlan(nextRun = nine + 40_000), "c" to ReportPlan(nextRun = nine + 10 * minute))
        val at = nextWake(plans.values, nine - minute, lastWake = 0)
        assertEquals(nine + 40_000 + RUN_MARGIN_MILLIS, at)
        assertEquals(setOf("a", "b"), dueAt(plans, at!!))
    }

    @Test
    fun aTaskThatRunsEveryMinuteDoesNotWakeTheDeviceEveryMinute() {
        val woke = nine
        val at = nextWake(listOf(ReportPlan(nextRun = nine + minute)), nine + 10_000, lastWake = woke)
        assertEquals(woke + WAKE_FLOOR_MILLIS, at)
        // Long after the last wake-up the floor holds nothing back.
        assertEquals(nine + 61 * minute, nextWake(listOf(ReportPlan(nextRun = nine + 60 * minute)), nine + 10 * minute, lastWake = woke))
    }

    @Test
    fun aRunDueInThePastIsLookedForAtOnce() {
        // After a restart of the device, or a day switched off.
        val now = nine + 24 * 60 * minute
        assertEquals(now + SOONEST_MILLIS, nextWake(listOf(ReportPlan(nextRun = nine)), now, lastWake = nine - minute))
        assertEquals("but not within the floor", now - minute + WAKE_FLOOR_MILLIS, nextWake(listOf(ReportPlan(nextRun = nine)), now, lastWake = now - minute))
        assertEquals("a clock set back does not hold it for ever", now + SOONEST_MILLIS, nextWake(listOf(ReportPlan(nextRun = nine)), now, lastWake = now + 60 * minute))
        assertEquals(setOf("a"), dueAt(mapOf("a" to ReportPlan(nextRun = nine), "b" to ReportPlan(nextRun = now + 5 * minute), "c" to ReportPlan()), now))
    }

    @Test
    fun aWakeUpTakesWhatItWaitedFor() {
        val now = nine + RUN_MARGIN_MILLIS
        // The server may not answer now: nothing is left that would wake the device again in five minutes.
        val after = taken(ReportPlan(nextRun = nine, again = nine, tries = 2), now)
        assertEquals(ReportPlan(), after)
        assertNull(nextWake(listOf(after), now, lastWake = now))
        // Woken for its second look only: the run still ahead stays.
        assertEquals(ReportPlan(nextRun = nine + 30 * minute, tries = 1), taken(ReportPlan(nextRun = nine + 30 * minute, again = now, tries = 1), now))
    }

    @Test
    fun aRunStillGoingIsLookedForAgainAFewTimesAndNoMore() {
        val next = Upcoming(nine + 60 * minute, unsettled = true)
        var plan = learned(ReportPlan(), next, unsettled = true, now = nine, spent = true)
        assertEquals(ReportPlan(nextRun = nine + 60 * minute, again = nine + AGAIN_MILLIS, tries = 1), plan)
        assertEquals(nine + AGAIN_MILLIS, nextWake(listOf(plan), nine + minute, lastWake = nine))
        plan = learned(taken(plan, nine + AGAIN_MILLIS), next, unsettled = true, now = nine + AGAIN_MILLIS, spent = true)
        assertEquals(2, plan.tries)
        plan = learned(taken(plan, nine + 2 * AGAIN_MILLIS), next, unsettled = true, now = nine + 2 * AGAIN_MILLIS, spent = true)
        assertNull("left to the periodic check", plan.again)
        assertEquals(nine + 60 * minute, plan.nextRun)
        // Once it is over the count starts anew.
        assertEquals(ReportPlan(nextRun = nine + 60 * minute), learned(plan, next, unsettled = false, now = nine + 20 * minute, spent = false))        // A look that is not a wake-up's last asks for another without using one up.
        assertEquals(0, learned(ReportPlan(), next, unsettled = true, now = nine, spent = false).tries)
    }

    @Test
    fun aRunReadFromOneProfilesTasksIsWaitedForOnlyWhenItComesFirst() {
        assertEquals(ReportPlan(nextRun = nine), withRun(null, nine))
        assertEquals(ReportPlan(nextRun = nine), withRun(ReportPlan(), nine))
        val known = ReportPlan(nextRun = nine + 10 * minute, again = nine + minute, tries = 1)
        assertEquals("an earlier run takes its place, and the second look stands", known.copy(nextRun = nine), withRun(known, nine))
        assertEquals("a later one may be another bot's: the one known stands", known, withRun(known, nine + 20 * minute))
        assertEquals(known, withRun(known, nine + 10 * minute))
    }

    @Test
    fun theSecondOfTwoAlarmsSetForOneMomentDoesNotWakeAgain() {
        assertTrue(isTwin(now = nine, lastWake = nine))
        assertTrue(isTwin(now = nine + TWIN_MILLIS - 1, lastWake = nine))
        assertFalse(isTwin(now = nine + TWIN_MILLIS, lastWake = nine))
        assertFalse("never woken", isTwin(now = nine, lastWake = 0))
        assertFalse("a clock set back does not hold the next wake-up", isTwin(now = nine, lastWake = nine + minute))
    }

}
