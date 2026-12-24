package me.zerot2.talaria.ops

import java.time.ZoneOffset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import me.zerot2.talaria.auth.HermesException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val NOW = 1_766_570_400L // 2025-12-24 10:00 UTC
private const val HOUR = 3600L

/** The web client's test/recent.test.ts, case by case, so that both clients tell the same. */
class RecentTest {

    private fun task(id: String, status: String, title: String = "Title $id") =
        KanbanTask(id = id, title = title, assignee = "writer", status = status, createdAt = NOW - 10 * HOUR)

    private fun doneTask(id: String, at: Long, title: String = "Title $id") =
        task(id, "done", title).copy(completedAt = at, latestSummary = "Result $id")

    private fun event(kind: String, at: Long, payload: String? = null, run: Long? = null) =
        TaskEvent(kind = kind, payload = payload?.let(Json::parseToJsonElement), createdAt = at, runId = run)

    private fun detail(of: KanbanTask, vararg events: TaskEvent, comments: List<TaskComment> = emptyList(), runs: List<TaskRun> = emptyList()) =
        TaskDetail(task = of, comments = comments, runs = runs, events = events.mapIndexed { i, event -> event.copy(id = i + 1L) })

    private fun run(id: Long, summary: String? = null, error: String? = null, profile: String = "writer", outcome: String? = null, endedAt: Long? = null) =
        TaskRun(id = id, profile = profile, status = "done", startedAt = NOW - 9 * HOUR, endedAt = endedAt, outcome = outcome, summary = summary, error = error)

    private fun comment(id: Long, author: String, body: String, at: Long) = TaskComment(id = id, author = author, body = body, createdAt = at)

    private fun issue(id: String, state: String, at: Long, card: String? = null, chat: String = "null", steps: String? = null): String {
        val kind = if (state == "stuck" || state == "done") state else "started"
        val course = steps ?: """[{"at":$at,"kind":"$kind","by":"Agent","text":"Step $id"}]"""
        return """{"id":"$id","code":"LAB-$id","title":"Issue $id","url":"https://multica.example/i/1","state":"$state","at":$at,""" +
            """"card":${card?.let { "\"$it\"" }},"chat":$chat,"steps":$course}"""
    }

    private fun page(n: Int, vararg items: String, v: Int = 1): KanbanTask {
        val at = if (n == 0) """"at":${NOW - 600},""" else ""
        return task("t_page$n", "blocked").copy(
            idempotencyKey = "focus:recent:$n",
            body = """{"talaria":"recent","v":$v,"page":$n,"pages":8,$at"items":[${items.joinToString(",")}]}""",
        )
    }

    /** A server with these boards; the calls made are kept. A board or card in [down] fails with that status. */
    private class Server(var boards: Map<String, List<KanbanTask>>, val details: MutableMap<String, TaskDetail> = mutableMapOf()) : RecentApi {
        val down = mutableMapOf<String, Int>()
        val calls = mutableListOf<String>()
        var most = 0
        private var busy = 0
        val reader = RecentReader(this, Dispatchers.Unconfined) { NOW }

        private fun check(what: String) = down[what]?.let { throw HermesException.Server(it, what) }

        override suspend fun boards() = boards.keys.map { Board(it, it.uppercase()) }
        override suspend fun cards(board: String): List<KanbanTask> { check(board); return boards.getValue(board) }
        override suspend fun task(board: String, id: String): TaskDetail {
            calls += id
            most = maxOf(most, ++busy)
            repeat(3) { yield() }
            busy--
            check(id)
            return details[id] ?: TaskDetail(boards.values.flatten().first { it.id == id })
        }

        suspend fun read() = reader.read()!!
    }

