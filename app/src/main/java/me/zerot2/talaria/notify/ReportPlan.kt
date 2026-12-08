package me.zerot2.talaria.notify

import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeParseException
import kotlinx.serialization.Serializable
import me.zerot2.talaria.bots.Bot
import me.zerot2.talaria.ops.CronJob

// When to look for a scheduled report without being told: worked out from the tasks' own
// `next_run_at`, with nothing of Android in it. ReportAlarms.kt keeps the result and sets the alarm.

/** How long after a run is due the app looks: Hermes starts due tasks once a minute. */
internal const val RUN_MARGIN_MILLIS = 60_000L

/** Runs due within this long of each other are looked for at one wake-up, after the last of them. */
internal const val BATCH_MILLIS = 60_000L

/**
 * The least time between two wake-ups, whatever the tasks' schedules: a task that runs every
 * minute wakes the device every five. Android itself lets an app's alarm through about once in
 * nine minutes while the device is idle.
 */
internal const val WAKE_FLOOR_MILLIS = 5 * 60_000L

/** A wake-up is never set nearer than this: nothing is gained by one the system would push back anyway. */
internal const val SOONEST_MILLIS = 5_000L

/** A run that was due longer ago than this and has not started is not waited for: its scheduler is not running. */
internal const val OVERDUE_MILLIS = 10 * 60_000L
/** After a wake-up that left a run still going, another one this much later, [MAX_AGAIN] times at most. */
internal const val AGAIN_MILLIS = WAKE_FLOOR_MILLIS
internal const val MAX_AGAIN = 2

/** Two alarms within this long are the two set for one moment. */
internal const val TWIN_MILLIS = 30_000L

/**
 * What the device keeps about one dashboard's scheduled tasks, to plan a wake-up without the network.
 *
 * @param nextRun when the next run the report check covers is due (Unix milliseconds); null when none is known
 * @param again when to look once more for a run that was still going; null when there is none
 * @param tries how many wake-ups in a row were spent on [again]
 */
@Serializable
internal data class ReportPlan(val nextRun: Long? = null, val again: Long? = null, val tries: Int = 0)

/**
 * Parses a task's `next_run_at` into Unix milliseconds. Hermes writes ISO 8601 with an offset; a
 * time without one is read in [zone].
 *
 * @return null when absent or not a time
 */
internal fun parseRunTime(text: String?, zone: ZoneId = ZoneId.systemDefault()): Long? {
    val iso = text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return try {
        OffsetDateTime.parse(iso).toInstant().toEpochMilli()
    } catch (_: DateTimeParseException) {
        try {
            LocalDateTime.parse(iso).atZone(zone).toInstant().toEpochMilli()
        } catch (_: DateTimeParseException) {
            null
        }
    }
}

/**
 * @param nextRun when the next run is due, for [ReportPlan.nextRun]
 * @param unsettled a run is going, or one that was due has not started: its report is still to come
 */
internal class Upcoming(val nextRun: Long?, val unsettled: Boolean)

/**
 * Reads [jobs] for what is to come: the earliest run of an enabled task that is not paused, and
 * whether a run is under way now.
 *
 * A run already due for longer than [RUN_MARGIN_MILLIS] is not the next run: whoever read the
 * list has just looked for it. Tasks due within [BATCH_MILLIS] of the earliest are waited for together.
 *
 * @param covers whether the report check looks at the inbox of a task's profile
 */
internal fun upcoming(jobs: List<CronJob>, now: Long, zone: ZoneId = ZoneId.systemDefault(), covers: (CronJob) -> Boolean = { true }): Upcoming {
    val watched = jobs.filter { it.enabled && it.state != "paused" && covers(it) }
    val times = watched.mapNotNull { parseRunTime(it.nextRunAt, zone) }
    val ahead = times.filter { it + RUN_MARGIN_MILLIS > now }
    val earliest = ahead.minOrNull()
    val overdue = times.any { it <= now && it > now - OVERDUE_MILLIS }
    return Upcoming(earliest?.let { first -> ahead.filter { it <= first + BATCH_MILLIS }.max() }, overdue || watched.any { it.running })
}

