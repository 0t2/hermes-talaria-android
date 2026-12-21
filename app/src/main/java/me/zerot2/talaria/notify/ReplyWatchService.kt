package me.zerot2.talaria.notify

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import android.widget.Toast
import me.zerot2.talaria.integration.Launch
import me.zerot2.talaria.integration.LaunchExtras
import me.zerot2.talaria.integration.WatchedChat
import me.zerot2.talaria.integration.internalChatComponent
import me.zerot2.talaria.R
import me.zerot2.talaria.TalariaApplication
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.auth.DashboardsState
import me.zerot2.talaria.chat.AssistantItem
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.chat.ChatConnection
import me.zerot2.talaria.chat.Link
import me.zerot2.talaria.chat.LiveState
import androidx.core.app.RemoteInput
import me.zerot2.talaria.chat.ApprovalRequest
import me.zerot2.talaria.chat.ClarifyRequest
import me.zerot2.talaria.chat.SecretRequest
import kotlinx.coroutines.delay
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.gateway.GatewaySocket
import me.zerot2.talaria.gateway.RpcException
import me.zerot2.talaria.groups.PendingAction
import me.zerot2.talaria.groups.RoomRead
import me.zerot2.talaria.groups.list
import me.zerot2.talaria.groups.parseEvent
import me.zerot2.talaria.groups.parseState