    @Test fun textForProgramsGivesItsReasonOrNothingAndMarkdownMarksGo() {
        assertEquals("Ship it?", readable("""{"kind":"needs_input","reason":"Ship it?"}"""))
        assertEquals("", readable("""{"kind":"needs_input"}"""))
        assertEquals("", readable("""[{"a":1}]"""))
        assertEquals("", readable("""[swarm:blackboard] {"key":1}"""))
        assertEquals("[Draft] is ready", readable("[Draft] is ready"))
        // The parser here would take a bare word for a value; the web's does not.
        assertEquals("[Draft]", readable("[Draft]"))
        assertEquals("", readable("[1.5e3, true, null]"))
        assertEquals("Result\nAll checks pass, 2 ** 3", readable("## Result\n**All** checks pass, 2 ** 3"))
        assertEquals("wait for the build", readable("SCHEDULED_UNTIL=2026-01-01T00:00:00Z wait for the build"))
        assertEquals("after Friday", readable("SCHEDULED: after Friday"))
        assertEquals("No key", readable("BLOCKED: No key"))
        assertEquals("", readable(null))
    }

    @Test fun aStuckRowShowsTheQuestionInALongerText() {
        assertEquals("是否核准發布？", questionIn("驗收通過，共 12 項。是否核准發布？核准後約 5 分鐘。"))
        assertEquals("Which colour do you want?", questionIn("All 1.2 checks pass. Which colour do you want? Blue is the default."))
        assertEquals("See https://a.example/?q=1 for the log.", questionIn("See https://a.example/?q=1 for the log."))
        assertEquals("No key for the mail server", questionIn("No key for the mail server"))
        val long = "a.b ".repeat(5000) + "?"
        assertEquals(long, questionIn(long))
    }

    @Test fun onlyAddressesABrowserCanOpenSafelyBecomeLinks() {
        assertEquals("multica.example", safeLink("https://multica.example/i/1")?.host)
        assertEquals("localhost", safeLink("http://localhost:3000/i/1")?.host)
        for (bad in listOf("javascript:alert(1)", "http://example.com", "https://a:b@example.com", "", null, "x")) assertNull(bad, safeLink(bad))
    }

    @Test fun aCardsStatusDecidesItsStateTriageOnlyAfterTrouble() {
        assertEquals(MatterState.Stuck, cardState(task("a", "blocked"), null))
        for (status in listOf("running", "ready", "review", "scheduled")) assertEquals(status, MatterState.Doing, cardState(task("a", status), null))
        assertEquals(MatterState.Done, cardState(task("a", "done"), null))
        for (status in listOf("todo", "archived", "later")) assertNull(status, cardState(task("a", status), null))
        val triage = task("a", "triage")
        assertNull(cardState(triage, null))
        assertEquals(MatterState.Stuck, cardState(triage, detail(triage, event("created", 1), event("block_loop_detected", 2), event("commented", 3), event("edited", 4))))
        assertEquals(MatterState.Stuck, cardState(triage, detail(triage, event("gave_up", 2))))
        assertNull(cardState(triage, detail(triage, event("block_loop_detected", 2), event("status", 3, """{"status":"triage"}"""))))
        assertNull(cardState(triage, detail(triage, event("created", 1))))
    }

    @Test fun aCardsEventsRunsAndNotesBecomeStepsWhatIsNoStepIsLeftOut() {
        val card = task("a", "done").copy(createdAt = 100)
        val steps = cardSteps(detail(
            card,
            event("created", 100, """{"assignee":"writer"}"""),
            event("promoted", 101),
            event("claimed", 200, """{"lock":"x"}""", 1),
            event("spawned", 200, """{"pid":1}""", 1),
            event("heartbeat", 250, """{"note":"x"}""", 1),
            event("blocked", 300, """{"reason":"{\"kind\":\"needs_input\",\"reason\":\"Which one?\"}","kind":"needs_input"}""", 1),
            event("commented", 400, """{"author":"sam"}"""),
            event("unblocked", 401),
            event("claimed", 500, "{}", 2),
            event("crashed", 600, """{"pid":2}""", 2),
            event("gave_up", 601, """{"error":"pid 2 exited"}"""),
            event("promoted_manual", 700, """{"reason":null}"""),
            event("claimed", 701, "{}", 3),
            event("something_new", 800),
            event("completed", 5000, """{"summary":"First line"}""", 3),
            runs = listOf(run(1, summary = "raw"), run(2, error = "pid 2 exited with 1"), run(3, summary = "First line\nand the rest", profile = "editor")),
            comments = listOf(comment(1, "sam", "The blue one", 400), comment(2, "", "nobody", 420), comment(3, "bot", """{"kind":"x"}""", 430)),
        ))
        assertEquals(
            listOf(
                RecentStep(100, StepKind.Opened),
                RecentStep(200, StepKind.Started, "writer"),
                RecentStep(300, StepKind.Stuck, "writer", "Which one?"),
                RecentStep(400, StepKind.Said, "sam", "The blue one"),
                RecentStep(401, StepKind.Resumed),
                RecentStep(500, StepKind.Started, "writer"),
                RecentStep(601, StepKind.Failed, "writer", "pid 2 exited with 1", outcome = "gave_up"),
                RecentStep(700, StepKind.Resumed),
                RecentStep(701, StepKind.Started, "editor"),
                RecentStep(5000, StepKind.Done, "editor", "First line\nand the rest"),
            ),
            steps,
        )
    }

