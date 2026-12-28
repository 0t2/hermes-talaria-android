package me.zerot2.talaria.notify

import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import me.zerot2.talaria.auth.Sealer
import me.zerot2.talaria.auth.SealerUnavailable
import me.zerot2.talaria.net.HermesJson

/** What a notification was about, which is also where tapping it leads. */
@Serializable
enum class NoteKind {
    /** A reply is there to read in a chat. */
    Reply,

    /** The agent waits for the user in a chat or a group chat. */
    Request,

    /** A scheduled task filed a report in an inbox. */
    Report,

    /** Somebody spoke in a group chat. */
    Room,

    /** Words were sent to this phone, by `hermes send`, a webhook or the agent. */
    Message,
}

/**
 * One notification the app showed, as the list of recent ones keeps it.
 *
 * @param dashboard the id of the saved dashboard it is about
 * @param profile the Hermes profile its chat or inbox belongs to; empty for the one the dashboard is used as, and for a room
 * @param target the chat, the room, or for a [NoteKind.Report] the run filed in the inbox; for a
 *   [NoteKind.Message] the chat Hermes keeps it in, or a name of its own ([NO_CHAT]) when there is none
 * @param room [target] names a group chat's room
 * @param text the words the notification showed; empty when they were hidden behind the app lock
 * @param at when it was shown, in this device's time, in milliseconds
 */
@Serializable
data class Note(
    val kind: NoteKind,
    val dashboard: String,
    val profile: String = "",
    val target: String,
    val room: Boolean = false,
    val title: String = "",
    val text: String = "",
    val at: Long = 0,
    val roomSeen: Boolean = false,
) {
    /** What the note is about: a later note about the same thing takes the earlier one's place, as its notification does. */
    val subject: String get() = noteSubject(dashboard, kind == NoteKind.Report, room, target, profile)

    // The words of a reply are not for a log.
    override fun toString(): String = "Note(kind=$kind, at=$at)"
}

/** Starts the [Note.target] of a message that Hermes keeps in no chat: there is nothing to open. */
const val NO_CHAT = "message:"

/** The [Note.subject] of a chat, a room or a report on [dashboard]. */
fun noteSubject(dashboard: String, report: Boolean, room: Boolean, target: String, profile: String? = null): String =
    listOf(if (room || profile.isNullOrEmpty() || profile == "default") dashboard else "$dashboard/owner/$profile", if (report) "report" else if (room) "room" else "chat", target).joinToString("/")

/** How many notes are kept, and for how long. */
const val MAX_NOTES = 200
const val NOTE_DAYS = 30L
private const val DAY_MILLIS = 24L * 60 * 60 * 1000

/**
 * [notes] with [note] added, newest first: an earlier note about the same thing is replaced,
 * notes older than [NOTE_DAYS] are dropped, and no more than [MAX_NOTES] are kept.
 */
fun logged(notes: List<Note>, note: Note, now: Long): List<Note> =
    trimmed(listOf(note) + notes.filter { it.subject != note.subject }, now)

/** [notes] newest first, without those too old to keep or beyond [MAX_NOTES]. */
fun trimmed(notes: List<Note>, now: Long): List<Note> =
    notes.filter { now - it.at < NOTE_DAYS * DAY_MILLIS }.sortedByDescending { it.at }.take(MAX_NOTES)

/** [notes] without the words they showed: the user asked for notifications to hide them. */
fun withoutWords(notes: List<Note>): List<Note> = notes.map { if (it.text.isEmpty()) it else it.copy(text = "") }

@Serializable
private data class NoteFile(val notes: List<Note> = emptyList())

/**
 * Keeps the notes in app-private storage that is excluded from backups, sealed as the saved
 * dashboards are: they hold words of replies and reports. Both calls do blocking I/O.
 */
