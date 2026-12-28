package me.zerot2.talaria.push

import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import me.zerot2.talaria.management.InboxEntry
import me.zerot2.talaria.notify.ReportMarks
import me.zerot2.talaria.notify.newReports
import me.zerot2.talaria.notify.pushedReport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PushMessagesTest {
    @Test fun privateRemindersAcceptOnlyTheFixedSignal() {
        val id = "a".repeat(24)
        val signal = "talaria.inbox.v1.$id"
        assertEquals(id, privateReminder(signal.encodeToByteArray()))
        for (bad in listOf(signal + "x", signal.drop(1), signal.replace(".", ":"), signal.uppercase(), signal + "\n")) {
            assertNull(privateReminder(bad.encodeToByteArray()))
        }
    }

    // Made up for the test: a key of 32 bytes and a pairing id, as Hermes answers a pairing with.
    private val key = ByteArray(32) { (it * 7 + 3).toByte() }
    private val pairing = PushPairing(installId = "a1b2c3d4e5f6", previewKey = Base64.getEncoder().encodeToString(key), relayUrl = "http://127.0.0.1:8377/p/default")

    /** A notification as the connector plugin seals it: the words inside, the kind and the session outside. */
    private fun sealed(
        kind: String = "delivery",
        source: String = "cron",
        body: String = "The scheduled check ran.",
        profile: String = "default",
        session: String = "cron_a6864ab62034_20261208_080000",
        subtitle: String = "Inbox report",
        installId: String = pairing.installId,
        with: ByteArray = key,
    ): ByteArray {
        val private = buildJsonObject {
            put("title", "Hermes")
            put("subtitle", subtitle)
            put("body", body)
            put("thread_id", session)
            putJsonObject("hermes") {
                put("profile", profile)
                put("session_id", session)
                put("kind", kind)
                put("source", source)
            }
            put("issued_at", 1_796_716_800)
        }.toString().encodeToByteArray()
        val nonce = ByteArray(12) { (it + 1).toByte() }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(with, "AES"), GCMParameterSpec(128, nonce))
        cipher.updateAAD("hermes-preview-v1:$installId".encodeToByteArray())
        val data = Base64.getEncoder().encodeToString(nonce + cipher.doFinal(private))
        return buildJsonObject {
            put("title", "Hermes Agent")
            put("body", "New activity. Open Hermes Agent to view.")
            put("kind", kind)
            putJsonObject("hermes") {
                put("session_id", session)
                putJsonObject("sealed") {
                    put("v", 1)
                    put("data", data)
                }
            }
        }.toString().encodeToByteArray()
    }

    @Test
    fun aSealedNotificationOpensWithItsPairing() {
        val preview = openPush(sealed(), listOf(pairing))
        assertNotNull(preview)
        assertEquals("delivery", preview!!.kind)
        assertEquals("Hermes", preview.title)
        assertEquals("Inbox report", preview.subtitle)
        assertEquals("The scheduled check ran.", preview.body)
        assertEquals("default", preview.profile)
        assertEquals("cron", preview.source)
        assertEquals("cron_a6864ab62034_20261208_080000", preview.sessionId)
    }

    @Test
    fun eachProfilesPairingIsTriedUntilOneOpensIt() {
        val alice = pairing.copy(installId = "ffff0000aaaa")
        val message = sealed(profile = "alice", installId = alice.installId)
        assertNull("the key is the same, the pairing it is bound to is not", openPush(message, listOf(pairing)))
        assertEquals("alice", openPush(message, listOf(pairing, alice))?.profile)
    }

    @Test
    fun whatWasNotSealedForThisPhoneIsNotBelieved() {
        assertNull("another key", openPush(sealed(with = ByteArray(32) { 9 }), listOf(pairing)))
        assertNull("no pairing kept", openPush(sealed(), emptyList()))
        assertNull("not JSON", openPush("hello".encodeToByteArray(), listOf(pairing)))
        assertNull("nothing sealed", openPush("""{"kind":"delivery","hermes":{"private_preview_unavailable":true}}""".encodeToByteArray(), listOf(pairing)))
        assertNull("too short to hold a nonce", openPush("""{"kind":"reply","hermes":{"sealed":{"v":1,"data":"AAAA"}}}""".encodeToByteArray(), listOf(pairing)))
        val tampered = sealed().decodeToString().let { it.replaceFirst("\"data\":\"", "\"data\":\"A") }
        assertNull("changed on the way", openPush(tampered.encodeToByteArray(), listOf(pairing)))
        assertNull("a key that is no key", openPush(sealed(), listOf(pairing.copy(previewKey = "%%%"))))
    }

    @Test
    fun whatIsLoggedOfAPairingOrANotificationHoldsNoSecret() {
        assertFalse(pairing.toString().contains(pairing.previewKey))
        assertFalse(pairing.toString().contains("127.0.0.1"))
        assertFalse(openPush(sealed(), listOf(pairing)).toString().contains("scheduled check"))
        assertFalse(PushSetup(enabled = true, endpoint = "https://ntfy.sh/upSecretTopic").toString().contains("upSecretTopic"))
    }

    private fun preview(kind: String = "delivery", source: String = "cron", body: String = "All quiet.", session: String = "cron_1", profile: String = "default") =
        PushPreview(kind, title = "Hermes", subtitle = "Morning brief", body = body, profile = profile, source = source, sessionId = session)

    @Test
    fun aScheduledRunBecomesAReportNamedAfterItsTask() {
        assertEquals(PushRoute.Report("default", "cron_1", "Morning brief", "All quiet."), routePush(preview()))
        assertEquals(PushRoute.Report("alice", "cron_1", "Morning brief", "All quiet."), routePush(preview(profile = "alice")))
    }

    @Test
    fun aReplyGoesToItsChat() {
        assertEquals(PushRoute.Reply("default", "20261208_abc", "Hermes", "Done."), routePush(preview(kind = "reply", source = "gui", body = "Done.", session = "20261208_abc")))
    }

    @Test
    fun whatWasSentToThePhoneOnPurposeIsShownWithOrWithoutAChat() {
        assertEquals(PushRoute.Message("default", "", "Hermes", "test"), routePush(preview(source = "", body = "test", session = "")))
        assertEquals(PushRoute.Message("default", "cron_1", "Hermes", "Deployed."), routePush(preview(source = "webhook", body = "Deployed.")))
        for (body in listOf("", " ", "[SILENT]")) assertTrue(routePush(preview(source = "", body = body)) is PushRoute.Ignored)
    }

    @Test
    fun aRunThatHadNothingToSayIsDropped() {
        for (body in listOf("[SILENT]", " [silent] nothing new today", "NO_REPLY", "no reply", "SILENT")) {
            assertTrue(body, routePush(preview(body = body)) is PushRoute.Ignored)
            assertTrue(body, routePush(preview(kind = "reply", source = "gui", body = body)) is PushRoute.Ignored)
        }
        assertTrue("a report that only mentions silence is still one", routePush(preview(body = "Silent night: nothing failed.")) is PushRoute.Report)
    }

    @Test
    fun otherKindsAreLeftAloneAndTheLogSaysOnlyWhichKind() {
        for (kind in listOf("approval", "clarify")) {
            val asked = routePush(preview(kind = kind, source = "gui", body = "rm -rf build/"))
            assertEquals(kind, PushRoute.Request("default", "cron_1", "Hermes", "rm -rf build/"), asked)
            assertTrue("$kind, with no chat to open", routePush(preview(kind = kind, session = "")) is PushRoute.Ignored)
        }
        for (kind in listOf("sudo", "secret", "input", "system", "turn_error", "credits")) {
            val route = routePush(preview(kind = kind, source = "gui", body = "rm -rf /tmp/secret-project"))
            assertTrue(kind, route is PushRoute.Ignored)
            assertFalse((route as PushRoute.Ignored).why.contains("secret-project"))
        }
        assertTrue("no session to open", routePush(preview(session = "")) is PushRoute.Ignored)
        assertTrue("no profile named", routePush(preview(profile = "")) is PushRoute.Ignored)
    }

    @Test
    fun theProfileInUseIsRecognisedByNameOrAsHermesOwn() {
        assertTrue(isProfileInUse(null, "default"))
        assertTrue(isProfileInUse("", "default"))
        assertFalse(isProfileInUse(null, "alice"))
        assertTrue(isProfileInUse("alice", "alice"))
        assertFalse(isProfileInUse("alice", "default"))
    }

    private val minute = 60_000L

    @Test
    fun aPushAboutAChatThatShowsNothingIsShown() {
        assertTrue(showsPush(needsAnswer = false, shown = null, twiceMillis = minute))
        assertTrue(showsPush(needsAnswer = true, shown = null, twiceMillis = minute))
    }

    @Test
    fun aReplyAnnouncedAMomentAgoIsNotAnnouncedAgainByItsPush() {
        assertFalse(showsPush(needsAnswer = false, shown = ShownChat(asks = false, ageMillis = 0), twiceMillis = minute))
        assertFalse(showsPush(needsAnswer = false, shown = ShownChat(asks = false, ageMillis = minute - 1), twiceMillis = minute))
        // An older notification is about an earlier reply: this one is news.
        assertTrue(showsPush(needsAnswer = false, shown = ShownChat(asks = false, ageMillis = minute), twiceMillis = minute))
        // Shown in the future, by a clock that was set back since: no reason to keep anything back.
        assertTrue(showsPush(needsAnswer = false, shown = ShownChat(asks = false, ageMillis = -5_000), twiceMillis = minute))
    }

    @Test
    fun thatTheAgentWaitsIsToldOverAReplyHoweverFresh() {
        assertTrue(showsPush(needsAnswer = true, shown = ShownChat(asks = false, ageMillis = 2_000), twiceMillis = minute))
        assertTrue(showsPush(needsAnswer = true, shown = ShownChat(asks = false, ageMillis = 10 * minute), twiceMillis = minute))
    }

    @Test
    fun aRequestShownWithItsAnswersIsNotReplacedByOneWithout() {
        assertFalse(showsPush(needsAnswer = true, shown = ShownChat(asks = true, ageMillis = 2_000), twiceMillis = minute))
        assertFalse(showsPush(needsAnswer = true, shown = ShownChat(asks = true, ageMillis = 10 * minute), twiceMillis = minute))
    }

    @Test
    fun aReplyTakesThePlaceOfARequestThatWasAnsweredElsewhere() {
        assertTrue(showsPush(needsAnswer = false, shown = ShownChat(asks = true, ageMillis = 2_000), twiceMillis = minute))
        assertTrue(showsPush(needsAnswer = false, shown = ShownChat(asks = true, ageMillis = 10 * minute), twiceMillis = minute))
    }

    private fun report(id: String, unread: Boolean = true) =
        InboxEntry(sessionId = id, jobId = "job", title = "Morning brief", preview = "All quiet.", deliveredAt = 1_000.0, running = false, unread = unread)

    @Test
    fun aPushedReportIsAnnouncedOnceAndNotAgainByTheInboxCheck() {
        val read = ReportMarks(mapOf("old" to 500.0))
        val pushed = pushedReport(read, ReportMarks(), "cron_1", now = 2_000.0)
        assertEquals("news: kept, to be announced now", mapOf("cron_1" to 2_000.0), pushed?.known)
        assertNull("the same push delivered twice", pushedReport(read, pushed!!, "cron_1", now = 2_001.0))

        // The alarm or the periodic check then reads the inbox, where the run is filed unread.
        val (news, marks) = newReports(read, listOf(report("cron_1"), report("old")), pushed.known.keys)
        assertTrue("already announced when it was pushed", news.isEmpty())
        assertTrue("and known from the inbox from now on", "cron_1" in marks.known)
    }

    @Test
    fun aReportTheInboxCheckFoundFirstIsNotAnnouncedAgainByItsPush() {
        val (news, marks) = newReports(ReportMarks(), listOf(report("cron_1")))
        assertEquals(listOf("cron_1"), news.map { it.sessionId })
        assertNull(pushedReport(marks, ReportMarks(), "cron_1", now = 2_000.0))
    }

    @Test
    fun aPushToAnInboxNeverReadIsStillNewsAndOtherReportsAreUntouched() {
        val pushed = pushedReport(null, ReportMarks(), "cron_1", now = 2_000.0)
        assertNotNull(pushed)
        // With the feature off nothing is kept as pushed, and the check announces as it always did.
        val (news, _) = newReports(ReportMarks(), listOf(report("cron_1"), report("cron_2")), pushed!!.known.keys)
        assertEquals(listOf("cron_2"), news.map { it.sessionId })
        assertEquals(listOf("cron_1", "cron_2"), newReports(ReportMarks(), listOf(report("cron_1"), report("cron_2"))).first.map { it.sessionId })
    }
}