    @Test fun runsStandInForEventsHermesHasClearedAndItsOwnNotesAreNoSteps() {
        val card = task("a", "done").copy(createdAt = 100)
        val steps = cardSteps(detail(
            card, event("decomposed", 150),
            runs = listOf(run(1, endedAt = 900, outcome = "completed", summary = "Done it"), run(2, endedAt = 950, outcome = "reclaimed"), run(3)),
            comments = listOf(comment(1, "orchestrator", "Decomposed into t_1, t_2.", 150)),
        ))
        assertEquals(listOf(RecentStep(100, StepKind.Opened), RecentStep(900, StepKind.Done, "writer", "Done it")), steps)
    }

    @Test fun theSameThingToldTwiceAtOneMomentIsOneStep() {
        fun step(at: Long, kind: StepKind, text: String, by: String = "") = RecentStep(at, kind, by, text)
        assertEquals(
            listOf(step(12, StepKind.Stuck, "No key", "writer")),
            mergeSteps(listOf(step(10, StepKind.Said, "BLOCKED: No key", "writer"), step(12, StepKind.Stuck, "No key"))),
        )
        assertEquals(2, mergeSteps(listOf(step(10, StepKind.Said, "No key"), step(500, StepKind.Stuck, "No key"))).size)
        assertEquals(2, mergeSteps(listOf(step(10, StepKind.Said, "One"), step(10, StepKind.Said, "Two"))).size)
        assertEquals(2, mergeSteps(listOf(step(10, StepKind.Started, ""), step(200, StepKind.Started, ""))).size)
        // Within a second the order given stays: stuck, then resumed.
        assertEquals(listOf(StepKind.Stuck, StepKind.Resumed), mergeSteps(listOf(step(10, StepKind.Stuck, "a"), step(10, StepKind.Resumed, ""))).map { it.kind })
    }

    @Test fun focusCardsAreReadAsIssuesWhatThisAppDoesNotKnowIsLeftOutQuietly() {
        val steps = """[{"at":$NOW,"kind":"danced","text":"x"},{"at":"no","kind":"said"},{"at":${NOW - 40},"kind":"said","by":4,"text":5}]"""
        val read = readIssues(listOf(
            page(0, issue("1", "stuck", NOW - 50), issue("2", "paused", NOW), """{"id":"x"}""", "null", "\"text\""),
            page(1, issue("3", "doing", NOW - 40, steps = steps, chat = """{"profile":"","chat_id":"c1"}""")),
            page(2, issue("4", "done", NOW), v = 2),
            task("t_other", "todo").copy(body = "A person's own card"),
        ))
        assertEquals(listOf("1", "3"), read.issues.map { it.id })
        assertEquals(listOf(RecentStep(NOW - 40, StepKind.Said)), read.issues[1].steps)
        assertEquals(ChatRef("default", "c1"), read.issues[1].chat)
        assertEquals(NOW - 600, read.at)
        assertFalse(read.broken)
        assertTrue(readIssues(listOf(task("t", "todo").copy(body = """{"talaria":"recent","v":1,"items":[{"""))).broken)
    }

