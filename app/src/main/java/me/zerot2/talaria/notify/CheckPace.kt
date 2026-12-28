package me.zerot2.talaria.notify

import me.zerot2.talaria.auth.DashboardsState
import me.zerot2.talaria.push.PushFile
import me.zerot2.talaria.push.covers

/** How often the app looks for news by itself while it is closed ([ActivityCheckJob]). */
enum class CheckPace(val periodMillis: Long?) {
    /** About every quarter of an hour, and shortly after each scheduled run ([ReportAlarms]). */
    Regular(15 * 60 * 1000L),

    /**
     * Once a day: real-time notifications bring the news. The look finds out when they have
     * stopped working, which nothing else would while the app stays closed, and what they missed.
     */
    Daily(24 * 60 * 60 * 1000L),

    /** Never: the user switched the checks off. */
    Off(null),
}

/**
 * The user's own choice comes first; without one, the checks run only where real-time
 * notifications do not bring the news.
 *
 * @param chosen what the user set the switch to; null when they left it to the app
 */
internal fun checkPace(chosen: Boolean?, pushCovers: Boolean): CheckPace = when (chosen) {
    true -> CheckPace.Regular
    false -> CheckPace.Off
    null -> if (pushCovers) CheckPace.Daily else CheckPace.Regular
}

/** What is kept when the user sets the switch to [enabled]: setting it as the app would leaves it to the app again. */
internal fun chosenChecks(enabled: Boolean, pushCovers: Boolean): Boolean? = enabled.takeIf { it == pushCovers }

/**
 * Whether real-time notifications bring the news of every dashboard the checks would look at: the
 * ones signed in and not muted. One that is not covered needs the checks, and they are one job for all.
 */
internal fun pushCovers(dashboards: DashboardsState.Ready, push: PushFile): Boolean {
    val watched = dashboards.records.values.filter { it.tokens != null && it.notify }
    return watched.isNotEmpty() && watched.all { push.dashboards[it.id]?.covers() == true }
}
