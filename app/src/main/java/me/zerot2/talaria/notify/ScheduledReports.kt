package me.zerot2.talaria.notify

import android.content.Context
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.bots.Bot
import me.zerot2.talaria.bots.parseRoster
import me.zerot2.talaria.cache.DiskCache
import me.zerot2.talaria.chat.AssistantItem
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.chat.ChatStoreUnavailable
import me.zerot2.talaria.chat.SessionRow
import me.zerot2.talaria.chat.buildTranscript
import me.zerot2.talaria.gateway.GatewaySocket
import me.zerot2.talaria.gateway.RpcException
import me.zerot2.talaria.management.InboxEntry
import me.zerot2.talaria.management.InboxPage
import me.zerot2.talaria.management.ScheduledInbox
import me.zerot2.talaria.push.isProfileInUse

/**
 * The reports of one profile's inbox this device already knows to be finished, by the id of the
 * run's session, with when each was delivered (Unix seconds). Whether a report is unread is the
 * server's to say, for every client alike; this only keeps one from being announced twice here.
 */
@Serializable
data class ReportMarks(val known: Map<String, Double> = emptyMap())

/**
 * Picks the reports of [items] to tell the user about: unread on the server, finished, and not
 * announced by this device before.
 *
 * A report still running is left unrecorded, so that it is announced once it shows finished. One
 * first seen already read is recorded too: marking it unread later, on any client, is the user's
 * own doing and no news. So is a run that had nothing to say ([isSilence]): Hermes 0.23.6 does not
 * file one, and one filed all the same is no news.
 *
 * @param marks what this device knows of the inbox; null when it has never looked, and then
 * nothing is announced: what was there before watching began is not news
 * @param pushed the runs Hermes pushed to this device, which were announced as they arrived
 * @return the reports to announce, and the marks to keep
 */
internal fun newReports(marks: ReportMarks?, items: List<InboxEntry>, pushed: Set<String> = emptySet()): Pair<List<InboxEntry>, ReportMarks> {
    val finished = items.filter { it.running != true }
    val news = if (marks == null) emptyList() else finished.filter {
        it.unread && it.sessionId !in marks.known && it.sessionId !in pushed && !isSilence(it.preview.orEmpty())
    }
    val known = marks?.known.orEmpty() + finished.associate { it.sessionId to (it.deliveredAt ?: 0.0) }
    if (marks != null && known == marks.known) return news to marks
    return news to ReportMarks(if (known.size <= MAX_KNOWN) known else known.entries.sortedByDescending { it.value }.take(MAX_KNOWN).associate { it.toPair() })
}

private const val MAX_KNOWN = 400

/**
 * Hermes pushed the report of run [sessionId] to this device: whether that is news here, and what
 * to keep so that the inbox, read later, does not announce it a second time.
 *
 * @param marks what this device knows of that profile's inbox from reading it
 * @param pushed the runs pushed so far, by id, with when each arrived (Unix seconds)
 * @return what to keep as [pushed] from now on, or null when the report was announced before
 */
internal fun pushedReport(marks: ReportMarks?, pushed: ReportMarks, sessionId: String, now: Double): ReportMarks? {
    if (sessionId in pushed.known || marks?.known?.containsKey(sessionId) == true) return null
    val known = pushed.known + (sessionId to now)
    return ReportMarks(if (known.size <= MAX_KNOWN) known else known.entries.sortedByDescending { it.value }.take(MAX_KNOWN).associate { it.toPair() })
}

/**
 * Whether a chat found with new activity is told to the user, given the last words of its
 * reply. A scheduled run that ended on a mark of silence is not: it is recorded as seen like
 * the rest, and never mentioned. Any other chat is, whatever it says.
 *
 * @param reply null when it could not be read
 */
internal fun isAnnounced(chat: SessionRow, reply: String?): Boolean =
    !(chat.source == "cron" && reply != null && isSilence(reply))

/** The unread reports in one profile's inbox. [profile] is null for the profile the dashboard is used as. */
data class InboxUnread(val profile: String?, val title: String, val count: Int)

/**
 * What the device keeps about a dashboard's scheduled reports: [ReportMarks] per account and
 * profile, with the cache (lost, watching starts again and nothing old is announced), and in
 * memory how many reports are unread, for the app's own screens.
 */