    @Test fun cardsAloneMakeThePageNewestFirstOldFinishedOnesGoOldStuckOnesStay() = runBlocking {
        val blocked = task("t_b", "blocked")
        val running = task("t_r", "running")
        val server = Server(
            mapOf("default" to listOf(blocked, doneTask("t_new", NOW - HOUR), doneTask("t_old", NOW - KEEP_DONE - 1), task("t_todo", "todo")), "ops" to listOf(running)),
            mutableMapOf(
                "t_b" to detail(blocked, event("created", 1), event("blocked", NOW - 30 * 24 * HOUR, """{"reason":"Tests pass. Ship it?"}""")),
                "t_r" to detail(running, event("claimed", NOW - 60, "{}", 1), runs = listOf(run(1))),
            ),
        )
        val (matters, issuesAt, partial) = server.read()
        assertEquals(
            listOf(
                listOf("ops/t_r", MatterState.Doing, NOW - 60, ""),
                listOf("default/t_new", MatterState.Done, NOW - HOUR, "Result t_new"),
                listOf("default/t_b", MatterState.Stuck, NOW - 30 * 24 * HOUR, "Ship it?"),
            ),
            matters.map { listOf(it.key, it.state, it.at, it.line.text) },
        )
        assertEquals(StepKind.Started, matters[0].line.kind)
        assertEquals(CardRef("ops", "OPS", "t_r"), matters[0].card)
        assertFalse(partial)
        assertNull(issuesAt)
        // Finished rows are not read one by one.
        assertEquals(listOf("t_b", "t_r"), server.calls.sorted())
    }

    @Test fun anIssueJoinsTheRowOfItsCardWithoutOneItIsItsOwnRow() = runBlocking {
        val server = Server(mapOf(
            "default" to listOf(doneTask("t_a", NOW - 2 * HOUR)),
            FOCUS_BOARD to listOf(page(
                0,
                issue("1", "stuck", NOW - HOUR, card = "t_a", chat = """{"profile":"writer","chat_id":"c9"}"""),
                issue("2", "done", NOW - 3 * HOUR, card = "t_gone"),
                issue("3", "done", NOW - KEEP_DONE - 5),
            )),
        ))
        val (matters, issuesAt) = server.read()
        assertEquals(
            listOf(
                listOf("default/t_a", "Title t_a", MatterState.Stuck, NOW - HOUR),
                listOf("issue/2", "Issue 2", MatterState.Done, NOW - 3 * HOUR),
            ),
            matters.map { listOf(it.key, it.title, it.state, it.at) },
        )
        assertEquals("Step 1", matters[0].line.text)
        assertEquals(listOf(StepKind.Opened, StepKind.Done, StepKind.Stuck), matters[0].steps.map { it.kind })
        assertEquals(ChatRef("writer", "c9"), matters[0].chat)
        assertEquals(listOf(IssueBadge("LAB-1", "https://multica.example/i/1")), matters[0].issues)
        assertNull(matters[1].card)
        assertTrue(matters[1].full)
        assertEquals(NOW - 600, issuesAt)
    }

    @Test fun linkedCardsAreRowsOfTheirOwnAndAnIssueJoinsTheVeryCardItNames() = runBlocking {
        val second = task("t_2", "blocked").copy(linkCounts = LinkCounts(1, 1))
        val server = Server(
            mapOf(
                "default" to listOf(
                    doneTask("t_1", NOW - 5 * HOUR).copy(linkCounts = LinkCounts(0, 1)), second,
                    doneTask("t_3", NOW - 6 * HOUR).copy(linkCounts = LinkCounts(1, 0)),
                ),
                FOCUS_BOARD to listOf(page(0, issue("1", "doing", NOW - 3 * HOUR, card = "t_3"))),
            ),
            mutableMapOf("t_2" to detail(second, event("blocked", NOW - HOUR, """{"reason":"Need a key"}""")).copy(links = TaskLinks(listOf("t_1"), listOf("t_3")))),
        )
        assertEquals(
            listOf(
                listOf("default/t_2", MatterState.Stuck, "Need a key"), listOf("default/t_3", MatterState.Doing, "Step 1"),
                listOf("default/t_1", MatterState.Done, "Result t_1"),
            ),
            server.read().matters.map { listOf(it.key, it.state, it.line.text) },
        )
        // Links cost no reads: only the open card is read.
        assertEquals(listOf("t_2"), server.calls)
    }

