package me.zerot2.talaria.integration.widget

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlinx.serialization.Serializable
import me.zerot2.talaria.ops.MatterState
import me.zerot2.talaria.ops.RecentSnapshot
import me.zerot2.talaria.ops.dateOf
import me.zerot2.talaria.ops.isStale

/** One matter that is not finished. [code] is the number of its first issue, or empty. */
@Serializable
internal data class RecentRow(val key: String, val title: String, val code: String, val state: MatterState)

/**
 * What the phone keeps of the Recent page for the home screen.
 *
 * @param at when it was read, epoch seconds; when Multica was, if that is long before
 * @param finished when each finished matter was finished, epoch seconds: how many of them are of today is told when drawn
 * @param partial something could not be read, so the numbers may be too low
 */
@Serializable
internal data class RecentGlance(
    val at: Long, val stuck: Int, val doing: Int, val finished: List<Long>, val rows: List<RecentRow>, val partial: Boolean = false,
) {
    /** The same to look at as [other], which may have been read at another time. */
    fun sameAs(other: RecentGlance): Boolean = copy(at = 0) == other.copy(at = 0)
}

/** What is stuck comes first; the page's own order, newest first, is kept within a state. */
internal fun recentGlance(snapshot: RecentSnapshot, now: Long): RecentGlance {
    val of = snapshot.matters.groupBy { it.state }
    val stuck = of[MatterState.Stuck].orEmpty()
    val doing = of[MatterState.Doing].orEmpty()
    return RecentGlance(
        at = snapshot.issuesAt?.takeIf { isStale(it, now) } ?: now,
        stuck = stuck.size,
        doing = doing.size,
        finished = of[MatterState.Done].orEmpty().map { it.at },
        rows = (stuck + doing).take(MAX_WIDGET_ROWS).map { matter ->
            RecentRow(matter.key, matter.title.take(120), matter.issues.firstOrNull()?.code.orEmpty(), matter.state)
        },
        partial = snapshot.partial,
    )
}

/** What the "Recent work" widget shows. */
internal sealed interface RecentContent {
    /** Nobody is signed in, or nothing was read yet. */
    data object OpenApp : RecentContent

    /** @param time when it was read: a clock time today and a date before */
    data class Work(val stuck: Int, val doing: Int, val doneToday: Int, val rows: List<RecentRow>, val time: String, val partial: Boolean) : RecentContent
}

/** @param showTitles false leaves only the numbers: titles are switched off outside the app, or the widget sits on a lock screen */
internal fun recentContent(kept: RecentGlance?, showTitles: Boolean, now: Long, zone: ZoneId, locale: Locale): RecentContent {
    if (kept == null) return RecentContent.OpenApp
    val today = dateOf(now, zone)
    val read = Instant.ofEpochSecond(kept.at).atZone(zone)
    val format = if (read.toLocalDate() == today) DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT) else DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
    return RecentContent.Work(
        kept.stuck, kept.doing, kept.finished.count { dateOf(it, zone) == today },
        if (showTitles) kept.rows else emptyList(), format.withLocale(locale).format(read), kept.partial,
    )
}
