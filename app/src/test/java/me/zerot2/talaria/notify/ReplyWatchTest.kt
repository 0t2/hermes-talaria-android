package me.zerot2.talaria.notify

import me.zerot2.talaria.integration.Launch
import me.zerot2.talaria.integration.WatchedChat
import org.junit.Assert.assertEquals
import org.junit.Test

class ReplyWatchTest {
    @Test fun ongoingLabelDistinguishesTopicsAndAvoidsRepeatingTheBotName() {
        val item = WatchedChat(Launch.Chat("chat", "Release", "ops", dashboard = "qa"), "Infra Ops")
        assertEquals("Infra Ops · Release", item.label("Untitled"))
        assertEquals("Release", item.copy(bot = "Release").label("Untitled"))
        assertEquals("Infra Ops", item.copy(chat = item.chat.copy(title = "")).label("Untitled"))
        assertEquals("Untitled", WatchedChat(Launch.Chat("id"), "").label("Untitled"))
    }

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