    @Test fun anUnchangedCardIsNotReadAgainAChangedOneIsAndOnlyAFewAtATime() = runBlocking {
        val open = List(12) { task("t_$it", "running") }
        val server = Server(mapOf("default" to open))
        server.read()
        assertEquals(12, server.calls.size)
        assertEquals(4, server.most)
        server.read()
        assertEquals(12, server.calls.size)
        server.boards = mapOf("default" to listOf(open[0].copy(commentCount = 1)) + open.drop(1))
        server.read()
        assertEquals(listOf("t_0"), server.calls.drop(12))
        assertNotEquals(markOf(open[0]), markOf(open[0].copy(status = "blocked")))
    }

    @Test fun openingAFinishedRowReadsItsCourseOnceAndTheRowStaysWhereItWas() = runBlocking {
        val card = doneTask("t_a", NOW - HOUR)
        val server = Server(mapOf("default" to listOf(card)), mutableMapOf(
            "t_a" to detail(
                card, event("created", NOW - 9 * HOUR), event("completed", NOW - HOUR, """{"summary":"Result t_a"}"""),
                comments = listOf(comment(1, "sam", "Thanks", NOW - 5)),
            ),
        ))
        val before = server.read().matters[0]
        assertFalse(before.full)
        val after = server.reader.open("default/t_a").matters[0]
        server.reader.open("default/t_a")
        assertEquals(listOf("t_a"), server.calls)
        assertTrue(after.full)
        assertEquals(before.at to before.line, after.at to after.line)
        assertEquals(listOf(StepKind.Opened, StepKind.Done, StepKind.Said), after.steps.map { it.kind })
    }

    @Test fun aBoardACardOrADataCardThatCannotBeReadLeavesTheRestInPlace() = runBlocking {
        val good = listOf(doneTask("t_a", NOW - HOUR))
        val broken = task("t_p", "todo").copy(idempotencyKey = "focus:recent:1", body = "{broken")
        val server = Server(mapOf("default" to good, "ops" to emptyList(), FOCUS_BOARD to listOf(page(0, issue("1", "doing", NOW)), broken)))
        server.down["ops"] = 500
        var snapshot = server.read()
        assertEquals(listOf("issue/1", "default/t_a"), snapshot.matters.map { it.key })
        assertTrue(snapshot.partial)

        server.down.clear()
        server.boards = mapOf("default" to good, "ops" to listOf(task("t_r", "running")), FOCUS_BOARD to listOf(page(0)))
        server.down["t_r"] = 500
        snapshot = server.read()
        assertEquals(listOf("default/t_a" to false, "ops/t_r" to false), snapshot.matters.map { it.key to it.full })
        assertTrue(snapshot.partial)

        // A card deleted between the two reads is no trouble.
        server.down["t_r"] = 404
        assertFalse(server.read().partial)
        // A board that fails later keeps what it showed.
        server.down["default"] = 503
        snapshot = server.read()
        assertTrue(snapshot.partial && snapshot.matters.any { it.key == "default/t_a" })
        // Nothing at all could be read: that is an error, not an empty page.
        val gone = Server(mapOf("default" to emptyList())).apply { down["default"] = 503 }
        assertTrue(runCatching { gone.read() }.exceptionOrNull() is HermesException.Server)
    }

    @Test fun daysAreNewestFirstFinishedMattersFoldInAllAndAreListedUnderDone() = runBlocking {
        val stuck = task("t_b", "blocked").copy(startedAt = NOW - 3 * HOUR)
        val server = Server(
            mapOf("default" to listOf(doneTask("t_1", NOW - HOUR), doneTask("t_2", NOW - 2 * HOUR), doneTask("t_3", NOW - 30 * HOUR), stuck)),
            mutableMapOf("t_b" to detail(stuck, event("blocked", NOW - 3 * HOUR, """{"reason":"?"}"""))),
        )
        val matters = server.read().matters
        fun days(filter: MatterState?) = groupDays(matters, filter, ZoneOffset.UTC).map { it.rows.size to it.finished.size }
        assertEquals(listOf(1 to 2, 0 to 1), days(null))
        assertEquals(listOf(2 to 0, 1 to 0), days(MatterState.Done))
        assertEquals(emptyList<Pair<Int, Int>>(), days(MatterState.Doing))
        assertEquals(mapOf(MatterState.Stuck to 1, MatterState.Done to 3), matters.groupingBy { it.state }.eachCount())
    }

