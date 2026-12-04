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
import me.zerot2.talaria.TalariaApplication
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.SessionState
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.chat.AssistantItem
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
import me.zerot2.talaria.chat.buildTranscript

/**
 * Looks, about every quarter of an hour, whether any chat has activity the user has not seen:
 * a reply that came in while the app was closed, the result of a scheduled task, a message from
 * another device. A stock Hermes dashboard cannot push, so the app asks.
 *
 * Android decides when exactly the job runs, and only runs it with a network.
 */
class ActivityCheckJob : JobService() {
    private var work: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val application = application as TalariaApplication
        work = application.container.appScope.launch {
            try {
                checkAll(application, application.container, application.inForeground)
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
        private const val JOB_ID = 1
        private const val PERIOD_MILLIS = 15 * 60 * 1000L

        /** Most chats announced by one check; the rest are counted as seen without a notification. */
        private const val MAX_NOTIFICATIONS = 5

        /** Turns the periodic check on or off. Safe to call at every app start. */
        fun schedule(context: Context, enabled: Boolean) {
            val scheduler = context.getSystemService(JobScheduler::class.java)
            if (!enabled) {
                scheduler.cancel(JOB_ID)
            } else if (scheduler.getPendingJob(JOB_ID) == null) {
                scheduler.schedule(
                    JobInfo.Builder(JOB_ID, ComponentName(context, ActivityCheckJob::class.java))
                        .setPeriodic(PERIOD_MILLIS)
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                        .setPersisted(true)
                        .build(),
                )
            }
        }

        /** One check: looks for what is new and notifies about it. Failures are left for next time. */
        /**
         * Checks every dashboard that is signed in and not muted, side by side, each within
         * [CHECK_LIMIT_MILLIS]: one that cannot be reached (Tailscale off) does not hold up the rest.
         *
         * @param onScreen the app is on screen: its chat list shows what is new on the dashboard in use, which is then left out
         */
        suspend fun checkAll(context: Context, container: AppContainer, onScreen: Boolean) {
            withTimeoutOrNull(10_000) { container.dashboards.state.first { it !is DashboardsState.Loading } }
            val ready = container.dashboards.state.value as? DashboardsState.Ready ?: return
            coroutineScope {
                for (dashboard in ready.list) {
                    if (onScreen && dashboard.id == ready.activeId) continue
                    if (ready.records[dashboard.id]?.notify == false) continue
                    launch { withTimeoutOrNull(CHECK_LIMIT_MILLIS) { check(context, dashboard, shown = dashboard.id == ready.activeId) } }
                }
            }
        }

        private const val CHECK_LIMIT_MILLIS = 30_000L

        /** @param shown [on] is the dashboard the app shows: what is read of it is also what the widget and the first screen show next */
        suspend fun check(context: Context, on: Dashboard, shown: Boolean = true) {
            if (on.session.state.value !is SessionState.SignedIn) return
            try {
                checkChats(context, on, shown)
                checkBots(context, on)
                checkRooms(context, on)
            } catch (_: HermesException) {
                // Not reachable just now (no Tailscale, server down, signed out elsewhere).
            } catch (_: ChatStoreUnavailable) {
            } catch (_: RpcException) {
            }
        }

        /** Chats, and the runs of scheduled tasks, which the chat list does not hold. */
        private suspend fun checkChats(context: Context, on: Dashboard, shown: Boolean) {
            val selected = on.session.profile
            val scope = on.session.dataScope(selected.orEmpty())
            val api = ChatApi(on.dashboard) { selected }
            val chats = api.sessions(offset = 0).sessions
            // The list was fetched anyway: kept, it is what the widget and the app's first screen show next.
            RecentChats.write(on.cache, scope, arranged(chats))
            if (shown) ChatsWidget.refresh(context)
            val rows = chats + api.taskRuns()
            val (news, seen) = unseenActivity(on.seen.read(scope), rows, System.currentTimeMillis() / 1000.0)
            if (news.isEmpty()) return
            // Recorded before notifying: a notification must not repeat when the next step fails.
            on.seen.update(scope) { seen }
            for (chat in news.sortedByDescending { it.lastActive ?: it.startedAt }.take(MAX_NOTIFICATIONS)) {
                val title = chat.title?.takeIf { it.isNotBlank() } ?: chat.preview.take(60)
                // Seen is already recorded: on a slow network a notification without the reply's
                // text beats none, so each read gets a few seconds.
                val reply = try {
                    withTimeoutOrNull(4_000) {
                        buildTranscript(api.messages(chat.id, offset = 0).messages)
                            .filterIsInstance<AssistantItem>().lastOrNull { it.text.isNotBlank() }?.text
                    }
                } catch (_: HermesException) {
                    null
                }
                val fallback = if (chat.source == "cron") R.string.notify_task_done else R.string.notify_new_activity
                ChatNotifications.post(context, on.id, chat.id, title, ChatNotifications.plain(reply) ?: context.getString(fallback),
                    actionProfile = selected.orEmpty())
            }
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
                val rooms = try {
                    socket.call("groups.list").list("rooms").mapNotNull(::parseRoom)
                } catch (_: RpcException) {
                    // A server without group chats.
                    return
                }
                val known = on.roomsSeen.read(scope)
                val (moved, marks) = movedRooms(known, rooms)
                // Recorded before notifying: a notification must not repeat when the next step fails.
                on.roomsSeen.write(scope, marks)
                for (room in moved.take(MAX_NOTIFICATIONS)) {
                    val from = known[room.id]?.takeIf { it.epoch == room.epoch }?.seq ?: 0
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
         * roster, which only the chat connection carries: one short connection per check.
         */
        private suspend fun checkBots(context: Context, on: Dashboard) {
            val session = on.session
            val socket = session.withTicket { server, ticket -> GatewaySocket.open(on.socketHttp, server, ticket) }
            val bots = try {
                parseRoster(socket.call("profiles.list"))
            } finally {
                socket.close()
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
                on.seen.update(scope) { seen }
                if (announced++ >= MAX_NOTIFICATIONS) continue
                val text = ChatNotifications.plain(chat.preview) ?: context.getString(R.string.notify_new_activity)
                ChatNotifications.post(context, on.id, chat.id, bot.title, text, profile = bot.profile)
            }
        }
    }
}