/**
 * Keeps listening to chats whose reply was still running when the user left them, and tells the
 * user when a reply is finished or needs an answer. A stock Hermes dashboard cannot push to a
 * phone, so somebody has to stay connected: this foreground service, for as long as a reply runs.
 *
 * It stops by itself when no watched reply is left, and gives up on a reply after [MAX_WATCH_MILLIS].
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ReplyWatchService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private data class Target(val dashboard: String, val chat: String, val profile: String)
    private data class Watch(
        val job: Job, var entry: WatchedChat,
        val since: Long = System.currentTimeMillis(),
        var progress: Progress? = null,
    )
    private val watching = linkedMapOf<Target, Watch>()

    /** The connections of the chats being followed, to stop a reply from the notification. */
    private val connections = HashMap<Target, ChatConnection>()

    override fun onBind(intent: Intent?): IBinder? = null

    // The newest start seen. Stopping with it leaves the service up when a newer start is on its
    // way, which would otherwise crash for want of its startForeground.
    private var lastStartId = 0

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        val on = intent?.getStringExtra(ChatNotifications.EXTRA_DASHBOARD)
        // A chat is followed on one dashboard: two dashboards may hold the same chat id.
        val chat = intent?.getStringExtra(EXTRA_CHAT)
        val title = intent?.getStringExtra(EXTRA_TITLE).orEmpty()
        val profile = intent?.getStringExtra(ChatNotifications.EXTRA_PROFILE)
        val id = if (on != null && chat != null) Target(on, chat, profile.orEmpty()) else null
        val room = intent?.getBooleanExtra(ChatNotifications.EXTRA_ROOM, false) == true
        if (watching.isEmpty()) ReplyProgress.dismiss(this)
        // A service started as "foreground" must show its notification at once, whatever it then does.
        try {
            ServiceCompat.startForeground(
                this, ONGOING_ID, ongoing(),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
            )
        } catch (_: IllegalStateException) {
            // Android refuses once a day's allowance for this kind of service is used up (Android 15),
            // or when the app is too far in the background. The start is still served: an answer typed
            // into a notification is sent, and what Android then cuts short the periodic check finds.
        }
        when {
            // The dashboard was signed out of, or removed: nothing of it is followed any more.
            intent?.action == ACTION_FORGET -> watching.keys.filter { it.dashboard == on }.forEach { watching.remove(it)?.job?.cancel() }
            id == null || on == null -> Unit
            intent.action in NOTIFICATION_ACTIONS && ChatNotifications.locks(this) -> Unit
            intent.action == ACTION_STOP -> watching.remove(id)?.job?.cancel()
            // "Stop" on the ongoing notification: the reply ends, and the watch then says so as for any reply.
            intent.action == ACTION_INTERRUPT -> {
                val connection = connections[id]?.takeIf { watching.keys.singleOrNull() == id }
                scope.launch {
                    if (!stopWatchedReply(connection)) {
                        Toast.makeText(this@ReplyWatchService, R.string.notify_stop_failed, Toast.LENGTH_LONG).show()
                    }
                }
            }
            intent.action == ACTION_ANSWER || intent.action == ACTION_REPLY || id !in watching -> {
                // An answer given from a notification: a typed one comes in the intent's remote input.
                val answer = if (intent.action == ACTION_ANSWER) {
                    val text = intent.getStringExtra(EXTRA_CHOICE) ?: RemoteInput.getResultsFromIntent(intent)?.getCharSequence(ChatNotifications.KEY_ANSWER)?.toString()
                    intent.getStringExtra(EXTRA_REQUEST)?.let { request -> text?.let { request to it } }
                } else {
                    null
                }
                val reply = if (intent.action == ACTION_REPLY) {
                    RemoteInput.getResultsFromIntent(intent)?.getCharSequence(ChatNotifications.KEY_ANSWER)
                        ?.toString()?.takeIf { it.isNotBlank() }
                } else null
                if (intent.action == ACTION_REPLY && reply == null) {
                    stopIfIdle()
                    return START_NOT_STICKY
                }
                watching.remove(id)?.job?.cancel()
                // Listed before it runs: a watch that ends without ever waiting (its dashboard is
                // signed out) would otherwise be listed after it had taken itself off the list, and
                // leave the ongoing notification up with nothing behind it.
                val watch = scope.launch(start = CoroutineStart.LAZY) {
                    val container = (application as TalariaApplication).container
                    // Started by a button with the app not running: the saved dashboards are still being read.
                    withTimeoutOrNull(ANSWER_WAIT_MILLIS) { container.dashboards.state.first { it !is DashboardsState.Loading } }
                    val dashboard = container.dashboards.byId(on)
                    val chat = id.chat
                    if (dashboard != null) {
                        if (room) watchRoom(dashboard, chat.removePrefix(ROOM_PREFIX), title) else watch(dashboard, chat, title, profile, answer, reply)
                    }
                    // A newer watch of the same chat may have taken this one's place.
                    if (watching[id]?.job == coroutineContext[Job]) watching.remove(id)
                    updateOngoing()
                    stopIfIdle()
                }
                val bot = if (room) "" else intent.getStringExtra(EXTRA_BOT).orEmpty().ifBlank {
                    profile.orEmpty().ifBlank { "default" }
                }
                val destination = Launch.Chat(if (room) id.chat.removePrefix(ROOM_PREFIX) else id.chat,
                    title.take(200), profile, room, dashboard = on)
                watching[id] = Watch(watch, WatchedChat(destination, bot.take(100)))
                watch.start()
            }
        }
        // Started by a notification's button, the service was not started by [start].
        running = true
        updateOngoing()
        stopIfIdle()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        currentReplies = emptyList()
        scope.cancel()
        super.onDestroy()
    }

    // Android ends a data-sync service after its daily allowance; whatever is still running is left to the server.
    override fun onTimeout(startId: Int, fgsType: Int) = stopSelf()

    private fun stopIfIdle() {
        if (watching.isEmpty()) {
            if (stopSelfResult(lastStartId)) ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        }
    }

    /**
     * @param profile the chat's own profile (a bot's chat), or null for the profile in use
     * @param answer a request's [mark] and the answer the user gave to it from the notification:
     *   given first, if the request still waits, and the reply is then followed as usual
     */
    private suspend fun watch(on: Dashboard, id: String, title: String, profile: String?, answer: Pair<String, String>? = null, reply: String? = null) {
        val selected = (profile ?: on.session.profile)?.ifEmpty { null }
        val connection = ChatConnection(
            on.session, on.socketHttp, id,
            reload = { true },
            profile = { selected },
        )
        val target = Target(on.id, id, profile.orEmpty())
        connections[target] = connection
        fun showTitle(value: String?) {
            val watch = watching[target] ?: return
            val name = value?.take(200)?.takeIf { it.isNotBlank() } ?: return
            if (connections[target] !== connection || name == watch.entry.chat.title) return
            watch.entry = watch.entry.copy(chat = watch.entry.chat.copy(title = name))
            updateOngoing()
        }
        val running = scope.launch { connection.run() }
        // A deep link may only carry the ID. Do not block the watch on a metadata lookup.
        val lookup = if (title.isBlank()) scope.launch {
            try {
                val stored = ChatApi(on.dashboard) { selected }.row(id)
                if (watching[target]?.entry?.chat?.title.isNullOrBlank()) showTitle(stored?.title)
            } catch (_: HermesException) {
                // A later session.title can still provide the name.
            }
        } else null
        try {
            if (reply != null) {
                val submitted = sendNotificationReply(connection, reply, ANSWER_WAIT_MILLIS) { !ChatNotifications.locks(this) }
                if (!submitted) {
                    ChatNotifications.postNote(this, on.id, id, title, getString(R.string.notification_reply_unconfirmed), selected.orEmpty())
                    return
                }
                ChatNotifications.cancel(this, on.id, id, selected)
            }
            if (answer != null) {
                val (mark, words) = answer
                val attached = withTimeoutOrNull(ANSWER_WAIT_MILLIS) {
                    connection.state.first { it.link == Link.Ready || (it.link as? Link.Offline)?.final == true }
                }
                val request = attached?.takeIf { it.link == Link.Ready }?.live?.pending?.firstOrNull { it.mark() == mark }
                if (ChatNotifications.locks(this)) return
                val sent = when {
                    attached?.link != Link.Ready -> false
                    // Answered on another device, timed out, or the server started again: nothing is sent to nothing.
                    request == null -> {
                        ChatNotifications.postNote(this, on.id, id, title, getString(R.string.notify_answer_gone), selected.orEmpty())
                        return
                    }
                    !acceptsFromNotification(request, words) -> false
                    else -> try {
                        when (request) {
                            is ApprovalRequest -> connection.answer(request, words)
                            is ClarifyRequest -> connection.answer(request, mapOf(request.questions.single().qid to words))
                            is SecretRequest, is me.zerot2.talaria.chat.SetupRequest -> Unit
                        }
                        true
                    } catch (_: HermesException) {
                        false
                    } catch (_: RpcException) {
                        false
                    }
                }
                if (!sent) {
                    ChatNotifications.postNote(this, on.id, id, title, getString(R.string.notify_answer_failed), selected.orEmpty())
                    return
                }
                ChatNotifications.cancel(this, on.id, id, selected)
                // The request leaves the list a moment after the answer: only then is "waiting for an answer" news again.
                withTimeoutOrNull(ANSWER_WAIT_MILLIS) { connection.state.first { state -> state.live.pending.none { it.mark() == mark } } }
            }
            // Attached and either finished, waiting for the user, or impossible to follow.
            val settled: (LiveState) -> Boolean = { state ->
                when (val link = state.link) {
                    Link.Ready -> !state.live.running || state.live.pending.isNotEmpty()
                    is Link.Offline -> link.final
                    Link.Connecting -> false
                }
            }
            // Offline for minutes (no network, tailnet down): stop showing that a reply is followed;
            // the periodic check will tell of it later. Any change of state starts the wait again.
            val state = withTimeoutOrNull(MAX_WATCH_MILLIS) {
                connection.state.transformLatest<LiveState, LiveState?> { now ->
                    showTitle(watchedTitle(profile, title, now.live.title))
                    val watch = watching[target]
                    if (watch != null && connections[target] === connection) {
                        val progress = if (now.link == Link.Ready) now.live.progress(watch.since) else null
                        if (watch.progress != progress) {
                            watch.progress = progress
                            updateOngoing()
                        }
                    }
                    val link = now.link
                    if (link is Link.Offline && !link.final) {
                        delay(OFFLINE_GIVE_UP_MILLIS)
                        emit(null)
                    } else {
                        emit(now)
                    }
                }.first { it == null || settled(it) }
            } ?: return
            if (state.link != Link.Ready) return
            val name = watchedTitle(profile, title, state.live.title)
            val waiting = state.live.pending.firstOrNull()
            if (waiting != null) {
                ChatNotifications.postRequest(this, on.id, id, name, selected.orEmpty(), waiting)
                markSeen(on, id, selected.orEmpty())
            } else {
                // The part of the reply seen since attaching, if any; else just "finished".
                val answer = state.live.items.filterIsInstance<AssistantItem>().lastOrNull()
                val text = if (answer?.failed == true) getString(R.string.agent_failed) else ChatNotifications.plain(answer?.text)
                ChatNotifications.post(this, on.id, id, name, text ?: getString(R.string.notify_reply_done), profile,
                    actionProfile = selected.orEmpty())
                markSeen(on, id, selected.orEmpty())
            }
        } finally {
            lookup?.cancel()
            running.cancel()
            connections.remove(target, connection)
        }
    }

    /**
     * Follows a group chat whose members were still at work when the user left it: asks how it
     * stands every few seconds, says so when a member needs the user's consent (nothing else
     * can: such a request leaves no trace in the room's log, and times out within minutes),
     * and says what was said last when the round is over.
     */
    private suspend fun watchRoom(on: Dashboard, roomId: String, title: String) {
        val asked = HashSet<String>()
        val deadline = System.currentTimeMillis() + MAX_WATCH_MILLIS
        // A dropped connection is opened again, for a few minutes, before the periodic check is left to it.
        var lost = 0L
        while (true) {
            try {
                watchRoomOnce(on, roomId, title, asked, deadline)
                return
            } catch (_: HermesException.Unreachable) {
                if (lost == 0L) lost = System.currentTimeMillis()
                if (System.currentTimeMillis() - lost > OFFLINE_GIVE_UP_MILLIS || System.currentTimeMillis() > deadline) return
                delay(ROOM_RETRY_MILLIS)
            } catch (_: HermesException) {
                return
            } catch (_: RpcException) {
                return
            }
        }
    }

    /** @throws HermesException */
    private suspend fun watchRoomOnce(on: Dashboard, roomId: String, title: String, asked: HashSet<String>, deadline: Long) {
        val scope = on.session.accountScope
        val socket = on.session.withTicket { server, ticket -> GatewaySocket.open(on.socketHttp, server, ticket) }
        try {
            var read: RoomRead
            while (true) {
                read = parseState(socket.call("groups.state", buildJsonObject { put("room_id", roomId) })) ?: return
                val name = read.room.name.ifBlank { title }
                read.driver?.actions?.filterIsInstance<PendingAction.Approval>()?.firstOrNull { asked.add(it.requestId) }?.let {
                    ChatNotifications.post(this, on.id, roomId, name, getString(R.string.notify_room_needs_answer), room = true, needsAnswer = true)
                }
                if (read.driver?.busy != true || System.currentTimeMillis() > deadline) break
                delay(ROOM_POLL_MILLIS)
            }
            if (read.driver?.busy == true) return
            val room = read.room
            val tail = socket.call(
                "groups.log",
                buildJsonObject {
                    put("room_id", roomId)
                    put("since_seq", (room.latestSeq - ROOM_TAIL).coerceAtLeast(0))
                    put("limit", ROOM_TAIL)
                },
            ).list("events").mapNotNull(::parseEvent)
            val words = ChatNotifications.plain(lastMemberWords(room, tail)) ?: getString(R.string.notify_room_done)
            ChatNotifications.post(this, on.id, roomId, room.name.ifBlank { title }, words, room = true)
            // The periodic check must not announce the same round again.
            on.roomsSeen.saw(scope, roomId, room.epoch, maxOf(room.latestSeq, tail.lastOrNull()?.seq ?: 0))
        } finally {
            socket.close()
        }
    }

    /** The background check must not announce the same reply again. */
    private suspend fun markSeen(on: Dashboard, chatId: String, profile: String?) {
        val scope = if (profile != null) on.session.dataScope(profile) else on.session.dataScope
        on.seen.sawChat(scope, chatId)
    }

    private fun ongoing(): Notification {
        val single = watching.values.singleOrNull()?.entry
        val preferences = (application as TalariaApplication).container.preferences
        val hidden = preferences.appLock && preferences.hideNotificationText
        val generic = getString(R.string.notify_watching)
        val summary = when {
            hidden || watching.isEmpty() -> generic
            single != null -> single.label(getString(R.string.chat_untitled))
            else -> getString(R.string.status_running) + " · " + watching.size
        }
        val builder = NotificationCompat.Builder(this, CHANNEL_WATCHING)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(summary)
            .setContentText(generic.takeUnless { summary == generic })
            .setContentIntent(PendingIntent.getActivity(this, 0, watchIntent(this, single?.chat),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(NotificationCompat.Builder(this, CHANNEL_WATCHING)
                .setSmallIcon(R.drawable.ic_notification).setContentTitle(generic).build())
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setSilent(true)
        if (!hidden) builder.showProgress(this, watching.values.mapNotNull { it.progress })
        // With one reply followed, it can be stopped from here. With several it would not be clear which.
        watching.keys.singleOrNull()?.takeIf { !it.chat.startsWith(ROOM_PREFIX) && !ChatNotifications.locks(this) }?.let { key ->
            builder.addAction(
                0, getString(R.string.notify_action_stop),
                PendingIntent.getService(
                    this, 0,
                    Intent(this, ReplyWatchService::class.java).setAction(ACTION_INTERRUPT)
                        .addCategory(ChatNotifications.notificationTag(key.dashboard, key.chat, key.profile, false))
                        .putExtra(ChatNotifications.EXTRA_DASHBOARD, key.dashboard).putExtra(EXTRA_CHAT, key.chat)
                        .putExtra(ChatNotifications.EXTRA_PROFILE, key.profile),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        }
        return builder.build()
    }

    private fun updateOngoing() {
        currentReplies = watching.values.map { it.entry }
        if (watching.isNotEmpty()) {
            getSystemService(NotificationManager::class.java).notify(ONGOING_ID, ongoing())
        }
    }

    companion object {
        // Read on the main thread only, by the private notification launch alias.
        internal var currentReplies: List<WatchedChat> = emptyList()
            private set
        private const val EXTRA_BOT = "me.zerot2.talaria.watch.bot"
        const val EXTRA_CHAT = ChatNotifications.EXTRA_CHAT
        const val EXTRA_TITLE = ChatNotifications.EXTRA_TITLE
        private const val ACTION_STOP = "me.zerot2.talaria.STOP_WATCHING"
        private const val ACTION_INTERRUPT = "me.zerot2.talaria.INTERRUPT"
        private const val ACTION_REPLY = "me.zerot2.talaria.REPLY"
        fun replyIntent(context: Context, dashboard: String, id: String, title: String, profile: String): Intent =
            Intent(context, ReplyWatchService::class.java).setAction(ACTION_REPLY)
                .setData(android.net.Uri.Builder().scheme("talaria-notification").authority("reply")
                    .appendPath(dashboard).appendPath(profile).appendPath(id).build())
                .putExtra(ChatNotifications.EXTRA_DASHBOARD, dashboard).putExtra(EXTRA_CHAT, id)
                .putExtra(EXTRA_TITLE, title).putExtra(ChatNotifications.EXTRA_PROFILE, profile)

        private const val ACTION_ANSWER = "me.zerot2.talaria.ANSWER"
        private val NOTIFICATION_ACTIONS = setOf(ACTION_INTERRUPT, ACTION_REPLY, ACTION_ANSWER)
        private const val ACTION_FORGET = "me.zerot2.talaria.FORGET_DASHBOARD"
        private const val EXTRA_REQUEST = "me.zerot2.talaria.request"
        private const val EXTRA_CHOICE = "me.zerot2.talaria.choice"

        /** How long an answer from a notification waits for the chat to be reached, and then for the request to go. */
        private const val ANSWER_WAIT_MILLIS = 30_000L

        /**
         * What a notification's answer button starts: this service, with the request and the
         * answer. [choice] is null when the answer is typed into the notification.
         */
        fun answerIntent(context: Context, dashboard: String, id: String, title: String, profile: String?, mark: String, choice: String?): Intent =
            Intent(context, ReplyWatchService::class.java)
                .setAction(ACTION_ANSWER)
                .setData(android.net.Uri.Builder().scheme("talaria-notification").authority("answer")
                    .appendPath(dashboard).appendPath(profile.orEmpty()).appendPath(id).appendPath(mark).appendPath(choice.orEmpty()).build())
                .putExtra(ChatNotifications.EXTRA_DASHBOARD, dashboard)
                .putExtra(EXTRA_CHAT, id)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(ChatNotifications.EXTRA_PROFILE, profile)
                .putExtra(EXTRA_REQUEST, mark)
                .putExtra(EXTRA_CHOICE, choice)
        private const val CHANNEL_WATCHING = ChatNotifications.CHANNEL_WATCHING
        private const val ONGOING_ID = 1

        private const val ROOM_PREFIX = "room:"
        private const val ROOM_POLL_MILLIS = 3_000L
        private const val ROOM_RETRY_MILLIS = 10_000L
        private const val ROOM_TAIL = 40

        /** Starts following the round running in group chat [roomId], to notify when it ends or a member needs consent. */
        fun watchRoom(context: Context, dashboard: String, roomId: String, name: String) =
            start(context, dashboard, ROOM_PREFIX + roomId, name, action = null, room = true)

        /** The user is looking at the group chat again. */
        fun stopWatchingRoom(context: Context, dashboard: String, roomId: String) = stopWatching(context, dashboard, ROOM_PREFIX + roomId)

        /** Dashboard [dashboard] was signed out of, or removed: whatever was followed on it is dropped. */
        fun forget(context: Context, dashboard: String) {
            if (running) start(context, dashboard, "", "", ACTION_FORGET)
        }

        /** Removes the Stop action from an active watch when the lock is enabled. */
        fun refreshNotification(context: Context) {
            if (!running) return
            val manager = context.getSystemService(NotificationManager::class.java)
            manager.activeNotifications.firstOrNull { it.tag == null && it.id == ONGOING_ID }
                ?.notification?.actions?.forEach { it.actionIntent?.cancel() }
            // No chat target: the service only republishes the ongoing notification.
            start(context, "", "", "", null)
        }

        /** A reply still running after this long is no longer waited for. */
        private const val MAX_WATCH_MILLIS = 30 * 60 * 1000L
        private const val OFFLINE_GIVE_UP_MILLIS = 5 * 60 * 1000L

        /** Starts following the reply running in chat [id], to notify when it ends or needs an answer. */
        fun watch(context: Context, dashboard: String, id: String, title: String, profile: String? = null, bot: String = "") =
            start(context, dashboard, id, title, action = null, profile = profile, bot = bot)

        /** The user is looking at chat [id] again: nothing to notify about. */
        fun stopWatching(context: Context, dashboard: String, id: String, profile: String? = null) {
            // Only meaningful while the service runs; starting it just to stop one watch would flash a notification.
            if (running) start(context, dashboard, id, "", ACTION_STOP, profile)
        }

        @Volatile
        private var running = false

        private fun start(context: Context, dashboard: String, id: String, title: String, action: String?, profile: String? = null, room: Boolean = false, bot: String = "") {
            val intent = Intent(context, ReplyWatchService::class.java)
                .setAction(action)
                .putExtra(ChatNotifications.EXTRA_DASHBOARD, dashboard)
                .putExtra(EXTRA_CHAT, id.takeIf { it.isNotEmpty() })
                .putExtra(EXTRA_TITLE, title)
                .putExtra(ChatNotifications.EXTRA_PROFILE, profile)
                .putExtra(EXTRA_BOT, bot)
                .putExtra(ChatNotifications.EXTRA_ROOM, room)
            try {
                ContextCompat.startForegroundService(context, intent)
                running = true
            } catch (_: IllegalStateException) {
                // Android refused a background start: the reply simply finishes unannounced.
            }
        }
    }
}

/**
 * What a followed chat is called in the notification that ends the watch.
 *
 * @param profile the profile the watch was started for, or null when it named none
 * @param title what the chat was called when the user left it: for a bot's chat the bot's name,
 *   which stays, not the title its session carries; blank for a chat too new to have had one
 * @param live the title the session has by now, if the connection was told one
 */
internal fun watchedTitle(profile: String?, title: String, live: String?): String =
    if (profile != null) title.ifBlank { live.orEmpty() } else live ?: title

/** A little over what `prompt.submit` itself waits for its answer. */
private const val SUBMIT_WAIT_MILLIS = 200_000L

/** Submit exactly once to the resumed chat, checking the app lock again after the network wait. */
internal suspend fun sendNotificationReply(connection: ChatConnection, text: String, timeout: Long, unlocked: () -> Boolean): Boolean {
    if (text.isBlank()) return false
    val state = withTimeoutOrNull(timeout) {
        connection.state.first { it.link == Link.Ready || (it.link as? Link.Offline)?.final == true }
    }
    if (state?.link != Link.Ready || !unlocked()) return false
    return try {
        // An answer that never comes is waited for until the chat is attached to again, which a
        // phone without a network may not see for hours: by then this says "not confirmed".
        withTimeoutOrNull(SUBMIT_WAIT_MILLIS) { connection.send(text) } != null
    } catch (_: HermesException) { false } catch (_: RpcException) { false }
}

/** Keep the watch separate from a completion notification, which has different read semantics. */
internal fun watchIntent(context: Context, chat: Launch.Chat?): Intent {
    val intent = Intent().setComponent(internalChatComponent(context))
        .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    if (chat == null) return intent.addCategory(LaunchExtras.RUNNING).putExtra(LaunchExtras.RUNNING, true)
    val dashboard = requireNotNull(chat.dashboard)
    return intent.addCategory("watch:" + ChatNotifications.notificationTag(dashboard, chat.id, chat.profile, chat.room))
        .putExtra(LaunchExtras.DASHBOARD, dashboard)
        .putExtra(LaunchExtras.PROGRESS, true)
        .putExtra(LaunchExtras.CHAT, chat.id)
        .putExtra(LaunchExtras.PROFILE, chat.profile)
        .putExtra(LaunchExtras.TITLE, chat.title)
        .putExtra(LaunchExtras.ROOM, chat.room)
}

internal suspend fun stopWatchedReply(connection: ChatConnection?): Boolean {
    val state = connection?.state?.value ?: return false
    if (state.link != Link.Ready || !state.live.running) return false
    return try {
        connection.interrupt()
    } catch (_: HermesException) {
        false
    } catch (_: RpcException) {
        false
    }
}
