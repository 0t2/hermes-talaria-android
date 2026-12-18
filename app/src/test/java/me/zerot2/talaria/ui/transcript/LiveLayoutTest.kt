package me.zerot2.talaria.ui.transcript

import me.zerot2.talaria.chat.AgentItem
import me.zerot2.talaria.chat.AssistantItem
import me.zerot2.talaria.chat.LiveSnapshot
import me.zerot2.talaria.chat.NoticeItem
import me.zerot2.talaria.chat.Reaction
import me.zerot2.talaria.chat.StoredTrace
import me.zerot2.talaria.chat.ToolItem
import me.zerot2.talaria.chat.TranscriptItem
import me.zerot2.talaria.chat.UserItem
import me.zerot2.talaria.chat.UserTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class LiveLayoutTest {
    private fun user(key: String, text: String, time: Double = 0.0, tag: UserTag = UserTag.None) =
        UserItem(key, text, emptyList(), tag = tag, time = time)

    private fun reply(key: String, text: String, time: Double = 0.0, storedRow: Long? = null, failed: Boolean = false) =
        AssistantItem(key, text, "", failed, time = time, storedRow = storedRow)

    private fun tool(key: String, result: String? = "ok") = ToolItem(key, "terminal", "", "sleep 1", "", result)

    private fun layout(stored: List<TranscriptItem>, live: List<TranscriptItem>, traces: Map<String, StoredTrace>) =
        layOver(StoredHistory(stored), LiveSnapshot(items = live, traces = traces))

    private val earlier = listOf(user("m2", "Original", 10.0), reply("m3", "Original reply", 11.0))

    @Test fun reenteringBeforeHistoryCatchesUpKeepsBothInputsOnce() {
        val start = user("resumed1", "Original")
        val steer = user("resumed2", "More", tag = UserTag.Steered)
        val replay = listOf(tool("tc"), reply("live", "Updated"))
        val live = LiveSnapshot(items = replay, running = true, coversOpenTurn = true,
            resumedInputs = listOf(start, steer), resumedAfter = 1)
        val previous = StoredHistory(earlier, unfinished = false)
        assertEquals(earlier + listOf(start, steer), layOver(previous, live.copy(items = emptyList())))
        assertEquals(earlier + listOf(start, replay[0], steer, replay[1]), layOver(previous, live))
        val saved = earlier + listOf(start.copy(key = "m4"), replay[0], steer.copy(key = "m6"))
        assertEquals(saved + replay[1], layOver(StoredHistory(saved), live))
        val repeated = live.copy(resumedInputs = listOf(start, steer, steer.copy(key = "again")))
        val result = layOver(StoredHistory(saved), repeated)
        assertEquals(2, result.filterIsInstance<UserItem>().count { it.tag == UserTag.Steered })
        assertEquals(saved, layOver(StoredHistory(saved), live.copy(items = emptyList(), coversOpenTurn = false)))
    }

    @Test fun aTurnTheReceiptNamedTakesTheStoredPlacesOnce() {
        val stored = earlier + listOf(user("m4", "Hello there", 20.0), reply("m5", "Looking.", 21.0), tool("tc1"),
            reply("m7", "Done", 22.0).copy(reactions = listOf(Reaction("👍"))))
        val live = listOf(user("live0", "Hello there"), reply("live1", "Looking."), tool("tc1", result = null), reply("live2", "Done", storedRow = 7))
        val turn = setOf(4L, 5L, 6L, 7L)
        val shown = layout(stored, live, mapOf(
            "live0" to StoredTrace(row = 4, after = 3),
            "live1" to StoredTrace(rows = turn),
            "live2" to StoredTrace(row = 7, rows = turn),
        ))
        assertEquals(listOf("m2", "m3", "m4", "m5", "tc1", "m7"), shown.map { it.key })
        // The stored row's time and reactions go with the live message that stands for it.
        assertEquals(20.0, (shown[2] as UserItem).time, 0.0)
        assertEquals(listOf(Reaction("👍")), (shown[5] as AssistantItem).reactions)
        // A tool call keeps the stored result when the live one has none.
        assertEquals("ok", (shown[4] as ToolItem).result)
    }

    @Test fun extraCardsFollowTheirOwnReceiptEvenWhenStoredPositionsRunBackwards() {
        val history = StoredHistory(earlier + listOf(user("m4", "Question"), reply("m5", "Answer")))
        fun card(key: String) = NoticeItem(key, "notice", key)
        val live = listOf(card("a"), card("b"), reply("last", "New", storedRow = 5),
            card("c"), reply("first", "Old", storedRow = 3), card("d"), card("e"))
        val shown = layOver(history, LiveSnapshot(items = live))
        assertEquals(listOf("m2", "c", "m3", "m4", "a", "b", "m5", "d", "e"), shown.map { it.key })
        assertEquals(listOf("Old", "New"), shown.filterIsInstance<AssistantItem>().map { it.text })
        assertEquals(listOf("d", "m5", "b"), shown.subList(5, 8).asReversed().map { it.key })
        val copied = shown.toList()
        for (end in 0..shown.size) {
            val prefix = shown.subList(0, end)
            assertEquals(copied.take(end), prefix)
            assertEquals(prefix, copied.take(end))
            assertEquals(copied.take(end).hashCode(), prefix.hashCode())
            assertThrows(IndexOutOfBoundsException::class.java) { prefix[end] }
        }
    }

    @Test fun equalListsMayComeFromDifferentReceiptsOrDifferentHistoryReads() {
        val history = StoredHistory(earlier)
        fun shown(item: TranscriptItem, base: StoredHistory = history) =
            layOver(base, LiveSnapshot(items = listOf(item)))
        val question = user("m2", "Original")
        val reply = reply("m3", "Original reply")
        val same = listOf(earlier, shown(question), shown(question.copy()), shown(reply), shown(reply, StoredHistory(earlier.toList())))
        for (a in same) for (b in same) {
            assertEquals(a, b)
            assertEquals(a.hashCode(), b.hashCode())
        }
        val edited = shown(question.copy(text = "Changed"))
        assertNotEquals(shown(question), edited)
        assertNotEquals(edited.subList(0, 1), shown(question).subList(0, 1))
        assertEquals(earlier, shown(question))
    }

    @Test fun reactionOverridesUseTheVisibleKeyAndDoNotChangeAnEarlierSnapshot() {
        val old = listOf(Reaction("👍"))
        val fresh = listOf(Reaction("❤️"))
        val history = StoredHistory(listOf(user("m2", "Question"), reply("m3", "Partial").copy(reactions = old)))
        val saved = reply("live", "Complete", storedRow = 3)
        val next = reply("next", "New")
        val live = LiveSnapshot(items = listOf(saved, next))
        val reactions = mutableMapOf("m2" to fresh, "m3" to emptyList(), "live" to old, "next" to fresh)
        val shown = layOver(history, live, reactions)
        reactions.clear()
        assertEquals(listOf(user("m2", "Question").copy(reactions = fresh), saved.copy(key = "m3"),
            next.copy(reactions = fresh)), shown)
        assertEquals(old, (layOver(history, live, reactions)[1] as AssistantItem).reactions)
        assertEquals(fresh, (layOver(history, LiveSnapshot(), mapOf("m3" to fresh))[1] as AssistantItem).reactions)
    }

    @Test fun reactionsDoNotRestoreAHiddenReplayRowOrRequireAStoredMessage() {
        val asked = user("m2", "Question")
        val history = StoredHistory(listOf(asked, reply("m3", "Partial")))
        val answer = reply("live", "New")
        val replay = LiveSnapshot(items = listOf(answer), coversOpenTurn = true, openPrompt = asked.text)
        val reactions = mapOf("m3" to listOf(Reaction("👍")), "live" to listOf(Reaction("❤️")))
        val expected = answer.copy(reactions = reactions.getValue("live"))
        assertEquals(listOf(asked, expected), layOver(history, replay, reactions))
        assertEquals(listOf(expected), layOver(StoredHistory(emptyList()), replay, reactions))
    }

    @Test fun aReplyNotStoredYetStaysAtTheEnd() {
        val stored = earlier + user("m4", "Hello there", 20.0)
        val live = listOf(user("live0", "Hello there"), reply("live1", "Done", storedRow = 6))
        val shown = layout(stored, live, mapOf("live0" to StoredTrace(row = 4), "live1" to StoredTrace(row = 6, rows = setOf(4L, 5L, 6L))))
        assertEquals(listOf("m2", "m3", "m4", "live1"), shown.map { it.key })
    }

    @Test fun whatIsNeverStoredStaysWhereItHappened() {
        val stored = earlier + listOf(user("m4", "first", 20.0), reply("m5", "one", 21.0), user("m6", "second", 30.0), reply("m7", "two", 31.0))
        // The failed reply here is one Hermes did not store (it stores none for a context overflow), so nothing traces it.
        val live = listOf(
            user("live0", "first"), reply("live1", "one", storedRow = 5),
            NoticeItem("live2", "interrupted", ""), AgentItem("asa-0", "Find A", "running"),
            reply("live3", "Context too long", failed = true), NoticeItem("live4", "turn_failure", ""),
            user("live5", "later", tag = UserTag.Dropped),
            user("live6", "second"), reply("live7", "two", storedRow = 7),
            NoticeItem("live8", "turn_outcome", "Check"),
        )
        val shown = layout(stored, live, mapOf(
            "live0" to StoredTrace(row = 4), "live1" to StoredTrace(row = 5, rows = setOf(4L, 5L)),
            "live6" to StoredTrace(row = 6), "live7" to StoredTrace(row = 7, rows = setOf(6L, 7L)),
        ))
        assertEquals(listOf("m2", "m3", "m4", "m5", "live2", "asa-0", "live3", "live4", "live5", "m6", "m7", "live8"), shown.map { it.key })
    }

    @Test fun aFailedReplyStandsForTheFailedEndHermesStoredInItsOwnWords() {
        val notice = reply("m5", "Your request was not processed.", 21.0, failed = true)
        val stored = earlier + listOf(user("m4", "Hello there", 20.0), notice)
        val live = listOf(user("live0", "Hello there"), reply("live1", "Rate limited", failed = true), NoticeItem("live2", "turn_failure", ""))
        // By the receipt's rows (Hermes sends one with status=error too) or, without one, by being newer than the turn's start.
        for (trace in listOf(StoredTrace(rows = setOf(4L, 5L)), StoredTrace(after = 3))) {
            val shown = layout(stored, live, mapOf("live0" to StoredTrace(row = 4), "live1" to trace))
            assertEquals(trace.toString(), listOf("m2", "m3", "m4", "m5", "live2"), shown.map { it.key })
            assertEquals(1, shown.count { it is AssistantItem && it.failed })
        }
        // A failure stored before this turn is another one.
        val older = listOf(user("m2", "Original", 10.0), reply("m3", "Your request was not processed.", 11.0, failed = true))
        val shown = layout(older + user("m4", "Hello there", 20.0), live, mapOf("live0" to StoredTrace(row = 4), "live1" to StoredTrace(after = 3)))
        assertEquals(listOf("m2", "m3", "m4", "live1", "live2"), shown.map { it.key })
        // A failed reply never stands for one that did not fail, nor the other way round.
        val answered = layout(earlier + listOf(user("m4", "Hello there", 20.0), reply("m5", "Rate limited", 21.0)), live,
            mapOf("live0" to StoredTrace(row = 4), "live1" to StoredTrace(rows = setOf(4L, 5L))))
        assertEquals(listOf("m2", "m3", "m4", "m5", "live1", "live2"), answered.map { it.key })
    }

    private val refused = listOf(user("live0", "@big.txt summarise"), reply("live1", "Context injection refused.", failed = true),
        user("live2", "Try again"), reply("live3", "Rate limited", failed = true))
    private val refusedThenStored = earlier + listOf(user("m4", "@big.txt summarise", 20.0), user("m5", "Try again", 30.0),
        reply("m6", "Your request was not processed.", 31.0, failed = true))

    private fun failures(shown: List<TranscriptItem>) = shown.filter { it is AssistantItem && it.failed }.map { it.key to (it as AssistantItem).text }

    @Test fun aFailureThatStoredNothingNeverTakesALaterTurnsStoredFailure() {
        // Turn 1 failed before Hermes stored anything ("Context injection refused."); turn 2 failed at
        // the provider, and Hermes stored that failure. With a receipt for turn 2:
        val shown = layout(refusedThenStored, refused, mapOf(
            "live0" to StoredTrace(row = 4, after = 3), "live1" to StoredTrace(after = 3),
            "live2" to StoredTrace(row = 5, after = 4), "live3" to StoredTrace(rows = setOf(5L, 6L)),
        ))
        assertEquals(listOf("m2", "m3", "m4", "live1", "m5", "m6"), shown.map { it.key })
        assertEquals(listOf("live1" to "Context injection refused.", "m6" to "Rate limited"), failures(shown))
        // With no receipt at all, also when the second message was sent before the first failure was
        // read (its newest row is from before turn 1), or a message waits behind the second turn.
        for (heldAtSecond in listOf(4L, 3L)) {
            for (live in listOf(refused, refused + user("live4", "Q", tag = UserTag.Queued))) {
                val bare = layout(refusedThenStored, live, mapOf("live0" to StoredTrace(after = 3), "live1" to StoredTrace(after = 3),
                    "live2" to StoredTrace(after = heldAtSecond), "live3" to StoredTrace(after = heldAtSecond), "live4" to StoredTrace(after = 4)))
                assertEquals("$heldAtSecond $live", listOf("live1" to "Context injection refused.", "m6" to "Rate limited"), failures(bare))
                assertEquals(listOf("m2", "m3", "m4", "live1", "m5", "m6"), bare.map { it.key }.take(6))
            }
        }
    }

    @Test fun aFailureWithAMessageQueuedBehindItStandsForItsOwnRow() {
        val stored = earlier + listOf(user("m4", "Hello there", 20.0), reply("m5", "Your request was not processed.", 21.0, failed = true))
        // The queued message was sent before the failure was stored, so the newest row it knew is older.
        val live = listOf(user("live0", "Hello there"), reply("live1", "Rate limited", failed = true), user("live2", "Q", tag = UserTag.Queued))
        val shown = layout(stored, live, mapOf("live0" to StoredTrace(after = 3), "live1" to StoredTrace(after = 3), "live2" to StoredTrace(after = 4)))
        assertEquals(listOf("m2", "m3", "m4", "m5", "live2"), shown.map { it.key })
        assertEquals(listOf("m5" to "Rate limited"), failures(shown))
    }

    @Test fun twoStoredFailuresWithoutReceiptsPairInOrderEvenWhenSentQuickly() {
        val stored = earlier + listOf(user("m4", "a", 20.0), reply("m5", "Your request was not processed.", 21.0, failed = true),
            user("m6", "b", 30.0), reply("m7", "Your request was not processed.", 31.0, failed = true))
        val live = listOf(user("live0", "a"), reply("live1", "First error", failed = true), user("live2", "b"), reply("live3", "Second error", failed = true))
        // The second message left before the first failure was read: both turns began after row 3.
        val shown = layout(stored, live, live.associate { it.key to StoredTrace(after = 3) })
        assertEquals(listOf("m2", "m3", "m4", "m5", "m6", "m7"), shown.map { it.key })
        assertEquals(listOf("m5" to "First error", "m7" to "Second error"), failures(shown))
    }

    @Test fun aFailureNeverTakesTheFailureOfATurnSentFromElsewhere() {
        // The phone's turn failed; the user went on on the web, and that turn failed as well.
        val stored = earlier + listOf(user("m4", "Hello there", 20.0), reply("m5", "Your request was not processed.", 21.0, failed = true),
            user("m6", "hi", 30.0), reply("m7", "Your request was not processed.", 31.0, failed = true))
        val live = listOf(user("live0", "Hello there"), reply("live1", "Rate limited", failed = true))
        val shown = layout(stored, live, mapOf("live0" to StoredTrace(after = 3), "live1" to StoredTrace(after = 3)))
        assertEquals(listOf("m2", "m3", "m4", "m5", "m6", "m7"), shown.map { it.key })
        assertEquals(listOf("m5" to "Rate limited", "m7" to "Your request was not processed."), failures(shown))
    }

    @Test fun aFailureWhoseMessageIsNotPlacedStandsForNothing() {
        // A skill command is stored as the prompt it expands to, so its bubble reads otherwise.
        val stored = earlier + listOf(user("m4", "hello", 20.0), reply("m5", "Your request was not processed.", 21.0, failed = true),
            user("m6", "Use the skill: summarise the notes", 30.0), reply("m7", "Your request was not processed.", 31.0, failed = true))
        val live = listOf(user("live0", "hello"), reply("live1", "First error", failed = true),
            user("live2", "/myskill"), reply("live3", "Second error", failed = true))
        val shown = layout(stored, live, live.associate { it.key to StoredTrace(after = 3) })
        assertEquals(listOf("m5" to "First error", "m7" to "Your request was not processed.", "live3" to "Second error"), failures(shown))
    }

    @Test fun aFailureIsPlacedByTheMessageThatStartedItsTurnNotByASteer() {
        // The steer never reached the failed turn: Hermes stored it as the next turn's message.
        val turn = listOf(user("m4", "Hello there", 20.0), reply("m5", "Your request was not processed.", 21.0, failed = true),
            user("m6", "And the other one", 30.0))
        val asked = listOf(user("live0", "Hello there"), user("live1", "And the other one", tag = UserTag.Steered),
            reply("live2", "Rate limited", failed = true))
        // The steer's turn answered.
        val answered = layout(earlier + turn + reply("m7", "Done", 31.0), asked + reply("live3", "Done"),
            mapOf("live0" to StoredTrace(after = 3), "live1" to StoredTrace(after = 3), "live2" to StoredTrace(after = 3), "live3" to StoredTrace(after = 3)))
        assertEquals(listOf("m2", "m3", "m4", "m5", "m6", "m7"), answered.map { it.key })
        assertEquals(listOf("m5" to "Rate limited"), failures(answered))
        // The steer's turn failed too: the first failure keeps to its own turn.
        val failed = layout(earlier + turn + reply("m7", "Your request was not processed.", 31.0, failed = true),
            asked + reply("live3", "Provider down", failed = true),
            mapOf("live0" to StoredTrace(after = 3), "live1" to StoredTrace(after = 3), "live2" to StoredTrace(after = 3), "live3" to StoredTrace(after = 3)))
        assertEquals("m5" to "Rate limited", failures(failed).first())
        assertEquals("m7" to "Your request was not processed.", failures(failed)[1])
    }

    @Test fun aStoredFailureTwoTurnsCouldOwnIsLeftToNeither() {
        // Nothing says which turn's messages are stored where (none is stored yet), and either
        // failure could be the stored one: show both rather than move one into the other turn.
        val stored = earlier + reply("m5", "Your request was not processed.", 21.0, failed = true)
        val live = listOf(user("live0", "a"), reply("live1", "First error", failed = true), user("live2", "b"), reply("live3", "Second error", failed = true))
        val shown = layout(stored, live, mapOf("live1" to StoredTrace(after = 3), "live3" to StoredTrace(after = 3)))
        assertEquals(listOf("m5", "live1", "live3"), failures(shown).map { it.first })
    }

    private fun thinking(key: String, thought: String) = AssistantItem(key, "", thought, false)

    @Test fun thinkingBeforeAToolCallStandsForTheStoredReplyThatHoldsTheCall() {
        val stored = earlier + listOf(user("m4", "Hello there", 20.0), thinking("m5", "Let me check."), tool("tc1"), tool("tc2"), reply("m8", "Done", 22.0))
        val traces = mapOf("live0" to StoredTrace(row = 4), "live2" to StoredTrace(row = 8, rows = setOf(4L, 5L, 6L, 7L, 8L)))
        // The thinking as streamed need not read as the stored one does: the call it led to says which it is.
        val live = listOf(user("live0", "Hello there"), thinking("live1", "Let me check"), tool("tc1", null), tool("tc2", null),
            reply("live2", "Done", storedRow = 8))
        val shown = layout(stored, live, traces)
        assertEquals(listOf("m2", "m3", "m4", "m5", "tc1", "tc2", "m8"), shown.map { it.key })
        assertEquals(1, shown.count { it is AssistantItem && it.reasoning.isNotEmpty() })
        // Thinking whose call is not stored, or not right after a stored reply, stands for nothing by the call.
        val apart = layout(earlier + listOf(user("m4", "Hello there", 20.0), thinking("m5", "Earlier"), tool("tc0"), tool("tc1")), live, emptyMap())
        assertEquals(listOf("m2", "m3", "m4", "m5", "tc0", "live0", "live1", "tc1", "tc2", "live2"), apart.map { it.key })
    }

    @Test fun thinkingWithNoCallAfterItStandsForTheSameThinkingAmongTheTurnsRows() {
        val stored = earlier + listOf(user("m4", "Hello there", 20.0), thinking("m5", "Let me check."), reply("m6", "Done", 22.0))
        val live = listOf(user("live0", "Hello there"), thinking("live1", "Let me check."), NoticeItem("live2", "notice", "Heads up"),
            reply("live3", "Done", storedRow = 6))
        val turn = setOf(4L, 5L, 6L)
        val shown = layout(stored, live, mapOf("live0" to StoredTrace(row = 4), "live1" to StoredTrace(rows = turn), "live3" to StoredTrace(row = 6, rows = turn)))
        assertEquals(listOf("m2", "m3", "m4", "m5", "live2", "m6"), shown.map { it.key })
        // Thinking never stands for a reply's words that happen to read the same.
        val words = layout(earlier + listOf(user("m4", "Hello there", 20.0), reply("m5", "Let me check.", 21.0)), listOf(thinking("live1", "Let me check.")),
            mapOf("live1" to StoredTrace(rows = turn)))
        assertEquals(listOf("m2", "m3", "m4", "m5", "live1"), words.map { it.key })
    }

    @Test fun theSameWordsSentTwiceShowTwiceUntilBothAreStored() {
        val live = listOf(user("live0", "ok"), reply("live1", "Fine"), user("live2", "ok"), reply("live3", "Fine"))
        val traces = mapOf("live0" to StoredTrace(after = 3), "live1" to StoredTrace(after = 3),
            "live2" to StoredTrace(after = 3), "live3" to StoredTrace(after = 3))
        val one = layout(earlier + listOf(user("m4", "ok", 20.0), reply("m5", "Fine", 21.0)), live, traces)
        assertEquals(listOf("m2", "m3", "m4", "m5", "live2", "live3"), one.map { it.key })
        val both = layout(earlier + listOf(user("m4", "ok", 20.0), reply("m5", "Fine", 21.0), user("m6", "ok", 30.0), reply("m7", "Fine", 31.0)), live, traces)
        assertEquals(listOf("m2", "m3", "m4", "m5", "m6", "m7"), both.map { it.key })
        assertEquals(4, both.count { it is UserItem && it.text == "ok" } + both.count { it is AssistantItem && it.text == "Fine" })
    }

    @Test fun withoutAReceiptOnlyNewerRowsWithTheSameWordsCount() {
        // The same words stored before this was sent are another message.
        val stored = listOf(user("m2", "ok", 10.0), reply("m3", "Fine", 11.0))
        val live = listOf(user("live0", "ok"), reply("live1", "Fine"))
        val shown = layout(stored, live, mapOf("live0" to StoredTrace(after = 3), "live1" to StoredTrace(after = 3)))
        assertEquals(listOf("m2", "m3", "live0", "live1"), shown.map { it.key })
        // A receipt's rows limit the reply to its own turn.
        val scoped = layout(stored + reply("m5", "Fine", 21.0), live, mapOf("live1" to StoredTrace(rows = setOf(4L, 5L))))
        assertEquals(listOf("m2", "m3", "live0", "m5"), scoped.map { it.key })
    }

    @Test fun aMessageWithNothingKnownOfItsRowIsLeftAlone() {
        val stored = earlier + user("m4", "Hello there", 20.0)
        val live = listOf(user("live0", "Hello there"), user("live1", "waiting", tag = UserTag.Queued))
        assertEquals(listOf("m2", "m3", "m4", "live0", "live1"), layout(stored, live, emptyMap()).map { it.key })
    }

    @Test fun aSteerIsNotTheOpeningPromptEvenWhenItsTextMatches() {
        val prompt = user("m4", "Continue")
        val steer = user("m6", prompt.text, tag = UserTag.Steered)
        val history = StoredHistory(earlier + listOf(prompt, tool("t1"), steer, tool("t2")))
        for (asked in listOf(null, prompt.text)) {
            val live = LiveSnapshot(items = listOf(tool("t1"), tool("t2")), coversOpenTurn = true, openPrompt = asked)
            assertEquals(history.items, layOver(history, live))
            val withSteer = live.copy(items = listOf(tool("t1"), steer.copy(key = "live0"), tool("t2")))
            assertEquals(earlier + prompt + withSteer.items, layOver(history, withSteer))
        }
    }

    @Test fun aSteerReceiptCannotReplaceTheOpeningMessage() {
        val prompt = user("m4", "First")
        val steer = user("m5", "More", tag = UserTag.Steered)
        val history = StoredHistory(earlier + listOf(prompt, steer))
        val live = LiveSnapshot(items = listOf(steer.copy(key = "live0")),
            traces = mapOf("live0" to StoredTrace(row = 4, after = 3)))
        assertEquals(history.items, layOver(history, live))
    }

    @Test fun replayHidesToolAndReceiptMatchesOnlyUntilTheOpenTurnEnds() {
        val prompt = user("m4", "Check", 20.0)
        val history = StoredHistory(earlier + listOf(prompt, tool("tc1"), reply("m6", "Partial", 21.0)))
        val answer = reply("live1", "Done", storedRow = 6)
        val replay = LiveSnapshot(items = listOf(tool("tc1", result = null), answer),
            coversOpenTurn = true, openPrompt = prompt.text)
        assertEquals(earlier + prompt + replay.items, layOver(history, replay))

        val settled = layOver(history, replay.copy(coversOpenTurn = false))
        assertEquals(earlier + listOf(prompt, tool("tc1"), answer.copy(key = "m6", time = 21.0)), settled)
        assertEquals("Partial", (layOver(history, LiveSnapshot()).last() as AssistantItem).text)
    }

    @Test fun aReplyInProgressIsShownFromTheLiveSideAfterTheMessageItAnswers() {
        val stored = earlier + listOf(user("m4", "Hello there", 20.0), reply("m5", "Look", 21.0))
        val shown = layOver(StoredHistory(stored), LiveSnapshot(items = listOf(reply("live0", "Looking.")), coversOpenTurn = true, openPrompt = "Hello there"))
        assertEquals(listOf("m2", "m3", "m4", "live0"), shown.map { it.key })
    }
}
