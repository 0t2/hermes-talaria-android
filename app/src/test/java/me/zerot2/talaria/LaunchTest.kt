package me.zerot2.talaria

import me.zerot2.talaria.integration.Inbox
import me.zerot2.talaria.integration.Incoming
import me.zerot2.talaria.integration.Launch
import me.zerot2.talaria.integration.LaunchExtras
import me.zerot2.talaria.integration.MAX_SHARED_TEXT
import me.zerot2.talaria.integration.SharedText
import me.zerot2.talaria.integration.chatLink
import me.zerot2.talaria.integration.chatOfShortcut
import me.zerot2.talaria.integration.isSharedAddressAccepted
import me.zerot2.talaria.integration.parseLaunch
import me.zerot2.talaria.integration.sharedFileName
import me.zerot2.talaria.integration.sharedText
import me.zerot2.talaria.integration.shortcutId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LaunchTest {
    private val view = "android.intent.action.VIEW"
    private fun link(data: String, extras: Map<String, String?> = emptyMap()) = parseLaunch(view, data, extras)

    @Test
    fun aLinkOpensANewChatAChatOrABot() {
        assertEquals(Launch.NewChat(), link("talaria://new"))
        assertEquals(Launch.NewChat(text = "Hello from adb & more"), link("talaria://new?text=Hello%20from+adb%20%26%20more"))
        assertEquals(Launch.Chat("20261129_101502_a1b2c3"), link("talaria://chat/20261129_101502_a1b2c3"))
        assertEquals(Launch.Chat("local-0af3"), link("TALARIA://chat/local-0af3"))
        assertEquals(Launch.Bot("alice.work"), link("talaria://bot/alice.work"))
    }

    @Test
    fun aLinkNeverSendsByItselfItCanOnlyAskToBeAsked() {
        assertEquals(Launch.NewChat(text = "List my files", confirmSend = true), link("talaria://new?text=List%20my%20files&send=1"))
        assertEquals("only send=1 asks", Launch.NewChat(text = "x"), link("talaria://new?text=x&send=true"))
        assertEquals("nothing to send", Launch.NewChat(), link("talaria://new?send=1"))
        val long = "a".repeat(2_001)
        assertEquals("too long to be read in a dialog: it waits in the field", Launch.NewChat(text = long), link("talaria://new?text=$long&send=1"))
    }

    @Test
    fun whatIsNotOneOfTheAppsLinksDoesNothing() {
        for (data in listOf(
            "talaria://chat/", "talaria://chat/../../etc", "talaria://chat/a/b", "talaria://chat/has%20space", "talaria://chat/${"x".repeat(500)}",
            "talaria://bot/", "talaria://bot/..", "talaria://bot/.hidden", "talaria://bot/a/b", "talaria://settings", "talaria://new/extra",
            "https://example.com/chat/abc", "talaria:", "not a link at all", "intent://chat/abc",
        )) {
            assertNull(data, link(data))
        }
    }

    @Test
    fun theAppsOwnIntentsNameAChatAndWhatGoesWithIt() {
        val extras = mapOf(LaunchExtras.CHAT to "abc123", LaunchExtras.TITLE to "Trip plans", LaunchExtras.PROFILE to "alice", LaunchExtras.ROOM to "false")
        assertEquals("a notification", Launch.Chat("abc123", "Trip plans", "alice"), parseLaunch(null, null, extras))
        assertEquals("the captured dashboard default survives a profile switch", Launch.Chat("abc123", "Trip plans", ""),
            parseLaunch(null, null, extras + (LaunchExtras.PROFILE to "")))
        assertEquals("a group chat's", Launch.Chat("r-1", "Room", room = true), parseLaunch(null, null, mapOf(LaunchExtras.CHAT to "r-1", LaunchExtras.TITLE to "Room", LaunchExtras.ROOM to "true")))
        assertEquals("a shortcut: the link and the extras agree", Launch.Chat("abc123", "Trip plans", "alice"), link(chatLink("abc123"), extras))
        assertEquals("extras about another chat add nothing to a link", Launch.Chat("other"), link(chatLink("other"), extras))
        assertEquals("shared to a chat", Launch.Chat("abc123", incoming = "tok-1"), parseLaunch(null, null, mapOf(LaunchExtras.CHAT to "abc123", LaunchExtras.INCOMING to "tok-1")))
        assertEquals("shared to a new chat", Launch.NewChat(incoming = "tok-1"), parseLaunch(null, null, mapOf(LaunchExtras.INCOMING to "tok-1")))
        assertNull("an id that could be a path is no id", parseLaunch(null, null, mapOf(LaunchExtras.CHAT to "../x")))
        assertNull("the launcher's plain start", parseLaunch("android.intent.action.MAIN", null, emptyMap()))
        val report = mapOf(LaunchExtras.REPORT to "run-1", LaunchExtras.TITLE to "Morning brief", LaunchExtras.DASHBOARD to "d-1")
        assertEquals("a scheduled report's notification", Launch.Report("run-1", "Morning brief", null, "d-1"), parseLaunch(null, null, report))
        assertEquals("in a bot's inbox", Launch.Report("run-1", "Morning brief", "alice", "d-1"), parseLaunch(null, null, report + (LaunchExtras.PROFILE to "alice")))
        assertNull("a link from outside names no report", link("talaria://report/run-1"))
        val inbox = mapOf(LaunchExtras.PRIVATE_INBOX to "true")
        assertNull(parseLaunch(null, null, inbox))
        assertEquals(Launch.PrivateInbox("d-1"), parseLaunch(null, null, inbox + (LaunchExtras.DASHBOARD to "d-1")))
        assertEquals("the summary of the app's notifications", Launch.Notifications, parseLaunch(null, null, mapOf(LaunchExtras.NOTIFICATIONS to "true")))
        assertNull("a plain start says nothing of the list", parseLaunch(null, null, mapOf(LaunchExtras.NOTIFICATIONS to "false")))
    }

    @Test
    fun aShortcutOpensItsChatOnlyForTheAccountAndProfileItWasMadeFor() {
        val id = shortcutId("https://hermes\nme\ndefault", "abc123")
        assertEquals("abc123", chatOfShortcut(id, "https://hermes\nme\ndefault"))
        assertNull("another profile", chatOfShortcut(id, "https://hermes\nme\nwork"))
        assertNull("signed out", chatOfShortcut(id, ""))
        assertNull(chatOfShortcut("new_chat", "https://hermes\nme\ndefault"))
        assertEquals("the same chat gets the same shortcut every time", id, shortcutId("https://hermes\nme\ndefault", "abc123"))
    }

    @Test
    fun whatWaitsInTheInboxIsHandedOutOnce() {
        val inbox = Inbox()
        val first = inbox.put(Incoming(text = "one"))
        val second = inbox.put(Incoming(text = "two"))
        assertEquals("two shares do not mix", "two", inbox.take(second)!!.text)
        assertEquals("one", inbox.take(first)!!.text)
        assertNull("a screen made again does not get it twice", inbox.take(first))
        assertNull(inbox.take("no-such-token"))
        // What nobody came for does not pile up.
        val tokens = (1..6).map { inbox.put(Incoming(text = "n$it")) }
        assertNull(inbox.take(tokens.first()))
        assertEquals("n6", inbox.take(tokens.last())!!.text)
    }

    @Test
    fun sharedWordsBecomeTheDraftOrAFileWhenThereAreTooMany() {
        assertEquals(SharedText.Draft("https://example.com"), sharedText("https://example.com", null))
        assertEquals("a page's title goes above its link", SharedText.Draft("Example Domain\nhttps://example.com"), sharedText(" https://example.com ", "Example Domain"))
        assertEquals("unless the text says it already", SharedText.Draft("Example Domain https://example.com"), sharedText("Example Domain https://example.com", "Example Domain"))
        assertEquals(SharedText.Draft("Only a subject"), sharedText(null, "Only a subject"))
        assertEquals(SharedText.None, sharedText("  ", ""))
        assertTrue(sharedText("x".repeat(MAX_SHARED_TEXT), null) is SharedText.Draft)
        val long = sharedText("x".repeat(MAX_SHARED_TEXT + 1), null) as SharedText.AsFile
        assertEquals("shared.txt" to MAX_SHARED_TEXT + 1, long.name to long.text.length)
    }

    @Test
    fun onlyGrantedAddressesAreReadAndNamesFromOtherAppsAreCleaned() {
        val own = setOf("me.zerot2.talaria.debug.files")
        assertTrue(isSharedAddressAccepted("content", "media", own))
        assertTrue(isSharedAddressAccepted("content", "10@media", own))
        for (provider in listOf(null, "", own.single(), "0@${own.single()}")) {
            assertFalse(isSharedAddressAccepted("content", provider, own))
        }
        for (scheme in listOf(null, "file", "http")) {
            assertFalse(isSharedAddressAccepted(scheme, "media", own))
        }
        assertEquals("passwd", sharedFileName("../../etc/passwd"))
        assertEquals("b.txt", sharedFileName("a\\b.txt"))
        assertEquals("report.pdf", sharedFileName("re\u0000port\n.pdf"))
        assertEquals("env", sharedFileName(".env"))
        assertEquals(120, sharedFileName("n".repeat(300) + ".txt").length)
        assertEquals("file", sharedFileName("///"))
    }
}