class ReportStore(private val cache: DiskCache) {
    private val counts = MutableStateFlow<List<InboxUnread>?>(null)

    /** Unread reports by profile as last read; null until read, and on a server without an inbox. */
    val unread: StateFlow<List<InboxUnread>?> get() = counts

    /** The scopes whose inbox is on screen now: what arrives there is seen, not announced. */
    private val shown = MutableStateFlow<Set<String>>(emptySet())

    internal suspend fun marks(scope: String): ReportMarks? = cache.read(scope, KEY, ReportMarks.serializer())

    internal suspend fun keep(scope: String, marks: ReportMarks) = cache.write(scope, KEY, ReportMarks.serializer(), marks)

    /** The runs Hermes pushed to this device, for the whole account: a push names its profile in its own way. */
    internal suspend fun pushed(account: String): ReportMarks = cache.read(account, PUSHED, ReportMarks.serializer()) ?: ReportMarks()

    internal suspend fun keepPushed(account: String, marks: ReportMarks) = cache.write(account, PUSHED, ReportMarks.serializer(), marks)

    internal fun counted(all: List<InboxUnread>?) {
        counts.value = all
    }

    /** Count the full inbox, but record only the runs actually shown on this screen. */
    internal suspend fun sawInbox(scope: String, profile: String?, title: String, page: InboxPage, open: String? = null) {
        val previous = marks(scope)
        // On first use establish a baseline for the whole inbox, just as a background check does.
        val visible = if (previous == null) page.items else page.rows(open)
        if (visible.isNotEmpty() || open == null) keep(scope, newReports(previous, visible).second)
        val count = page.unreadCount ?: page.items.count { it.unread }
        val others = counts.value.orEmpty().filter { it.profile != profile }
        counts.value = others + InboxUnread(profile, title.ifEmpty { counts.value?.firstOrNull { it.profile == profile }?.title.orEmpty() }, count)
    }

    internal fun showing(scope: String, on: Boolean) {
        shown.value = if (on) shown.value + scope else shown.value - scope
    }

    internal fun isShowing(scope: String): Boolean = scope in shown.value

    private val arrived = MutableSharedFlow<String>(extraBufferCapacity = 8)

    /** The scope of an inbox on screen each time a check finds a new report in it: the screen then reads it again. */
    internal val arrivals: SharedFlow<String> get() = arrived

    internal fun arrivedIn(scope: String) {
        arrived.tryEmit(scope)
    }

    private companion object {
        const val KEY = "reports"
        const val PUSHED = "pushed-reports"
    }
}

/**
 * The one step that looks for finished scheduled runs and tells the user: used by the periodic
 * background check, by the app while it is on screen, and by whatever else comes to know that a
 * run should be done.
 */
internal object ScheduledReports {
    /**
     * @param roster the bots as read on the way, for a caller that needs them too; null when not read
     * @param inbox the server has an inbox; null when that could not be told
     * @param filed the runs the inboxes hold: announced from there, and by nothing else
     * @param pending a run is in an inbox and still running: worth another look soon
     */
    class Outcome(val roster: List<Bot>?, val inbox: Boolean?, val filed: Set<String>, val pending: Boolean)

    /** Most reports announced by one check; the rest are counted as known without a notification. */
    private const val MAX_NOTIFICATIONS = 5

    /** Most profiles whose inbox one check reads. */
    private const val MAX_PROFILES = 12
    private const val PAGE = 50
    private const val CALL_MILLIS = 8_000L

    // One check per dashboard at a time: two at once would both find the same report new.
    private val gates = java.util.concurrent.ConcurrentHashMap<String, Mutex>()

