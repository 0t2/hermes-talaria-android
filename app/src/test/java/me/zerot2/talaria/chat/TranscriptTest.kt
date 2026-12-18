package me.zerot2.talaria.chat

import me.zerot2.talaria.net.HermesJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TranscriptTest {
    private fun rows(json: String): List<MessageRow> = HermesJson.decodeFromString<MessagePage>("""{"messages":$json}""").messages

    @Test fun onlyInternalKanbanNoticesWithOneSafeBoardLinkToTasks() {
        val header = "[kanban] Task t_1234 blocked; needs attention."
        val notice = NoticeItem("n", "internal_notification", "$header\r\nTitle: Review\r\nBoard: ops-2\r\n\r\nCheck result.")
        assertEquals("t_1234", notice.kanbanTask()?.id)
        assertEquals("ops-2", notice.kanbanTask()?.board)
        assertNull(notice.copy(kind = "process_complete").kanbanTask())
        assertNull(notice.copy(detail = header).kanbanTask())
        assertNull(notice.copy(detail = notice.detail + "\n Board: default").kanbanTask())
        assertNull(notice.copy(detail = notice.detail.replace("ops-2", "../ops")).kanbanTask())
        assertNull(notice.copy(detail = notice.detail.replace("t_1234", "t_1/2")).kanbanTask())
    }

    @Test fun recordedAnswerSurvivesLoadingTheCallOnAnEarlierPage() {
        val answer = "x".repeat(8100)
        val result = """{"id":12,"role":"tool","tool_name":"clarify","tool_call_id":"q",
            "content":"{\"responses\":[{\"question\":\"What?\",\"status\":\"answered\",\"user_response\":\"$answer\"}]}"}"""
        val call = """{"id":11,"role":"assistant","content":null,"tool_calls":[{"id":"q","function":{"name":"clarify","arguments":"{}"}}]}"""
        for (page in listOf("[$result]", "[$call,$result]")) {
            val tool = buildTranscript(rows(page)).single() as ToolItem
            assertEquals(listOf(answer), tool.clarification?.single()?.answers)
        }
    }

    /** Rows as the test container returned them for a chat with one terminal call (trimmed to the fields that matter). */
    private val recorded = """[
      {"id": 9, "session_id": "s", "role": "user", "content": "Use your terminal tool to run: rm -rf /tmp/x", "timestamp": 1795941622.9, "tool_calls": null, "active": 1, "compacted": 0},
      {"id": 10, "role": "assistant", "content": null, "tool_calls": [{"id": "call_25", "call_id": "call_25", "response_item_id": "fc_25", "type": "function", "function": {"name": "terminal", "arguments": "{\"command\":\"rm -rf /tmp/x && echo \\\"exit=$?\\\"\"}"}}], "finish_reason": "tool_calls", "reasoning": "Run the command as asked.", "reasoning_content": "Run the command as asked.", "display_metadata": {"reasoning_tokens": 13}},
      {"id": 11, "role": "tool", "content": "{\"output\": \"exit=0\", \"exit_code\": 0, \"error\": null}", "tool_call_id": "call_25", "tool_name": "terminal"},
      {"id": 12, "role": "assistant", "content": "Done — `rm -rf /tmp/x` ran successfully.", "finish_reason": "stop"}
    ]"""

    @Test
    fun aToolTurnBecomesPromptThinkingCallWithItsResultAndReply() {
        val items = buildTranscript(rows(recorded))

        assertEquals(listOf("m9", "m10", "tcall_25", "m12"), items.map { it.key })
        assertEquals(UserItem("m9", "Use your terminal tool to run: rm -rf /tmp/x", emptyList(), time = 1795941622.9), items[0])
        assertEquals(AssistantItem("m10", "", "Run the command as asked.", failed = false), items[1])
        val tool = items[2] as ToolItem
        assertEquals("terminal", tool.name)
        assertEquals("""rm -rf /tmp/x && echo "exit=$?"""", tool.summary)
        assertTrue(tool.arguments, tool.arguments.startsWith("{\n") && "\"command\"" in tool.arguments)
        assertTrue(tool.result!!, "\"exit_code\": 0" in tool.result!!)
        assertEquals("Done — `rm -rf /tmp/x` ran successfully.", (items[3] as AssistantItem).text)
    }

    @Test
    fun rowsAreOrderedByIdWhateverOrderTheyArriveIn() {
        val items = buildTranscript(rows(recorded).reversed())
        assertEquals(listOf("m9", "m10", "tcall_25", "m12"), items.map { it.key })
        assertTrue((items[2] as ToolItem).result != null)
    }

    @Test
    fun hiddenAndSystemRowsAreNotShown() {
        val items = buildTranscript(
            rows(
                """[
                  {"id": 1, "role": "system", "content": "You are Hermes."},
                  {"id": 2, "role": "user", "content": "[System: resumed]", "display_kind": "hidden"},
                  {"id": 3, "role": "user", "content": "hello"},
                  {"id": 4, "role": "assistant", "content": ""}
                ]""",
            ),
        )
        assertEquals(listOf("m3"), items.map { it.key })
    }

    @Test
    fun displayContentAndDisplayReasoningWinOverTheStoredText() {
        val items = buildTranscript(
            rows(
                """[
                  {"id": 1, "role": "user", "content": "[steer wrapper] go left", "display_kind": "steer", "display_content": "go left"},
                  {"id": 2, "role": "assistant", "content": "ok", "reasoning": "commentary + thought", "display_reasoning": "thought", "display_commentary": ["Looking…", " "]}
                ]""",
            ),
        )
        assertEquals(UserItem("m1", "go left", emptyList(), tag = UserTag.Steered), items[0])
        assertEquals(AssistantItem("m2c0", "Looking…", "", failed = false), items[1])
        assertEquals(AssistantItem("m2", "ok", "thought", failed = false), items[2])
    }

    @Test fun botNoticesKeepTheirBodyWithoutExposingHiddenOrReplacedText() {
        val items = buildTranscript(rows("""[
            {"id":1,"role":"user","display_kind":"internal_notification","content":"**Status** [Details](https://example.org)","timestamp":123.0},
            {"id":2,"role":"user","display_kind":"internal_notification","content":"private","display_content":"Public"},
            {"id":3,"role":"user","display_kind":"internal_notification","content":"private","display_metadata":{"display_text":"Projected"}},
            {"id":4,"role":"user","display_kind":"internal_notification","content":"private","display_content":""},
            {"id":5,"role":"user","display_kind":"internal_notification","content":"private","display_metadata":{"notification_category":"diagnostic"}},
            {"id":6,"role":"user","display_kind":"hidden","content":"private"},
            {"id":7,"role":"user","display_kind":"process_complete","content":[{"type":"text","text":"Job finished"}]},
            {"id":8,"role":"user","display_kind":"async_delegation_complete","content":"Result"}
        ]"""))
        assertEquals(listOf("**Status** [Details](https://example.org)", "Public", "Projected", "", "Job finished", "Result"),
            items.map { (it as NoticeItem).detail })
        assertEquals(123.0, (items.first() as NoticeItem).time, 0.0)
    }

    @Test
    fun switchesAndWakeUpsAreNoticesNotUserMessages() {
        val items = buildTranscript(
            rows(
                """[
                  {"id": 1, "role": "user", "content": "[Note: model was switched to glm]", "display_kind": "model_switch"},
                  {"id": 2, "role": "user", "content": "internal text", "display_kind": "process_complete", "display_content": "Build finished"},
                  {"id": 3, "role": "user", "content": "hi", "display_kind": "some_future_kind"}
                ]""",
            ),
        )
        assertEquals(NoticeItem("m1", "model_switch", ""), items[0])
        assertEquals(NoticeItem("m2", "process_complete", "Build finished"), items[1])
        // An unknown kind gets no special treatment, so a future kind cannot hide an ordinary message.
        assertEquals(UserItem("m3", "hi", emptyList()), items[2])
    }

    @Test
    fun attachmentMarkersLeaveTheTextAndBecomeFileNames() {
        val items = buildTranscript(
            rows(
                """[
                  {"id": 1, "role": "user", "content": "What is this?\n@image:/opt/data/images/cat 1.png\n@file:`notes/plan.md`\n[image]"},
                  {"id": 2, "role": "user", "content": "[Image attached at: /opt/data/images/old.jpg]"},
                  {"id": 3, "role": "user", "content": [{"type": "text", "text": "and this"}, {"type": "image_url", "image_url": {"url": "data:image/png;base64,AAAA"}}]},
                  {"id": 4, "role": "user", "content": "What colour?\n@image:/opt/data/images/upload_zx.png\n[screenshot]"},
                  {"id": 5, "role": "user", "content": "@image:/opt/data/images/only.png\n[screenshot]"}
                ]""",
            ),
        )
        assertEquals(
            UserItem("m1", "What is this?", listOf("cat 1.png", "plan.md"), images = listOf("/opt/data/images/cat 1.png"),
                attachmentPaths = listOf("/opt/data/images/cat 1.png", "notes/plan.md")),
            items[0],
        )
        assertEquals(UserItem("m2", "", listOf("old.jpg"), images = listOf("/opt/data/images/old.jpg"), attachmentPaths = listOf("/opt/data/images/old.jpg")), items[1])
        assertEquals(UserItem("m3", "and this", listOf("image"), attachmentPaths = listOf(null)), items[2])
        // As the test server stored a message sent with a picture, and one that was only a picture.
        assertEquals(UserItem("m4", "What colour?", listOf("upload_zx.png"), images = listOf("/opt/data/images/upload_zx.png"), attachmentPaths = listOf("/opt/data/images/upload_zx.png")), items[3])
        assertEquals(UserItem("m5", "", listOf("only.png"), images = listOf("/opt/data/images/only.png"), attachmentPaths = listOf("/opt/data/images/only.png")), items[4])
    }

    @Test
    fun videoReferencesKeepTheirDirectoriesAndInlinePhotosStayInGalleryOrder() {
        val attachments = splitAttachments("Clips\n@file:`first/tour.mp4`\n@file:`second/tour.mp4`")
        assertEquals(listOf("tour.mp4", "tour.mp4"), attachments.names)
        assertEquals(listOf("first/tour.mp4", "second/tour.mp4"), attachments.paths)
        val reply = AssistantItem("a", "::preview{file=\"/one.png\"}\n::preview{file=\"/two.jpg\"}", "", false,
            media = listOf("/one.png", "/three.webp", "/four.mp4"))
        assertEquals(listOf("/one.png", "/two.jpg", "/three.webp"), pictures(listOf(reply)))
    }

    @Test
    fun theContentOfAnAttachedFileIsNotShownAsPartOfTheMessage() {
        // What the server really stores for a message sent with a file (seen on the test container).
        val stored = "Summarise this\\n@file:`attachments/my notes.txt`\\n\\n--- Attached Context ---\\n\\n" +
            "📄 @file:`attachments/my notes.txt` (9 tokens)\\n```\\nThe secret word is marmalade.\\n```"
        val item = buildTranscript(rows("""[{"id":1,"role":"user","content":"$stored"}]""")).single() as UserItem
        assertEquals("Summarise this", item.text)
        assertEquals(listOf("my notes.txt"), item.attachments)
        assertTrue(item.images.isEmpty())

        // The same words typed by the user, with no reference before them, are just text.
        val typed = buildTranscript(rows("""[{"id":2,"role":"user","content":"What does this mean?\n--- Attached Context ---\nfoo"}]""")).single() as UserItem
        assertEquals("What does this mean?\n--- Attached Context ---\nfoo", typed.text)
    }

    @Test
    fun filesTheAgentAttachesLeaveTheReplyText() {
        val items = buildTranscript(
            rows(
                """[
                  {"id": 1, "role": "assistant", "content": "Here is the chart.\nMEDIA:/opt/data/out/chart 1.png\n\nAnd the data:\nMEDIA: /opt/data/out/data.csv"},
                  {"id": 2, "role": "assistant", "content": "MEDIA:/opt/data/out/only.png"},
                  {"id": 3, "role": "assistant", "content": "The MEDIA: prefix in a sentence is just text."}
                ]""",
            ),
        )
        assertEquals(
            AssistantItem("m1", "Here is the chart.\n\nAnd the data:", "", failed = false, media = listOf("/opt/data/out/chart 1.png", "/opt/data/out/data.csv")),
            items[0],
        )
        assertEquals(AssistantItem("m2", "", "", failed = false, media = listOf("/opt/data/out/only.png")), items[1])
        assertEquals("The MEDIA: prefix in a sentence is just text.", (items[2] as AssistantItem).text)
        assertTrue(isImagePath("/a/b/Chart.PNG"))
        assertFalse(isImagePath("/a/b/data.csv"))
    }

    @Test
    fun aFailedTurnIsMarkedEvenWithoutText() {
        val items = buildTranscript(
            rows(
                """[
                  {"id": 1, "role": "assistant", "content": null, "finish_reason": "error"},
                  {"id": 2, "role": "assistant", "content": "I can't help with that.", "display_kind": "content_refused"},
                  {"id": 3, "role": "assistant", "content": "fine", "finish_reason": "stop"}
                ]""",
            ),
        )
        assertEquals(listOf(true, true, false), items.map { (it as AssistantItem).failed })
    }

    @Test
    fun aResultWhoseCallIsNotLoadedStillShows() {
        val items = buildTranscript(rows("""[{"id": 5, "role": "tool", "content": "plain output", "tool_call_id": "call_gone", "tool_name": "terminal"}]"""))
        assertEquals(ToolItem("m5", "terminal", "", "", "", "plain output"), items.single())
    }

    @Test
    fun toolCallDetailsSurviveOddShapes() {
        val items = buildTranscript(
            rows(
                """[
                  {"id": 1, "role": "assistant", "content": "Checking", "tool_calls": [
                    {"id": "a", "function": {"name": "gmail_search", "arguments": {"query": "invoices\n2026", "max": 5}}},
                    {"id": "a", "function": {"name": "noargs", "arguments": "{}"}},
                    {"id": "", "function": {"name": "raw", "arguments": "not json"}}
                  ], "tool_call_labels": {"a": [{"kind": "connector", "text": "Searching Gmail"}]}}
                ]""",
            ),
        )
        assertEquals(listOf("m1", "ta", "ta@1", "m1t2"), items.map { it.key })
        val first = items[1] as ToolItem
        assertEquals("Searching Gmail", first.label)
        assertEquals("invoices 2026", first.summary)
        assertNull(first.result)
        assertEquals("", (items[2] as ToolItem).summary)
        assertEquals("not json", (items[3] as ToolItem).summary)
    }

    @Test
    fun veryLongToolOutputIsCut() {
        val long = "x".repeat(20_000)
        val items = buildTranscript(rows("""[{"id": 1, "role": "tool", "content": "$long", "tool_call_id": "c"}]"""))
        val result = (items.single() as ToolItem).result!!
        assertEquals(8_001, result.length)
        assertFalse(result.endsWith("x"))
    }

    @Test
    fun reactionsAreReadFromTheStoredRow() {
        val items = buildTranscript(rows("""[
          {"id": 1, "role": "user", "content": "thanks", "display_metadata": {"reactions": [{"emoji": "❤️", "author": "agent", "at": 1.5}]}},
          {"id": 2, "role": "assistant", "content": "Any time.", "display_metadata": {"reasoning_tokens": 3, "reactions": [{"emoji": "👍", "author": "user", "at": 2.5, "seen": true}, {"emoji": ""}, "junk"]}},
          {"id": 3, "role": "assistant", "content": "More.", "display_metadata": {"reactions": "none"}}
        ]"""))
        assertEquals(listOf(Reaction("❤️", "agent")), (items[0] as UserItem).reactions)
        assertEquals(listOf(Reaction("👍", "user")), (items[1] as AssistantItem).reactions)
        assertTrue((items[2] as AssistantItem).reactions.isEmpty())
    }

    @Test
    fun theUserHasOneReactionAMessageAndPickingItAgainTakesItOff() {
        val agents = Reaction("🎉", "agent")
        val once = picked(listOf(agents), "👍")
        assertEquals(listOf(agents, Reaction("👍")), once)
        assertEquals("another emoji replaces the first", listOf(agents, Reaction("❤️")), picked(once, "❤️"))
        assertEquals("the same one again takes it off; the agent's stays", listOf(agents), picked(once, "👍"))
    }

    @Test
    fun aBranchCarriesTheMessagesWithTextUpToTheChosenOne() {
        val stored = rows("""[
          {"id": 7, "role": "assistant", "content": "Second answer."},
          {"id": 1, "role": "user", "content": "first question"},
          {"id": 2, "role": "assistant", "content": null, "tool_calls": [{"id": "c1", "function": {"name": "terminal", "arguments": "{}"}}]},
          {"id": 3, "role": "tool", "content": "a b", "tool_call_id": "c1", "tool_name": "terminal"},
          {"id": 4, "role": "assistant", "content": "  Two files.  "},
          {"id": 5, "role": "user", "content": "[note for the model]", "display_content": "skip hidden files", "display_kind": "steer"},
          {"id": 6, "role": "user", "content": "switched", "display_kind": "model_switch", "display_content": "Model: x"},
          {"id": 8, "role": "user", "content": "not shown", "display_kind": "hidden"},
          {"id": 9, "role": "user", "content": "later question"},
          {"id": 10, "role": "assistant", "content": "Later answer."}
        ]""")
        assertEquals(
            listOf("user" to "first question", "assistant" to "Two files.", "user" to "skip hidden files", "assistant" to "Second answer."),
            branchSeeds(stored, upTo = 7),
        )
        assertEquals(6, branchSeeds(stored, upTo = 10).size)
        assertTrue(branchSeeds(stored, upTo = 0).isEmpty())
        assertEquals(7L, storedRowId("m7"))
        assertNull("a part of a row is not the row", storedRowId("m7c0"))
        assertNull(storedRowId("live3"))
    }

    @Test fun aMessageKeepsTheTimeItsRowWasStoredAt() {
        val items = buildTranscript(rows("""[
            {"id": 1, "role": "user", "content": "When is it?", "timestamp": 1764600000.5},
            {"id": 2, "role": "assistant", "content": "Now.", "timestamp": 1764600004.0},
            {"id": 3, "role": "user", "content": "No time on this one"}
        ]"""))
        assertEquals(1764600000.5, (items[0] as UserItem).time, 0.0)
        assertEquals(1764600004.0, (items[1] as AssistantItem).time, 0.0)
        // A row that says nothing of when leaves the message without a time, which is then not shown.
        assertEquals(0.0, (items[2] as UserItem).time, 0.0)
    }

    /** A `deliver: bot-chat` run as the QA dashboard stored it: the output as a user turn, then the bot's answer. */
    @Test
    fun aScheduledRunDeliveredToTheBotChatIsAReportNotTheUsersMessage() {
        val items = buildTranscript(rows("""[
          {"id": 1, "role": "user", "timestamp": 1796293418.0, "content": "[Cronjob \"probe-botchat\" output — scheduled job, not the user. Review it, act on anything that needs action, and summarize for the chat.]\n\nprobe bot chat done."},
          {"id": 2, "role": "assistant", "content": "The probe-botchat job reports “done” and includes no findings or follow-up actions.", "finish_reason": "stop"}
        ]"""))

        val notice = items[0] as NoticeItem
        assertEquals("cron_report", notice.kind)
        assertEquals(1796293418.0, notice.time, 0.0)
        assertEquals(ScheduledReport("probe-botchat", "probe bot chat done."), ScheduledReport.parse(notice.detail))
        assertTrue(items[1] is AssistantItem)
    }

    @Test
    fun aMirroredDeliveryIsAReportToo() {
        assertEquals(ScheduledReport("Morning brief", "Two meetings today."),
            ScheduledReport.parse("[Cron delivery: Morning brief]\nTwo meetings today."))
    }

    @Test
    fun textThatOnlyLooksLikeAReportStaysTheUsersMessage() {
        assertNull(ScheduledReport.parse("[Cronjob \"x\" is broken, can you look?"))
        assertNull(ScheduledReport.parse("[Cron delivery: ]\nbody"))
        assertNull(ScheduledReport.parse("[Cron delivery: unfinished"))
        assertTrue(buildTranscript(rows("""[{"id": 1, "role": "user", "content": "[Cronjob \"x\" is broken"}]""")).single() is UserItem)
    }

    @Test
    fun rowsThatEndWithAFinishedReplyDoNotStopInsideATurn() {
        fun row(id: Long, role: String, kind: String? = null, calls: List<ToolCallRow>? = null) =
            MessageRow(id = id, role = role, displayKind = kind, toolCalls = calls)
        val asked = row(1, "user")
        val step = row(2, "assistant", calls = listOf(ToolCallRow("c1")))
        val result = row(3, "tool")
        val reply = row(4, "assistant")
        assertFalse(stopsInsideATurn(emptyList()))
        assertFalse(stopsInsideATurn(listOf(reply, result, step, asked)))
        // Hermes stores each step as the turn goes: read then, the rows end with one of these.
        assertTrue(stopsInsideATurn(listOf(asked)))
        assertTrue(stopsInsideATurn(listOf(asked, step)))
        assertTrue(stopsInsideATurn(listOf(asked, step, result)))
        assertTrue("a wake-up the agent answers", stopsInsideATurn(listOf(reply, row(5, "user", "process_complete"))))
        assertFalse("a notice nothing answers", stopsInsideATurn(listOf(reply, row(5, "user", "model_switch"))))
    }
}
