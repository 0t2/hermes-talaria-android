package me.zerot2.talaria.notify

import me.zerot2.talaria.security.notificationWords
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import me.zerot2.talaria.auth.DashboardsState
import android.Manifest
import android.net.Uri
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import me.zerot2.talaria.R
import android.content.BroadcastReceiver
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import kotlinx.coroutines.launch
import me.zerot2.talaria.TalariaApplication
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.chat.ApprovalRequest
import me.zerot2.talaria.chat.PendingRequest
import me.zerot2.talaria.integration.shortcutId
import me.zerot2.talaria.integration.LaunchExtras
import me.zerot2.talaria.integration.internalChatComponent
import me.zerot2.talaria.push.ShownChat
import me.zerot2.talaria.push.showsPush

/** Notifications about chats. Tapping one opens its chat. */
object ChatNotifications {
    const val EXTRA_CHAT = LaunchExtras.CHAT
    const val EXTRA_TITLE = LaunchExtras.TITLE

    /** The Hermes profile the chat belongs to, when it is not the one in use: a bot's own chat. */
    const val EXTRA_PROFILE = LaunchExtras.PROFILE

    /** True when [EXTRA_CHAT] names a group chat's room and not a chat. */
    const val EXTRA_ROOM = LaunchExtras.ROOM

    /** The saved dashboard the chat is on. */
    const val EXTRA_DASHBOARD = LaunchExtras.DASHBOARD

    const val CHANNEL_REPLIES = "replies"
    /** The agent waits for the user: a command to allow, a question to answer. Apart from replies, so Do Not Disturb can let these through alone. */
    const val CHANNEL_REQUESTS = "requests"
    const val CHANNEL_WATCHING = "watching"

    /** What scheduled tasks report. Apart from replies, so that these can be silenced, or let through, alone. */
    const val CHANNEL_REPORTS = "reports"

    /** The channels whose notifications speak of a chat, and so carry its words and its buttons. */
    private val CHAT_CHANNELS = setOf(CHANNEL_REPLIES, CHANNEL_REQUESTS, CHANNEL_REPORTS)

    /** Emphasis, heading and code marks, which a notification would show literally. */
    private val MARKDOWN_MARKS = Regex("""[*_`]+|^#+\s*""", RegexOption.MULTILINE)