    /**
     * Reads the inbox of the profile in use and of every bot shown, over one connection, and
     * announces what is new. A server without an inbox (Hermes 0.23.5) is asked for its
     * scheduled runs as before, for the profile in use.
     *
     * Never throws for a server that cannot be reached: the next check finds what this one missed.
     *
     * @param notify false on a dashboard whose notifications are off: counted and recorded, not announced
     */
    suspend fun check(context: Context, on: Dashboard, notify: Boolean = true): Outcome =
        gates.getOrPut(on.id) { Mutex() }.withLock {
            try {
                look(context, on, notify)
            } catch (_: HermesException) {
                Outcome(null, null, emptySet(), false)
            } catch (_: RpcException) {
                Outcome(null, null, emptySet(), false)
            } catch (_: ChatStoreUnavailable) {
                Outcome(null, null, emptySet(), false)
            }
            catch (_: IllegalArgumentException) {
                // An answer that is not what Hermes sends: nothing to go by, and nothing to stop the app for.
                Outcome(null, null, emptySet(), false)
            }
        }

    /**
     * Hermes pushed the report of a scheduled run to this device: announced as [check] would
     * have, on the same channel and opening the same report, and kept so that [check] does not
     * announce it again. One [check] has already found is not announced a second time either.
     *
     * @param profile the profile as the push names it; `default` is the one Hermes runs as
     * @return whether the user was told
     */
    suspend fun pushed(context: Context, on: Dashboard, profile: String, sessionId: String, title: String, text: String): Boolean =
        gates.getOrPut(on.id) { Mutex() }.withLock {
            val session = on.session
            // Named as [check] names it, so that both mean one notification and one report to open.
            val whose = if (isProfileInUse(session.profile, profile)) session.profile else profile
            val scope = session.dataScope(whose.orEmpty())
            val account = session.accountScope
            if (account.isEmpty()) return@withLock false
            val keep = pushedReport(on.reports.marks(scope), on.reports.pushed(account), sessionId, System.currentTimeMillis() / 1000.0)
                ?: return@withLock false
            // Recorded before notifying: a notification must not repeat when the next step fails.
            on.reports.keepPushed(account, keep)
            if (on.reports.isShowing(scope)) {
                // The user is looking at this inbox: the list shows it, and says so itself.
                on.reports.arrivedIn(scope)
                return@withLock false
            }
            ChatNotifications.postReport(context, on.id, whose, sessionId, title,
                ChatNotifications.plain(text) ?: context.getString(R.string.notify_task_done))
            true
        }

    /** One profile's inbox as read: [profile] null for the profile the dashboard is used as, [title] the bot's name where it has one. */
    class Inbox(val profile: String?, val title: String, val page: InboxPage)

    /** @param inboxes null on a server without an inbox */
    class Read(val roster: List<Bot>?, val inboxes: List<Inbox>?)

    /**
     * Reads, over [socket], the bots and then the inbox of [selected] (the profile in use; null
     * for the dashboard's own) and of every bot shown.
     *
     * @throws RpcException when the first inbox cannot be read for another reason than the method missing
     */
    suspend fun read(socket: GatewaySocket, selected: String?): Read {
        val roster = try {
            parseRoster(socket.call("profiles.list", timeoutMillis = CALL_MILLIS))
        } catch (_: RpcException) {
            // A server without bots still has the inbox of the profile in use.
            null
        }
        val bots = roster.orEmpty()
        val profiles = (listOf(selected to bots.firstOrNull { it.profile == selected }?.title.orEmpty()) +
            bots.filter { !it.hidden && it.profile != selected }.map { it.profile to it.title }).distinctBy { it.first ?: "default" }.take(MAX_PROFILES)
        val inboxes = mutableListOf<Inbox>()
        for ((profile, title) in profiles) {
            val page = try {
                ScheduledInbox.list(socket, profile, PAGE, CALL_MILLIS)
            } catch (e: RpcException) {
                if (e.code == METHOD_NOT_FOUND) return Read(roster, null)
                // The profile in use must answer; another one's store that does not is left out, the rest still read.
                if (inboxes.isEmpty() && profile == selected) throw e
                continue
            }
            inboxes += Inbox(profile, title, page)
        }
        return Read(roster, inboxes)
    }

