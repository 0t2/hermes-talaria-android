package me.zerot2.talaria.notify

import android.app.AlarmManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import androidx.core.content.edit
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.SerializationException
import me.zerot2.talaria.AppContainer
import me.zerot2.talaria.TalariaApplication
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.auth.DashboardsState
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.SessionState
import me.zerot2.talaria.net.HermesJson
import me.zerot2.talaria.ops.CronJob
import me.zerot2.talaria.ops.OpsApi

/**
 * Wakes the app shortly after a scheduled task is due, to look for its report then and not at the
 * next periodic check. Hermes cannot push to a phone, but it says when each task runs next
 * (`next_run_at`), so whoever reads the tasks leaves the next run here ([learn], [noted]), and one
 * alarm is kept for the earliest over all dashboards.
 *
 * The alarm is an inexact one that Android also lets through while the device is idle
 * (`setAndAllowWhileIdle`): it needs no permission, and Android may deliver it late, by up to
 * three quarters of the wait it was set with and an hour at most. Beside it a second one with a
 * window of its own (`setWindow`), which Android holds back while idle but otherwise delivers
 * within ten minutes, however far ahead it was set. Whichever comes first does the work.
 *
 * It follows the switch of the periodic check and each dashboard's own mute, and the periodic
 * check stays: it is what finds a task made or changed on another device.
 */
internal object ReportAlarms {
    private const val FILE = "report-wakes"
    private const val PLAN = "plan:"
    private const val LAST_WAKE = "last_wake"
    const val ACTION_WAKE = "me.zerot2.talaria.notify.REPORT_WAKE"
    const val ACTION_WAKE_WINDOW = "me.zerot2.talaria.notify.REPORT_WAKE_WINDOW"

    /**
     * The window asked for the second alarm. Android widens it to the least it allows: three
     * quarters of the wait, and no more than ten minutes.
     */
    private const val WINDOW_MILLIS = 60_000L

    /** While a run is still going at a wake-up: looks this far apart, this many at most, begun within this long. */
    private const val LOOK_AGAIN_MILLIS = 20_000L
    private const val MAX_LOOKS = 6
    private const val LOOK_LIMIT_MILLIS = 100_000L

    /** A run that has just ended may be filed a moment later: one last look after this. */
    private const val SETTLE_MILLIS = 5_000L

    /** Two alarms within this long are the two set for one moment. */
    private const val TWIN_MILLIS = 30_000L

    /** All of one wake-up's work, within what Android gives a job started at once. */
    const val WAKE_LIMIT_MILLIS = 150_000L

    private val lock = Any()

