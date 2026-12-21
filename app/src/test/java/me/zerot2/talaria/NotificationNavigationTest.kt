package me.zerot2.talaria

import me.zerot2.talaria.integration.Launch
import me.zerot2.talaria.integration.LaunchExtras
import me.zerot2.talaria.integration.parseLaunch
import me.zerot2.talaria.ui.TranscriptRoute
import me.zerot2.talaria.ui.notificationParent
import me.zerot2.talaria.ui.notifications.InboxTab
import me.zerot2.talaria.ui.sameNotificationChat
import org.junit.Assert.*
import org.junit.Test

class NotificationNavigationTest {
    @Test fun summaryKeepsItsDashboard() {
        val extras = mapOf(LaunchExtras.DASHBOARD to "server-a", LaunchExtras.NOTIFICATIONS to "true")
        assertEquals(Launch.Summary("server-a"), parseLaunch(null, null, extras))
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
