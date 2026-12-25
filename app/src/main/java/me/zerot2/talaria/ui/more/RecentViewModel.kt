package me.zerot2.talaria.ui.more

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import java.time.LocalDate
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.ops.ChatRef
import me.zerot2.talaria.ops.Matter
import me.zerot2.talaria.ops.MatterState
import me.zerot2.talaria.ops.RecentApi
import me.zerot2.talaria.ops.RecentReader
import me.zerot2.talaria.ops.RecentSnapshot
import me.zerot2.talaria.ops.Seen
import me.zerot2.talaria.ops.findChat
import me.zerot2.talaria.ops.look
import me.zerot2.talaria.ui.components.LoadingViewModel

private const val EVERY = 30_000L

/**
 * The Recent page: the matters of every board, and the one that is open.
 *
 * @param stored what the reader saw last time, as [keep] got it
 * @param told gets every look, null when the Kanban plugin is off
 * @param holds whether a profile has a stored chat; may throw [HermesException]
 */
internal class RecentViewModel(
    api: RecentApi,
    work: CoroutineDispatcher = Dispatchers.Default,
    stored: String? = null,
    private val keep: (String) -> Unit = {},
    private val told: suspend (RecentSnapshot?) -> Unit = {},
    private val holds: suspend (profile: String, id: String) -> Boolean,
) : LoadingViewModel() {
    private val reader = RecentReader(api, work)

    /** False when the dashboard has the Kanban plugin switched off. */
    var available by mutableStateOf(true)
        private set
    var snapshot by mutableStateOf<RecentSnapshot?>(null)
        private set

    /** When [snapshot] was read, epoch seconds. */
    var readAt by mutableLongStateOf(0)
        private set

    /** What this visit is compared with; null before the first look. */
    var seen by mutableStateOf(Seen.read(stored))
        private set

    /** Only what changed since the last visit. */
    var onlyNews by mutableStateOf(false)

    /** Only the matters in this state; null for all. */
    var filter by mutableStateOf<MatterState?>(null)

    /** The days whose finished matters are listed. */
    var unfolded by mutableStateOf<Set<LocalDate>>(emptySet())
        private set

    /** The open matter, as it was last seen: one that leaves the list while it is read stays open. */
    var open by mutableStateOf<Matter?>(null)
        private set

    /** The open matter's whole course is being read. */
    var reading by mutableStateOf(false)
        private set
    var courseError by mutableStateOf<HermesException?>(null)
        private set

    /** The chat of the open matter, once it is known. */
    val chat: ChatRef? get() = open?.chat ?: found
    private var found by mutableStateOf<ChatRef?>(null)

    private var look: Job? = null
    private var course: Job? = null
    private var search: Job? = null

    /** Looks at once and then every half minute, for as long as the caller runs. */
    suspend fun poll() {
        while (true) {
            refresh().join()
            delay(EVERY)
        }
    }

    /** Joins a look that is already under way. */
    fun refresh(): Job = look?.takeIf { it.isActive } ?: viewModelScope.launch {
        error = try {
            val next = reader.read()
            available = next != null
            readAt = System.currentTimeMillis() / 1000
            if (next != null) seen = look(seen, next, readAt)?.also { keep(it.write()) }
            show(next)
            told(next)
            wanted?.let { (key, inUse) -> openWanted(key, inUse) }
            wanted = null
            // The open card has changed since its course was read.
            if (open?.full == false && courseError == null && next?.matters.orEmpty().any { it.key == open?.key }) readCourse()
            null
        } catch (e: HermesException) {
            e
        }
        loaded = true
    }.also { look = it }

    private fun show(next: RecentSnapshot?) {
        snapshot = next
        open = open?.let { was -> next?.matters?.firstOrNull { it.key == was.key } ?: was }
    }

    fun toggleDay(day: LocalDate) {
        unfolded = if (day in unfolded) unfolded - day else unfolded + day
    }

    /** @param inUse the profile in use, one of those that may hold the matter's chat */
    fun open(matter: Matter, inUse: String) {
        if (open?.key == matter.key) return
        close()
        open = matter
        if (!matter.full) readCourse()
        val session = matter.session
        if (matter.chat == null && session != null) search = viewModelScope.launch { found = findChat(session, inUse, holds) }
    }

    /** Opens the matter with [key] now, or after the look that is under way; one that is gone leaves the list. */
    fun openByKey(key: String, inUse: String) {
        close()
        filter = null
        onlyNews = false
        if (!openWanted(key, inUse)) wanted = key to inUse
    }

    private var wanted: Pair<String, String>? = null

    private fun openWanted(key: String, inUse: String): Boolean {
        open(snapshot?.matters?.firstOrNull { it.key == key } ?: return false, inUse)
        return true
    }

    fun close() {
        wanted = null
        course?.cancel()
        search?.cancel()
        open = null
        found = null
        reading = false
        courseError = null
    }

    /** Reads the open matter's whole course, which then arrives with [open]. */
    fun readCourse() {
        val key = open?.key ?: return
        course?.cancel()
        reading = true
        courseError = null
        course = viewModelScope.launch {
            try {
                show(reader.open(key))
            } catch (e: HermesException) {
                courseError = e
            }
            reading = false
        }
    }
}