    /** Creates the notification channels. Safe to call at every app start. */
    fun createChannels(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_REPLIES, context.getString(R.string.notify_channel_replies), NotificationManager.IMPORTANCE_DEFAULT),
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_REQUESTS, context.getString(R.string.notify_channel_requests), NotificationManager.IMPORTANCE_HIGH).apply {
                description = context.getString(R.string.notify_channel_requests_about)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_WATCHING, context.getString(R.string.notify_channel_watching), NotificationManager.IMPORTANCE_LOW),
        )
        // A channel of its own from the start: the ones a user has already set up stay as they are.
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_REPORTS, context.getString(R.string.notify_channel_reports), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = context.getString(R.string.notify_channel_reports_about)
            },
        )
    }

    /** A reply's text as a notification can show it: without Markdown marks, cut to a few lines. Null when nothing is left. */
    fun plain(text: String?): String? =
        text?.removePrefix("…")?.replace(MARKDOWN_MARKS, "")?.trim()?.take(400)?.takeIf { it.isNotEmpty() }

    /**
     * Tells the user about chat [chatId]. One notification per chat: a later one replaces the earlier.
     *
     * It is drawn as a message of a conversation, tied to the chat's shortcut, so that Android
     * files it with conversations. On a locked screen it says only that there is a reply, unless
     * the user lets notifications show their content there.
     *
     * @param dashboard the id of the saved dashboard the chat is on
     * @param room [chatId] names a group chat's room
     * @param needsAnswer the agent waits for the user, so it goes on [CHANNEL_REQUESTS]
     */
    fun post(context: Context, dashboard: String, chatId: String, title: String, text: String, profile: String? = null, room: Boolean = false,
        actionProfile: String? = profile, needsAnswer: Boolean = false) {
        val owner = (context.applicationContext as? TalariaApplication)?.container?.dashboards?.byId(dashboard)
        val boundProfile = if (room) "" else actionProfile ?: owner?.session?.profile.orEmpty()
        val tag = notificationTag(dashboard, chatId, boundProfile, room)
        val builder = base(context, dashboard, chatId, title, text, boundProfile, room,
            if (needsAnswer) CHANNEL_REQUESTS else CHANNEL_REPLIES, reply = !room && !needsAnswer) ?: return
        // With the app lock on, a notification opens the app, and so the lock: it has no button that acts past it.
        if (!room && !locks(context)) {
            val reply = ReplyWatchService.replyIntent(context, dashboard, chatId, title, boundProfile)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_ONE_SHOT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
            val label = context.getString(R.string.notification_reply)
            builder.addAction(NotificationCompat.Action.Builder(0, label,
                PendingIntent.getForegroundService(context, 0, reply, flags))
                .addRemoteInput(RemoteInput.Builder(KEY_ANSWER).setLabel(label).build())
                .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
                .setAuthenticationRequired(true)
                .build())

            builder.addAction(
                0, context.getString(R.string.notify_action_read),
                PendingIntent.getBroadcast(
                    context, 0,
                    Intent(context, NotificationActionReceiver::class.java).setAction(NotificationActionReceiver.ACTION_READ).addCategory(tag)
                        .putExtra(EXTRA_DASHBOARD, dashboard).putExtra(EXTRA_CHAT, chatId).putExtra(EXTRA_PROFILE, boundProfile),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        }
        show(context, dashboard, tag, builder)
        note(context, Note(if (needsAnswer) NoteKind.Request else if (room) NoteKind.Room else NoteKind.Reply, dashboard, boundProfile, chatId, room, title, text))
    }

    /**
     * Tells the user that the agent waits for [request] in chat [chatId], and lets them answer
     * from the notification where that is safe: see [offerFor].
     */
    fun postRequest(context: Context, dashboard: String, chatId: String, title: String, profile: String?, request: PendingRequest) {
        val offer = offerFor(request, canRequireUnlock = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S)
        val safeTitle = if (request is me.zerot2.talaria.chat.SecretRequest) context.getString(R.string.credentials_pending) else title
        val text = listOf(context.getString(R.string.notify_needs_answer), offer.body).filter { it.isNotBlank() }.joinToString("\n")
        val builder = base(context, dashboard, chatId, safeTitle, text, profile, room = false, channel = CHANNEL_REQUESTS) ?: return
        fun answer(code: Int, mutable: Boolean, choice: String?) = PendingIntent.getForegroundService(
            context, code,
            ReplyWatchService.answerIntent(context, dashboard, chatId, title, profile, request.mark(), choice),
            // A typed answer is added to the intent by the system, which a frozen one would not allow.
            PendingIntent.FLAG_UPDATE_CURRENT or if (mutable) PendingIntent.FLAG_MUTABLE else PendingIntent.FLAG_IMMUTABLE,
        )
        when (offer.takeUnless { locks(context) } ?: RequestOffer.OpenOnly("")) {
            is RequestOffer.Choices -> (offer as RequestOffer.Choices).choices.forEachIndexed { index, choice ->
                val label = when (choice) {
                    "once" -> context.getString(R.string.approval_once)
                    "deny" -> context.getString(R.string.approval_deny)
                    else -> choice
                }
                builder.addAction(
                    NotificationCompat.Action.Builder(0, label, answer(index, mutable = false, choice))
                        // Answering the agent is not for whoever picks up a locked phone. Refusing a
                        // command is: it can only stop something.
                        .setAuthenticationRequired(!(request is ApprovalRequest && choice == "deny"))
                        .build(),
                )
            }
            is RequestOffer.Text -> builder.addAction(
                NotificationCompat.Action.Builder(0, context.getString(R.string.notify_action_answer), answer(0, mutable = true, choice = null))
                    .addRemoteInput(RemoteInput.Builder(KEY_ANSWER).setLabel(context.getString(R.string.notify_action_answer)).build())
                    .setAuthenticationRequired(true)
                    .build(),
            )
            is RequestOffer.OpenOnly -> Unit
        }
        show(context, dashboard, notificationTag(dashboard, chatId, profile, false), builder)
        note(context, Note(NoteKind.Request, dashboard, profile.orEmpty(), chatId, false, safeTitle, text))
    }

    /** Replaces chat [chatId]'s notification with one line: what became of an answer given from it. */
    fun postNote(context: Context, dashboard: String, chatId: String, title: String, text: String, profile: String?) {
        show(context, dashboard, notificationTag(dashboard, chatId, profile, false), base(context, dashboard, chatId, title, text, profile, room = false) ?: return)
    }

    /**
     * Tells the user that a scheduled task has reported: [sessionId] is the run filed in the inbox
     * of [profile]. Tapping it opens that report in the inbox, on its dashboard. One notification
     * per report.
     *
     * @param profile null for the profile the dashboard is used as
     * @param text the report's preview, already [plain]
     */
    fun postReport(context: Context, dashboard: String, profile: String?, sessionId: String, title: String, text: String) {
        if (!mayNotify(context)) return
        val container = (context.applicationContext as? TalariaApplication)?.container
        val tag = reportTag(dashboard, profile, sessionId)
        val open = PendingIntent.getActivity(
            context, 0,
            Intent().setComponent(internalChatComponent(context)).addCategory(tag)
                .putExtra(EXTRA_DASHBOARD, dashboard)
                .putExtra(LaunchExtras.REPORT, sessionId)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_PROFILE, profile)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val saved = container?.dashboards?.record(dashboard)?.name
        // Behind the app lock, as for a reply: the dashboard's name and that there is something, no word of the report.
        val (name, words) = notificationWords(
            hide = container?.preferences?.let { it.appLock && it.hideNotificationText } == true,
            title = title.ifBlank { context.getString(R.string.app_name) },
            text = text,
            dashboardName = saved?.ifBlank { null } ?: context.getString(R.string.app_name),
            generic = context.getString(R.string.notify_hidden_report),
        )
        val builder = NotificationCompat.Builder(context, CHANNEL_REPORTS)
            .apply { if (container?.dashboards?.several == true) setSubText(saved) }
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(name)
            .setContentText(words)
            .setStyle(NotificationCompat.BigTextStyle().bigText(words))
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                NotificationCompat.Builder(context, CHANNEL_REPORTS)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(context.getString(R.string.app_name))
                    .setContentText(context.getString(R.string.notify_task_done))
                    .build(),
            )
            .setContentIntent(open)
            .setAutoCancel(true)
        show(context, dashboard, tag, builder)
        note(context, Note(NoteKind.Report, dashboard, profile.orEmpty(), sessionId, false, title, text))
    }

    /** Keeps [note] for the list of recent notifications, without its words when notifications hide theirs. */
    private fun note(context: Context, note: Note) {
        val container = (context.applicationContext as? TalariaApplication)?.container ?: return
        val hide = container.preferences.appLock && container.preferences.hideNotificationText
        container.notificationLog.record(if (hide) note.copy(text = "") else note)
    }

    // Under the dashboard's own prefix, so that [cancelAll] takes these away too.
    internal fun reportTag(dashboard: String, profile: String?, sessionId: String): String =
        Uri.Builder().scheme("talaria-notification").authority("conversation").appendPath(dashboard)
            .appendPath("report").appendPath(profile.orEmpty().takeUnless { it == "default" }.orEmpty()).appendPath(sessionId).build().toString()

    /** Takes away the notifications about the reports [sessionIds]: they were opened or marked read, here or on another client. */
    fun cancelReports(context: Context, dashboard: String, profile: String?, sessionIds: Set<String>) {
        if (sessionIds.isEmpty()) return
        val manager = context.getSystemService(NotificationManager::class.java)
        val tags = sessionIds.mapTo(HashSet()) { reportTag(dashboard, profile, it) }
        for (shown in manager.activeNotifications) {
            if (shown.tag in tags) manager.cancel(shown.tag, shown.id)
        }
        tidy(context)
    }

    internal fun notificationTag(dashboard: String, chatId: String, profile: String?, room: Boolean): String =
        Uri.Builder().scheme("talaria-notification").authority("conversation").appendPath(dashboard)
            .appendPath(if (room) "room" else "chat").appendPath(profile.orEmpty()).appendPath(chatId).build().toString()

    /** The notification chat [chatId] shows now, for whoever comes second to decide whether it has news: see [showsPush]. Null for none. */
    fun shown(context: Context, dashboard: String, chatId: String, profile: String?): ShownChat? {
        val tag = notificationTag(dashboard, chatId, profile, false)
        val now = System.currentTimeMillis()
        return context.getSystemService(NotificationManager::class.java).activeNotifications.firstOrNull { it.tag == tag }
            ?.let { ShownChat(asks = it.notification.channelId == CHANNEL_REQUESTS, ageMillis = now - it.postTime) }
    }

    /** Reading a reply must not dismiss a new request for the same chat. */
    fun cancelReply(context: Context, dashboard: String, chatId: String, profile: String?) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.cancel(notificationTag(dashboard, chatId, profile, false), REPLY_ID)
        tidy(context)
    }

    fun cancel(context: Context, dashboard: String, chatId: String, profile: String?) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val tag = notificationTag(dashboard, chatId, profile, false)
        manager.cancel(tag, LEGACY_CHAT_ID)
        manager.cancel(tag, REPLY_ID)
        manager.cancel(tag, REQUEST_ID)
        tidy(context)
    }

    /** Takes away every notification about dashboard [dashboard]: it was signed out of, or removed. */
    fun cancelAll(context: Context, dashboard: String) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.cancel("$SUMMARY_TAG:$dashboard", 0)
        manager.cancel("talaria-private-inbox:$dashboard", 0)
        val prefix = Uri.Builder().scheme("talaria-notification").authority("conversation").appendPath(dashboard).build().toString() + "/"
        for (shown in manager.activeNotifications) {
            // Older versions used the bare dashboard ID.
            if (shown.tag == dashboard || shown.tag?.startsWith(prefix) == true) manager.cancel(shown.tag, shown.id)
        }
        tidy(context)
    }

    /** Discard notifications and action grants issued under the previous privacy settings. */
    fun privacyTightened(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        for (shown in manager.activeNotifications) {
            if (shown.notification.channelId in CHAT_CHANNELS) {
                shown.notification.actions?.forEach { it.actionIntent?.cancel() }
                manager.cancel(shown.tag, shown.id)
            }
        }
        ReplyProgress.dismiss(context)
        ReplyWatchService.refreshNotification(context)
        // The list of recent notifications shows no more than a notification would.
        (context.applicationContext as? TalariaApplication)?.container
            ?.takeIf { it.preferences.appLock && it.preferences.hideNotificationText }?.notificationLog?.hideWords()
    }

    /** Whether the app lock is on: its notifications then act on nothing by themselves. */
    fun locks(context: Context): Boolean = (context.applicationContext as? TalariaApplication)?.container?.preferences?.appLock == true

    /** What every notification about a chat has; null when the app may not notify. */
    private fun base(context: Context, dashboard: String, chatId: String, title: String, text: String, profile: String?, room: Boolean,
        channel: String = CHANNEL_REPLIES, reply: Boolean = false): NotificationCompat.Builder? {
        if (!mayNotify(context)) return null
        val open = PendingIntent.getActivity(
            context, 0,
            Intent().setComponent(internalChatComponent(context)).addCategory(notificationTag(dashboard, chatId, profile, room))
                .putExtra(EXTRA_DASHBOARD, dashboard)
                .putExtra(EXTRA_CHAT, chatId)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_PROFILE, profile)
                .putExtra(EXTRA_ROOM, room)
                .putExtra(LaunchExtras.REPLY, reply)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val preferences = (context.applicationContext as? TalariaApplication)?.container?.preferences
        val saved = (context.applicationContext as? TalariaApplication)?.container?.dashboards?.record(dashboard)?.name
        // Behind the app lock, a notification names the dashboard and says there is something: no chat title, no word of the reply.
        val hidden = preferences?.appLock == true && preferences.hideNotificationText
        val (name, text) = notificationWords(
            hide = hidden,
            title = title.ifBlank { context.getString(R.string.app_name) },
            text = text,
            dashboardName = saved?.ifBlank { null } ?: context.getString(R.string.app_name),
            generic = context.getString(if (text.startsWith(context.getString(R.string.notify_needs_answer))) R.string.notify_hidden_needs_answer else R.string.notify_hidden_reply),
        )
        val hermes = Person.Builder().setName(name).setBot(true).build()
        val dashboards = (context.applicationContext as? TalariaApplication)?.container?.dashboards
        // Chat shortcuts exist for the dashboard on screen only.
        val scope = dashboards?.active?.takeIf { it.id == dashboard }?.session?.dataScope.orEmpty()
        return NotificationCompat.Builder(context, channel)
            // With several dashboards saved, a reply is never mistaken for another server's.
            .apply { if (dashboards?.several == true) setSubText(dashboards.record(dashboard)?.name) }
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(name)
            .setContentText(text)
            .setStyle(NotificationCompat.MessagingStyle(Person.Builder().setName(context.getString(R.string.group_you)).build()).addMessage(text, System.currentTimeMillis(), hermes))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            // The chat's shortcut, where there is one: Android then treats this as that conversation's.
            .apply { if (!hidden && !room && dashboards?.active?.session?.profile.orEmpty() == profile.orEmpty() && scope.isNotEmpty()) setShortcutId(shortcutId(scope, chatId)) }
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                NotificationCompat.Builder(context, channel)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(context.getString(R.string.app_name))
                    .setContentText(context.getString(R.string.notify_reply_done))
                    .build(),
            )
            .setContentIntent(open)
            .setAutoCancel(true)
    }

    /** Words sent to this phone, about no chat or report: each is a notification of its own, and tapping it opens the app. */
    fun postMessage(context: Context, dashboard: String, title: String, text: String) {
        if (!mayNotify(context)) return
        val container = (context.applicationContext as? TalariaApplication)?.container
        val saved = container?.dashboards?.record(dashboard)?.name
        val (name, words) = notificationWords(
            hide = container?.preferences?.let { it.appLock && it.hideNotificationText } == true,
            title = title.ifBlank { context.getString(R.string.app_name) },
            text = text,
            dashboardName = saved?.ifBlank { null } ?: context.getString(R.string.app_name),
            generic = context.getString(R.string.notify_hidden_reply),
        )
        // Under the dashboard's own prefix, so that [cancelAll] takes these away too.
        val tag = Uri.Builder().scheme("talaria-notification").authority("conversation").appendPath(dashboard)
            .appendPath("message").appendPath(System.currentTimeMillis().toString()).build().toString()
        val open = context.packageManager.getLaunchIntentForPackage(context.packageName)?.let {
            PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
        context.getSystemService(NotificationManager::class.java).notify(tag, 0,
            NotificationCompat.Builder(context, CHANNEL_REPLIES)
                .apply { if (container?.dashboards?.several == true) setSubText(saved) }
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(name)
                .setContentText(words)
                .setStyle(NotificationCompat.BigTextStyle().bigText(words))
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build())
    }

    /** A single content-free reminder per dashboard. Never add it to the chat history or summary. */
    fun privateInbox(context: Context, dashboard: String) {
        if (!mayNotify(context)) return
        val tag = "talaria-private-inbox:$dashboard"
        val open = PendingIntent.getActivity(
            context, 0,
            Intent().setComponent(internalChatComponent(context)).addCategory(tag)
                .putExtra(LaunchExtras.PRIVATE_INBOX, true)
                .putExtra(LaunchExtras.DASHBOARD, dashboard)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val manager = context.getSystemService(NotificationManager::class.java)
        val title = context.getString(R.string.private_inbox)
        manager.createNotificationChannel(NotificationChannel("private_inbox", title, NotificationManager.IMPORTANCE_DEFAULT))
        val note = NotificationCompat.Builder(context, "private_inbox")
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(context.getString(R.string.private_message))
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        manager.notify(tag, 0, note)
    }

    private fun mayNotify(context: Context): Boolean {
        val may = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (!may) trace(context, "show: Android does not let Talaria notify")
        return may
    }

    /**
     * Shows a notification about a chat or a report as one of the app's group. The group has a
     * summary of the app's own: left to Android, the notifications are bundled under one that
     * opens the app and takes all of them away when it is tapped.
     */
    @Synchronized
    private fun show(context: Context, dashboard: String, tag: String, builder: NotificationCompat.Builder) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val swiped = PendingIntent.getBroadcast(
            context, 0,
            Intent(context, NotificationActionReceiver::class.java).setAction(NotificationActionReceiver.ACTION_TIDY),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = builder.setGroup("$GROUP:$dashboard").setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN).setDeleteIntent(swiped).build()
        // Cancellation is asynchronous. Reusing the same key across channels can make Android
        // treat the replacement as an update and drop it before processing the cancel.
        val id = when (notification.channelId) {
            CHANNEL_REQUESTS, CHANNEL_REPLIES -> {
                val asks = notification.channelId == CHANNEL_REQUESTS
                manager.cancel(tag, LEGACY_CHAT_ID)
                manager.cancel(tag, if (asks) REPLY_ID else REQUEST_ID)
                if (asks) REQUEST_ID else REPLY_ID
            }
            else -> 0
        }
        manager.notify(tag, id, notification)
        // The one just shown may not be listed yet: it is counted by hand.
        val others = manager.activeNotifications.filter { it.notification.group == notification.group && it.tag != tag && it.tag != "$SUMMARY_TAG:$dashboard" }
        summarise(context, dashboard, notification.channelId, listOf(notification) + others.sortedByDescending { it.postTime }.map { it.notification })
    }

    private fun Notification.title(): String = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()

    /**
     * Some notification shades show the summary even for one item. Reuse that item's exact
     * tap action, including its dashboard and profile. Only a group needs the inbox overview.
     */
    private fun summarise(context: Context, dashboard: String, channel: String, members: List<Notification>) {
        val open = members.singleOrNull()?.contentIntent ?: PendingIntent.getActivity(
            context, 0,
            Intent().setComponent(internalChatComponent(context)).addCategory("$SUMMARY_TAG:$dashboard")
                .putExtra(LaunchExtras.DASHBOARD, dashboard)
                .putExtra(LaunchExtras.NOTIFICATIONS, true)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val count = context.resources.getQuantityString(R.plurals.notify_summary, members.size, members.size)
        val lines = NotificationCompat.InboxStyle().setSummaryText(count)
        members.map { it.title() }.filter { it.isNotBlank() }.take(SUMMARY_LINES).forEach { lines.addLine(it) }
        val summary = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(count)
            .setStyle(lines)
            .setGroup("$GROUP:$dashboard")
            .setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                NotificationCompat.Builder(context, channel)
                    .setSmallIcon(R.drawable.ic_notification)
                    .setContentTitle(context.getString(R.string.app_name))
                    .setContentText(count)
                    .build(),
            )
            .setContentIntent(open)
            // Taking the summary away takes its notifications with it: a tap must leave both.
            .setAutoCancel(false)
        context.getSystemService(NotificationManager::class.java).notify("$SUMMARY_TAG:$dashboard", 0, summary.build())
    }

    /**
     * Takes the group's summary away once the group is empty, and otherwise brings it up to date.
     * Called after the app takes a notification away, when the user swipes one off, and when the
     * app comes to the screen: a notification that was tapped has gone by then.
     */
    @Synchronized
    fun tidy(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        val shown = manager.activeNotifications
        for (summary in shown) {
            val tag = summary.tag?.takeIf { it.startsWith("$SUMMARY_TAG:") } ?: continue
            val members = shown.filter { it.tag != tag && it.notification.group == summary.notification.group }
                .sortedByDescending { it.postTime }
            if (members.isEmpty()) manager.cancel(tag, 0)
            else if (mayNotify(context)) {
                summarise(context, tag.removePrefix("$SUMMARY_TAG:"), summary.notification.channelId, members.map { it.notification })
            }
        }
    }

    /** One group for every notification about a chat or a report, on any dashboard. */
    private const val GROUP = "me.zerot2.talaria.NOTIFICATIONS"
    private const val LEGACY_CHAT_ID = 0
    private const val REPLY_ID = 1
    private const val REQUEST_ID = 2

    /** Not under a dashboard's prefix: [cancelAll] leaves it, and [tidy] decides. */
    internal const val SUMMARY_TAG = "talaria-notification://summary"
    private const val SUMMARY_LINES = 6

    /** Where the system puts an answer typed into a notification. */
    const val KEY_ANSWER = "me.zerot2.talaria.answer"
}