    private fun stored(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun container(context: Context): AppContainer? = (context.applicationContext as? TalariaApplication)?.container

    private fun plans(context: Context): Map<String, ReportPlan> = synchronized(lock) {
        stored(context).all.mapNotNull { (key, value) ->
            if (!key.startsWith(PLAN) || value !is String) return@mapNotNull null
            try {
                key.removePrefix(PLAN) to HermesJson.decodeFromString(ReportPlan.serializer(), value)
            } catch (_: SerializationException) {
                null
            } catch (_: IllegalArgumentException) {
                null
            }
        }.toMap()
    }

    private fun change(context: Context, id: String, change: (ReportPlan?) -> ReportPlan?) = synchronized(lock) {
        val next = change(plans(context)[id])
        stored(context).edit { if (next == null) remove(PLAN + id) else putString(PLAN + id, HermesJson.encodeToString(ReportPlan.serializer(), next)) }
    }

    /** Dashboard [id] was signed out, removed or muted: nothing is waited for on it any more. */
    fun forget(context: Context, id: String) {
        change(context, id) { null }
        arm(context)
    }

    private fun watches(container: AppContainer, on: Dashboard): Boolean =
        container.preferences.backgroundChecks && container.dashboards.byId(on.id) === on &&
            container.dashboards.record(on.id)?.notify != false && on.session.state.value is SessionState.SignedIn

    /**
     * Reads the tasks of [on], every profile's in one request, and keeps when the next run the
     * report check covers is due. Call after [ScheduledReports.check], with what it found.
     *
     * @param seen what the check found; null when none was made, and then no profile is left out
     * @param spent this is the last look of a wake-up
     * @return whether a run is still going, or its report still to come; false when the tasks could not be read
     */
    suspend fun learn(context: Context, on: Dashboard, seen: ScheduledReports.Outcome?, spent: Boolean = false): Boolean {
        val container = container(context) ?: return false
        if (!watches(container, on)) return false
        val jobs = try {
            OpsApi(on.dashboard) { null }.cronJobs()
        } catch (_: HermesException) {
            // Not reachable just now: what was known stands.
            return false
        }
        val now = System.currentTimeMillis()
        val next = upcoming(jobs, now, covers = coveredBy(on.session.profile, seen?.roster, seen?.inbox))
        val unsettled = next.unsettled || seen?.pending == true
        // Signed out or muted while the tasks were read: nothing is kept for it.
        if (!watches(container, on)) return false
        change(context, on.id) { learned(it, next, unsettled, now, spent) }
        arm(context)
        return unsettled
    }

    /**
     * The schedules screen has just read [jobs] of [on], perhaps of one profile only: a run among
     * them that is due before the one known is waited for. A task made on this device is so known
     * at once, whichever bot it belongs to.
     */
    fun noted(context: Context, on: Dashboard, jobs: List<CronJob>) {
        val container = container(context) ?: return
        if (!watches(container, on)) return
        val next = upcoming(jobs, System.currentTimeMillis()).nextRun ?: return
        change(context, on.id) { known ->
            if (known?.nextRun != null && known.nextRun <= next) known else (known ?: ReportPlan()).copy(nextRun = next)
        }
        arm(context)
    }

    /** Sets the alarm for the earliest look wanted, or takes it away when none is. Safe to call at any time. */
    fun arm(context: Context) {
        val container = container(context) ?: return
        val alarms = context.getSystemService(AlarmManager::class.java) ?: return
        val now = System.currentTimeMillis()
        val at = if (container.preferences.backgroundChecks) nextWake(plans(context).values, now, stored(context).getLong(LAST_WAKE, 0)) else null
        val idle = pending(context, ACTION_WAKE)
        val window = pending(context, ACTION_WAKE_WINDOW)
        if (at == null) {
            alarms.cancel(idle)
            alarms.cancel(window)
        } else {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, idle)
            alarms.setWindow(AlarmManager.RTC_WAKEUP, at, WINDOW_MILLIS, window)
        }
    }

    private fun pending(context: Context, action: String): PendingIntent =
        PendingIntent.getBroadcast(context, 0, Intent(context, ReportAlarmReceiver::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)

    /** An alarm went off: hands the looking to a job, which may use the network for as long as it takes. */
    fun onAlarm(context: Context) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        // The other of the two has nothing left to do.
        alarms?.cancel(pending(context, ACTION_WAKE))
        alarms?.cancel(pending(context, ACTION_WAKE_WINDOW))
        if (container(context)?.preferences?.backgroundChecks != true) return
        val now = System.currentTimeMillis()
        // Android may hand over both alarms in one go, before the other could be taken away: one wake-up all the same.
        if (now - stored(context).getLong(LAST_WAKE, 0) in 0 until TWIN_MILLIS) return
        stored(context).edit { putLong(LAST_WAKE, now) }
        ReportWakeJob.start(context)
    }

    /**
     * The work of one wake-up: for each dashboard whose look is due, [ScheduledReports.check], again
     * while a run is still going, then the tasks are read for the next run and the alarm is set anew.
     */
    suspend fun wake(context: Context, container: AppContainer) {
        try {
            withTimeoutOrNull(10_000) { container.dashboards.state.first { it !is DashboardsState.Loading } }
            if (container.dashboards.state.value !is DashboardsState.Ready || !container.preferences.backgroundChecks) return
            val now = System.currentTimeMillis()
            val due = dueAt(plans(context), now)
            for (id in due) change(context, id) { it?.let { plan -> taken(plan, now) } }
            coroutineScope {
                for (id in due) launch { withTimeoutOrNull(WAKE_LIMIT_MILLIS) { look(context, container, id) } }
            }
        } finally {
            arm(context)
        }
    }

