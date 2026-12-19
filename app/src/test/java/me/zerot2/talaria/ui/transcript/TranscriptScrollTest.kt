package me.zerot2.talaria.ui.transcript

import me.zerot2.talaria.chat.AssistantItem
import me.zerot2.talaria.chat.UserItem
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranscriptScrollTest {
    @Test fun aDifferentPromptReleasesTheOpeningHoldOnlyAtTheBottom() {
        val initial = ReadingAnchor(0, 0, 2, atBottom = true, moving = false, turn = "m1")
        val next = initial.copy(count = 4, atBottom = false, turn = "m3")
        assertTrue(next.nextTurnAtBottom(initial))
        assertFalse(next.nextTurnAtBottom(initial.copy(atBottom = false)))
        assertFalse(next.copy(moving = true).nextTurnAtBottom(initial))
        assertFalse(next.copy(turn = "m1").nextTurnAtBottom(initial))
        assertFalse(next.nextTurnAtBottom(null))
    }

    @Test fun openLatestTextOrRestoreAnUnchangedReply() {
        val answer = AssistantItem("m2", "Long answer", "", false)
        val rows = transcriptRows(listOf(prompt, answer, answer.copy(key = "m3", text = "", reasoning = "thinking")))
        assertTrue(rows.readingTarget(null, 1) == ReadingTarget(2, 0))
        assertTrue(rows.readingTarget(ReadingPlace("m2", "m2", 321), 0) == ReadingTarget(1, 321))
        assertTrue(rows.readingTarget(ReadingPlace("m2", null), 0) == null)
        assertTrue(rows.readingTarget(ReadingPlace("m1", null), 0) == ReadingTarget(1, 0))
        assertTrue(transcriptRows(listOf(answer, prompt)).readingTarget(null, 0) == null)
    }

    @Test fun movingUpEvenASingleLinePausesFollowingUntilTheBottom() {
        assertTrue(scrollAction(true, false, false, false) == ScrollAction.Follow)
        assertTrue(scrollAction(true, true, false, false) == ScrollAction.Wait)
        assertTrue(scrollAction(true, true, true, false) == ScrollAction.Pause)
        assertTrue(scrollAction(true, false, true, true) == ScrollAction.Wait)
        assertTrue(scrollAction(true, true, false, true) == ScrollAction.Wait)
        assertTrue(scrollAction(false, true, false, true) == ScrollAction.Resume)
    }

    @Test fun aJumpDoesNotMistakeThePreviousDragForAReverseScrollOnTheFirstFrame() {
        assertTrue(scrollAction(true, true, true, false, automatic = true) == ScrollAction.Wait)
        assertTrue(scrollAction(true, true, true, false, automatic = false) == ScrollAction.Pause)
    }

    @Test fun aMovingTargetConvergesWithoutOvershootingAtDifferentRefreshRates() {
        for (fps in listOf(60, 90, 120)) {
            var top = 0
            var bottom = 32
            repeat(fps) { frame ->
                if (frame == fps / 8) bottom += 64
                val step = followStep(bottom - top, 1000f / fps).toInt()
                if (frame == 0) assertTrue(step in 1 until bottom)
                assertTrue(step in 0..(bottom - top))
                top += step
            }
            assertTrue(top == bottom)
        }
    }

    private val prompt = UserItem("live1", "Question", emptyList())
    private val sent = TranscriptState(items = listOf(prompt), running = true)

    @Test fun streamingAndSettlingALongReplyDoNotRequestAnotherScroll() {
        var previous = sent.scrollRequest()
        for (line in 1..80) {
            val reply = AssistantItem("live2", "more text\n".repeat(line), "", false)
            val next = sent.copy(items = listOf(prompt, reply)).scrollRequest()
            assertFalse(next.advances(previous))
            previous = next
        }
        val receipt = UserItem("m1", "Question", emptyList())
        val stored = sent.copy(items = listOf(receipt), running = false)
        assertFalse(stored.scrollRequest().advances(previous))
        assertFalse(stored.copy(items = listOf(receipt, AssistantItem("m2", "done", "", false)))
            .scrollRequest().advances(stored.scrollRequest()))
    }

    @Test fun sendingQueuingAndCommandsEachRequestOneScroll() {
        val empty = TranscriptState().scrollRequest()
        val initial = sent.scrollRequest()
        assertTrue(initial.advances(empty))
        assertFalse(initial.advances(initial))
        val queued = sent.copy(waiting = listOf(WaitingMessage("w1", "next"))).scrollRequest()
        assertTrue(queued.advances(initial))
        assertFalse(initial.advances(queued))
        val output = sent.copy(commandOutputs = listOf(CommandOutput("command1", "/help", "help"))).scrollRequest()
        assertTrue(output.advances(initial))
        assertFalse(output.advances(output))
    }
}
