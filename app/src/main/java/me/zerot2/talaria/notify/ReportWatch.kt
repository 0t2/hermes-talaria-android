package me.zerot2.talaria.notify

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import me.zerot2.talaria.AppContainer
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.auth.DashboardsState
import me.zerot2.talaria.auth.SessionState
import me.zerot2.talaria.management.Management

/**
 * Scheduled reports while the app is on screen. The gateway says `cron.changed` whenever its
 * scheduled tasks change, a finished run among much else, so for as long as an activity is
 * started one connection to the dashboard in use listens for it, and each time looks at the
 * inbox ([ScheduledReports.check]). Nothing is kept open once the app is left: from then on it
 * is the periodic check's turn.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class ReportWatch(private val context: Context, private val container: AppContainer) {
    private val onScreen = MutableStateFlow(false)

    /** An activity of the app is started, or none is any more. */
    fun onScreen(now: Boolean) {
        onScreen.value = now
    }

    fun start() = container.appScope.launch {
        // The dashboard in use, while somebody is signed in to it; again when the profile in use changes.
        val watched = container.dashboards.state.flatMapLatest { all ->
            val shown = (all as? DashboardsState.Ready)?.active ?: return@flatMapLatest flowOf(null)
            shown.session.state.map { state -> (state as? SessionState.SignedIn)?.let { shown to it.profile } }
        }
        combine(onScreen, watched) { visible, dashboard -> dashboard.takeIf { visible } }.distinctUntilChanged().collectLatest { target ->
            val on = target?.first ?: return@collectLatest
            // A screen that only turns stops and starts within a moment: that is not the app being left and opened.
            delay(SETTLE_MILLIS)
            val changes = Management(on.dashboard, on.session, on.socketHttp, null).changes(setOf("cron.changed")).retryWhen { cause, attempt ->
                if (cause is CancellationException) throw cause
                delay(minOf(attempt + 1, MAX_BACKOFF_STEPS) * RETRY_MILLIS)
                true
            }
            // Once on coming to the screen, for what finished while the app was away; then at every change.
            merge(flowOf(Unit), changes).collectLatest {
                // jobs.json is written several times around one run; the report is filed along the way.
                delay(DEBOUNCE_MILLIS)
                var looks = 0
                var seen = look(on)
                // A run just filed can still read as running, and one that ended may be filed a moment after the change is told.
                while (seen.pending && looks++ < MAX_FOLLOW_UPS) {
                    delay(FOLLOW_UP_MILLIS)
                    seen = look(on)
                }
                // A change of the tasks is also a change of when the next one runs: kept for once the app is left.
                ReportAlarms.learn(context, on, seen)
            }
        }
    }

    /** @return what was found; its `pending` says another look soon is worth it: a run in the inbox is still running */
    private suspend fun look(on: Dashboard): ScheduledReports.Outcome =
        ScheduledReports.check(context, on, notify = container.dashboards.record(on.id)?.notify != false)

    private companion object {
        const val SETTLE_MILLIS = 1_000L
        const val DEBOUNCE_MILLIS = 2_500L
        const val FOLLOW_UP_MILLIS = 10_000L
        const val MAX_FOLLOW_UPS = 6
        const val RETRY_MILLIS = 5_000L
        const val MAX_BACKOFF_STEPS = 12L
    }
}
