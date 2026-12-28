package me.zerot2.talaria.notify

import kotlinx.coroutines.coroutineScope
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.auth.DashboardsState
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import me.zerot2.talaria.AppContainer
import me.zerot2.talaria.R
import me.zerot2.talaria.integration.RecentChats
import me.zerot2.talaria.integration.arranged
import me.zerot2.talaria.integration.widget.ChatsWidget
import me.zerot2.talaria.integration.widget.RecentWidget
import me.zerot2.talaria.TalariaApplication
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.SessionState
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.chat.activeChats
import me.zerot2.talaria.chat.busy
import me.zerot2.talaria.bots.Bot
import me.zerot2.talaria.bots.parseRoster
import me.zerot2.talaria.chat.ChatStoreUnavailable
import me.zerot2.talaria.chat.SessionRow
import me.zerot2.talaria.gateway.GatewaySocket
import me.zerot2.talaria.gateway.RpcException
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.zerot2.talaria.groups.list
import me.zerot2.talaria.groups.parseEvent
import me.zerot2.talaria.groups.parseRoom

/**
 * Looks, about every quarter of an hour, whether any chat has activity the user has not seen:
 * a reply that came in while the app was closed, the result of a scheduled task, a message from
 * another device. A stock Hermes dashboard cannot push, so the app asks. Where real-time
 * notifications are paired it looks once a day instead ([CheckPace]).
 *
 * Android decides when exactly the job runs, and only runs it with a network.
 */
class ActivityCheckJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val application = application as TalariaApplication
        work = application.container.appScope.launch {
            running = true
            trace(application, "check: started")
            var done = false
            try {
                checkAll(application, application.container, application.inForeground)
                done = true
            } finally {
                running = false
                trace(application, if (done) "check: done" else "check: stopped by Android")
                jobFinished(params, false)
                // What this very check found out may have changed how often to look.
                schedule(application, application.container.preferences.checkPace)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        work?.cancel()
        return false
    }

    companion object {
        private const val JOB_ID = 1

        /** A check is at work. To schedule the job anew would stop it, perhaps between noting news and telling it. */
        @Volatile
        internal var running = false
            private set

        /** Most chats announced by one check; the rest are counted as seen without a notification. */
        private const val MAX_NOTIFICATIONS = 5

        /** Sets how often the periodic check runs. Safe to call at every app start. */
        fun schedule(context: Context, pace: CheckPace) {
            if (running) return
            val scheduler = context.getSystemService(JobScheduler::class.java)
            val period = pace.periodMillis
            if (period == null) {
                scheduler.cancel(JOB_ID)
            } else if (scheduler.getPendingJob(JOB_ID)?.intervalMillis != period) {
                scheduler.schedule(
                    JobInfo.Builder(JOB_ID, ComponentName(context, ActivityCheckJob::class.java))
                        .setPeriodic(period)
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                        .setPersisted(true)
                        .build(),
                )
            }
        }

        /**
         * Checks every dashboard that is signed in and not muted, side by side, each within
         * [CHECK_LIMIT_MILLIS]: one that cannot be reached (Tailscale off) does not hold up the rest.
         *
         * @param onScreen the app is on screen: its chat list shows what is new on the dashboard in use.
         * Scheduled reports are in no list the user is looking at, so those are still looked for there.
         */
        suspend fun checkAll(context: Context, container: AppContainer, onScreen: Boolean) {
            withTimeoutOrNull(10_000) { container.dashboards.state.first { it !is DashboardsState.Loading } }
            val ready = container.dashboards.state.value as? DashboardsState.Ready ?: return
            coroutineScope {
                // Costs nothing unless that widget is on a home screen. Muting a dashboard is about its notifications.
                ready.active?.let { launch { RecentWidget.read(context, it) } }
                for (dashboard in ready.list) {
                    if (ready.records[dashboard.id]?.notify == false) continue
                    val shown = dashboard.id == ready.activeId
                    launch { withTimeoutOrNull(CHECK_LIMIT_MILLIS) { check(context, dashboard, shown, reportsOnly = onScreen && shown) } }
                }
            }
        }

        private const val CHECK_LIMIT_MILLIS = 30_000L

        /**
         * One check: looks for what is new and notifies about it. Failures are left for next time.
         *
         * @param shown [on] is the dashboard the app shows: what is read of it is also what the widget and the first screen show next
         * @param reportsOnly only the scheduled reports: the rest is on the screen the user is looking at
         */
        suspend fun check(context: Context, on: Dashboard, shown: Boolean = true, reportsOnly: Boolean = false) {
            if (on.session.state.value !is SessionState.SignedIn) return
            // First, and over the one connection the bots are read on: which scheduled runs have an inbox to be announced from.
            val reports = ScheduledReports.check(context, on)
            // The tasks are read too: when the next one is due, the app wakes to look for its report.
            ReportAlarms.learn(context, on, reports)
            // With real-time notifications on: a profile made since is paired too. Where they stand in
            // for this check, it also asks whether every profile still sends here.
            (context.applicationContext as? TalariaApplication)?.container?.let {
                it.push.sync(on.id, verify = it.preferences.checkPace == CheckPace.Daily, profiles = reports.roster?.mapTo(HashSet()) { bot -> bot.profile })
            }
            if (reportsOnly) return
            try {
                checkChats(context, on, shown, reports)
                checkBots(context, on, reports.roster)
                checkRooms(context, on)
            } catch (e: HermesException) {
                // Not reachable just now (no Tailscale, server down, signed out elsewhere).
                trace(context, "check: failed, ${e.javaClass.simpleName}")
            } catch (_: ChatStoreUnavailable) {
                trace(context, "check: failed, no chat store")
            } catch (_: RpcException) {
                trace(context, "check: failed, gateway refused")
            }
        }

        /**
         * Chats, and the runs of scheduled tasks that no inbox holds: a run filed in an inbox, or
         * any run on a server without one, was announced by [ScheduledReports.check].
         */
        private suspend fun checkChats(context: Context, on: Dashboard, shown: Boolean, reports: ScheduledReports.Outcome) {
            val selected = on.session.profile
            val scope = on.session.dataScope(selected.orEmpty())
            val api = ChatApi(on.dashboard) { selected }
            val chats = api.sessions(offset = 0).sessions
            // The list was fetched anyway: kept, it is what the widget and the app's first screen show next.
            val changed = RecentChats.writeIfChanged(on.cache, scope, arranged(chats))
            if (shown && changed) ChatsWidget.refresh(context)
            // Whether there is an inbox could not be told: the runs wait for the check that can.
            val runs = if (reports.inbox == true) api.taskRuns().filter { it.id !in reports.filed } else emptyList()
            val known = on.seen.read(scope)
            val now = System.currentTimeMillis() / 1000.0
            val candidates = unseenActivity(known, chats, now).first
            // Do not advance the notification watermark for a partial reply.
            val ready = if (candidates.isEmpty()) emptyList() else try {
                val live = activeChats(on.session, on.socketHttp, selected, candidates)
                candidates.filterNot { live.busy(it.id) }
            } catch (e: Exception) {
                if (!isAttentionFailure(e)) throw e
                emptyList()
            }
            val (news, seen) = unseenActivity(on.seen.read(scope), ready + runs, now)
            if (news.isEmpty()) return
            // Recorded before notifying: a notification must not repeat when the next step fails.
            on.seen.update(scope) { it.withTold(seen) }
            ScheduledReports.announceChats(context, on, api, news.sortedByDescending { it.lastActive ?: it.startedAt }.take(MAX_NOTIFICATIONS))
        }

        /**
         * Group chats: the rooms whose log has grown since the user last saw it. A room is run
         * by the gateway with no client attached, so a round can finish, or a scheduled task can
         * post, while the app is closed.
         */
        private suspend fun checkRooms(context: Context, on: Dashboard) {
            val session = on.session
            val scope = session.accountScope
            val socket = session.withTicket { server, ticket -> GatewaySocket.open(on.socketHttp, server, ticket) }
            try {
                val before = on.roomsSeen.read(scope)
                val rooms = try {
                    socket.call("groups.list").list("rooms").mapNotNull(::parseRoom)
                } catch (_: RpcException) {
                    // A server without group chats.
                    return
                }
                // Recorded before notifying: a notification must not repeat when the next step fails.
                val moved = on.roomsSeen.checked(scope, rooms, before)
                for ((room, from) in moved.take(MAX_NOTIFICATIONS)) {
                    val news = socket.call(
                        "groups.log",
                        buildJsonObject {
                            put("room_id", room.id)
                            put("since_seq", maxOf(from, room.latestSeq - ROOM_TAIL))
                            put("limit", ROOM_TAIL)
                        },
                    ).list("events").mapNotNull(::parseEvent)
                    // Only what a member said is worth a notification; the user's own messages and the bookkeeping are not.
                    val words = ChatNotifications.plain(lastMemberWords(room, news)) ?: continue
                    ChatNotifications.post(context, on.id, room.id, room.name.ifBlank { context.getString(R.string.group_untitled) }, words, room = true)
                }
            } finally {
                socket.close()
            }
        }

        private const val ROOM_TAIL = 60

        /**
         * The bots' own chats. They are hidden from the chat list, so they are found through the
         * roster, which only the chat connection carries: [roster] as the check for scheduled
         * reports read it, or one short connection of its own.
         */
        private suspend fun checkBots(context: Context, on: Dashboard, roster: List<Bot>?) {
            val session = on.session
            val bots = roster ?: run {
                val socket = session.withTicket { server, ticket -> GatewaySocket.open(on.socketHttp, server, ticket) }
                try {
                    parseRoster(socket.call("profiles.list"))
                } finally {
                    socket.close()
                }
            }
            val now = System.currentTimeMillis() / 1000.0
            var announced = 0
            for (bot in bots) {
                val chat = bot.chat?.takeIf { it.messageCount > 0 } ?: continue
                if (bot.hidden) continue
                // What was seen of a bot's chat is kept under the bot's profile, as the chat screen does.
                val scope = session.dataScope(bot.profile)
                val row = SessionRow(id = chat.id, source = "bot", title = bot.title, lastActive = chat.lastActive)
                val (news, seen) = unseenActivity(on.seen.read(scope), listOf(row), now)
                if (news.isEmpty()) {
                    // First sight of this bot: remember from when it is watched, so that nothing old is announced later.
                    on.seen.update(scope) { it }
                    continue
                }
                try {
                    if (activeChats(session, on.socketHttp, bot.profile, listOf(row)).busy(chat.id)) continue
                } catch (_: RpcException) {
                    // A single-profile gateway cannot report this bot's activity.
                }
                on.seen.update(scope) { it.withTold(seen) }
                if (announced++ >= MAX_NOTIFICATIONS) continue
                val text = ChatNotifications.plain(chat.preview) ?: context.getString(R.string.notify_new_activity)
                ChatNotifications.post(context, on.id, chat.id, bot.title, text, profile = bot.profile)
            }
        }
    }
}