    @Test fun focusPartIsCalledOldAfterThirtyMinutesAndNeverWhenThereIsNone() {
        assertFalse(isStale(null, NOW))
        assertFalse(isStale(NOW - 1799, NOW))
        assertTrue(isStale(NOW - 1801, NOW))
        assertFalse(isLong("short"))
        assertTrue(isLong("a\nb\nc\nd"))
    }

    @Test fun anIssuesNumberIsToldFromWhatOnlyLooksLikeOneAndLeavesTheTitle() {
        val letters = setOf("LAB")
        assertEquals(listOf("LAB-12", "LAB-13"), titleCodes("LAB-12 SHA-256 for DNS-01, see LAB-13 and LAB-12", letters))
        assertEquals(emptyList<String>(), titleCodes("XLAB-12 LAB-12-b LAB-0 lab-3", letters))
        assertEquals(listOf("LAB-12"), titleCodes("修好LAB-12的登入", letters))
        assertEquals("New login", withoutCodes("LAB-12：New login", listOf("LAB-12")))
        assertEquals("New login", withoutCodes("[LAB-12] New login（LAB-13）", listOf("LAB-12", "LAB-13")))
        assertEquals("New login", withoutCodes("LAB-12 / LAB-13 New login", listOf("LAB-12", "LAB-13")))
        assertEquals("After LAB-12 is live", withoutCodes("After LAB-12 is live", listOf("LAB-12")))
        assertEquals("LAB-123 stays", withoutCodes("LAB-123 stays", listOf("LAB-12")))
        assertEquals("LAB-12", withoutCodes("LAB-12", listOf("LAB-12")))
    }

    @Test fun aCardShowsTheNumbersInItsTitleAndNotesWithOrWithoutFocus() = runBlocking {
        val card = task("t_a", "running", "LAB-7 New login")
        val boards = mapOf("main" to listOf(card, doneTask("t_b", NOW - HOUR, "Check LAB-8 with SHA-256")))
        val noted = detail(card, comments = listOf(comment(1, "writer", "Opened. MULTICA_ISSUE=LAB-9", NOW - HOUR)))
        val all = Server(boards, mutableMapOf("t_a" to noted)).read().matters.associateBy { it.key }
        assertEquals("New login" to listOf("LAB-7", "LAB-9"), all.getValue("main/t_a").let { it.title to it.issues.map { issue -> issue.code } })
        assertEquals("Check LAB-8 with SHA-256" to listOf(IssueBadge("LAB-8", "")), all.getValue("main/t_b").let { it.title to it.issues })
        // Nothing shows which letters are Multica's: no guess.
        assertEquals(emptyList<IssueBadge>(), Server(boards).read().matters.flatMap { it.issues })
    }

    @Test fun anIssueWithoutACertainCardJoinsTheOneOpenCardThatIsAboutItAlone() = runBlocking {
        val server = Server(mapOf(
            "main" to listOf(task("t_a", "blocked", "LAB-1 login"), task("t_b", "blocked", "LAB-2 one"), task("t_c", "blocked", "LAB-2 two"), doneTask("t_d", NOW - HOUR, "LAB-3 old")),
            FOCUS_BOARD to listOf(page(0, issue("1", "stuck", NOW - HOUR), issue("2", "doing", NOW - HOUR), issue("3", "stuck", NOW - HOUR))),
        ))
        val matters = server.read().matters
        assertEquals(listOf("issue/2", "issue/3", "main/t_a", "main/t_b", "main/t_c", "main/t_d"), matters.map { it.key }.sorted())
        assertEquals(listOf(IssueBadge("LAB-1", "https://multica.example/i/1")), matters.first { it.key == "main/t_a" }.issues)
    }

