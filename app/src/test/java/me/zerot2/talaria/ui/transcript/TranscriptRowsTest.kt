package me.zerot2.talaria.ui.transcript

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import me.zerot2.talaria.chat.AgentItem
import me.zerot2.talaria.chat.AssistantItem
import me.zerot2.talaria.chat.ToolItem
import me.zerot2.talaria.chat.UserItem
import me.zerot2.talaria.chat.UserTag
import org.junit.Assert.*
import org.junit.Test

class TranscriptRowsTest {
    @Test fun messageDateUsesTheCalendarDayAcrossYearAndLeapDayBoundaries() {
        for (today in listOf(java.time.LocalDate.of(2026, 1, 1), java.time.LocalDate.of(2024, 3, 1))) {
            fun label(days: Long) = messageTimeText(today.minusDays(days), today, "10:42", "Yesterday") { "full date" }
            assertEquals("10:42", label(0))
            assertEquals("Yesterday 10:42", label(1))
            assertEquals("full date", label(2))
            assertEquals("full date", label(-1))
        }
    }

    private val user = UserItem("m1", "Question", emptyList())
    private val thought = AssistantItem("m2", "", "First thought", false)
    private val task = ToolItem("t1", "delegate_task", "", "", "{}", "Done")
    private val terminal = task.copy(key = "t3", name = "terminal")
    private val child = AgentItem("a1", "Look up a file", "completed")
    private val reply = AssistantItem("m4", "Answer", "Second thought", false)

    @Test fun commandBadgePreservesTheAliasTextArgumentsAndCursorPositions() {
        val text = AnnotatedString("  /Q　hello /tmp/file")
        val result = commandHighlight(SpanStyle()).filter(text)
        assertEquals(text.text, result.text.text)
        val badge = result.text.spanStyles.single()
        assertEquals("/Q", text.text.substring(badge.start, badge.end))
        for (offset in 0..text.length) {
            assertEquals(offset, result.offsetMapping.originalToTransformed(offset))
            assertEquals(offset, result.offsetMapping.transformedToOriginal(offset))
        }
    }

    @Test fun groupingOnlyTheLiveTurnGivesTheSameRowsEvenWithTrailingToolsAndQueuedMessages() {
        val earlier = listOf(user, reply, task)
        val current = listOf(user.copy(key = "m6"), thought, terminal, reply.copy(key = "live"), user.copy(key = "q", tag = UserTag.Queued))
        val items = joined(earlier, current)
        val start = latestTurnStart(items)
        assertEquals(earlier.size, start)
        val grouped = joined(transcriptRows(items.subList(0, start)), transcriptRows(items.subList(start, items.size)))
        assertEquals(transcriptRows(earlier + current), grouped)
        assertEquals(0, latestTurnStart(listOf(task, reply)))
    }

    @Test fun joinedSnapshotsCompareLikeOrdinaryListsAcrossDifferentSplits() {
        val history = listOf(user, reply)
        val flat = history + listOf(task, terminal)
        val combined = joined(history, listOf(task, terminal))
        val same = listOf(flat, combined, joined(history, listOf(task.copy(), terminal.copy())),
            joined(flat.take(1), flat.drop(1)), joined(emptyList(), flat), joined(flat, emptyList()))
        for (a in same) for (b in same) {
            assertEquals(a, b)
            assertEquals(a.hashCode(), b.hashCode())
        }
        for (start in 0..flat.size) for (end in start..flat.size) {
            assertEquals(flat.subList(start, end), combined.subList(start, end))
        }
        assertNotEquals(combined, joined(history, listOf(terminal, task)))
        assertThrows(IndexOutOfBoundsException::class.java) { combined[flat.size] }
    }

    @Test fun receiptsAreInlineOnlyForRecognizedWriteResults() {
        val card = task.copy(name = "kanban_create", arguments = """{"title":"Report","board":"ops","assignee":"bot"}""",
            result = """{"ok":true,"task_id":"t_1","status":"todo","gated":true,"gated_by":"t_2"}""")
        assertEquals(card, transcriptRows(listOf(card, terminal, reply)).first().message)
        assertEquals("t_2", (card.receipt as me.zerot2.talaria.chat.ToolReceipt.Task).waitingOn)
        for (other in listOf(card.copy(result = """{"ok":false}"""), card.copy(result = "{"),
            card.copy(name = "kanban_list"), card.copy(result = """{"ok":true,"task_id":".."}"""),
            card.copy(name = "cronjob_manage", arguments = """{"action":"list"}""", result = """{"success":true,"jobs":[]}"""),
            card.copy(name = "memory", arguments = """{"target":"user","action":"add"}""", result = """{"success":true}"""))) {
            assertEquals(TranscriptDetail.Tools, other.detailKind)
        }
    }

