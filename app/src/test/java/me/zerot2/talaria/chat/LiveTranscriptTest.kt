package me.zerot2.talaria.chat

import kotlinx.serialization.json.JsonObject
import me.zerot2.talaria.gateway.Inbound
import me.zerot2.talaria.net.HermesJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTranscriptTest {
    private val live = LiveTranscript()

    private fun json(text: String) = HermesJson.decodeFromString<JsonObject>(text)

    /** Applies one event; returns whether it ended a turn. */
    private fun event(type: String, payload: String = "{}"): Boolean = live.apply(Inbound.Event(type, "S", json(payload)))

    private val items get() = live.snapshot().items

    @Test fun resumedInputsBelongToTheCurrentVisibleTurn() {
        live.restoreInputs(json("""{"execution_generation":7,"pending":[
            {"status":"started","admission_id":"a","text":"Start","execution_generation":7},
            {"status":"started","admission_id":"b","text":"Again","execution_generation":7,"steering":true},
            {"status":"started","admission_id":"b","text":"Again","execution_generation":7,"steering":true},
            {"status":"started","admission_id":"c","text":"Old","execution_generation":6},
            {"status":"started","admission_id":"d","text":"Hidden","execution_generation":7,"display_kind":"hidden"},
            {"status":"started","admission_id":"e","text":"Job","execution_generation":7,"automation":true},
            {"status":"queued","admission_id":"f","text":"Waiting","execution_generation":7}
        ]}"""), listOf("Again", "Again"))
        val inputs = live.snapshot().resumedInputs
        assertEquals(listOf("Start", "Again", "Again"), inputs.map { it.text })
        assertEquals(listOf(UserTag.None, UserTag.Steered, UserTag.Steered), inputs.map { it.tag })
        live.remove(emptySet())
        assertTrue(live.snapshot().resumedInputs.isEmpty())
        live.restoreInputs(json("""{"inflight":{"user":"Hi","corrections":["Change"]}}"""), listOf("Change"))
        assertEquals(listOf("Hi", "Change"), live.snapshot().resumedInputs.map { it.text })
    }

    @Test fun acceptedSteersAreScopedToOneLoginChatEpochAndGeneration() {
        val cache = ReplyPrefixes()
        val key = ReplyPrefixes.Key("profile", "stored", "runtime", "epoch")
        cache.accepted(key, 7, "Repeat")
        cache.accepted(key, 7, "Repeat")
        assertTrue(cache.acceptedFor(key.copy(profile = "other"), 7).isEmpty())
        assertTrue(cache.acceptedFor(key.copy(epoch = "next"), 7).isEmpty())
        assertEquals(listOf("Repeat", "Repeat"), cache.acceptedFor(key, 7))
        assertTrue(cache.acceptedFor(key, 8).isEmpty())
        cache.accepted(key, 8, "Later")
        cache.clear()
        assertTrue(cache.acceptedFor(key, 8).isEmpty())
    }

    @Test fun previewFilesBelongToTheChatHostAndReplayCannotOpenAPane() {
        assertEquals("/workspace/one two.HTML", GatewayPreview("file:///workspace/one%20two.HTML", "").file)
        assertEquals("./folder/demo.htm", GatewayPreview("./folder/demo.htm", "").file)
        for (target in listOf("https://example.com/test.html", "file://other/share/page.html", "data:text/html,test.html",
            "file:///tmp/%00bad.html", "//other/page.html", "javascript:page.html")) {
            assertNull(target, GatewayPreview(target, "").file)
        }
        live.apply(Inbound.Event("preview.open", "S", json("""{"url":"/tmp/demo.html"}""")), replayed = true)
        assertTrue(live.snapshot().preview!!.replayed)
        event("preview.open", """{"url":"/tmp/demo.html"}""")
        assertFalse(live.snapshot().preview!!.replayed)
        event("preview.close")
        assertNull(live.snapshot().preview)
        event("preview.open", """{"url":"file:///tmp/my%20page.html"}""")
        event("preview.close", """{"url":"/tmp/my page.html"}""")
        assertNull(live.snapshot().preview)
    }

    @Test fun aMalformedOrCredentialedWebsiteCannotReplaceAValidPreview() {
        event("preview.open", """{"url":"https://site.example"}""")
        for (url in listOf("javascript:x", "https://user:p@site.example", "https:///evil", "https://@example.org", "intent://open")) {
            event("preview.open", """{"url":"$url"}""")
            assertEquals("https://site.example/", live.snapshot().preview?.key)
        }
        event("preview.close", """{"url":"https://site.example/"}""")
        assertNull(live.snapshot().preview)
    }

    @Test fun previewEventsOfferATargetUntilThatTargetIsClosed() {
        event("preview.open", """{"url":"https://example.com/report","label":"Report"}""")
        event("preview.close", """{"url":"elsewhere.html"}""")
        assertEquals(GatewayPreview("https://example.com/report", "Report"), live.snapshot().preview)
        event("preview.close", """{"url":"https://example.com/report"}""")
        assertNull(live.snapshot().preview)
        assertTrue(items.isEmpty())
    }

    @Test fun liveBotNotificationsCanUseTextWithoutRevealingOtherPrompts() {
        val notice = """{"turn_id":"A","display_kind":"internal_notification","text":"**Update**"}"""
        event("message.start", notice)
        event("message.start", notice)
        event("message.start", """{"turn_id":"B","display_kind":"internal_notification","display_text":"Visible","text":"private"}""")
        event("message.start", """{"turn_id":"C","display_kind":"internal_notification","notification_category":"diagnostic","text":"private"}""")
        event("message.start", """{"turn_id":"D","display_kind":"hidden","text":"private"}""")
        event("message.start", """{"turn_id":"E","display_kind":"auto_continue","text":"private"}""")
        assertEquals(listOf("**Update**", "Visible"), items.map { (it as NoticeItem).detail })
    }

    @Test fun progressAndNoticesKeepTheirWireMeaning() {
        for ((type, payload, status) in listOf(
            Triple("browser.progress", """{"message":"Loading","level":"info"}""", "info · Loading"),
            Triple("session.resume_progress", """{"phase":"loading","message_count":7}""", "loading · 7"),
            Triple("moa.aggregating", """{"aggregator":"lead"}""", "lead"),
            Triple("moa.phase", """{"phase":"draft","refs_done":1,"refs_total":3}""", "draft · 1/3"),
            Triple("moa.progress", """{"label":"Found","refs_done":2,"refs_total":3}""", "Found · 2/3"),
            Triple("voice.status", """{"state":"listening"}""", "listening"),
            Triple("voice.interrupted", "{}", ""),
        )) {
            event(type, payload)
            assertEquals(type, status, live.snapshot().status)
        }
        event("reasoning.available", """{"text":"Checking notes"}""")
        assertEquals("Checking notes", items.filterIsInstance<AssistantItem>().single().reasoning)
        event("session.title", """{"title":"Notes"}""")
        assertEquals("Notes", live.snapshot().title)
        for (type in listOf("agent.print", "tip.show", "review.summary")) {
            event(type, """{"text":"Read this"}""")
            val notice = items.last() as NoticeItem
            assertEquals(type, notice.kind)
            assertEquals("Read this", notice.detail)
        }
    }

    @Test fun silentAndTypedVoiceStopsEndTheTransientVoiceStatus() {
        event("voice.partial", """{"text":"still listening"}""")
        event("voice.transcript", """{"no_speech_limit":true}""")
        event("voice.transcript", """{"text":"stop","stop_phrase":true,"typed":true}""")
        assertEquals("", live.snapshot().status)
        assertEquals(listOf("voice_silence", "voice_typed_stop"), items.filterIsInstance<NoticeItem>().map { it.kind })
    }

    @Test fun partialFlatUsagePreservesOtherCounters() {
        event("session.usage", """{"usage":{"input":4,"output":2,"calls":1,"context_max":100}}""")
        event("session.usage", """{"output_tokens":5,"context_tokens":14}""")
        val usage = live.snapshot().usage!!
        assertEquals(4L, usage.input)
        assertEquals(5L, usage.output)
        assertEquals(14, usage.contextPercent)
        assertEquals(1L, usage.calls)
    }

    @Test fun onlyAnUnambiguousWrappedJobWriteLinksToTheReport() {
        val call = """{"name":"cronjob_manage","arguments":{"action":"create"}}"""
        val job = ToolItem("tool", "tool_call", "", "", """{"calls":[$call]}""",
            """{"success":true,"job_id":"abc","job":{"job_id":"abc","name":"Digest"}}""")
        assertEquals("abc", (job.receipt as ToolReceipt.Job).id)
        assertNull(job.copy(arguments = """{"calls":[$call,$call]}""").receipt)
        assertNull(job.copy(arguments = """{"calls":[{"name":"other","arguments":{"action":"create"}}]}""").receipt)
        assertNull(job.copy(result = """{"success":true,"job_id":"wrong","job":{"job_id":"abc"}}""").receipt)
        assertNull(job.copy(name = "cronjob_manage", arguments = """{"action":"update","job_id":"wrong"}""").receipt)
    }

    @Test fun receiptsUseTheCompletedCallAndNeverTreatStagedMemoryAsSaved() {
        event("tool.start", """{"tool_id":"j","name":"cronjob_manage"}""")
        assertNull((items.last() as ToolItem).receipt)
        event("tool.complete", """{"tool_id":"j","args":{"action":"pause"},"result":{"success":true,
            "job":{"job_id":"job_1","name":"Daily","next_run_at":"2026-10-10T12:34:00Z","deliver":["local","inbox"]}}}""")
        val job = (items.last() as ToolItem).receipt as ToolReceipt.Job
        assertTrue(job.paused)
        assertNull(job.next)
        assertEquals(listOf("local", "inbox"), job.delivery)
        event("tool.complete", """{"tool_id":"m","name":"memory","args":{"target":"user","operations":[
            {"action":"patch","content":"private"},{"action":"patch"},{"action":"remove"}]},
            "result":{"success":true,"staged":true,"pending_id":"123"}}""")
        val memory = (items.last() as ToolItem).receipt as ToolReceipt.Memory
        assertTrue(memory.pending)
        assertEquals(mapOf("patch" to 2, "remove" to 1), memory.actions)
        assertFalse(memory.toString().contains("private"))
    }

    @Test fun completedClarificationsKeepLongAnswersWhenOnlyTheStartNamesTheTool() {
        val answer = "a".repeat(8100)
        event("tool.start", """{"tool_id":"one","name":"clarify"}""")
        assertNull((items.last() as ToolItem).clarification)
        event("tool.complete", """{"tool_id":"one","result":{"responses":[{"question":"Why?","status":"answered","user_response":"$answer"}]}}""")
        assertEquals(listOf(answer), (items.last() as ToolItem).clarification?.single()?.answers)
    }

    @Test fun optionalWireFieldsRemainAttachedToTheirOwningCards() {
        event("tool.start", """{"tool_id":"one","name":"worker","args_text":"plain argument","preview":"Fetch"}""")
        event("tool.progress", """{"tool_id":"one","progress":2,"total":3}""")
        event("tool.complete", """{"tool_id":"one","result_text":"complete","duration_s":1.5}""")
        val tool = items.filterIsInstance<ToolItem>().single()
        assertEquals("complete",tool.result)
        assertEquals("plain argument",tool.arguments)
        assertEquals("2",tool.details["progress"])
        assertEquals("1.5",tool.details["duration_s"])
        event("notice", """{"message":"Check the connection"}""")
        assertEquals("Check the connection", (items.last() as NoticeItem).detail)
        event("session.usage", """{"prompt_tokens":7,"output_tokens":3,"total_tokens":10,"cache_read_tokens":4}""")
        val usage = live.snapshot().usage!!
        assertEquals(7L,usage.input)
        assertEquals(4L,usage.cacheRead)
    }

    @Test fun pluginCardsHydrateFromDisplayMetadataWithTheSameIdentityAsLiveEvents() {
        val card = """{"plugin_id":"work/triage","card_id":"case-1","directive":{"name":"case","attrs":{"state":"open"}}}"""
        val row = HermesJson.decodeFromString<MessageRow>("""{"id":3,"role":"user","content":"model-only reference",
            "display_kind":"plugin_card","display_metadata":{"plugin_card":$card,"display_text":"Review"}}""")
        val payload = card.dropLast(1) + ""","text":"Review"}"""
        event("plugin.card", payload)
        event("plugin.card", payload)
        assertEquals(buildTranscript(listOf(row)), items)
        val notice = items.single() as NoticeItem
        assertEquals(EventDetails.Plugin("work/triage", "case-1", "case", mapOf("state" to "open")), notice.details)
        assertEquals("Review", notice.detail)
        event("plugin.card", payload.replace("work/triage","other"))
        assertEquals(2, items.size)
    }

    @Test fun riskStaysOnItsToolAndSideResultsKeepTheirSource() {
        event("tool.output_risk", """{"tool_id":"c1","name":"fetch","risk":"high","findings":["secret"],"redacted":true}""")
        event("tool.start", """{"tool_id":"c1","name":"fetch","args":{"url":"example"}}""")
        event("tool.complete", """{"tool_id":"c1","name":"fetch","result":"[redacted]"}""")
        val tool = items.single() as ToolItem
        assertEquals(ToolOutputRisk("c1", "high", listOf("secret"), true), tool.risk)
        assertEquals("[redacted]", tool.result)
        val side = """{"task_id":"side-2","question":"What time?","text":"Noon"}"""
        event("btw.complete", side)
        event("btw.complete", side)
        event("background.complete", """{"task_id":"job-1","text":"Done"}""")
        event("moa.reference", """{"index":2,"count":3,"label":"model B","text":"Another answer"}""")
        assertEquals(listOf(EventDetails.Task("side-2","What time?"), EventDetails.Task("job-1",null),
            EventDetails.Reference("model B",2,3)), items.filterIsInstance<NoticeItem>().map { it.details })
    }

    @Test
    fun aBurstOfDeltasKeepsOffsetsSnapshotsAndBoundaries() {
        event("message.start")
        repeat(40) { event("reasoning.delta", """{"text":"?"}""") }
        repeat(200) { event("message.delta", """{"text":"ab","turn_id":"T","segment":0,"offset":${it * 2}}""") }
        event("message.delta", """{"text":"bc","turn_id":"T","segment":0,"offset":399}""")
        val first = items.single() as AssistantItem
        event("message.delta", """{"text":"d","turn_id":"T","segment":0,"offset":401}""")
        event("reasoning.delta", """{"text":"then"}""")
        event("message.delta", """{"text":"next","turn_id":"T","segment":1,"offset":0}""")
        event("message.complete", """{"status":"complete","text":""}""")
        assertEquals("ab".repeat(200) + "c", first.text)
        assertEquals("?".repeat(40), first.reasoning)
        assertEquals(listOf(first.text + "d", "next"), items.filterIsInstance<AssistantItem>().map { it.text })
        assertEquals("then", (items.last() as AssistantItem).reasoning)
    }

    @Test
    fun aPlainReplyStreamsIntoOneMessage() {
        live.addUser("hi")
        assertTrue(live.snapshot().running)
        assertFalse(event("message.start", """{"turn_id":"T"}"""))
        event("message.delta", """{"text":"Hel","turn_id":"T","segment":0,"offset":0}""")
        event("message.delta", """{"text":"lo","turn_id":"T","segment":0,"offset":3}""")
        assertEquals("Hello", (items[1] as AssistantItem).text)

        assertTrue(event("message.complete", """{"text":"Hello!","status":"complete"}"""))
        assertFalse(event("session.info", """{"running":false,"title":"Greeting","stored_session_id":"K2"}"""))

        assertEquals(listOf(UserItem("live0", "hi", emptyList()), AssistantItem("live1", "Hello!", "", failed = false)), items)
        val snapshot = live.snapshot()
        assertFalse(snapshot.running)
        assertEquals("Greeting", snapshot.title)
        assertEquals("K2", live.storedId)
    }

    @Test
    fun aToolTurnKeepsTheOrderThingsHappenedIn() {
        live.addUser("clean up")
        event("message.start", """{"turn_id":"T"}""")
        event("thinking.delta", """{"text":"waiting for model response…"}""")
        assertEquals("waiting for model response…", live.snapshot().status)
        event("reasoning.delta", """{"text":"Check "}""")
        event("reasoning.delta", """{"text":"first."}""")
        assertEquals("", live.snapshot().status)
        event("message.delta", """{"text":"Looking.","turn_id":"T","segment":0,"offset":0}""")
        event("message.interim", """{"text":"Looking.","already_streamed":true,"turn_id":"T","segment":0}""")
        event("tool.generating", """{"name":"terminal"}""")
        event("tool.start", """{"tool_id":"c1","name":"terminal","context":"ls /tmp","args":{"command":"ls /tmp"}}""")
        assertTrue((items[2] as ToolItem).running)
        event("tool.complete", """{"tool_id":"c1","name":"terminal","result":{"output":"a\nb","exit_code":0},"summary":"2 files","duration_s":0.4}""")
        event("reasoning.delta", """{"text":"Two files."}""")
        event("message.delta", """{"text":"Found two.","turn_id":"T","segment":1,"offset":0}""")
        event("message.complete", """{"text":"Found two.","status":"complete"}""")

        assertEquals(listOf("live0", "live1", "tc1", "live2"), items.map { it.key })
        assertEquals(AssistantItem("live1", "Looking.", "Check first.", failed = false), items[1])
        val tool = items[2] as ToolItem
        assertEquals("ls /tmp", tool.summary)
        assertFalse(tool.running)
        assertTrue(tool.result!!, "\"exit_code\": 0" in tool.result!!)
        assertEquals(AssistantItem("live2", "Found two.", "Two files.", failed = false), items[3])
    }

    @Test fun completionBindsItsFinalReplyAndLimitsInterimMatchingToTheCommittedTurn() {
        event("message.complete", """{"text":"Working","status":"complete",
            "persisted_turn":{"complete":true,"final_assistant_row_id":2,"row_ids":[1,2]}}""")
        event("message.start")
        event("message.interim", """{"text":"Working","turn_id":"second","segment":0}""")
        event("message.delta", """{"text":"Finished","turn_id":"second","segment":1,"offset":0}""")
        event("message.complete", """{"text":"Finished","status":"complete",
            "persisted_turn":{"complete":true,"final_assistant_row_id":5,"row_ids":[3,4,5]}}""")
        val replies = items.filterIsInstance<AssistantItem>()
        assertEquals(listOf(2L, null, 5L), replies.map { it.storedRow })
        assertEquals(setOf(3L, 4L), replies[1].turnRows)
        val stored = listOf(
            AssistantItem("m2", "Working", "", false),
            AssistantItem("m4c0", "Working", "", false),
            AssistantItem("m5", "Finished", "", false),
        )
        assertEquals("m4c0", me.zerot2.talaria.ui.transcript.pinnedReplyMatch(replies[1], stored))
        assertNull(me.zerot2.talaria.ui.transcript.pinnedReplyMatch(replies[1],
            stored + AssistantItem("m4c1", "Working", "", false)))
    }

    @Test fun aPartialReceiptCanBindTheFinalReplyButNotItsInterimSegments() {
        event("message.interim", """{"text":"Repeated","turn_id":"T","segment":0}""")
        event("message.interim", """{"text":"Repeated","turn_id":"T","segment":1}""")
        event("message.complete", """{"text":"Done","status":"complete",
            "persisted_turn":{"complete":false,"final_assistant_row_id":8,"row_ids":[7,8]}}""")
        val replies = items.filterIsInstance<AssistantItem>()
        assertEquals(listOf(null, null, 8L), replies.map { it.storedRow })
        assertTrue(replies.all { it.turnRows.isEmpty() })
    }

    @Test
    fun reSentChunksAreNotShownTwice() {
        event("message.start", """{"turn_id":"T"}""")
        event("message.delta", """{"text":"abc","turn_id":"T","segment":0,"offset":0}""")
        event("message.delta", """{"text":"abc","turn_id":"T","segment":0,"offset":0}""")
        event("message.delta", """{"text":"cde","turn_id":"T","segment":0,"offset":2}""")
        assertEquals("abcde", (items.single() as AssistantItem).text)

        event("message.interim", """{"text":"abcde","already_streamed":true,"turn_id":"T","segment":0}""")
        event("message.interim", """{"text":"abcde","already_streamed":true,"turn_id":"T","segment":0}""")
        event("message.delta", """{"text":"e","turn_id":"T","segment":0,"offset":4}""")
        assertEquals(1, items.size)
    }

    @Test fun savedPrefixesAreScopedBoundedAndShortLived() {
        var now = 0L
        val cache = ReplyPrefixes { now }
        val key = ReplyPrefixes.Key("profile", "stored", "runtime", "epoch")
        val entry = ReplyPrefixes.Entry("T", 0, "words", 12)
        cache.save(key, entry)
        assertEquals(null, cache.take(key.copy(profile = "other")))
        assertEquals(null, cache.take(key.copy(epoch = "other")))
        assertEquals(null, cache.take(key.copy(runtime = "other")))
        assertEquals(entry, cache.take(key))
        assertEquals(null, cache.take(key))
        cache.save(key, entry)
        now += 600_000_000_000L
        assertEquals(null, cache.take(key))
        cache.save(key, entry)
        repeat(8) { cache.save(key.copy(stored = "$it"), entry) }
        assertEquals(null, cache.take(key))
    }

    @Test fun aGapAfterCachedTextIsExplicitAndCannotBecomeANewPrefix() {
        live.offerPrefix(ReplyPrefixes.Entry("T", 0, "Start", 12))
        event("message.delta", """{"text":"end","turn_id":"T","segment":0,"offset":10}""")
        val reply = items.single() as AssistantItem
        assertTrue(reply.text.startsWith("Start") && reply.text.endsWith("end"))
        assertTrue(reply.incomplete)
        assertEquals(null, live.departedPrefix(13))
        event("message.interim", """{"text":"Start and end","turn_id":"T","segment":0,"already_streamed":true}""")
        assertEquals(reply.copy(text = "Start and end", incomplete = false), items.single())
    }

    @Test fun aDisconnectedPrefixNeverLeaksIntoAnotherTurnOrSegment() {
        event("message.delta", """{"text":"old","turn_id":"T","segment":0,"offset":0}""")
        live.connectionLost()
        live.reset(true, emptyList(), clearItems = true)
        event("message.delta", """{"text":"new","turn_id":"U","segment":0,"offset":3}""")
        assertEquals("new", (items.single() as AssistantItem).text)
        assertTrue((items.single() as AssistantItem).incomplete)
    }

    @Test fun aResumeAfterAToolUsesTheOffsetOfTheCurrentSegment() {
        live.reset(true, emptyList(), clearItems = true)
        live.restoreText("Checking.\n\nAnswer")
        event("message.delta", """{"text":" continues","turn_id":"T","segment":1,"offset":6}""")
        assertEquals("Answer continues", (items.single() as AssistantItem).text)
    }

    @Test
    fun aReplyJoinedPartWayShowsThatItsStartIsMissing() {
        live.reset(running = true, requests = emptyList(), clearItems = true)
        event("message.delta", """{"text":"world","turn_id":"T","segment":2,"offset":6}""")
        assertEquals("world", (items.single() as AssistantItem).text)
        assertTrue((items.single() as AssistantItem).incomplete)
        event("message.delta", """{"text":"!","turn_id":"T","segment":2,"offset":11}""")
        assertEquals("world!", (items.single() as AssistantItem).text)
        assertTrue((items.single() as AssistantItem).incomplete)
        // The final text replaces the partial one.
        assertTrue(event("message.complete", """{"text":"Hello world!","status":"complete"}"""))
        assertEquals("Hello world!", (items.single() as AssistantItem).text)
        assertFalse((items.single() as AssistantItem).incomplete)
    }

    @Test
    fun interimTextThatWasNotStreamedBecomesItsOwnMessage() {
        event("message.start", """{"turn_id":"T"}""")
        event("message.interim", """{"text":"Let me check.","already_streamed":false,"turn_id":"T","segment":0}""")
        event("message.delta", """{"text":"Done.","turn_id":"T","segment":1,"offset":0}""")
        assertEquals(listOf("Let me check.", "Done."), items.map { (it as AssistantItem).text })
    }

    @Test
    fun aFinalTextAlreadyShownAsInterimIsNotRepeated() {
        event("message.start", """{"turn_id":"T"}""")
        event("message.interim", """{"text":"All done.","already_streamed":false,"turn_id":"T","segment":0}""")
        event("message.complete", """{"text":"All done.","status":"complete","response_previewed":true}""")
        assertEquals(listOf("All done."), items.map { (it as AssistantItem).text })
    }

    @Test
    fun anEmptyFinalTextKeepsWhatWasStreamed() {
        event("message.delta", """{"text":"partial","turn_id":"T","segment":0,"offset":0}""")
        event("message.complete", """{"text":"","status":"interrupted"}""")
        assertEquals(AssistantItem("live0", "partial", "", failed = false), items[0])
        assertEquals(NoticeItem("live1", "interrupted", ""), items[1])
        assertFalse(live.snapshot().running)
    }

    @Test
    fun aFailedTurnIsMarkedAndExplained() {
        live.addUser("go")
        assertTrue(event("message.complete", """{"text":"","status":"error","error":"Provider returned 400"}"""))
        assertEquals(AssistantItem("live1", "Provider returned 400", "", failed = true), items[1])

        live.addUser("again")
        event("message.delta", """{"text":"half","turn_id":"U","segment":0,"offset":0}""")
        event("message.complete", """{"text":"half","status":"error","error":"cut off","partial":true}""")
        assertEquals(AssistantItem("live3", "half", "", failed = true), items[3])
    }

    @Test
    fun anErrorEventEndsTheTurnWithoutACompleteFrame() {
        live.addUser("go")
        assertTrue(event("error", """{"message":"Turn cancelled before the agent was ready"}"""))
        assertFalse(live.snapshot().running)
        assertEquals("Turn cancelled before the agent was ready", (items[1] as AssistantItem).text)
        assertTrue((items[1] as AssistantItem).failed)
        // The session.info that follows does not report a second ending.
        assertFalse(event("session.info", """{"running":false}"""))
    }

    @Test
    fun sessionInfoAloneCanEndATurn() {
        live.addUser("go")
        event("tool.start", """{"tool_id":"c1","name":"terminal","context":"sleep 100"}""")
        assertTrue(event("session.info", """{"running":false}"""))
        assertFalse((items[1] as ToolItem).running)
        assertFalse(live.snapshot().running)
    }

    @Test
    fun theStatusThatClosesOneReplyDoesNotEndTheNextOne() {
        // Seen on a real server: the "not running" status after a reply arrives late when the
        // next message is sent at once, even after the next reply's `message.start`.
        event("message.start", """{"turn_id":"T1"}""")
        event("message.delta", """{"text":"One","turn_id":"T1","segment":0,"offset":0}""")
        assertTrue(event("message.complete", """{"text":"One","status":"complete"}"""))
        live.addUser("and again")
        event("message.start", """{"turn_id":"T2"}""")
        assertFalse(event("session.info", """{"running":false}"""))
        assertTrue("the second reply is still running", live.snapshot().running)
        event("message.delta", """{"text":"Two","turn_id":"T2","segment":0,"offset":0}""")

        // Once the reply has produced output, "not running" is about this reply.
        assertTrue(event("session.info", """{"running":false}"""))
        assertFalse(live.snapshot().running)
    }

    @Test
    fun aTurnTheServerStartsItselfCountsAsRunning() {
        assertFalse(live.snapshot().running)
        event("message.start")
        event("message.start", """{"turn_id":"T"}""")
        assertTrue(live.snapshot().running)
        assertTrue(event("message.complete", """{"text":"Background job finished.","status":"complete"}"""))
        assertEquals(1, items.size)
    }

    @Test
    fun aSendThatFailsIsTakenBack() {
        val key = live.addUser("hello")
        live.sendFailed(key, turnWasRunning = false)
        assertTrue(items.isEmpty())
        assertFalse(live.snapshot().running)

        event("message.start", """{"turn_id":"T"}""")
        val second = live.addUser("and another thing")
        live.sendFailed(second, turnWasRunning = true)
        assertTrue(live.snapshot().running)
    }

    @Test
    fun approvalsAndQuestionsAreShownUntilAnsweredOrWithdrawn() {
        assertTrue(
            live.addRequest(
                "srq-1", "approval",
                json("""{"session_id":"S","request_id":"Q1","command":"rm -rf build/","description":"recursive delete","choices":["once","session","always","deny"]}"""),
            ),
        )
        assertTrue(
            live.addRequest(
                "srq-2", "clarify",
                json("""{"session_id":"S","questions":[{"qid":"q1","question":"Which database?","choices":["PostgreSQL","SQLite"],"multi_select":false},{"qid":"q2","question":"Anything to avoid?","choices":null,"multi_select":false}]}"""),
            ),
        )
        assertTrue(live.addRequest("srq-3", "approval", json("""{"request_id":"Q3","kind":"network","host":"example.com","risk":"new host"}""")))
        assertTrue(live.addRequest("srq-4", "vault.code", json("""{"site":"example.com"}""")))
        assertEquals(SecretRequest("srq-4", "vault.code", "example.com", ""), live.snapshot().pending.last())
        event("request.cancel", """{"id":"srq-4"}""")
        assertFalse(live.addRequest("srq-5", "clarify", json("""{"questions":[]}""")))

        val pending = live.snapshot().pending
        assertEquals(
            ApprovalRequest("srq-1", "Q1", "command", "rm -rf build/", "recursive delete", listOf("once", "session", "always", "deny")),
            pending[0],
        )
        assertEquals(
            ClarifyRequest(
                "srq-2",
                listOf(
                    ClarifyQuestion("q1", "Which database?", listOf("PostgreSQL", "SQLite"), multiSelect = false),
                    ClarifyQuestion("q2", "Anything to avoid?", emptyList(), multiSelect = false),
                ),
            ),
            pending[1],
        )
        assertEquals(ApprovalRequest("srq-3", "Q3", "network", "example.com", "new host", listOf("once", "deny")), pending[2])

        event("request.cancel", """{"id":"srq-2","method":"clarify","reason":"timeout"}""")
        event("approval.cancelled", """{"session_id":"S","reason":"interrupt","cancelled_count":1,"request_ids":["Q3"]}""")
        assertEquals(listOf("srq-1"), live.snapshot().pending.map { it.id })
        live.removeRequest("srq-1")
        assertTrue(live.snapshot().pending.isEmpty())
    }

    @Test
    fun attachingTakesOverTheServersStateAndCanKeepWhatWasSeen() {
        live.addUser("first")
        event("message.complete", """{"text":"one","status":"complete"}""")
        val request = ApprovalRequest("srq-9", "Q9", "command", "ls", "", listOf("once", "deny"))

        live.reset(running = true, requests = listOf(request), clearItems = false)
        assertEquals(2, items.size)
        assertTrue(live.snapshot().running)
        assertEquals(listOf(request), live.snapshot().pending)

        live.reset(running = false, requests = emptyList(), clearItems = true)
        assertTrue(items.isEmpty())
        assertFalse(live.snapshot().running)
        assertNull(live.snapshot().title)
    }

    @Test
    fun itemsTheStoredTranscriptNowCoversCanBeDropped() {
        live.addUser("first")
        event("message.complete", """{"text":"one","status":"complete"}""")
        val covered = live.keys()
        live.addUser("second")
        live.remove(covered)
        assertEquals(listOf("second"), items.map { (it as UserItem).text })
        // Text that arrives next starts a new message; it does not land in a dropped one.
        event("message.delta", """{"text":"two","turn_id":"U","segment":0,"offset":0}""")
        assertEquals("two", (items[1] as AssistantItem).text)
    }

    @Test
    fun cacheDeadlineSurvivesPartialFramesAndClearsOnACompleteReading() {
        event("session.info", """{"usage":{"calls":3,"cache_warm_until":1234.5}}""")
        event("session.usage", """{"prompt_cache_warm_until":2000.25}""")
        assertEquals(2000.25, live.snapshot().usage!!.cacheWarmUntil!!, 0.0)
        assertEquals(3L, live.snapshot().usage!!.calls)
        event("session.usage", """{"usage":{}}""")
        assertEquals(2000.25, live.snapshot().usage!!.cacheWarmUntil!!, 0.0)
        event("session.usage", """{"usage":{"cache_warm_until":0}}""")
        assertEquals(0.0, live.snapshot().usage!!.cacheWarmUntil!!, 0.0)
        assertEquals(3L, live.snapshot().usage!!.calls)
        event("session.info", """{"usage":{"calls":4}}""")
        assertNull(live.snapshot().usage!!.cacheWarmUntil)
    }

    @Test
    fun usageFollowsTheServerAndAnUnknownContextStaysUnknown() {
        // Before any request has reported it, how full the context is is not known. That is not zero.
        event("session.info", """{"running":false,"usage":{"input":0,"output":0,"total":0,"calls":0}}""")
        assertNull(live.snapshot().usage!!.contextPercent)

        event("message.start", """{"turn_id":"T"}""")
        event("session.usage", """{"usage":{"input":1200,"output":80,"reasoning":10,"total":1280,"calls":1,"context_used":21500,"context_max":200000,"context_percent":11,"context_estimated":true}}""")
        var usage = live.snapshot().usage!!
        assertEquals(11, usage.contextPercent)
        assertTrue(usage.contextEstimated)
        assertEquals(1200L, usage.input)

        // The end of the turn has the last word; a percentage the server leaves out is worked out.
        event("message.complete", """{"text":"done","status":"complete","usage":{"input":2400,"output":160,"total":2560,"calls":2,"context_used":50000,"context_max":200000,"avg_tps":63.4,"compressions":1}}""")
        usage = live.snapshot().usage!!
        assertEquals(UsageSnapshot(2400, 160, 0, 2560, 2, 1, 50000, 200000, 25, false, 63.4), usage)
    }

    @Test
    fun theTaskListIsTheNewestOneTheServerSent() {
        event("todo.updated", """{"revision":2,"todos":[{"id":"a","content":"Read the file","status":"completed"},{"id":"b","content":"Fix it","status":"in_progress"},{"id":"c","content":"Old idea","status":"cancelled"}]}""")
        var todos = live.snapshot().todos!!
        assertEquals(listOf("Read the file", "Fix it", "Old idea"), todos.items.map { it.content })
        assertEquals("a cancelled task is neither done nor to do", 1 to 2, todos.done to todos.counted)

        // An older list arriving late changes nothing; the task tool's result carries the list too.
        event("todo.updated", """{"revision":1,"todos":[{"id":"a","content":"Read the file","status":"pending"}]}""")
        assertEquals(2L, live.snapshot().todos!!.revision)
        event("tool.complete", """{"tool_id":"x","name":"todo","revision":3,"todos":[{"id":"b","content":"Fix it","status":"completed"}]}""")
        assertEquals(1 to 1, live.snapshot().todos!!.let { it.done to it.counted })

        // An emptied list is gone. What the server reports on attaching replaces whatever was held.
        event("todo.updated", """{"revision":4,"todos":[]}""")
        assertNull(live.snapshot().todos)
        live.setTodos(TodoList(1, listOf(TodoItem("z", "From the snapshot", "pending"))))
        assertEquals("From the snapshot", live.snapshot().todos!!.items.single().content)
        live.setTodos(null)
        assertNull(live.snapshot().todos)
    }

    @Test
    fun aCompressionHoldsTheChatBusyWithoutAReply() {
        // What a manual compression looks like on the wire: no `message.start` at all.
        event("status.update", """{"kind":"compressing","text":"Compressing context…"}""")
        event("session.info", """{"running":true}""")
        var state = live.snapshot()
        assertTrue(state.running && state.compressing)
        assertEquals("Compressing context…", state.status)
        event("status.update", """{"kind":"status","text":"ready"}""")
        event("session.info", """{"running":false}""")
        state = live.snapshot()
        assertFalse(state.running || state.compressing)
        assertEquals("", state.status)
    }

    @Test
    fun aMessageThatWaitsStaysLastUntilItsTurnComes() {
        live.addUser("first")
        event("message.start", """{"turn_id":"T1"}""")
        event("message.delta", """{"text":"Working","turn_id":"T1","segment":0,"offset":0}""")
        val waiting = live.addUser("second", tag = UserTag.Queued)
        // The running reply goes on above the waiting message.
        event("message.delta", """{"text":" on it","turn_id":"T1","segment":0,"offset":7}""")
        event("tool.start", """{"tool_id":"c1","name":"terminal"}""")
        var items = live.snapshot().items
        assertEquals(listOf("first", "Working on it", "tc1", "second"), items.map { (it as? UserItem)?.text ?: (it as? AssistantItem)?.text ?: it.key })
        assertEquals(UserTag.Queued, (items.last() as UserItem).tag)
        assertTrue(waiting in live.keys())

        // Its own reply starts by itself once the first has ended; from then on it is an ordinary message.
        event("tool.complete", """{"tool_id":"c1","name":"terminal","summary":"ok"}""")
        assertTrue(event("message.complete", """{"text":"","status":"complete"}"""))
        event("message.start", """{"turn_id":"T2"}""")
        event("message.delta", """{"text":"Second answer","turn_id":"T2","segment":0,"offset":0}""")
        items = live.snapshot().items
        assertEquals(UserItem(waiting, "second", emptyList()), items[items.size - 2])
        assertEquals("Second answer", (items.last() as AssistantItem).text)
    }

    @Test
    fun aMessageTheServerHeldForAnInstantStopsWaitingWhenItsReplyStarts() {
        // Seen on a real server: a message sent the moment a reply ended is answered with "held for
        // later", and then its own reply starts at once. No other reply was under way.
        live.addUser("first")
        event("message.start", """{"turn_id":"T1"}""")
        event("message.complete", """{"text":"one","status":"complete"}""")
        val next = live.addUser("second")
        live.retag(next, UserTag.Queued)
        assertEquals(UserTag.Queued, (live.snapshot().items.last() as UserItem).tag)
        event("message.start", """{"turn_id":"T2"}""")
        event("message.delta", """{"text":"two","turn_id":"T2","segment":0,"offset":0}""")
        val items = live.snapshot().items
        assertEquals("the reply follows its message", listOf("first", "one", "second", "two"), items.map { (it as? UserItem)?.text ?: (it as AssistantItem).text })
        assertEquals(UserTag.None, (items[2] as UserItem).tag)
    }

    @Test
    fun stoppingAReplyDiscardsWhatWaitedBehindIt() {
        live.addUser("first")
        event("message.start", """{"turn_id":"T1"}""")
        live.addUser("second", tag = UserTag.Queued)
        event("message.complete", """{"text":"","status":"interrupted"}""")
        val items = live.snapshot().items
        assertEquals("interrupted", (items[items.size - 2] as NoticeItem).kind)
        assertEquals(UserTag.Dropped, (items.last() as UserItem).tag)
        // A reply that starts later has nothing left to pick up.
        live.addUser("third")
        event("message.start", """{"turn_id":"T2"}""")
        assertEquals(UserTag.Dropped, live.snapshot().items.filterIsInstance<UserItem>().first { it.text == "second" }.tag)
    }

    @Test
    fun aMessageIsShownTheWayTheServerTookIt() {
        live.addUser("first")
        event("message.start", """{"turn_id":"T1"}""")
        // Meant to steer, but the server held it for the next turn.
        val steer = live.addUser("look at the tests too", tag = UserTag.Steered)
        live.retag(steer, UserTag.Queued)
        assertEquals(UserTag.Queued, (live.snapshot().items.last() as UserItem).tag)
        // Meant to wait, but the reply had just ended: it became an ordinary message of a new turn.
        event("message.complete", """{"text":"done","status":"complete"}""")
        val late = live.addUser("and one more", tag = UserTag.Queued)
        live.retag(late, UserTag.None)
        val state = live.snapshot()
        assertTrue(state.running)
        assertEquals(UserTag.None, state.items.filterIsInstance<UserItem>().first { it.text == "and one more" }.tag)
        // Taken back when the send failed, wherever it was shown.
        val failed = live.addUser("never sent", tag = UserTag.Queued)
        live.sendFailed(failed, turnWasRunning = true)
        assertFalse(failed in live.keys())
    }

    @Test
    fun unknownEventsAreIgnored() {
        assertFalse(event("moa.progress", """{"anything":1}"""))
        assertFalse(event("message.delta", """{"text":null}"""))
        assertFalse(event("tool.start", """{"name":"no id"}"""))
        assertTrue(items.isEmpty())
    }

    @Test
    fun delegatedAgentsGetACardEachUnderTheCallThatStartedThem() {
        live.addUser("research both")
        event("message.start", """{"turn_id":"T"}""")
        event("tool.start", """{"tool_id":"d1","name":"delegate_task","args":{"tasks":2}}""")
        event("subagent.spawn_requested", """{"subagent_id":"a1","goal":"Find A","task_index":0,"task_count":2}""")
        event("subagent.spawn_requested", """{"subagent_id":"a2","goal":"Find B","task_index":1,"task_count":2}""")
        assertEquals(listOf("live0", "td1", "aa1", "aa2"), items.map { it.key })
        assertEquals(AgentItem("aa1", "Find A", "queued", subagentId = "a1", details = mapOf("task_count" to "2", "task_index" to "0")), items[2])

        event("subagent.start", """{"subagent_id":"a1","goal":"Find A","model":"glm-5.3-flash","depth":0}""")
        event("subagent.tool", """{"subagent_id":"a1","tool_name":"web_search","tool_count":1}""")
        assertEquals(AgentItem("aa1", "Find A", "running", model = "glm-5.3-flash", lastTool = "web_search", toolCount = 1, subagentId = "a1", details = mapOf("task_count" to "2", "task_index" to "0")), items[2])
        event("subagent.thinking", """{"subagent_id":"a2","text":"hm"}""")
        assertEquals("running", (items[3] as AgentItem).status)

        event("subagent.complete", """{"subagent_id":"a1","status":"completed","summary":"A is 1","duration_seconds":3.4,"tool_count":2}""")
        // A progress line that arrives late does not bring a finished agent back to life.
        event("subagent.progress", """{"subagent_id":"a1","text":"wrapping up"}""")
        val done = items[2] as AgentItem
        assertEquals(listOf("completed", "A is 1", 2, 3.4), listOf(done.status, done.summary, done.toolCount, done.durationSeconds))
        assertTrue(done.finished)
        event("subagent.complete", """{"subagent_id":"a2","status":"failed","summary":"no network"}""")

        event("tool.complete", """{"tool_id":"d1","name":"delegate_task","summary":"2 done"}""")
        event("message.delta", """{"text":"A is 1.","turn_id":"T","segment":0,"offset":0}""")
        assertTrue(event("message.complete", """{"text":"A is 1.","status":"complete"}"""))
        // The reply comes after the cards, not between the call and its agents.
        assertEquals(listOf("live0", "td1", "aa1", "aa2", "live1"), items.map { it.key })
        assertEquals("failed", (items[3] as AgentItem).status)
    }

    @Test
    fun anAgentGoesOnWorkingAfterTheReplyThatStartedItHasEnded() {
        // As a real server does it: the call returns at once, the reply ends, the agent works on
        // in the background, and when it is done the server starts a reply by itself.
        live.addUser("research")
        event("message.start", """{"turn_id":"T1"}""")
        event("tool.start", """{"tool_id":"d1","name":"delegate_task"}""")
        event("subagent.spawn_requested", """{"subagent_id":"sa-0","goal":"Find A","task_index":0,"depth":0,"tool_count":0}""")
        event("subagent.start", """{"subagent_id":"sa-0","delegation_id":"deleg_1","goal":"Find A","task_index":0}""")
        event("tool.complete", """{"tool_id":"d1","name":"delegate_task","result":{"status":"dispatched","mode":"background"}}""")
        event("message.delta", """{"text":"Dispatched.","turn_id":"T1","segment":0,"offset":0}""")
        assertTrue(event("message.complete", """{"text":"Dispatched.","status":"complete"}"""))
        event("session.info", """{"running":false}""")
        assertFalse(live.snapshot().running)
        assertEquals("the reply ended, the agent did not", "running", items.filterIsInstance<AgentItem>().single().status)

        event("subagent.tool", """{"subagent_id":"sa-0","goal":"Find A","tool_name":"terminal","tool_count":1}""")
        assertFalse("an agent at work is not a reply under way", live.snapshot().running)
        event("subagent.complete", """{"subagent_id":"sa-0","goal":"Find A","status":"completed","summary":"A is 1","duration_seconds":5.2,"tool_count":1}""")
        event("status.update", """{"kind":"process","text":"Subagent Task Completed: Find A"}""")
        event("message.start", """{"turn_id":"T2"}""")
        assertTrue(live.snapshot().running)
        event("message.delta", """{"text":"A is 1.","turn_id":"T2","segment":0,"offset":0}""")
        event("message.complete", """{"text":"A is 1.","status":"complete"}""")

        // The card stays under the call that started the agent; the report comes last.
        assertEquals(listOf("live0", "td1", "asa-0", "live1", "live2"), items.map { it.key })
        assertEquals(AgentItem("asa-0", "Find A", "completed", lastTool = "terminal", toolCount = 1, summary = "A is 1", durationSeconds = 5.2, subagentId = "sa-0", details = mapOf("delegation_id" to "deleg_1", "task_index" to "0")), items[2])
        assertEquals("A is 1.", (items.last() as AssistantItem).text)
    }

    @Test
    fun anAgentFoundAtWorkWhenTheChatIsOpenedGetsItsCard() {
        // From `subagent.list`: the call that started it is in the stored transcript, not here.
        live.addAgent(json("""{"subagent_id":"sa-0","parent_id":null,"depth":0,"goal":"Find A","model":"glm","status":"running","tool_count":2,"last_tool":"terminal"}"""))
        assertEquals(AgentItem("asa-0", "Find A", "running", model = "glm", lastTool = "terminal", toolCount = 2, subagentId = "sa-0"), items.single())
        // A reply being written is not cut in two by a card that turns up meanwhile.
        event("message.start", """{"turn_id":"T"}""")
        event("message.delta", """{"text":"Half","turn_id":"T","segment":0,"offset":0}""")
        event("subagent.start", """{"subagent_id":"sa-1","goal":"Find B"}""")
        event("message.delta", """{"text":" done","turn_id":"T","segment":0,"offset":4}""")
        assertEquals(listOf("asa-0", "asa-1", "live0"), items.map { it.key })
        assertEquals("Half done", (items.last() as AssistantItem).text)
    }

    @Test
    fun anAgentReportingOutsideAReplyDoesNotMakeTheChatLookBusy() {
        assertFalse(event("subagent.progress", """{"subagent_id":"bg","goal":"Nightly check","text":"still at it"}"""))
        assertFalse(live.snapshot().running)
        assertEquals(AgentItem("abg", "Nightly check", "running", subagentId = "bg", details = mapOf("text" to "still at it")), items.single())
        // The "that was kind" animation of the desktop app names no message: nothing to show.
        assertFalse(event("reaction", """{"kind":"vibe"}"""))
        assertEquals(1, items.size)
    }


    // The frame Hermes 1.0.0's session authority sent after a tool round, as recorded.
    private val authorityUsage = """{"usage":{"model":"gpt-6-luna","input":66,"output":460,"reasoning":85,"prompt":228573,
        "completion":460,"total":229033,"calls":22,"context_used":10892,"context_max":1050000,"context_percent":1,
        "context_source":"provider_usage","context_estimated":false,"compressions":0,"cache_hit_pct":95,"avg_latency_s":1.5,
        "avg_tps":18.3,"active_subagents":0,"cache_warm_until":1796916773.339},"input_tokens":66,"output_tokens":460,
        "cache_read_tokens":217618,"cache_write_tokens":10889,"prompt_tokens":228573,"completion_tokens":460,"total_tokens":229033,
        "reasoning_tokens":85,"api_calls":22,"last_prompt_tokens":10892,"context_tokens":10978,"context_length":1050000,
        "config_context_length":null,"context_source":"provider_usage","compression_count":0,"avg_latency_s":1.46,
        "tokens_per_s":18.28,"last_turn_tokens":35,"rate_limit":null,"active_subagents":0,"model":"gpt-6-luna",
        "provider":"openai-api","fallback_model":null,"prompt_cache_warm_until":1796916773.339}"""

    @Test fun theAuthorityUsageFrameBecomesTypedFiguresThatOutlastTheFramesWithoutThem() {
        event("session.usage", authorityUsage)
        val first = live.snapshot().usage!!
        assertEquals(66L, first.input)
        assertEquals(217618L, first.cacheRead)
        assertEquals(10889L, first.cacheWrite)
        assertEquals(95, first.cacheHitPercent)
        assertEquals(1.5, first.averageLatencySeconds!!, 0.0)
        assertEquals("gpt-6-luna", first.model)
        assertEquals("openai-api", first.provider)
        assertFalse(first.fallback)
        assertTrue(first.rateLimits.isEmpty())

        // The turn's end carries the nested summary only: what only the frame above said stays.
        event("message.complete", """{"text":"ok","status":"complete","usage":{"model":"gpt-6-luna","input":70,"output":480,
            "calls":23,"cache_hit_pct":96,"avg_latency_s":1.4}}""")
        event("session.info", """{"running":false,"usage":{"model":"gpt-6-luna","input":70,"output":480,"calls":23,"cache_hit_pct":96}}""")
        val after = live.snapshot().usage!!
        assertEquals(70L, after.input)
        assertEquals(96, after.cacheHitPercent)
        assertEquals(217618L, after.cacheRead)
        assertEquals(10889L, after.cacheWrite)
        assertEquals("openai-api", after.provider)

        // A cold-cache notice changes the cache's state alone.
        event("session.usage", """{"prompt_cache_warm_until":0.0}""")
        assertEquals(after.copy(cacheWarmUntil = 0.0), live.snapshot().usage)
    }

    @Test fun aFallbackModelAndRateLimitsAreSetAndClearedByTheirKeys() {
        event("session.usage", authorityUsage.replace("\"fallback_model\":null", "\"fallback_model\":\"backup-model\"")
            .replace("\"rate_limit\":null", """"rate_limit":{"requests_min":{"limit":60,"remaining":59,"reset_seconds":20,"captured_at":1000},
                "requests_hour":{"limit":0,"remaining":0,"reset_seconds":0,"captured_at":0},
                "tokens_min":{"limit":0,"remaining":0,"reset_seconds":0,"captured_at":0},
                "tokens_hour":{"limit":100000,"remaining":90000,"reset_seconds":1800.5,"captured_at":1000},
                "captured_at":1000,"provider":"openai"}"""))
        var usage = live.snapshot().usage!!
        assertTrue(usage.fallback)
        assertEquals(listOf(RateLimit(RateWindow.RequestsPerMinute, 60, 59, 1_020_000), RateLimit(RateWindow.TokensPerHour, 100_000, 90_000, 2_800_500)),
            usage.rateLimits)
        // Absent from the turn's end: kept.
        event("message.complete", """{"text":"ok","status":"complete","usage":{"model":"gpt-6-luna","input":70,"calls":23}}""")
        usage = live.snapshot().usage!!
        assertTrue(usage.fallback)
        assertEquals(2, usage.rateLimits.size)
        // Null in the next frame: cleared.
        event("session.usage", authorityUsage)
        usage = live.snapshot().usage!!
        assertFalse(usage.fallback)
        assertTrue(usage.rateLimits.isEmpty())
    }

    @Test fun anotherModelOrCountersThatStartAgainDropWhatSpokeOfTheOldOnes() {
        event("session.info", """{"model":"gpt-6-luna","provider":"openai-api"}""")
        event("session.usage", authorityUsage)
        // The chat moved to another model: the provider named for the old one is not carried over.
        event("session.info", """{"model":"glm-5","provider":"zai","usage":{"model":"glm-5","input":1,"calls":1}}""")
        val usage = live.snapshot().usage!!
        assertEquals("glm-5", usage.model)
        assertEquals("zai", usage.provider)
        // Its agent was rebuilt, so the cache counters of the old one no longer apply.
        assertNull(usage.cacheRead)
        assertNull(usage.cacheWrite)
    }

    @Test fun aSwitchAnnouncedWithoutASummaryDropsWhatSpokeOfTheOldModel() {
        event("session.info", """{"model":"gpt-6-luna","provider":"openai-api"}""")
        event("session.usage", authorityUsage.replace("\"fallback_model\":null", "\"fallback_model\":\"backup-model\"")
            .replace("\"rate_limit\":null", """"rate_limit":{"tokens_hour":{"limit":100000,"remaining":90000,"reset_seconds":1800,"captured_at":1000}}"""))
        assertTrue(live.snapshot().usage!!.fallback)
        // Hermes 1.0.0 answers a model switch with these two frames, and says nothing more until the next reply.
        event("session.info", """{"source":"tui","model":"glm-5","provider":"zai","lazy":false}""")
        event("session.usage", """{"prompt_cache_warm_until":0.0}""")
        val usage = live.snapshot().usage!!
        assertEquals("glm-5", usage.model)
        assertEquals("zai", usage.provider)
        assertFalse(usage.fallback)
        assertTrue(usage.rateLimits.isEmpty())
        assertEquals(0.0, usage.cacheWarmUntil!!, 0.0)
        // A frame that names the model the counters are for changes nothing.
        event("session.info", """{"model":"glm-5","provider":"zai"}""")
        assertEquals(usage, live.snapshot().usage)
    }

    @Test fun aSummaryStillAboutTheOldModelKeepsItsProvider() {
        // Hermes 0.23.6, a model picked during a reply: the summary speaks of the old agent until the next reply.
        event("session.info", """{"model":"gpt-6-luna","provider":"openai-api"}""")
        event("session.usage", authorityUsage)
        event("session.info", """{"model":"glm-5","provider":"zai","running":true,"usage":{"model":"gpt-6-luna","input":70,"calls":23}}""")
        val usage = live.snapshot().usage!!
        assertEquals("gpt-6-luna", usage.model)
        assertEquals("openai-api", usage.provider)
    }

    @Test fun theNestedSummaryAloneGivesTheCacheRateAndTheModel() {
        // Hermes 0.23.6, a socket that runs no sessions: no cache counts, no provider in the frame.
        event("session.info", """{"model":"glm-5.3-flash","provider":"zai"}""")
        event("session.usage", """{"usage":{"model":"glm-5.3-flash","input":11916,"output":181,"reasoning":110,"prompt":69900,
            "completion":181,"total":70081,"calls":6,"context_used":11771,"context_max":1000000,"context_percent":1,
            "context_source":"provider_usage","context_estimated":false,"compressions":0,"cache_hit_pct":83,"avg_latency_s":1.5,
            "avg_tps":19.6,"cache_warm_until":1796917328.078,"active_subagents":0}}""")
        val usage = live.snapshot().usage!!
        assertEquals(11916L, usage.input)
        assertEquals(83, usage.cacheHitPercent)
        assertNull(usage.cacheRead)
        assertEquals(1.5, usage.averageLatencySeconds!!, 0.0)
        assertEquals("glm-5.3-flash", usage.model)
        // From the chat's settings, as the model is the same.
        assertEquals("zai", usage.provider)
    }

    @Test fun aCompactionNoticeUpdatesTheContextAndKeepsTheRest() {
        event("session.usage", authorityUsage)
        event("session.usage", """{"prompt_cache_warm_until":0.0,"compression_count":1,"last_prompt_tokens":3000,
            "context_tokens":3000,"context_source":"local_estimate","context_length":1050000}""")
        val usage = live.snapshot().usage!!
        assertEquals(3000L, usage.contextUsed)
        assertTrue(usage.contextEstimated)
        assertEquals(1L, usage.compressions)
        assertEquals(0.0, usage.cacheWarmUntil!!, 0.0)
        assertEquals(217618L, usage.cacheRead)
        assertEquals(95, usage.cacheHitPercent)
        assertEquals("openai-api", usage.provider)
    }

    @Test fun aPlanAllowanceIsReadFromTheSummary() {
        event("session.usage", """{"usage":{"input":1,"calls":1,"plan_gauge":{"id":"day","label":"Today","used_bp":4250,"resets_at_ms":1800000000000}}}""")
        assertEquals(PlanAllowance(42.5, 1_800_000_000_000), live.snapshot().usage!!.plan)
    }

    @Test fun steeringAnAdmissionSurvivesSnapshotsBeforeAndAfterTheReceipt() {
        val queued = """{"pending":[{"admission_id":"q","status":"queued","controls":["steer"],"text":"More"}]}"""
        val started = """{"pending":[{"admission_id":"q","status":"started","steering":true}]}"""
        val empty = """{"pending":[]}"""
        for (before in listOf(queued, started, empty)) {
            live.reset(running = true, requests = emptyList(), clearItems = true)
            live.addUser("First")
            live.applyServerQueue(json(queued))
            val (key, input) = live.snapshot().queueByKey.entries.single()
            assertTrue(input.steerable)
            assertFalse(input.editable)
            live.applyServerQueue(json(before))
            live.confirmSteer(key, input, 1)
            live.applyServerQueue(json(empty))
            assertTrue(live.snapshot().queueByKey.isEmpty())
            assertEquals(listOf("First" to UserTag.None, "More" to UserTag.Steered),
                items.filterIsInstance<UserItem>().map { it.text to it.tag })
        }
    }

    private fun admitted(input: String, status: String = "queued", held: Boolean = false) =
        """{"running":false,"pending":[{"admission_id":"a1","status":"$status","input_id":"$input","text":"Hi"}],"queue_held":$held}"""

    @Test fun theAdmissionOfAMessageJustSentDoesNotEndItsTurn() {
        live.configureServerQueue(true)
        // The reply before ends, and its closing frame comes as expected.
        live.addUser("first")
        event("message.start")
        assertTrue(event("message.complete", """{"text":"one","status":"complete"}"""))
        assertFalse(event("session.info", """{"running":false,"pending":[]}"""))
        // The next message is admitted as queued and claimed a moment later.
        val key = live.addUser("Hi")
        live.sent(key, after = 3, submission = "sub-2")
        assertFalse(event("session.info", admitted("sub-2")))
        assertTrue(live.snapshot().running)
        event("message.start")
        assertTrue(live.snapshot().running)
        assertTrue(event("message.complete", """{"text":"two","status":"complete"}"""))
        assertFalse(live.snapshot().running)
    }

    @Test fun anAdmissionThatIsHeldGoneOrSomebodyElsesEndsTheTurn() {
        live.configureServerQueue(true)
        for (info in listOf("""{"running":false,"pending":[]}""", admitted("another"), admitted("sub", status = "terminal"),
            admitted("sub", held = true))) {
            val key = live.addUser("Hi")
            live.sent(key, after = 3, submission = "sub")
            assertTrue(info, event("session.info", info))
            assertFalse(info, live.snapshot().running)
        }
    }

    @Test fun anAdmissionBehindALostTurnEndsTheTurn() {
        live.configureServerQueue(true)
        // The server pauses its queue until the lost turn is discarded, so the message is not claimed.
        val lostRow = """{"admission_id":"a0","status":"unknown","execution_generation":2,"input_id":"old","text":"Before"}"""
        for (row in listOf(lostRow, lostRow.replace(""","execution_generation":2""", ""))) {
            val key = live.addUser("Hi")
            live.sent(key, after = 3, submission = "sub")
            val info = """{"running":false,"pending":[$row,{"admission_id":"a1","status":"queued","input_id":"sub","text":"Hi"}],"queue_held":false}"""
            assertTrue(info, event("session.info", info))
            assertFalse(info, live.snapshot().running)
        }
    }

    @Test fun aSubmissionThatFailsAfterItsAdmissionEndsTheTurn() {
        live.configureServerQueue(true)
        val key = live.addUser("Hi")
        live.sent(key, after = 3, submission = "sub")
        assertFalse(event("session.info", admitted("sub")))
        live.sendFailed(key, turnWasRunning = false)
        assertFalse(live.snapshot().running)
        assertTrue(items.isEmpty())
    }

    @Test fun aLegacySocketEndsTheTurnAtAnyNotRunning() {
        val key = live.addUser("Hi")
        live.sent(key, after = 3, submission = null)
        assertTrue(event("session.info", admitted("sub")))
    }

    @Test fun theReceiptNamesTheRowsOfTheTurnsMessages() {
        val asked = live.addUser("Hello there")
        live.sent(asked, after = 5)
        event("message.start", """{"turn_id":"T"}""")
        event("message.delta", """{"text":"Looking.","turn_id":"T","segment":0,"offset":0}""")
        event("tool.start", """{"tool_id":"c1","name":"terminal"}""")
        event("tool.complete", """{"tool_id":"c1","name":"terminal","result_text":"ok"}""")
        val steered = live.addUser("And the other one", tag = UserTag.Steered)
        live.sent(steered, after = 6)
        event("message.delta", """{"text":"Done","turn_id":"T","segment":1,"offset":0}""")
        event("message.complete", """{"text":"Done","status":"complete","persisted_turn":{"row_ids":[6,7,8,9,10],
            "complete":false,"user_row_id":6,"user_row_ids":[6,9],"final_assistant_row_id":10}}""")
        val traces = live.snapshot().traces
        val (looking, done) = items.filterIsInstance<AssistantItem>().map { it.key }
        assertEquals(StoredTrace(row = 6, after = 5), traces[asked])
        assertEquals(StoredTrace(row = 9, after = 6), traces[steered])
        assertEquals(StoredTrace(rows = setOf(6L, 7L, 8L, 9L, 10L)), traces[looking])
        assertEquals(StoredTrace(row = 10, rows = setOf(6L, 7L, 8L, 9L, 10L)), traces[done])
    }

    @Test fun withoutAReceiptTheRepliesAreNewerThanWhatWasHeldAtSending() {
        val asked = live.addUser("Hello there")
        live.sent(asked, after = 5)
        event("message.start")
        event("message.delta", """{"text":"Done"}""")
        event("notice", """{"message":"Heads up"}""")
        event("message.complete", """{"text":"Done","status":"complete"}""")
        val traces = live.snapshot().traces
        assertEquals(StoredTrace(after = 5), traces[asked])
        assertEquals(StoredTrace(after = 5), traces[items.filterIsInstance<AssistantItem>().single().key])
        assertEquals(2, traces.size)
    }

    @Test fun aReceiptThatCannotBePairedInOrderNamesNoMessage() {
        val first = live.addUser("one")
        live.sent(first, after = 5)
        val second = live.addUser("two", tag = UserTag.Steered)
        live.sent(second, after = 5)
        event("message.start")
        event("message.complete", """{"text":"ok","status":"complete","persisted_turn":{"row_ids":[6,7],"user_row_id":6}}""")
        assertEquals(StoredTrace(after = 5), live.snapshot().traces[first])
        assertEquals(StoredTrace(after = 5), live.snapshot().traces[second])
    }

    @Test fun aFailedReplyIsTracedLikeAnyOtherForHermesStoresTheFailure() {
        val asked = live.addUser("Hello there")
        live.sent(asked, after = 5)
        event("message.start")
        event("message.complete", """{"text":"","status":"error","error":"Rate limited","persisted_turn":{"row_ids":[6,7],
            "complete":false,"user_row_id":6,"user_row_ids":[6]}}""")
        val failed = items.filterIsInstance<AssistantItem>().single { it.failed }
        assertEquals(StoredTrace(rows = setOf(6L, 7L)), live.snapshot().traces[failed.key])
        // A reply that failed partway, and an error with no receipt.
        val again = live.addUser("Again")
        live.sent(again, after = 7)
        event("message.start")
        event("message.delta", """{"text":"Look"}""")
        event("message.complete", """{"text":"","status":"error","error":"Lost","persisted_turn":{"row_ids":[8,9],"user_row_ids":[8]}}""")
        val partial = items.filterIsInstance<AssistantItem>().last()
        assertTrue(partial.failed)
        assertEquals(StoredTrace(rows = setOf(8L, 9L)), live.snapshot().traces[partial.key])
        val third = live.addUser("Once more")
        live.sent(third, after = 9)
        event("error", """{"message":"Provider down"}""")
        assertEquals(StoredTrace(after = 9), live.snapshot().traces[items.filterIsInstance<AssistantItem>().last().key])
    }

    @Test fun theTurnsLastThinkingIsNotGivenToTheReplyWhenAStepBeforeShowedIt() {
        // Hermes' message.complete carries the turn's latest thinking, here that of the step that called the tool.
        live.addUser("Hello there")
        event("message.start")
        event("reasoning.delta", """{"text":"Let me check. "}""")
        event("tool.start", """{"tool_id":"c1","name":"terminal"}""")
        event("tool.complete", """{"tool_id":"c1","name":"terminal","result_text":"ok"}""")
        event("message.delta", """{"text":"Done"}""")
        event("message.complete", """{"text":"Done","status":"complete","reasoning":"Let me check."}""")
        val replies = items.filterIsInstance<AssistantItem>()
        assertEquals(listOf("Let me check. ", ""), replies.map { it.reasoning })
        // Thinking no step showed is the reply's own.
        live.addUser("Again")
        event("message.start")
        event("message.delta", """{"text":"Fine"}""")
        event("message.complete", """{"text":"Fine","status":"complete","reasoning":"Short one."}""")
        assertEquals("Short one.", items.filterIsInstance<AssistantItem>().last().reasoning)
    }

    @Test fun messagesDroppedAtAStopAreNeverTakenForStoredOnes() {
        live.addUser("work")
        event("message.start")
        val waiting = live.addUser("later", tag = UserTag.Queued)
        live.sent(waiting, after = 5)
        event("message.complete", """{"text":"","status":"interrupted"}""")
        assertEquals(UserTag.Dropped, (items.single { it.key == waiting } as UserItem).tag)
        assertNull(live.snapshot().traces[waiting])
    }
}