    @Test fun aNumberWithoutAnAddressOfItsOwnGetsOneFromAnIssueOfTheSameWorkspace() = runBlocking {
        fun at(code: String, url: String) = issue(code, "doing", NOW - HOUR).replace("\"LAB-$code\"", "\"$code\"").replace("https://multica.example/i/1", url)
        val server = Server(mapOf(
            "main" to listOf(task("t_a", "running", "LAB-7 login"), task("t_b", "running", "OPS-3 disk")),
            FOCUS_BOARD to listOf(page(0, at("LAB-1", "https://multica.example/w/issues/LAB-1"), at("OPS-1", "https://multica.example/i/9f"))),
        ))
        val matters = server.read().matters.associateBy { it.key }
        assertEquals(listOf(IssueBadge("LAB-7", "https://multica.example/w/issues/LAB-7")), matters.getValue("main/t_a").issues)
        assertEquals(listOf(IssueBadge("OPS-3", "")), matters.getValue("main/t_b").issues)
    }

    @Test fun theChatOfACardIsLookedForInEachLikelyProfile() = runBlocking {
        val asked = mutableListOf<String>()
        val session = CardSession("s1", "writer")
        val found = findChat(session, "main") { profile, _ ->
            asked += profile
            if (profile == "writer") throw HermesException.Server(400, "no such profile")
            profile == "default"
        }
        assertEquals(ChatRef("default", "s1"), found)
        assertEquals(listOf("writer", "main", "default"), asked)
        assertNull(findChat(CardSession("s1", ""), "default") { _, _ -> false })
    }

    @Test fun administrationsListOfBoardsLeavesOutTheBoardThatOnlyCarriesData() {
        val reply = Json.parseToJsonElement("""{"boards":[{"slug":"default"},{"slug":"$FOCUS_BOARD"}],"current":"default"}""")
        val shown = withoutFocusBoard(reply).jsonObject
        assertEquals(listOf(JsonObject(mapOf("slug" to JsonPrimitive("default")))), shown.getValue("boards").jsonArray.toList())
        assertEquals(JsonPrimitive("default"), shown["current"])
        val other = JsonPrimitive("x")
        assertEquals(other, withoutFocusBoard(other))
    }

    @Test fun theMessageForHermesNamesTheWorkEachIssueWithItsAddressAndTheCard() {
        val matter = Matter("k", "New login", MatterState.Doing, NOW, RecentStep(NOW, StepKind.Started), emptyList(), true,
            CardRef("main", "Main board", "t_1"),
            listOf(IssueBadge("LAB-1", "https://multica.example/w/issues/LAB-1"), IssueBadge("LAB-2", "")), null, null)
        assertEquals("How is it going?\n\nNew login\nMultica LAB-1 https://multica.example/w/issues/LAB-1 (multica issue get LAB-1)\nMultica LAB-2 (multica issue get LAB-2)\nKanban t_1 (hermes kanban --board main show t_1)\n",
            matter.askText("How is it going?"))
        assertEquals("How?\n\nNew login\n", matter.copy(card = null, issues = emptyList()).askText("How?"))
    }

    private fun matter(key: String, state: MatterState, at: Long, issues: List<IssueBadge> = emptyList()) =
        Matter(key, "Work $key", state, at, RecentStep(at, StepKind.Said, text = key), emptyList(), true, CardRef("main", "Main", "t_$key"), issues, null, null)