    private suspend fun look(context: Context, container: AppContainer, id: String) {
        // Looked up by id: the dashboard on screen may be another one by now.
        val on = container.dashboards.byId(id)
        if (on == null || !watches(container, on)) {
            change(context, id) { null }
            return
        }
        val started = SystemClock.elapsedRealtime()
        var looks = 0
        var settling = false
        while (true) {
            val seen = ScheduledReports.check(context, on)
            looks++
            val last = settling || looks >= MAX_LOOKS || SystemClock.elapsedRealtime() - started + LOOK_AGAIN_MILLIS > LOOK_LIMIT_MILLIS
            val unsettled = learn(context, on, seen, spent = last)
            if (last) return
            if (unsettled) {
                delay(LOOK_AGAIN_MILLIS)
            } else if (looks == 1) {
                return
            } else {
                settling = true
                delay(SETTLE_MILLIS)
            }
        }
    }

    /**
     * Keeps what is waited for in step with the dashboards: one removed or muted is forgotten,
     * one that comes to be watched has its tasks read.
     */
    fun follow(context: Context, container: AppContainer) = container.appScope.launch {
        var watched: Set<String>? = null
        container.dashboards.state.collect { all ->
            val ready = all as? DashboardsState.Ready ?: return@collect
            val now = ready.list.filter { ready.records[it.id]?.notify != false }.mapTo(HashSet()) { it.id }
            for (id in plans(context).keys - now) change(context, id) { null }
            // At start the plans stand as they were kept.
            val added = watched?.let { now - it }.orEmpty()
            watched = now
            arm(context)
            for (id in added) launch { container.dashboards.byId(id)?.let { learn(context, it, seen = null) } }
        }
    }

    /** The user switched the background checks on or off. */
    fun switched(context: Context, on: Boolean) {
        val container = container(context) ?: return
        if (!on) {
            synchronized(lock) { stored(context).edit { clear() } }
            context.getSystemService(JobScheduler::class.java)?.cancel(ReportWakeJob.JOB_ID)
            arm(context)
            return
        }
        container.appScope.launch {
            val ready = container.dashboards.state.value as? DashboardsState.Ready ?: return@launch
            for (dashboard in ready.list) launch { learn(context, dashboard, seen = null) }
        }
    }
}

/**
 * The alarm of [ReportAlarms], and the two moments Android drops every alarm: a restart of the
 * device and an update of the app.
 */
class ReportAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ReportAlarms.ACTION_WAKE, ReportAlarms.ACTION_WAKE_WINDOW -> ReportAlarms.onAlarm(context)
            // A run that was due meanwhile is looked for as soon as the alarm allows.
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> ReportAlarms.arm(context)
        }
    }
}

/**
 * Does the looking an alarm of [ReportAlarms] asked for. A receiver has seconds; a job has
 * minutes and the network, and from Android 12 on one marked as expedited is started at once,
 * also while the device is idle.
 */
class ReportWakeJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val application = application as TalariaApplication
        work = application.container.appScope.launch {
            try {
                ReportAlarms.wake(application, application.container)
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return false
    }

    companion object {
        const val JOB_ID = 2

        fun start(context: Context) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            fun job(expedited: Boolean) = JobInfo.Builder(JOB_ID, ComponentName(context, ReportWakeJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .apply { if (expedited && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) setExpedited(true) }
                .build()
            // Refused as expedited (none are left for today): as an ordinary job, which Android runs when it sees fit.
            if (scheduler.schedule(job(expedited = true)) != JobScheduler.RESULT_SUCCESS) scheduler.schedule(job(expedited = false))
        }
    }
}
