package me.zerot2.talaria.notify

import android.content.Context
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.zerot2.talaria.TalariaApplication

/** One step a notification took on this phone, or a reason it went no further. */
data class TraceLine(val at: Long, val what: String)

private const val MAX_LINES = 400
private const val KEPT_MILLIS = 7L * 24 * 60 * 60 * 1000

/** [lines] oldest first, without those older than a week or beyond the newest [MAX_LINES]. */
internal fun trimmedTrace(lines: List<TraceLine>, now: Long): List<TraceLine> =
    lines.filter { now - it.at < KEPT_MILLIS }.takeLast(MAX_LINES)

internal fun TraceLine.stored(): String = "$at $what"

/** Null for a line cut short, as by a full disk. */
internal fun storedTrace(line: String): TraceLine? {
    val at = line.substringBefore(' ').toLongOrNull() ?: return null
    return TraceLine(at, line.substringAfter(' ', "")).takeIf { it.what.isNotEmpty() }
}

/** As the screen shows it and as it is copied: this device's time, then the step. */
fun TraceLine.shown(zone: ZoneId = ZoneId.systemDefault()): String = "${TIME.format(Instant.ofEpochMilli(at).atZone(zone))}  $what"

private val TIME = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss", java.util.Locale.ROOT)

/**
 * What became of each notification on this phone, for finding out why one did not come: a push
 * that arrived, whether it could be opened, whether it was shown or why not, how the pairings and
 * the periodic checks went.
 *
 * It names steps and Hermes profiles. No title, word, address, chat or key goes in: callers pass
 * fixed words. The steps are in English in every language, as they are for a bug report.
 * Kept on this phone only, in storage excluded from backups.
 */
class NotifyTrace(
    private val file: File,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val kept = MutableStateFlow<List<TraceLine>>(emptyList())

    /** Oldest first. Empty until something is written or [load] is called. */
    val lines: StateFlow<List<TraceLine>> get() = kept

    private val gate = Mutex()
    private var loaded = false

    fun add(what: String) {
        // Stamped now, not when the write gets its turn.
        val line = TraceLine(now(), what.replace('\n', ' '))
        change { it + line }
    }

    fun load() = change { it }

    fun clear() = change { emptyList() }

    private fun change(change: (List<TraceLine>) -> List<TraceLine>) = scope.launch {
        gate.withLock {
            if (!loaded) {
                kept.value = withContext(io) {
                    try {
                        if (file.exists()) file.readLines().mapNotNull(::storedTrace) else emptyList()
                    } catch (_: IOException) {
                        emptyList()
                    }
                }
                loaded = true
            }
            val next = trimmedTrace(change(kept.value), now())
            if (next == kept.value) return@withLock
            kept.value = next
            withContext(io) {
                try {
                    // Write beside the file and rename, so a crash never leaves half a file.
                    val temp = File(file.parentFile, file.name + ".tmp")
                    temp.writeText(next.joinToString("\n") { it.stored() })
                    temp.renameTo(file)
                } catch (_: IOException) {
                    // Still in memory until the app is closed.
                }
            }
        }
    }
}

/** Adds [what] to the app's [NotifyTrace]. */
internal fun trace(context: Context, what: String) {
    (context.applicationContext as? TalariaApplication)?.container?.notifyTrace?.add(what)
}