/**
 * Which tasks the report check covers, as [ScheduledReports.read] does: with an inbox, the profile
 * in use and every bot that is not hidden; without one, the profile in use only.
 *
 * @param selected the profile in use; null for the dashboard's own, whose name the app does not know
 * @param roster the bots as last read; null when they could not be read, and then no task is left out
 * @param inbox the server has an inbox; null when that could not be told
 */
internal fun coveredBy(selected: String?, roster: List<Bot>?, inbox: Boolean?): (CronJob) -> Boolean {
    if (inbox == false) return { selected == null || it.profile == null || it.profile == selected }
    val hidden = roster.orEmpty().filter { it.hidden }.mapTo(HashSet()) { it.profile }
    return { it.profile == selected || it.profile !in hidden }
}

/** When [plan] wants a look: a minute after its run is due, or at its second look. Null when it wants none. */
private fun wanted(plan: ReportPlan): Long? = listOfNotNull(plan.nextRun?.plus(RUN_MARGIN_MILLIS), plan.again).minOrNull()

/**
 * When to wake next for [plans], one per dashboard.
 *
 * The earliest look any of them wants, moved back to take along the others wanted within
 * [BATCH_MILLIS], and never within [WAKE_FLOOR_MILLIS] of [lastWake]. A look wanted in the past,
 * as after a restart or with the device long off, is taken as soon as the floor allows.
 *
 * @param lastWake when the device was last woken for this (Unix milliseconds); 0 when never
 * @return null when no dashboard has a run to wait for
 */
internal fun nextWake(plans: Collection<ReportPlan>, now: Long, lastWake: Long): Long? {
    val wants = plans.mapNotNull(::wanted)
    val first = wants.minOrNull() ?: return null
    val together = wants.filter { it <= first + BATCH_MILLIS }.max()
    // A clock set back leaves the last wake-up in the future: no floor is counted from there.
    val floor = if (lastWake in 1..now) lastWake + WAKE_FLOOR_MILLIS else 0
    return maxOf(together, floor, now + SOONEST_MILLIS)
}

/** The dashboards of [plans] (by id) whose look is due at [now]. */
internal fun dueAt(plans: Map<String, ReportPlan>, now: Long): Set<String> =
    plans.filterValues { plan -> wanted(plan)?.let { it <= now + SOONEST_MILLIS } == true }.keys

/**
 * [plan] as a wake-up for it begins: what it waited for is taken, so that a server that cannot be
 * reached now is not asked again every few minutes. The periodic check learns the next run then.
 */
internal fun taken(plan: ReportPlan, now: Long): ReportPlan {
    val runDue = plan.nextRun?.let { it + RUN_MARGIN_MILLIS <= now + SOONEST_MILLIS } == true
    return ReportPlan(nextRun = plan.nextRun.takeUnless { runDue }, again = null, tries = if (runDue) 0 else plan.tries)
}

/**
 * [known] after a run due at [next] was read from a list that may hold one profile's tasks only:
 * it is waited for when it is due before the one known, and what else is known stands.
 */
internal fun withRun(known: ReportPlan?, next: Long): ReportPlan =
    if (known?.nextRun != null && known.nextRun <= next) known else (known ?: ReportPlan()).copy(nextRun = next)

/**
 * Whether an alarm at [now] is the other of the two set for one moment, the first of which woke
 * the device at [lastWake]. A clock set back leaves [lastWake] in the future, and then it is not.
 */
internal fun isTwin(now: Long, lastWake: Long): Boolean = now - lastWake in 0 until TWIN_MILLIS

/**
 * The plan after the tasks were read at [now].

 *
 * @param before the plan until now
 * @param unsettled a run is still going, or its report is not filed yet
 * @param spent this was the last look of a wake-up: a second look it asks for counts against [MAX_AGAIN]
 */
internal fun learned(before: ReportPlan?, next: Upcoming, unsettled: Boolean, now: Long, spent: Boolean): ReportPlan {
    val tries = before?.tries ?: 0
    if (!unsettled) return ReportPlan(nextRun = next.nextRun)
    if (tries >= MAX_AGAIN) return ReportPlan(nextRun = next.nextRun, tries = tries)
    return ReportPlan(nextRun = next.nextRun, again = now + AGAIN_MILLIS, tries = if (spent) tries + 1 else tries)
}