    private suspend fun look(context: Context, on: Dashboard, notify: Boolean): Outcome {
        val session = on.session
        val socket = session.withTicket { server, ticket -> GatewaySocket.open(on.socketHttp, server, ticket) }
        val read = try {
            read(socket, session.profile)
        } finally {
            socket.close()
        }
        val roster = read.roster
        if (read.inboxes == null) {
            on.reports.counted(null)
            return Outcome(roster, false, emptySet(), runsWithoutInbox(context, on, notify))
        }
        val pages = read.inboxes.map { Triple(it.profile, it.title, it.page) }
        on.reports.counted(pages.map { (profile, title, page) -> InboxUnread(profile, title, page.unreadCount ?: page.items.count { it.unread }) })
        var announced = 0
        val pushed = on.reports.pushed(session.accountScope).known.keys
        for ((profile, _, page) in pages) {
            val scope = session.dataScope(profile.orEmpty())
            val (news, marks) = newReports(on.reports.marks(scope), page.items, pushed)
            // Recorded before notifying: a notification must not repeat when the next step fails.
            on.reports.keep(scope, marks)
            // Read meanwhile, here or on another client: its notification has nothing left to say.
            ChatNotifications.cancelReports(context, on.id, profile, page.items.filterNot { it.unread }.mapTo(HashSet()) { it.sessionId })
            if (news.isNotEmpty() && on.reports.isShowing(scope)) {
                // The user is looking at this inbox: the list shows it, and says so itself.
                on.reports.arrivedIn(scope)
                continue
            }
            if (!notify) continue
            for (report in news.sortedByDescending { it.deliveredAt ?: 0.0 }) {
                if (announced++ >= MAX_NOTIFICATIONS) break
                ChatNotifications.postReport(context, on.id, profile, report.sessionId, report.title,
                    ChatNotifications.plain(report.preview) ?: context.getString(R.string.notify_task_done))
            }
        }
        return Outcome(roster, true, pages.flatMapTo(HashSet()) { (_, _, page) -> page.items.map { it.sessionId } },
            pages.any { (_, _, page) -> page.items.any { it.running == true } })
    }

    /**
     * Before the inbox: each run of a scheduled task is a chat the chat list leaves out, told apart by [Seen].
     *
     * @return whether a run is too fresh to announce yet: it may still be writing
     */
    private suspend fun runsWithoutInbox(context: Context, on: Dashboard, notify: Boolean): Boolean {
        val selected = on.session.profile
        val scope = on.session.dataScope(selected.orEmpty())
        val api = ChatApi(on.dashboard) { selected }
        val runs = api.taskRuns()
        val now = System.currentTimeMillis() / 1000.0
        val known = on.seen.read(scope)
        val (news, seen) = unseenActivity(known, runs, now)
        val pending = unsettledActivity(known, runs, now)
        if (news.isEmpty()) return pending
        // Recorded before notifying: a notification must not repeat when the next step fails.
        on.seen.update(scope) { it.withTold(seen) }
        if (notify) announceChats(context, on, api, news.sortedByDescending { it.lastActive ?: it.startedAt }.take(MAX_NOTIFICATIONS))
        return pending
    }

    /**
     * Tells the user about [chats] of the profile in use, each with the last words of its reply.
     * A scheduled run that had nothing to say is left out ([isAnnounced]).
     */
    suspend fun announceChats(context: Context, on: Dashboard, api: ChatApi, chats: List<SessionRow>) {
        val selected = on.session.profile
        for (chat in chats) {
            val title = chat.title?.takeIf { it.isNotBlank() } ?: chat.preview.take(60)
            // Seen is already recorded: on a slow network a notification without the reply's
            // text beats none, so each read gets a few seconds.
            val reply = try {
                withTimeoutOrNull(4_000) {
                    buildTranscript(api.messages(chat.id, offset = 0).messages)
                        .filterIsInstance<AssistantItem>().lastOrNull { it.text.isNotBlank() || it.failed }
                        ?.let { if (it.failed && chat.source != "cron") context.getString(R.string.agent_failed) else it.text }
                }
            } catch (_: HermesException) {
                null
            }
            if (!isAnnounced(chat, reply)) continue
            val fallback = if (chat.source == "cron") R.string.notify_task_done else R.string.notify_new_activity
            ChatNotifications.post(context, on.id, chat.id, title, ChatNotifications.plain(reply) ?: context.getString(fallback),
                actionProfile = selected.orEmpty())
        }
    }

    const val METHOD_NOT_FOUND = -32601
}
