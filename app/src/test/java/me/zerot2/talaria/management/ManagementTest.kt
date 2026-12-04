package me.zerot2.talaria.management

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.FakeDashboard
import me.zerot2.talaria.auth.SignedInFixture
import me.zerot2.talaria.chat.FakeGateway
import me.zerot2.talaria.net.newHttpClient
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class ManagementTest {
    private val fixture = SignedInFixture()
    private val service = Management(fixture.api, fixture.session, newHttpClient(), "work")
    private val operations = ManagementArea.entries.flatMap { it.operations }
    private fun op(label: Int) = operations.single { it.label == label }
    @After fun close() = fixture.dashboard.close()

    @Test fun selectedBoardAndProfileRemainInTheirRespectiveRoutes() = runBlocking {
        fixture.dashboard.routes["/api/plugins/kanban/tasks/T1/reassign"] = { call ->
            assertEquals("POST", call.method)
            assertEquals("work-items", call.url.queryParameter("board"))
            assertNull(call.url.queryParameter("profile"))
            assertEquals(Json.parseToJsonElement("""{"profile":"alice","reclaim_first":false}"""), Json.parseToJsonElement(call.body.utf8()))
            FakeDashboard.json(200, """{"ok":true}""")
        }
        service.execute(op(R.string.native_kanban_reassign), mapOf("board" to "work-items", "task_id" to "T1", "profile" to "alice"))
        fixture.dashboard.routes["/api/memory/provider"] = { call ->
            assertEquals("PUT", call.method)
            assertEquals("work", call.url.queryParameter("profile"))
            assertEquals("""{"provider":"built-in"}""", call.body.utf8())
            FakeDashboard.json(200, "{}")
        }
        service.execute(op(R.string.native_memory_select), mapOf("provider" to "built-in"))
        Unit
    }

    @Test fun projectAndVaultCallsAreBoundToTheSelectedProfile() = runBlocking {
        val ws = FakeGateway()
        fixture.dashboard.gateway = ws
        service.execute(op(R.string.native_project_create), mapOf("name" to "Docs", "folders" to "/docs\n/trunk"))
        assertEquals(Json.parseToJsonElement("""{"name":"Docs","folders":["/docs","/trunk"],"profile":"work"}"""),
            ws.calls("projects.create").single())
        service.execute(op(R.string.native_vault_add), mapOf("kind" to "login", "label" to "Test", "secret" to "username=fixture\npassword=a=b"))
        assertEquals(Json.parseToJsonElement("""{"kind":"login","label":"Test","secret":{"username":"fixture","password":"a=b"},"profile":"work"}"""),
            ws.calls("vault.add").single())
    }

    @Test fun authorityWorkspaceMovesUseASingleSnapshotForBothFences() = runBlocking {
        val ws = FakeGateway()
        ws.readyPayload = """{"session_authority":true}"""
        fixture.dashboard.gateway = ws
        ws.handler = { method, _ -> if (method == "session.resume") """{"revision":31,"execution_generation":7}""" else "{}" }
        service.execute(op(R.string.native_workspace_move), mapOf("session_key" to "S1", "cwd" to "/docs"))
        val call = ws.calls("session.mutate").single()
        assertEquals("31", call["expected_revision"].toString())
        assertEquals("7", call["expected_generation"].toString())
        assertEquals(Json.parseToJsonElement("""{"cwd":"/docs"}"""), call["payload"])
        assertEquals(kotlinx.serialization.json.JsonPrimitive("work"), call["profile"])
        assertTrue(ws.calls("session.workspace.move").isEmpty())
    }

    @Test fun userInputsCannotReplaceRoutesOrChangeTheBoundProfile() {
        val remove = op(R.string.native_plugin_remove)
        assertEquals("/api/dashboard/agent-plugins/vendor/some%20plugin", remove.prepare(mapOf("name" to "vendor/some plugin"), "work").path)
        for (name in listOf("../api", "x//y", "./x")) {
            assertThrows(IllegalArgumentException::class.java) { remove.prepare(mapOf("name" to name), "work") }
        }
        val read = op(R.string.native_usage).prepare(mapOf("days" to "30", "profile" to "elsewhere"), "work")
        assertEquals(listOf("days" to "30", "profile" to "work"), read.query)
        assertThrows(IllegalArgumentException::class.java) { op(R.string.native_usage).prepare(mapOf("days" to "NaN"), "work") }
    }

    @Test fun everyRegisteredOperationBuildsAClosedRequest() {
        for (op in operations + additionalChatOperations) {
            val values = op.fields.associate { field ->
                field.key to (field.options.firstOrNull() ?: field.initial).ifBlank { when (field.type) {
                    Input.Records -> """[{"name":"work"}]"""
                    Input.Properties, Input.SecretProperties -> "key=value"
                    Input.JsonValue, Input.SecretObject, Input.Object -> "{}"
                    Input.Array -> "[]"
                    Input.Integers, Input.Decimal -> "2"
                    Input.Boolean -> "false"
                    Input.Integer -> "7"
                    else -> "test"
                } }
            }
            val req = op.prepare(values, "work")
            assertFalse("Unresolved path: ${req.path}", "{" in req.path)
            assertTrue(req.path.isNotBlank())
            if (op.method == Method.GET) assertTrue(req.body.isEmpty())
            assertEquals(!op.hostWide && !op.bodyProfile && op.method != Method.RPC, req.query.contains("profile" to "work"))
        }
    }
}
