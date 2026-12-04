package me.zerot2.talaria.ops

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.zerot2.talaria.auth.FakeDashboard
import me.zerot2.talaria.auth.SignedInFixture
import me.zerot2.talaria.ui.more.moved
import org.junit.Assert.*
import org.junit.Test

class KanbanApiTest {
    private val root = "/api/plugins/kanban/tasks"

    @Test fun aTaskForToDoIsLeftToTheServerWithEverythingItSets() = runBlocking<Unit> {
        val owner = SignedInFixture()
        try {
            val api = OpsApi(owner.api) { null }
            val sent = mutableListOf<JsonObject>()
            owner.dashboard.routes[root] = { req ->
                sent += Json.parseToJsonElement(req.body.utf8()).jsonObject
                // With no unfinished parents the server makes it ready; the app does not move it back.
                FakeDashboard.json(200, """{"task":{"id":"T1","status":"ready","assignee":"alice"}}""")
            }
            api.createTask("work", NewTask("Write it", lane = "todo", assignee = "alice", priority = 2, parents = listOf("P1"),
                skills = listOf("github-code-review"), model = "m", provider = "p", reasoningEffort = "high", maxRuntimeSeconds = 600))
            val body = sent.single()
            assertNull(body["triage"])
            assertEquals(JsonPrimitive("alice"), body["assignee"])
            assertEquals(JsonPrimitive(2), body["priority"])
            assertEquals(JsonArray(listOf(JsonPrimitive("P1"))), body["parents"])
            assertEquals(JsonArray(listOf(JsonPrimitive("github-code-review"))), body["skills"])
            assertEquals(JsonPrimitive("m"), body["model_override"])
            assertEquals(JsonPrimitive("p"), body["provider_override"])
            assertEquals(JsonPrimitive("high"), body["reasoning_effort"])
            assertEquals(JsonPrimitive(600), body["max_runtime_seconds"])
            assertNull(body["goal_mode"])
            assertEquals(0, owner.dashboard.count("$root/T1"))
        } finally { owner.dashboard.close() }
    }

    @Test fun aReadyTaskIsMadeReadyInOneStepAndTheDispatcherWarningComesBack() = runBlocking<Unit> {
        val owner = SignedInFixture()
        try {
            val api = OpsApi(owner.api) { null }
            owner.dashboard.routes[root] = { req ->
                assertNull(Json.parseToJsonElement(req.body.utf8()).jsonObject["triage"])
                FakeDashboard.json(200, """{"task":{"id":"T2","status":"ready","assignee":"bob"},"warning":"No dispatcher is running."}""")
            }
            assertEquals("No dispatcher is running.", api.createTask("work", NewTask("Go", lane = "ready", assignee = "bob")))
            assertEquals(0, owner.dashboard.count("$root/T2"))
        } finally { owner.dashboard.close() }
    }

    @Test fun aBlockedTaskIsMadeReadyForNoOneThenBlockedWithItsReasonThenAssigned() = runBlocking<Unit> {
        val owner = SignedInFixture()
        try {
            val api = OpsApi(owner.api) { null }
            owner.dashboard.routes[root] = { req ->
                val body = Json.parseToJsonElement(req.body.utf8()).jsonObject
                assertNull(body["triage"])
                assertNull(body["assignee"])
                FakeDashboard.json(200, """{"task":{"id":"T3","status":"ready"}}""")
            }
            val patches = mutableListOf<String>()
            owner.dashboard.routes["$root/T3"] = { req ->
                patches += req.body.utf8()
                FakeDashboard.json(200, """{"task":{"id":"T3","status":"blocked"}}""")
            }
            api.createTask("work", NewTask("Deploy", lane = "blocked", assignee = "alice", summary = "Waiting on keys"))
            assertEquals(listOf("""{"status":"blocked","block_reason":"Waiting on keys"}""", """{"assignee":"alice"}"""), patches)
        } finally { owner.dashboard.close() }
    }

