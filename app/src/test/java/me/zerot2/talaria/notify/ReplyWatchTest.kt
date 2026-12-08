package me.zerot2.talaria.notify

import org.junit.Assert.assertEquals
import org.junit.Test

class ReplyWatchTest {
    @Test
    fun aBotsChatGoesByTheBotsNameWhateverItsSessionIsCalled() {
        assertEquals("Alice", watchedTitle(profile = "alice", title = "Alice", live = "Plan the release"))
    }

    @Test
    fun aChatLeftBeforeItHadATitleGoesByTheOneItWasGivenSince() {
        // A watch always names its profile, the dashboard's own as an empty name.
        assertEquals("Plan the release", watchedTitle(profile = "", title = "", live = "Plan the release"))
        assertEquals("Plan the release", watchedTitle(profile = "work", title = " ", live = "Plan the release"))
        // Still untitled: left blank, and the notification then names the app.
        assertEquals("", watchedTitle(profile = "", title = "", live = null))
    }

    @Test
    fun aChatThatHadATitleKeepsItWhenTheConnectionWasToldNone() {
        assertEquals("Old chat", watchedTitle(profile = "", title = "Old chat", live = null))
        assertEquals("Old chat", watchedTitle(profile = null, title = "Old chat", live = null))
        assertEquals("Renamed", watchedTitle(profile = null, title = "Old chat", live = "Renamed"))
    }
}
