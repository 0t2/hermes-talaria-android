package me.zerot2.talaria

import me.zerot2.talaria.chat.ApprovalRequest
import me.zerot2.talaria.chat.ClarifyQuestion
import me.zerot2.talaria.chat.ClarifyRequest
import me.zerot2.talaria.chat.SecretRequest
import me.zerot2.talaria.notify.RequestOffer
import me.zerot2.talaria.notify.acceptsFromNotification
import me.zerot2.talaria.notify.mark
import me.zerot2.talaria.notify.offerFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RequestOfferTest {
    private fun approval(command: String = "rm -rf build", choices: List<String> = listOf("once", "session", "always", "deny"), queue: String = "q1") =
        ApprovalRequest("7", queue, "command", command, "recursive delete", choices)

    private fun question(text: String = "Which branch?", choices: List<String> = emptyList(), multi: Boolean = false) =
        ClarifyRequest("8", listOf(ClarifyQuestion("q", text, choices, multi)))

    @Test
    fun aCommandIsAllowedOnceOrDeniedAndNeverForLonger() {
        val offer = offerFor(approval(), canRequireUnlock = true) as RequestOffer.Choices
        assertEquals(listOf("once", "deny"), offer.choices)
        assertEquals("rm -rf build\nrecursive delete", offer.body)
    }

    @Test
    fun withoutAWayToAskForTheLockACommandCanOnlyBeDenied() {
        assertEquals(listOf("deny"), (offerFor(approval(), canRequireUnlock = false) as RequestOffer.Choices).choices)
    }

    @Test
    fun aCommandTooLongToShowWholeIsNotAnsweredFromANotification() {
        val long = approval(command = "x".repeat(500))
        assertTrue(offerFor(long, canRequireUnlock = true) is RequestOffer.OpenOnly)
        assertFalse(acceptsFromNotification(long, "once"))
        // Nor is one whose command the server did not name.
        assertTrue(offerFor(approval(command = ""), canRequireUnlock = true) is RequestOffer.OpenOnly)
    }

    @Test
    fun onlyTheAnswersThatWereOfferedAreAccepted() {
        assertTrue(acceptsFromNotification(approval(), "once"))
        assertTrue(acceptsFromNotification(approval(), "deny"))
        assertFalse(acceptsFromNotification(approval(), "always"))
        assertFalse(acceptsFromNotification(approval(), "session"))
        assertFalse(acceptsFromNotification(approval(choices = listOf("deny")), "once"))
    }

    @Test
    fun oneQuestionWithAFewShortAnswersGetsButtons() {
        val request = question(choices = listOf("main", "develop"))
        assertEquals(RequestOffer.Choices("Which branch?", listOf("main", "develop")), offerFor(request, canRequireUnlock = true))
        assertTrue(acceptsFromNotification(request, "main"))
        assertFalse(acceptsFromNotification(request, "release"))
    }

    @Test
    fun withoutAWayToAskForTheLockAQuestionsAnswersAreNotButtons() {
        // A button answers at one touch, on a locked phone too: the question is shown, and the chat answers it.
        val request = question(choices = listOf("main", "develop"))
        assertEquals(RequestOffer.OpenOnly("Which branch?"), offerFor(request, canRequireUnlock = false))
        // Typing an answer is still offered: Android asks for the lock before a field in a notification can be typed into.
        assertEquals(RequestOffer.Text("Which branch?"), offerFor(question(), canRequireUnlock = false))
    }

    @Test
    fun pluginChoicesCanOnlyBeAnsweredInTheCommandViewer() {
        val request = question(choices = listOf("main", "develop")).copy(owner = "viewer-a")
        assertEquals(RequestOffer.OpenOnly("Which branch?"), offerFor(request, true))
        assertFalse(acceptsFromNotification(request, "main"))
        assertNotEquals(request.mark(), request.copy(owner = "viewer-b").mark())
    }

    @Test
    fun anOpenQuestionGetsAFieldAndABlankAnswerIsNotSent() {
        assertEquals(RequestOffer.Text("Which branch?"), offerFor(question(), canRequireUnlock = false))
        assertTrue(acceptsFromNotification(question(), "main"))
        assertFalse(acceptsFromNotification(question(), "  "))
    }

    @Test
    fun whatDoesNotFitAButtonRowNeedsTheChat() {
        assertTrue(offerFor(question(choices = listOf("a", "b", "c", "d")), false) is RequestOffer.OpenOnly)
        assertTrue(offerFor(question(choices = listOf("a".repeat(40))), false) is RequestOffer.OpenOnly)
        assertTrue(offerFor(question(choices = listOf("a", "b"), multi = true), false) is RequestOffer.OpenOnly)
        val two = ClarifyRequest("9", listOf(ClarifyQuestion("a", "One?", emptyList(), false), ClarifyQuestion("b", "Two?", emptyList(), false)))
        assertTrue(offerFor(two, false) is RequestOffer.OpenOnly)
        assertFalse(acceptsFromNotification(two, "x"))
    }

    @Test
    fun aPasswordIsNeverTypedIntoANotification() {
        val secret = SecretRequest("3", "sudo", "apt install jq", "")
        assertEquals(RequestOffer.OpenOnly(""), offerFor(secret, canRequireUnlock = true))
        assertFalse(acceptsFromNotification(secret, "hunter2"))
    }

    @Test
    fun aRequestIsKnownByWhatItAsksNotByItsNumberOnTheConnection() {
        assertEquals(approval().mark(), approval().copy(id = "99").mark())
        assertNotEquals(approval().mark(), approval(queue = "q2").mark())
        assertNotEquals(approval(queue = "").mark(), approval(command = "ls", queue = "").mark())
        assertEquals(question().mark(), question().copy(id = "1").mark())
        assertNotEquals(question().mark(), question(text = "Which tag?").mark())
        assertNotEquals(question(choices = listOf("a")).mark(), question(choices = listOf("b")).mark())
    }
}
