package me.zerot2.talaria.ui.navigation

import me.zerot2.talaria.integration.Inbox
import org.junit.Assert.*
import org.junit.Test

class InboxSetupTest {
    @Test fun setupIsAnUnsentOneTimeDraftBoundToTheChosenAccountAndProfile() {
        val inbox = Inbox()
        val route = inboxSetupRoute(inbox, "home", "account", "bot", "Review this setup")
        assertEquals("home", route.dashboardId)
        assertEquals("account", route.dashboardAccount)
        assertEquals("bot", route.profile)
        assertNull(route.sessionId)
        assertNotEquals(route.fresh, inboxSetupRoute(inbox, "home", "account", "bot", "Other").fresh)
        val token = requireNotNull(route.incoming)
        val draft = requireNotNull(inbox.take(token))
        assertFalse(draft.confirmSend)
        assertEquals("Review this setup", draft.text)
        assertTrue(draft.images.isEmpty() && draft.files.isEmpty())
        assertNull(inbox.take(token))
    }
}
