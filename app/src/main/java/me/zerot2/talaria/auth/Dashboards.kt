package me.zerot2.talaria.auth

import java.io.IOException
import java.security.GeneralSecurityException
import java.util.UUID
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.zerot2.talaria.net.ServerAddress
import me.zerot2.talaria.net.withExtraHeaders
import okhttp3.OkHttpClient

sealed interface DashboardsState {
    /** The saved dashboards have not been read yet. */
    data object Loading : DashboardsState

    /**
     * @param records what is saved about each dashboard, by id: its name, address and user. Never shown: its tokens and header values.
     * @param activeId the dashboard on screen; null when there is none, or the user is to pick one
     */
    data class Ready(val list: List<Dashboard>, val records: Map<String, Saved>, val activeId: String?) : DashboardsState {
        val active: Dashboard? get() = list.firstOrNull { it.id == activeId }
    }
}

/**
 * The dashboards saved on this phone, and which of them the app shows.
 *
 * It owns the one file they are kept in: every write goes through here. A [Dashboard]'s session
 * saves its tokens through a store that names its record; when the record is gone the write is
 * dropped, so a token renewed a moment too late cannot bring a removed dashboard back.
 *
 * @param make builds the objects for one record; the store it is given is that record's own
 * @param onLeaving a dashboard is about to be signed out of or removed, and can still be talked to: the last word to its server
 * @param onGone a dashboard was signed out or removed: stop whatever still follows it
 */
