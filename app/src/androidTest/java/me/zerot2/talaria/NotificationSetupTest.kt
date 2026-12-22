package me.zerot2.talaria

import android.Manifest
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import androidx.test.platform.app.InstrumentationRegistry
import me.zerot2.talaria.ui.account.NotificationSetup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import me.zerot2.talaria.notify.ChatNotifications
import me.zerot2.talaria.integration.LaunchExtras
import me.zerot2.talaria.integration.internalChatComponent
import me.zerot2.talaria.notify.Phase
import me.zerot2.talaria.notify.Progress
import me.zerot2.talaria.notify.showProgress

class NotificationSetupTest {
    private val test = InstrumentationRegistry.getInstrumentation()
    private val context = test.targetContext
    @Test
    fun silentProgressShowsChronometerAndToolPhase() {
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        val channel = me.zerot2.talaria.notify.ChatNotifications.CHANNEL_WATCHING
        val builder = androidx.core.app.NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notification).setSilent(true).setOnlyAlertOnce(true)
        builder.showProgress(context, listOf(Progress(Phase.Tool, 2, 1000)))
        val notification = builder.build()
        assertEquals(1000L, notification.`when`)
        assertTrue(notification.extras.getBoolean(android.app.Notification.EXTRA_SHOW_CHRONOMETER))
        assertTrue(notification.extras.getCharSequence(android.app.Notification.EXTRA_TEXT)?.toString().orEmpty().contains(context.getString(R.string.progress_tool)))
        assertTrue(notification.flags and android.app.Notification.FLAG_ONLY_ALERT_ONCE != 0)
        if (Build.VERSION.SDK_INT >= 26) assertTrue((manager.getNotificationChannel(channel)?.importance ?: 0) <= android.app.NotificationManager.IMPORTANCE_LOW)
    }

    private val fixtureLabel = "Notification setup fixture"

    @Test
    fun choosingNotificationsRequestsPermissionAndOffersOptionalBatterySettingsAfterGrant() {
        assumeTrue("Android 13 introduced runtime notification permission", Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
        assumeFalse(
            "Notification permission is already granted",
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED,
        )
        val packageInfo = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS)
        assertFalse("android.permission.REQUEST_IGNORE_BATTERY_OPTIMIZATIONS" in packageInfo.requestedPermissions.orEmpty())
        fun fixture(name: String) = object : ContextWrapper(context) {
            override fun getSharedPreferences(file: String, mode: Int): SharedPreferences =
                super.getSharedPreferences("notification-setup-test-$name", mode)
        }
        val skipped = fixture("skipped")
        val denied = fixture("denied")
        val allowed = fixture("allowed")
        val fixtures = listOf(skipped, denied, allowed)
        for (source in fixtures) source.getSharedPreferences("preferences", 0).edit().clear().commit()

        val activity = test.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val prefers = mutableStateOf(Preferences(skipped))
        val show = mutableStateOf(false)
        val batterySettings = test.addMonitor(IntentFilter(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), null, true)
        val automation = test.uiAutomation
        val service = automation.serviceInfo
        val originalFlags = service.flags
        try {
            service.flags = originalFlags or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
            automation.serviceInfo = service
            test.runOnMainSync {
                activity.setContent {
                    Text(fixtureLabel)
                    NotificationSetup(prefers.value, show.value)
                }
            }
            await { visible(fixtureLabel) }
            assertFalse(visible(R.string.notification_enable_messages))
            test.runOnMainSync { show.value = true }
            click(R.string.notification_later)
            assertTrue(Preferences(skipped).notificationOfferSeen)
            test.runOnMainSync { prefers.value = Preferences(skipped) }
            await { visible(fixtureLabel) }
            assertFalse(visible(R.string.notification_enable_messages))

            test.runOnMainSync { prefers.value = Preferences(denied) }
            click(R.string.notification_enable_messages)
            clickSystemButton("permission_deny_button")
            await { visible(fixtureLabel) }
            assertFalse(visible(R.string.notification_enable_messages))
            assertFalse(visible(R.string.notification_battery_settings))

            test.runOnMainSync { prefers.value = Preferences(allowed) }
            click(R.string.notification_enable_messages)
            clickSystemButton("permission_allow_button")
            click(R.string.notification_open_battery_settings)
            await { batterySettings.hits > 0 && visible(fixtureLabel) }
            assertEquals(1, batterySettings.hits)
            assertFalse(visible(R.string.notification_enable_messages))
            assertFalse(visible(R.string.notification_battery_settings))
        } finally {
            service.flags = originalFlags
            automation.serviceInfo = service
            test.removeMonitor(batterySettings)
            test.runOnMainSync { activity.finish() }
            for (source in fixtures) source.getSharedPreferences("preferences", 0).edit().clear().commit()
        }
    }

    /** The device fixture supplies two synthetic chats on its signed-in QA dashboard. */
    @Test fun markAllConfirmsBeforeWritingToTheDashboard() {
        val id = InstrumentationRegistry.getArguments().getString("inboxChat") ?: return assumeTrue(false)
        val app = context.applicationContext as TalariaApplication
        await { app.container.active != null }
        val dash = checkNotNull(app.container.active)
        val api = me.zerot2.talaria.chat.ChatApi(dash.dashboard) { dash.session.profile }
        fun unread() = kotlinx.coroutines.runBlocking { api.sessions(0).sessions.first { it.id == id }.unread }
        kotlinx.coroutines.runBlocking { api.setUnread(id, true) }
        context.startActivity(Intent().setComponent(internalChatComponent(context))
            .putExtra(LaunchExtras.DASHBOARD, dash.id)
            .putExtra(LaunchExtras.NOTIFICATIONS, true)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        await { visible(R.string.inbox_overview) }
        fun prepare() {
            clickNode { it.contentDescription?.toString() == context.getString(R.string.action_more) }
            await { visible(R.string.inbox_filter) }
            click(R.string.notifications_mark_all)
            await { visible(R.string.action_cancel) }
        }
        prepare()
        click(R.string.action_cancel)
        assertTrue(unread())
        prepare()
        click(R.string.action_ok)
        await { !unread() }
    }

    @Test fun summaryOpensInboxThenTheOnlyRemainingChat() {
        val args = InstrumentationRegistry.getArguments()
        val first = args.getString("firstChat") ?: return assumeTrue(false)
        val second = args.getString("secondChat") ?: return assumeTrue(false)
        val app = context.applicationContext as TalariaApplication
        await { app.container.active != null }
        val dashboard = checkNotNull(app.container.active).id
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        fun tapFor(tag: String) = manager.activeNotifications.firstOrNull { it.tag == tag }?.notification?.contentIntent
        fun chat(id: String) = tapFor(ChatNotifications.notificationTag(dashboard, id, "", false))
        fun summary() = tapFor("${ChatNotifications.SUMMARY_TAG}:$dashboard")
        context.startActivity(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        await { visible(R.string.feed_agents) }
        try {
            ChatNotifications.post(context, dashboard, first, "First", "First reply", profile = "")
            await { chat(first) != null && summary() == chat(first) }
            ChatNotifications.post(context, dashboard, second, "Second", "Second reply", profile = "")
            await { chat(second) != null && summary() != null && summary() != chat(first) && summary() != chat(second) }
            checkNotNull(summary()).send()
            await { visible(R.string.inbox_overview) }
            assertTrue(chat(first) != null && chat(second) != null)
            ChatNotifications.cancel(context, dashboard, first, "")
            await { chat(first) == null && chat(second) != null && summary() == chat(second) }
            checkNotNull(summary()).send()
            await { visible("Initial reply") && !visible(R.string.inbox_overview) }
        } finally {
            ChatNotifications.cancel(context, dashboard, first, "")
            ChatNotifications.cancel(context, dashboard, second, "")
        }
    }

    @Test fun hiddenInboxStillReturnsToTheDraft() {
        val preferences = (context.applicationContext as TalariaApplication).container.preferences
        val previous = preferences.homeMenu
        val inbox = me.zerot2.talaria.ui.navigation.HomeTab.Inbox
        try {
            test.runOnMainSync { preferences.chooseHomeMenu(previous.show(inbox, false)) }
            tappingAnotherReplyTwiceReturnsToTheDraft()
            assertTrue(inbox in preferences.homeMenu.hidden)
        } finally {
            test.runOnMainSync { preferences.chooseHomeMenu(previous) }
        }
    }

    @Test fun tappingAnotherReplyTwiceReturnsToTheDraft() {
        val args = InstrumentationRegistry.getArguments()
        val first = args.getString("firstChat")
        val second = args.getString("secondChat")
        assumeTrue(first != null && second != null)
        val app = context.applicationContext as TalariaApplication
        await { app.container.active != null }
        val dashboard = checkNotNull(app.container.active).id
        // A second QA address exercises the same path with a dashboard switch in each direction.
        val target = if (args.getString("crossDashboard") == "true") {
            val ready = app.container.dashboards.state.value as me.zerot2.talaria.auth.DashboardsState.Ready
            ready.list.single { it.id != dashboard }.id
        } else dashboard
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        val start = Intent().setComponent(internalChatComponent(context))
            .putExtra(LaunchExtras.DASHBOARD, dashboard)
            .putExtra(LaunchExtras.CHAT, first)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        context.startActivity(start)
        fun editor() = find(test.uiAutomation.rootInActiveWindow) { it.isEditable && it.isVisibleToUser }
        val draft = "Keep this unsent"
        await { visible("Initial reply") && editor() != null }
        assertTrue(editor()!!.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, android.os.Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, draft)
        }))
        await { editor()?.text?.toString() == draft }
        val id = checkNotNull(second)
        ChatNotifications.post(context, target, id, "QA second", "Open this reply")
        fun notification(tag: String) = manager.activeNotifications.firstOrNull { it.tag == tag }?.notification
        val tag = ChatNotifications.notificationTag(target, id, "", false)
        await { notification(tag) != null && notification("${ChatNotifications.SUMMARY_TAG}:$target") != null }
        val open = checkNotNull(notification(tag)?.contentIntent)
        open.send()
        await { app.container.active?.id == target && visible("Initial reply") && editor() != null && editor()?.text?.toString() != draft }
        open.send()
        test.waitForIdleSync()
        Thread.sleep(450)
        test.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        await { app.container.active?.id == dashboard && editor()?.text?.toString() == draft }
        test.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
        await { visible(R.string.inbox_overview) }
        ChatNotifications.cancel(context, target, id, "")
    }

    private fun visible(resource: Int): Boolean = visible(context.getString(resource))

    private fun visible(label: String): Boolean = find(test.uiAutomation.rootInActiveWindow) {
        it.text?.toString() == label
    } != null

    private fun click(resource: Int) {
        clickNode { it.text?.toString() == context.getString(resource) }
    }

    private fun clickSystemButton(id: String) {
        clickNode { it.viewIdResourceName?.endsWith("/$id") == true }
    }

    private fun clickNode(matches: (AccessibilityNodeInfo) -> Boolean) {
        var button: AccessibilityNodeInfo? = null
        await {
            button = find(test.uiAutomation.rootInActiveWindow, matches)?.let { node ->
                generateSequence(node) { it.parent }.firstOrNull { it.isClickable }
            }
            button != null
        }
        assertTrue(checkNotNull(button).performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    private fun find(node: AccessibilityNodeInfo?, matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        if (node == null || matches(node)) return node
        for (index in 0 until node.childCount) find(node.getChild(index), matches)?.let { return it }
        return null
    }

    private fun await(condition: () -> Boolean) {
        val deadline = System.nanoTime() + 8_000_000_000
        while (!condition()) {
            check(System.nanoTime() < deadline) { "Notification setup did not reach the expected state" }
            Thread.sleep(50)
        }
        test.waitForIdleSync()
    }
}