    @Test fun answeredClarificationsStayVisibleBetweenToolGroups() {
        val card = task.copy(key = "qa", name = "clarify", result = """{"responses":[
            {"question":"Where?","status":"answered","user_response":["Web","Android"]},
            {"question":"When?","status":"skipped","user_response":null},
            {"question":"Why?","status":"unanswered"}
        ]}""")
        val rows = transcriptRows(listOf(user, task, card, terminal, reply))
        assertEquals(listOf(user, null, card, reply), rows.map { it.message })
        assertEquals(listOf(task), rows[1].details)
        assertEquals(listOf(terminal, reply), rows.last().details)
        val answers = requireNotNull(card.clarification)
        assertEquals(listOf("Where?", "When?", "Why?"), answers.map { it.question })
        assertEquals(listOf("Web", "Android"), answers.first().answers)
        assertTrue(answers[1].skipped)
        assertFalse(answers[2].skipped)
        assertNull(card.copy(name = "terminal").clarification)
        assertNull(card.copy(running = true).clarification)
        for (result in listOf("{}", card.result!!.dropLast(1), card.result.replace("null", "false"),
            card.result.replace("unanswered", "unknown"), card.result.replace("Android", ""))) {
            assertEquals(TranscriptDetail.Tools, card.copy(result = result).detailKind)
        }
    }

    @Test fun consecutiveDetailsShareTheReplyRowButOpenSeparately() {
        val lastCommand = terminal.copy(key = "t4")
        val rows = transcriptRows(listOf(user, thought, task, terminal, child, lastCommand, reply))
        assertEquals(listOf(user, reply), rows.map { it.message })
        val answer = rows.last()
        assertEquals(listOf(thought, reply), answer.detailGroup(thought.key))
        assertEquals(listOf(task, child), answer.detailGroup(child.key))
        assertEquals(listOf(terminal, lastCommand), answer.detailGroup(lastCommand.key))
        assertTrue(answer.containsKey(thought.key))
    }

    @Test fun trailingDetailsStayInTheirOwnTurnAndRemainReachableDuringStreaming() {
        val next = user.copy(key = "m5")
        val partial = listOf(user, thought, task)
        val before = transcriptRows(partial).last()
        assertNull(before.message)
        assertEquals(listOf(task), before.detailGroup(task.key))
        val newTurn = transcriptRows(partial + next)
        assertEquals(before, newTurn[1])
        assertTrue(newTurn.first().details.isEmpty())
        assertTrue(newTurn.last().details.isEmpty())
        val finished = transcriptRows(partial + reply)
        assertEquals(listOf(task), finished.last().detailGroup(task.key))
    }

    @Test fun terminalStaysWithTheAssistantAcrossOtherToolsAndDoesNotCrossUserTurns() {
        val ordinary = task.copy(key = "read", name = "read_file")
        val nextUser = user.copy(key = "user2")
        val late = terminal.copy(key = "late")
        val rows = transcriptRows(listOf(user, terminal, ordinary, reply, late, nextUser))
        assertEquals(listOf(user, reply, nextUser), rows.map { it.message })
        assertEquals(listOf(terminal, late), rows[1].detailGroup(late.key))
        assertEquals(listOf(ordinary), rows[1].detailGroup(ordinary.key))
        assertTrue(rows.first().details.isEmpty())
        assertTrue(rows.last().details.isEmpty())
    }

    @Test fun orphanDetailsRemainVisibleAndMediaKeepsItsRowWithTheToolsBeforeIt() {
        val only = transcriptRows(listOf(thought, task, child, user)).first()
        assertNull(only.message)
        assertEquals(thought.key, only.key)
        assertTrue(only.containsKey(child.key))
        val tool = task.copy(key = "t2", name = "read_file")
        val media = thought.copy(media = listOf("photo.png"))
        val shown = transcriptRows(listOf(tool, media)).single()
        assertEquals(media, shown.message)
        assertEquals(listOf(tool), shown.detailGroup(tool.key))
        val failed = thought.copy(failed = true)
        assertEquals(failed, transcriptRows(listOf(failed)).single().message)
    }