    @Test fun assigningARunningTaskStopsItsWorkerFirst() = runBlocking<Unit> {
        val owner = SignedInFixture()
        try {
            val api = OpsApi(owner.api) { null }
            owner.dashboard.routes["$root/T4/reassign"] = { req ->
                assertEquals("work", req.url.queryParameter("board"))
                val body = Json.parseToJsonElement(req.body.utf8()).jsonObject
                assertEquals(JsonPrimitive("alice"), body["profile"])
                assertEquals(JsonPrimitive(true), body["reclaim_first"])
                FakeDashboard.json(200, """{"ok":true,"task_id":"T4","assignee":"alice"}""")
            }
            api.reassignTask("work", "T4", "alice")
            owner.dashboard.routes["$root/T4"] = { req ->
                assertEquals("""{"assignee":""}""", req.body.utf8())
                FakeDashboard.json(200, """{"task":{"id":"T4"}}""")
            }
            api.assignTask("work", "T4", "")
        } finally { owner.dashboard.close() }
    }

    @Test fun bulkChangesReturnOnlyTheRefusedTasks() = runBlocking<Unit> {
        val owner = SignedInFixture()
        try {
            val api = OpsApi(owner.api) { null }
            owner.dashboard.routes["$root/bulk"] = {
                FakeDashboard.json(200, """{"results":[{"id":"A","ok":true},{"id":"B","ok":false,"error":"running"}]}""")
            }
            assertEquals(listOf(BulkResult("B", false, "running")), api.bulkUpdate("work", listOf("A", "B"), status = "todo"))
        } finally { owner.dashboard.close() }
    }

    @Test fun theWorkflowDecidesWhereACardMayBeDropped() {
        val workflow = Json { ignoreUnknownKeys = true }.decodeFromString<Workflow>("""{"columns":[
            {"key":"triage","drag_target":true},{"key":"todo","drag_target":true},{"key":"ready","drag_target":true},
            {"key":"running","drag_target":false},{"key":"review","drag_target":false},{"key":"done","drag_target":true}],
            "manual":{"triage":["ready","todo"],"ready":["done","review","todo"]}}""")
        assertTrue(workflow.canDrop("triage", "todo"))
        assertFalse(workflow.canDrop("triage", "done"))
        // Review is a move the menu offers, but not a column to drop on.
        assertTrue("review" in workflow.targets("ready"))
        assertFalse(workflow.canDrop("ready", "review"))
        assertFalse(workflow.canDrop("ready", "ready"))
        // With no workflow read, any column but running.
        assertTrue(Workflow().canDrop("todo", "done"))
        assertFalse(Workflow().canDrop("todo", "running"))
    }

    @Test fun aDroppedCardShowsAtTheTopOfItsNewColumnAtOnce() {
        val task = KanbanTask("T", status = "todo")
        val columns = listOf(BoardColumn("todo", listOf(task, KanbanTask("U"))), BoardColumn("ready", listOf(KanbanTask("V"))))
        val after = columns.moved(task, "ready")
        assertEquals(listOf("U"), after[0].tasks.map { it.id })
        assertEquals(listOf("T", "V"), after[1].tasks.map { it.id })
        assertEquals("ready", after[1].tasks[0].status)
    }

    @Test fun aTaskReadsTheFieldsTheBoardShows() {
        val task = Json { ignoreUnknownKeys = true }.decodeFromString<KanbanTask>("""{"id":"t_1","title":"T","priority":3,"comment_count":2,
            "progress":{"done":1,"total":4},"link_counts":{"parents":1,"children":4},"warnings":{"count":1,"highest_severity":"error"},
            "skills":["a"],"goal_mode":true,"age":{"created_age_seconds":5}}""")
        assertEquals(3, task.priority)
        assertEquals(TaskProgress(1, 4), task.progress)
        assertEquals("error", task.warnings?.highestSeverity)
        assertTrue(task.goalMode)
    }
}