class NotificationLogStore(private val file: File, private val sealer: Sealer) {
    /** @return what is kept; null when the Keystore did not answer, and the file is left for a later read */
    fun read(): List<Note>? {
        if (!file.exists()) return emptyList()
        return try {
            HermesJson.decodeFromString<NoteFile>(sealer.open(file.readBytes()).decodeToString()).notes
        } catch (_: SealerUnavailable) {
            null
        } catch (e: Exception) {
            // A lost key (device restore, cleared credentials) or a damaged file: start with nothing.
            if (e is GeneralSecurityException || e is IOException || e is SerializationException ||
                e is IllegalArgumentException || e is IndexOutOfBoundsException
            ) {
                file.delete()
                emptyList()
            } else {
                throw e
            }
        }
    }

    /** @return false when storage or the Keystore failed: what is kept in memory still shows until the app is closed */
    fun write(notes: List<Note>): Boolean = try {
        val sealed = sealer.seal(HermesJson.encodeToString(NoteFile.serializer(), NoteFile(notes)).encodeToByteArray())
        // Write beside the file and rename, so a crash never leaves half a file.
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeBytes(sealed)
        temp.renameTo(file)
    } catch (_: IOException) {
        false
    } catch (_: GeneralSecurityException) {
        false
    } catch (_: SealerUnavailable) {
        false
    }
}

/**
 * The notifications this phone showed lately, for the screen that lists them. It is a record of
 * this device only: what is unread is asked of the server each time, not read from here.
 */
class NotificationLog(
    private val store: NotificationLogStore,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val kept = MutableStateFlow<List<Note>>(emptyList())

    /** Newest first. Empty until read. */
    val notes: StateFlow<List<Note>> get() = kept

    private val writes = Mutex()

    /** False while the file could not be read: nothing is written over it until it can. */
    private var loaded = false

    /**
     * What was asked to go while the file could not be read, in the order asked: done to what
     * the file holds once it is read, so that nothing forgotten, cleared or hidden comes back
     * with it. Guarded by [writes].
     */
    private val asked = ArrayList<(List<Note>) -> List<Note>>()

    /** Reads what was kept. Call once. */
    fun start() = change { it }

    /** Remembers [note]; its time is set here. */
    fun record(note: Note) {
        // Stamped now, not when the write gets its turn.
        val at = now()
        change { logged(it, note.copy(at = at), at) }
    }

    /** Group activity is local. Keep it in Recent after the room is visible. */
    fun sawRoom(dashboard: String, room: String) {
        change { all -> all.map { if (it.room && it.dashboard == dashboard && it.target == room) it.copy(roomSeen = true) else it } }
    }

    /** Dashboard [dashboard] was signed out of, or removed: nothing of it stays. */
    fun forget(dashboard: String) = change(takesAway = true) { all -> all.filter { it.dashboard != dashboard } }

    /** The user asked for notifications to hide their words: the ones kept lose theirs. */
    fun hideWords() = change(takesAway = true, ::withoutWords)

    /** Forgets the notes about [subjects] ([Note.subject]): the user cleared them from the list. */
    fun remove(subjects: Set<String>) = change(takesAway = true) { all -> all.filter { it.subject !in subjects } }

    /** @param takesAway [change] removes notes or words: it must also hold for what an unread file turns out to keep */
    private fun change(takesAway: Boolean = false, change: (List<Note>) -> List<Note>) = scope.launch {
        writes.withLock {
            val before = kept.value
            if (!loaded) {
                val read = withContext(io) { store.read() }
                if (read != null) {
                    val old = asked.fold(read) { notes, late -> late(notes) }
                    asked.clear()
                    // What this run noted before the file could be read is kept with it.
                    kept.value = trimmed(kept.value + old.filter { held -> kept.value.none { it.subject == held.subject } }, now())
                    loaded = true
                } else if (takesAway) {
                    asked += change
                }
            }
            val next = trimmed(change(kept.value), now())
            kept.value = next
            if (loaded && next != before) withContext(io) { store.write(next) }
        }
    }
}