    @Test fun everyToolIsFoldedIntoItsReplyAndNoneTakesARowOfItsOwn() {
        val first = ToolItem("t10", "execute_code", "", "import subprocess", "{}", "ok")
        val second = first.copy(key = "t11")
        val file = first.copy(key = "t12", name = "read_file")
        val rows = transcriptRows(listOf(user, first, second, terminal, file, reply))
        assertEquals(listOf(user, reply), rows.map { it.message })
        val answer = rows.last()
        assertEquals(listOf(first, second, file), answer.detailGroup(second.key))
        assertEquals(listOf(terminal), answer.detailGroup(terminal.key))
        // While the reply has not come, they wait in a row of their own that is nothing but the small sign.
        val waiting = transcriptRows(listOf(user, first, second)).last()
        assertNull(waiting.message)
        assertEquals(listOf(first, second), waiting.detailGroup(first.key))
    }

    @Test fun pinReviewShowsBothStoredMatchesWithTheirPromptAndNeverSelectsForTheUser() {
        val items = listOf(
            UserItem("m1", "First question", emptyList()),
            AssistantItem("m2", "Same words", "", false),
            UserItem("m3", "Second question", emptyList()),
            AssistantItem("m4c0", "Same words", "", false),
            AssistantItem("m4", "More with Same words inside", "", false),
            AssistantItem("m5", "Same words", "", true),
            AssistantItem("live1", "Same words", "", false),
        )
        val pin = ReplyPin("live9", "Same words")
        val whole = pinReviewCandidates(pin, items)
        assertEquals(listOf("m4c0", "m2"), whole.map { it.reply.key })
        assertEquals(listOf("Second question", "First question"), whole.map { it.question })
        assertEquals(listOf("m4", "m4c0", "m2"), pinReviewCandidates(pin.copy(excerpt = true), items).map { it.reply.key })
        assertTrue(pin.destination().matches(Regex("pin:[0-9a-f]{64}")))
        assertEquals("m4c0", pin.copy(message = "m4c0").destination())
    }

    @Test fun quoteCardsKeepEveryLineAndLeaveTheReplyEditable() {
        val first = splitQuotes("draft", true).addQuote("First\n\n**second**")
        assertEquals("> First\n> \n> **second**\n\ndraft", first)
        val parts = splitQuotes(splitQuotes(first, true).addQuote("Other"), true)
        assertEquals("draft", parts.body)
        assertEquals(2, parts.blocks.size)
        assertEquals(first, parts.copy(blocks = parts.blocks.take(1)).compose())
        assertEquals("edited", splitQuotes(parts.compose("edited")).body)
        assertEquals(2, splitQuotes(parts.compose("").trimEnd()).blocks.size)
        for (plain in listOf("> unfinished", "intro\n> text", "> first\ncontinuation\n\nreply", "~~~\n> text\n~~~")) {
            assertEquals(plain, splitQuotes(plain, true).body)
        }
    }

    @Test fun quotedReplyMatchingIgnoresFencedExamplesAndRepliesAfterTheQuotingMessage() {
        val quote = UserItem("m8", "Please explain\n\n> Same answer\n> Continued\n\n```txt\n> Not a quote\n```", emptyList())
        assertEquals(listOf("Same answer\nContinued"), quotedReplyBlocks(quote.text))
        val items = listOf(
            UserItem("m1", "First question", emptyList()),
            AssistantItem("m2", "Same answer\nContinued", "", false),
            UserItem("m3", "Second question", emptyList()),
            AssistantItem("m4", "Same answer\nContinued", "", false),
            AssistantItem("m5", "Not a quote", "", false),
            quote,
            AssistantItem("m9", "Same answer\nContinued", "", false),
        )
        val choices = quoteReviewCandidates(quote, items)
        assertEquals(listOf("m4", "m2"), choices.map { it.reply.key })
        assertEquals(listOf("Second question", "First question"), choices.map { it.question })
        assertEquals(emptyList<ReplyReviewCandidate>(), quoteReviewCandidates(quote, items.filterNot { it == quote }))
    }
}
