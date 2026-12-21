package me.zerot2.talaria.ui.navigation

import org.junit.Assert.*
import org.junit.Test

class HomeMenuTest {
    @Test fun migrationAndReset() {
        val old = HomeMenu.read(null, false)
        assertEquals(listOf(HomeTab.Board), old.overflow(null))
        assertEquals(HomeMenu(), HomeMenu.read(HomeMenu().encode(), false))
        assertEquals(HomeMenu(), HomeMenu.read(null, true))
    }

    @Test fun storedOrderIsIndependentOfVisibility() {
        val menu = HomeMenu().move(HomeTab.Board, 0).show(HomeTab.Board, false).show(HomeTab.Inbox, false)
        assertEquals(menu, HomeMenu.read(menu.encode(), true))
        assertEquals(listOf(HomeTab.Board, HomeTab.Inbox), menu.overflow(HomeTab.Chats))
        assertEquals(listOf(HomeTab.Chats, HomeTab.Files, HomeTab.Routines, null, HomeTab.Settings), menu.tabs(HomeTab.Chats))
        assertEquals(HomeTab.Board, menu.show(HomeTab.Board, true).tabs(null).first())
        assertEquals(menu, menu.show(HomeTab.Chats, false).show(HomeTab.Settings, false).move(HomeTab.Settings, 0))
    }

    @Test fun temporaryDestinationDoesNotDuplicateItsBadgeOrOverrideThePreference() {
        val menu = HomeMenu().show(HomeTab.Inbox, false)
        assertFalse(HomeTab.Inbox in menu.tabs(HomeTab.Board))
        assertTrue(null in menu.tabs(HomeTab.Board))
        assertEquals(HomeTab.entries, menu.tabs(HomeTab.Inbox))
        assertFalse(HomeTab.Inbox in menu.tabs(HomeTab.Chats))
    }

    @Test fun ignoreUnknownAndDuplicateTabsAndAppendMissingOnes() {
        val menu = HomeMenu.read("-Settings,-Chats,Board,Unknown,Board", true)
        assertEquals(HomeMenu().move(HomeTab.Board, 1), menu)
    }
}