    @Test fun whatMovedSinceTheLastVisitIsNewsAndStaysSoForTheWholeVisit() {
        fun news(seen: Seen?, matters: List<Matter>) = matters.filter { seen!!.isNews(it) }.map { it.key }
        fun read(matters: List<Matter>, partial: Boolean = false) = RecentSnapshot(matters, null, partial)
        val first = listOf(matter("a", MatterState.Doing, 10), matter("b", MatterState.Doing, 10), matter("c", MatterState.Stuck, 10))
        val visit = look(null, read(first), 1000)
        assertEquals(emptyList<String>(), news(visit, first))
        val later = listOf(matter("a", MatterState.Doing, 20), matter("b", MatterState.Done, 10), matter("c", MatterState.Stuck, 10), matter("d", MatterState.Doing, 5))
        // During the same visit, and after a short way off, what the visit began with still counts.
        assertEquals(listOf("a", "b", "d"), news(look(visit, read(later), 1030), later))
        val next = look(Seen.read(visit!!.write()), read(later), 9000)
        assertEquals(listOf("a", "b", "d"), news(next, later))
        assertEquals(listOf("a", "b", "d"), news(look(next, read(later), 9200), later))
        assertEquals(emptyList<String>(), news(look(next, read(later), 9900), later))
        // What a broken read left out does not come back as news.
        val broken = look(next, read(listOf(matter("a", MatterState.Doing, 20)), partial = true), 9900)
        assertEquals(emptyList<String>(), news(look(broken, read(later), 19900), later))
        assertNull(look(null, read(emptyList(), partial = true), 1))
        assertNull(Seen.read("{broken"))
        assertNull(Seen.read("""{"at":1}"""))
        assertNull(Seen.read(null))
    }

    @Test fun theMessageThatSumsUpListsEachStateAndSaysWhatItLeftOut() {
        val words = SumWords("Sum up.", mapOf(MatterState.Stuck to "Stuck", MatterState.Doing to "Doing", MatterState.Done to "Done")) { "and $it more" }
        val text = askAllText(listOf(
            matter("1", MatterState.Stuck, NOW, listOf(IssueBadge("LAB-1", "https://multica.example/LAB-1"))),
            matter("2", MatterState.Done, NOW - HOUR), matter("3", MatterState.Done, NOW - 30 * HOUR),
        ), words, NOW) { if (it.text == "1") "Ship it after LAB-2?" else "x".repeat(200) }
        assertEquals("Sum up.\n\nStuck (1)\n- Work 1 · LAB-1 (multica issue get LAB-1) · Ship it after LAB\u20112?\n\nDone (1)\n- Work 2 · t_2 (hermes kanban --board main show t_2) · ${"x".repeat(119)}…\n", text)
        val many = askAllText(List(18) { matter("$it", MatterState.Doing, NOW) }, words, NOW) { "" }
        assertTrue(many.startsWith("Sum up.\n\nDoing (18)\n"))
        assertEquals(15, many.lines().count { it.startsWith("- Work") })
        assertTrue(many.endsWith("\n- and 3 more\n"))
    }

    @Test fun aRowOffersTheNewestPageAndPullRequestThatItsStepsName() = runBlocking {
        val text = "Look at https://preview.example/shop. Code: https://git.example/a/b/pulls/12/files, order https://multica.example/w/issues/LAB-1"
        val steps = """[{"at":${NOW - 60},"kind":"said","by":"A","text":"Old https://old.example/x"},{"at":${NOW - 30},"kind":"stuck","by":"A","text":"$text"}]"""
        fun links(item: String) = readIssues(listOf(page(0, item))).issues.let { buildMatters(emptyList(), emptyMap(), it, NOW) }.single().links
        val found = links(issue("1", "stuck", NOW - 30, steps = steps))
        assertEquals(listOf("https://preview.example/shop", "https://git.example/a/b/pulls/12", "https://old.example/x"), found.map { it.url })
        assertEquals(listOf("preview.example", "PR #12"), rowLinks(found).map { it.label })
        // What Focus tells counts instead of the shortened steps, also when it is nothing.
        val told = issue("1", "stuck", NOW - 30, steps = steps).dropLast(1)
        assertEquals(listOf("https://end.example/"), links("""$told,"links":[{"at":$NOW,"url":"https://end.example"},{"at":1,"url":"javascript:x"},{"url":"https://no.example"}]}""").map { it.url })
        assertEquals(emptyList<ResultLink>(), links("""$told,"links":[]}"""))
        assertEquals(emptyList<ResultLink>(), resultLinks(listOf(FoundLink(1, "http://localhost:3000"), FoundLink(1, "https://u:p@x.example")), emptyList()))
    }
}
