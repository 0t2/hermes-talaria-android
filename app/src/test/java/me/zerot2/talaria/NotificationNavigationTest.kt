package me.zerot2.talaria

import me.zerot2.talaria.integration.Launch
import me.zerot2.talaria.integration.LaunchExtras
import me.zerot2.talaria.integration.parseLaunch
import me.zerot2.talaria.ui.NotificationsRoute
import me.zerot2.talaria.ui.TranscriptRoute
import me.zerot2.talaria.ui.notificationParent
import me.zerot2.talaria.ui.notifications.InboxTab
import me.zerot2.talaria.ui.sameNotificationChat
import org.junit.Assert.*
import org.junit.Test

class NotificationNavigationTest {
    @Test fun inboxTabCanBeResolvedByItsSerializedNameAfterShrinking() {
        val route = NotificationsRoute.serializer().descriptor
        val tab = route.getElementDescriptor(route.getElementIndex("tab"))
        val type = Class.forName(tab.serialName)
        assertEquals(InboxTab::class.java, type)
        // Keep has binary retention, so reflection alone cannot check this in a JVM test.
        val bytes = type.getResourceAsStream("${type.simpleName}.class")!!.use { it.readBytes() }
        assertTrue("Navigation needs the enum's original name", "Landroidx/annotation/Keep;" in bytes.toString(Charsets.ISO_8859_1))
    }

    @Test fun summaryKeepsItsDashboard() {
        val extras = mapOf(LaunchExtras.DASHBOARD to "server-a", LaunchExtras.NOTIFICATIONS to "true")
        assertEquals(Launch.Summary("server-a"), parseLaunch(null, null, extras))
    }

    @Test fun singleItemTapKeepsItsProfileAndOnlyAReplyCanClearUnread() {
        val source = mapOf(LaunchExtras.DASHBOARD to "server-b", LaunchExtras.PROFILE to "writer")
        val request = source + (LaunchExtras.CHAT to "same")
        val chat = Launch.Chat("same", profile = "writer", dashboard = "server-b")
        assertEquals(chat, parseLaunch(null, null, request))
        assertEquals(chat.copy(reply = true), parseLaunch(null, null, request + (LaunchExtras.REPLY to "true")))
        assertEquals(chat.copy(room = true), parseLaunch(null, null, request + (LaunchExtras.ROOM to "true")))
        assertEquals(Launch.Report("same", profile = "writer", dashboard = "server-b"),
            parseLaunch(null, null, source + (LaunchExtras.REPORT to "same")))
    }

    @Test fun coldStartBackGoesToTheSourceList() {
        val chat = Launch.Chat("chat", dashboard = "a")
        assertEquals(InboxTab.Overview, notificationParent(chat)?.tab)
        assertEquals(InboxTab.Recent, notificationParent(chat.copy(room = true))?.tab)
        assertEquals(InboxTab.Reports, notificationParent(Launch.Report("run", dashboard = "a"))?.tab)
        assertNull(notificationParent(chat.copy(progress = true)))
        assertNull(notificationParent(Launch.Summary("a")))
        assertNull(notificationParent(Launch.Chat("shortcut")))
    }

    @Test fun onlyTheSameHostBotAndChatCanReuseTheScreen() {
        val current = TranscriptRoute("id", "Before")
        val requested = TranscriptRoute("id", "After", "writer")
        assertTrue(sameNotificationChat(current, requested, "writer", "a"))
        assertFalse(sameNotificationChat(current, requested, "other", "a"))
        assertFalse(sameNotificationChat(current.copy(dashboardId = "b"), requested, "writer", "a"))
        assertFalse(sameNotificationChat(current, requested.copy(sessionId = "second"), "writer", "a"))
        assertFalse(sameNotificationChat(current, requested.copy(incoming = "share"), "writer", "a"))
    }
}