class Dashboards(
    private val store: DashboardStore,
    private val baseHttp: OkHttpClient,
    private val make: (record: Saved, store: SavedStore) -> Dashboard,
    private val onGone: suspend (id: String) -> Unit = {},
    private val onLeaving: suspend (Dashboard) -> Unit = {},
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    private val _state = MutableStateFlow<DashboardsState>(DashboardsState.Loading)
    val state: StateFlow<DashboardsState> = _state.asStateFlow()

    /** One change to the list at a time. */
    private val mutex = Mutex()

    /** Guards [file], what is kept in memory: sessions write from their own threads. */
    private val lock = Any()
    private var file = SavedDashboards()

    /** [file] has changed since it was last written to storage. Guarded by [lock]. */
    private var dirty = false

    /** Guards the file on storage: one write at a time, and never with [lock] held. See [save]. */
    private val disk = Any()
    private var built = emptyList<Dashboard>()
    private val recordStores = mutableMapOf<String, RecordStore>()

    /**
     * The saved file is there and could not be read at start. Until it has been, nothing is
     * written: what this run holds would replace every dashboard saved before it.
     */
    @Volatile
    private var unread = false

    /** The dashboard on screen, if the list was read and one is chosen. */
    val active: Dashboard? get() = (state.value as? DashboardsState.Ready)?.active

    fun byId(id: String): Dashboard? = (state.value as? DashboardsState.Ready)?.list?.firstOrNull { it.id == id }

    /** What is saved about dashboard [id]; null when there is no such dashboard. */
    fun record(id: String): Saved? = synchronized(lock) { file.dashboards.firstOrNull { it.id == id } }

    /** More than one dashboard is saved: what the app shows outside itself says which one it is about. */
    val several: Boolean get() = synchronized(lock) { file.dashboards.size > 1 }

    /**
     * Reads the saved dashboards. Call once at start.
     *
     * @param askWhich show none until the user picks one, when there are several
     */
    suspend fun restore(askWhich: Boolean = false) = mutex.withLock {
        val loaded = try {
            withContext(io) { store.read() }
        } catch (_: SealerUnavailable) {
            // Shown signed out this time; the file is untouched, so the next start can read it.
            // So can this run, before it changes anything: see [readLate].
            unread = true
            SavedDashboards()
        }
        val known = loaded.dashboards.filter { it.id.isNotEmpty() }
        val chosen = when {
            askWhich && known.size > 1 -> null
            else -> loaded.activeId?.takeIf { id -> known.any { it.id == id } } ?: known.firstOrNull()?.id
        }
        synchronized(lock) { file = loaded.copy(dashboards = known, activeId = chosen) }
        built = known.map { build(it) }
        publish()
    }

    /**
     * Reads the saved dashboards after all, when the start could not: called before every change,
     * so that none replaces a file nobody has seen. What is read joins what this run holds; a
     * dashboard signed in to meanwhile keeps its new login. While the file still cannot be read,
     * changes stay in memory and the file stays as it is. Call with [mutex] held.
     */
    private suspend fun readLate() {
        if (!unread) return
        val loaded = try {
            withContext(io) { store.read() }
        } catch (_: SealerUnavailable) {
            return
        }
        val saved = synchronized(lock) {
            val held = file
            val saved = loaded.dashboards.filter { old ->
                old.id.isNotEmpty() && held.dashboards.none { it.id == old.id || (it.address == old.address && it.username == old.username) }
            }
            val all = held.copy(
                dashboards = saved + held.dashboards,
                activeId = held.activeId ?: loaded.activeId?.takeIf { id -> saved.any { it.id == id } } ?: saved.firstOrNull()?.id,
            )
            unread = false
            // With nothing of this run's to add, the file is left as it was read.
            if (held.dashboards.isEmpty()) file = all else write(all)
            saved
        }
        built = saved.map { build(it) } + built
        publish()
        saveElsewhere()
    }

    /**
     * Signs in with a username and password, and shows that dashboard. A dashboard and user
     * already saved keep their row; anything else gets a new one.
     *
     * @param into the saved dashboard being signed in to again, or null for a new one
     * @param headers the extra headers to send, or null to keep what [into] has
     * @throws HermesException
     */
    suspend fun signIn(address: ServerAddress, username: String, password: String, headers: List<ExtraHeader>? = null, into: String? = null): Dashboard =
        signInWith(address, headers, into) { it.signIn(address, username, password) }

    /**
     * Signs in through the dashboard's identity provider, in a browser.
     *
     * @param show shows the sign-in page at the given address to the user
     * @throws HermesException
     * @throws BrowserSignInRefused
     * @throws BrowserSignInTimedOut
     */
    suspend fun signInWithBrowser(address: ServerAddress, headers: List<ExtraHeader>? = null, into: String? = null, show: (String) -> Unit): Dashboard =
        signInWith(address, headers, into) { it.signInWithBrowser(address, show) }

    private suspend fun signInWith(address: ServerAddress, headers: List<ExtraHeader>?, into: String?, run: suspend (Session) -> Unit): Dashboard {
        // First, so that a dashboard saved before is signed in to again, not added a second time.
        mutex.withLock { readLate() }
        // Browser callbacks can arrive after another window has signed out, changed headers, or removed the account.
        val (known, loginVersions) = synchronized(lock) {
            val row = into?.let { record(it) ?: throw HermesException.SessionExpired() }
            row to file.dashboards.associate { (it.address to it.username) to recordStores[it.id]?.loginVersion }
        }
        if (known != null && known.address.isNotBlank() && ServerAddress.parseOrNull(known.address) != address) {
            throw HermesException.WantsAddress(known.address)
        }
        val start = (known ?: Saved(id = newId())).let { it.copy(tokens = null, headers = headers ?: it.headers) }
        // A session of its own, saving nowhere: nothing is kept until the sign-in has succeeded.
        val draft = object : SavedStore {
            @Volatile
            var saved = start

            override fun read() = saved

            override fun write(saved: Saved) {
                this.saved = saved
            }
        }
        val api = AuthApi(baseHttp.withExtraHeaders(address, start.headers))
        // The headers were typed for the address typed. Another address the dashboard points to gets none of them unasked.
        val session = Session(api, draft, SignInFlow(api, followPublicAddress = start.headers.isEmpty()), io)
        session.restore()
        run(session)
        val got = draft.saved
        val signedIn = mutex.withLock {
            val rowId = synchronized(lock) {
                val account = got.address to got.username
                val row = file.dashboards.firstOrNull { it.address == got.address && it.username == got.username }
                if (known != null && loginVersions[known.address to known.username] !== recordStores[known.id]?.loginVersion) return@withLock null
                if (loginVersions[account] !== row?.let { recordStores[it.id]?.loginVersion }) return@withLock null
                row?.id
            }
            rowId?.let { byId(it)?.session?.retire() }
            val record = synchronized(lock) {
                val row = file.dashboards.firstOrNull { it.id == rowId }
                val record = got.copy(
                    // Changing users at a saved sign-in form must not reassign that user's notification and cache identity.
                    id = row?.id ?: if (known != null) newId() else got.id,
                    name = row?.name?.ifBlank { null } ?: hostOf(got.address),
                    profile = row?.profile.orEmpty(),
                    notify = row?.notify ?: true,
                )
                val others = file.dashboards.filter { it.id != record.id }
                write(file.copy(activeId = record.id, dashboards = if (row == null) others + record else file.dashboards.map { if (it.id == record.id) record else it }))
                record
            }
            val dashboard = build(record)
            built = built.filter { it.id != record.id } + dashboard
            publish()
            saveElsewhere()
            dashboard
        }
        if (signedIn != null) return signedIn
        session.signOut() // Discard the new login that could not be installed.
        throw HermesException.SessionExpired()
    }

    /** Shows dashboard [id]. Null shows none: the user is to pick. */
    suspend fun activate(id: String?) = mutex.withLock {
        readLate()
        synchronized(lock) {
            if (id != null && file.dashboards.none { it.id == id }) return@withLock
            if (file.activeId != id) write(file.copy(activeId = id))
        }
        publish()
        saveElsewhere()
    }

    suspend fun rename(id: String, name: String) = change(id) { it.copy(name = name.trim().take(MAX_NAME).ifEmpty { hostOf(it.address) }) }

    suspend fun setNotify(id: String, notify: Boolean) = change(id) { it.copy(notify = notify) }

    /** Replaces the extra headers sent to dashboard [id]. Its connections are made anew, with them. */
    suspend fun setHeaders(id: String, headers: List<ExtraHeader>) = mutex.withLock {
        readLate()
        byId(id)?.session?.retire() ?: return@withLock
        val record = synchronized(lock) {
            val known = file.dashboards.firstOrNull { it.id == id } ?: return@withLock
            known.copy(headers = headers).also { next -> write(file.copy(dashboards = file.dashboards.map { if (it.id == id) next else it })) }
        }
        built = built.map { if (it.id == id) build(record) else it }
        publish()
        saveElsewhere()
    }

    /**
     * Signs out of dashboard [id]: its tokens and what was read from it go, its row stays, with
     * its name, address, user and extra headers, so that signing in again takes only the password.
     *
     * @return false when the server could not be told, and the login stays valid there until it runs out
     */
    suspend fun signOut(id: String): Boolean = mutex.withLock {
        readLate()
        val revoked = signOutLocked(id)
        publish()
        revoked
    }

    private suspend fun signOutLocked(id: String): Boolean {
        val dashboard = byId(id) ?: return true
        synchronized(lock) { recordStores[id]?.loginVersion = Any() }
        onLeaving(dashboard)
        val revoked = dashboard.session.signOut()
        onGone(id)
        dashboard.forget()
        return revoked
    }

    /** Signs out of dashboard [id] and forgets it altogether. */
    suspend fun remove(id: String): Boolean = mutex.withLock {
        readLate()
        val revoked = signOutLocked(id)
        synchronized(lock) {
            recordStores.remove(id)
            val left = file.dashboards.filter { it.id != id }
            write(file.copy(dashboards = left, activeId = if (file.activeId == id) left.firstOrNull()?.id else file.activeId))
        }
        built = built.filter { it.id != id }
        publish()
        saveElsewhere()
        revoked
    }

    private suspend fun change(id: String, change: (Saved) -> Saved) = mutex.withLock {
        readLate()
        synchronized(lock) {
            if (file.dashboards.none { it.id == id }) return@withLock
            write(file.copy(dashboards = file.dashboards.map { if (it.id == id) change(it) else it }))
        }
        publish()
        saveElsewhere()
    }

    private suspend fun build(record: Saved): Dashboard {
        val own = RecordStore(record.id)
        synchronized(lock) { recordStores[record.id] = own }
        // Once the previous client has retired, finish the swap even if its screen closes.
        return make(record, own).also { withContext(NonCancellable) { it.session.restore() } }
    }

    private fun publish() {
        val now = synchronized(lock) { file }
        _state.value = DashboardsState.Ready(built, now.dashboards.associateBy { it.id }, now.activeId)
    }

    /**
     * Replaces what is kept in memory, and marks it to be written. Call with [lock] held, and
     * [save] or [saveElsewhere] once it is released.
     */
    private fun write(next: SavedDashboards) {
        file = next
        // The file holds dashboards this run has not seen: it keeps them. See [readLate].
        if (!unread) dirty = true
    }

    /**
     * Writes what is kept to storage, if it has changed since it was last written. Sealing and
     * writing take their time, so this blocks, and is never called with [lock] held: whoever only
     * reads what is kept, the main thread among them, does not wait for it. Whoever comes later
     * writes the later state, so the file never goes back to an earlier one.
     */
    private fun save() {
        synchronized(disk) {
            val next = synchronized(lock) {
                if (!dirty) return
                dirty = false
                file
            }
            try {
                store.write(next)
            } catch (_: IOException) {
                // Storage failed: the dashboards still work until the app is closed.
            } catch (_: GeneralSecurityException) {
            } catch (_: SealerUnavailable) {
            }
        }
    }

    /** [save], off the thread a change was made on, which may be the main one. Done even when the caller has gone meanwhile. */
    private suspend fun saveElsewhere() = withContext(NonCancellable + io) { save() }

    /** One record's view of the file, for that dashboard's session. */
    private inner class RecordStore(private val id: String) : SavedStore {
        // Compared by identity. Only replacing this client or signing out invalidates its version.
        var loginVersion = Any()

        override fun read(): Saved = synchronized(lock) {
            if (recordStores[id] === this) record(id) ?: Saved(id = id) else Saved(id = id)
        }

        override fun write(saved: Saved) {
            synchronized(lock) {
                // A replaced client's delayed write cannot change the current login.
                if (recordStores[id] !== this) return
                val known = file.dashboards.firstOrNull { it.id == id } ?: return
                // The session knows its tokens and its profile; the name, the headers and the rest are the list's.
                val next = known.copy(address = saved.address, username = saved.username, displayName = saved.displayName,
                    tokens = saved.tokens, profile = saved.profile, environmentEditor = saved.environmentEditor)
                if (next != known) this@Dashboards.write(file.copy(dashboards = file.dashboards.map { if (it.id == id) next else it }))
            }
            // The session calls from its own storage thread, and has the tokens on storage when this returns.
            save()
        }
    }

    private companion object {
        const val MAX_NAME = 40
    }
}
