package me.zerot2.talaria

import kotlinx.serialization.json.JsonPrimitive
import me.zerot2.talaria.chat.ApprovalRequest
import me.zerot2.talaria.chat.Link
import me.zerot2.talaria.chat.LiveSnapshot
import me.zerot2.talaria.chat.LiveState
import me.zerot2.talaria.chat.MessageRow
import me.zerot2.talaria.chat.PendingRequest
import me.zerot2.talaria.chat.SecretRequest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class ChatLiveGuardsTest {
    private val key = SecretRequest("key", "secret", "TALARIA_TEST_KEY", "")
    private val approval = ApprovalRequest("a", "q", "command", "expected", "", listOf("once", "deny"))
    private fun waiting(vararg requests: PendingRequest) =
        LiveState(Link.Ready, LiveSnapshot(pending = requests.toList(), running = true))

    @Test fun earlySkillRequestIsDeclinedAndCannotStandInForApproval() {
        val declined = mutableListOf<SecretRequest>()
        assertNull(testApproval(waiting(key), "expected") { declined.add(it) })
        assertEquals(listOf(key), declined)
        assertEquals(approval, testApproval(waiting(approval), "expected") { error("unexpected decline") })
        assertEquals(approval, testApproval(waiting(key, approval), "expected") { declined.add(it) })
        assertThrows(AssertionError::class.java) { testApproval(waiting(approval), "different") {} }
        assertThrows(AssertionError::class.java) { testApproval(waiting(key.copy(subject = "OTHER")), "expected") {} }
    }

    @Test fun aFullBotChatPageMustAdvanceByANewPromptAndReply() {
        fun row(id: Long, role: String, text: String) = MessageRow(id, role = role, content = JsonPrimitive(text))
        val size = me.zerot2.talaria.chat.ChatApi.MESSAGE_PAGE_SIZE
        val before = List(size) { i ->
            if (i % 2 == 0) row(i.toLong(), "user", "ping") else row(i.toLong(), "assistant", "pong")
        }
        val prompt = row(size.toLong(), "user", "ping")
        val answer = row(size + 1L, "assistant", "pong")
        val next = before.drop(2) + prompt + answer
        assertEquals(before.size, next.size)
        assertNewBotTurn(before, next, "ping", "pong")
        assertNewBotTurn(emptyList(), listOf(prompt, answer), "ping", "pong")
        assertThrows(AssertionError::class.java) { assertNewBotTurn(before, before, "ping", "pong") }
        assertThrows(AssertionError::class.java) { assertNewBotTurn(before, before + answer, "ping", "pong") }
        assertThrows(AssertionError::class.java) { assertNewBotTurn(before, before + prompt, "ping", "pong") }
        assertThrows(AssertionError::class.java) { assertNewBotTurn(before, next, "ping", "other") }
    }

    private val start = "The river runs down through the valley."
    private val full = start + " Along the river bank.".repeat(50)
    private fun reply(running: Boolean, reads: Int, text: String = full, reason: String = "stop", prompt: String = "river") =
        reconnectedReply(listOf(
            MessageRow(1, role = "user", content = JsonPrimitive(prompt)),
            MessageRow(2, role = "assistant", content = JsonPrimitive(text), finishReason = reason),
        ), "river", start, running, reads)

    @Test fun aTurnCompletedDuringTheOutageOnlyNeedsTheAttachRead() {
        assertEquals(full, reply(false, 1))
        assertEquals(full, reply(true, 2))
        assertThrows(AssertionError::class.java) { reply(false, 0) }
        assertThrows(AssertionError::class.java) { reply(true, 1) }
    }

    @Test fun idleCannotHideAnIncompleteOrUnrelatedAnswer() {
        assertThrows(AssertionError::class.java) { reply(false, 1, text = start) }
        assertThrows(AssertionError::class.java) { reply(false, 1, text = "Other " + full) }
        assertThrows(AssertionError::class.java) { reply(false, 1, reason = "interrupted") }
        assertThrows(AssertionError::class.java) { reply(false, 1, prompt = "another topic") }
    }
}