/** The buttons on a notification that need no chat connection: "Mark as read". */
class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_TIDY) return ChatNotifications.tidy(context)
        val chatId = intent.getStringExtra(ChatNotifications.EXTRA_CHAT) ?: return
        if (intent.action != ACTION_READ || ChatNotifications.locks(context)) return
        val profile = intent.getStringExtra(ChatNotifications.EXTRA_PROFILE)
        val id = intent.getStringExtra(ChatNotifications.EXTRA_DASHBOARD) ?: return
        ChatNotifications.cancel(context, id, chatId, profile)
        if (intent.categories.isNullOrEmpty()) context.getSystemService(NotificationManager::class.java).cancel(id, chatId.hashCode())
        val container = (context.applicationContext as TalariaApplication).container
        // The receiver may be gone before the request is: the system is told to wait for it.
        val pending = goAsync()
        container.appScope.launch {
            try {
                withTimeoutOrNull(10_000) { container.dashboards.state.first { it !is DashboardsState.Loading } }
                if (ChatNotifications.locks(context)) return@launch
                val on = container.dashboards.byId(id) ?: return@launch
                on.readChatReply(chatId, profile ?: on.session.profile)
            } catch (_: HermesException) {
                // Not reachable: the chat stays unread, which is where it was.
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_READ = "me.zerot2.talaria.MARK_READ"

        /** A notification was swiped off: the group's summary may have nothing left to sum up. */
        const val ACTION_TIDY = "me.zerot2.talaria.TIDY_NOTIFICATIONS"
    }
}
