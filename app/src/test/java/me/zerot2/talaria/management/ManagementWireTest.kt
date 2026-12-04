package me.zerot2.talaria.management

import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.FakeDashboard
import me.zerot2.talaria.auth.SignedInFixture
import me.zerot2.talaria.chat.FakeGateway
import me.zerot2.talaria.net.newHttpClient
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class ManagementWireTest {
    private val fixture = SignedInFixture()
    private val management = Management(fixture.api, fixture.session, newHttpClient(), "research")
    private val catalog = ManagementArea.entries.flatMap { it.operations }
    @After fun close() = fixture.dashboard.close()

    private suspend fun exchange(
        label: Int, method: String, route: String, expected: String, scoped: Boolean,
        vararg inputs: Pair<String, String>,
    ) {
        var called = false
        fixture.dashboard.routes[route] = { req ->
            called = true
            assertEquals(method, req.method)
            assertEquals(if (scoped) "research" else null, req.url.queryParameter("profile"))
            if (expected.isNotBlank()) assertEquals(Json.parseToJsonElement(expected), Json.parseToJsonElement(req.body.utf8()))
            FakeDashboard.json(200, """{"done":true}""")
        }
        management.execute(catalog.single { it.label == label }, inputs.toMap())
        assertTrue(route, called)
    }

    @Test fun petDraftArrivesThroughTheGeneratingSocketBeforeItsReceipt() = runBlocking {
        val gateway = FakeGateway()
        fixture.dashboard.gateway = gateway
        val progress = java.util.concurrent.CountDownLatch(1)
        gateway.handler = { method, _ ->
            if (method == "pet.generate") {
                gateway.event("pet.generate.progress", "", """{"token":"job","count":1,"index":0,"dataUri":"data:image/png;base64,AAAA"}""")
                if (!progress.await(4, java.util.concurrent.TimeUnit.SECONDS)) throw AssertionError("Missing live image")
            }
            """{"token":"job"}"""
        }
        var draft: PetDrafts? = null
        val result = management.execute(catalog.single { it.route == "pet.generate" }, mapOf("prompt" to "a fox")) { frame, _ ->
            draft = PetDrafts.receive(null, frame)
            progress.countDown()
        }
        assertEquals(result.jsonObject["token"]?.jsonPrimitive?.content, draft?.token)
        assertEquals(setOf(0), draft?.images?.keys)
    }

    @Test fun stopBeforeFirstDraftUsesTheOriginalGeneratingSocket() = runBlocking {
        val gateway = FakeGateway().apply { deferPetGeneration = true }
        fixture.dashboard.gateway = gateway
        val ready = kotlinx.coroutines.CompletableDeferred<suspend (String) -> Unit>()
        val generation = async {
            management.execute(catalog.single { it.route == "pet.generate" }, emptyMap()) { frame, stop ->
                val draft = requireNotNull(PetDrafts.receive(null, frame))
                assertTrue(draft.images.isEmpty())
                assertEquals("first-token", draft.token)
                ready.complete(stop)
            }
        }
        kotlinx.coroutines.withTimeout(5000) {
            ready.await()("first-token")
            assertEquals(JsonPrimitive(true), generation.await().jsonObject["stopped"])
        }
        assertEquals(JsonPrimitive("first-token"), gateway.calls("pet.cancel").single()["token"])
        assertEquals(1, gateway.connections.get())
    }

    @Test fun filePickerKeepsModelShardsTogetherAndInOrder() {
        val groups = Json.parseToJsonElement("""{"files":[{"paths":["a-1.gguf","a-2.gguf"]},{"paths":["b.gguf"]}]}""")
        assertEquals(listOf("a-1.gguf\na-2.gguf", "b.gguf"), me.zerot2.talaria.ui.management.modelFileGroups(groups))
    }

    @Test fun modelBrowserAndGitReviewKeepPathsAndHostScope() = runBlocking {
        val repo = "publisher/model"
        val root = "/work/space & notes"
        for ((label, route, fields) in listOf(
            Triple(R.string.model_search, "/api/local-models/search", mapOf("q" to "small & fast")),
            Triple(R.string.model_files, "/api/local-models/search/files", mapOf("repo" to repo)),
            Triple(R.string.git_status, "/api/git/status", mapOf("path" to root)),
            Triple(R.string.git_diff, "/api/git/file-diff", mapOf("path" to root, "file" to "my file")),
        )) {
            fixture.dashboard.routes[route] = { request ->
                assertEquals("GET", request.method)
                assertEquals(fields.keys, request.url.queryParameterNames)
                for ((key, value) in fields) assertEquals(value, request.url.queryParameter(key))
                FakeDashboard.json(200, "{}")
            }
            management.execute(catalog.single { it.label == label }, fields)
            assertEquals(1, fixture.dashboard.count(route))
        }
        exchange(R.string.model_download_selected, "POST", "/api/local-models/download-browsed",
            """{"repo":"publisher/model","paths":["one.gguf","two.gguf"]}""", false,
            "repo" to repo, "paths" to "one.gguf\ntwo.gguf")
        exchange(R.string.model_sideload, "POST", "/api/local-models/sideload", """{"path":"/host/model.gguf"}""",
            false, "path" to "/host/model.gguf")
        exchange(R.string.git_stage, "POST", "/api/git/review/stage", """{"path":"/work","file":"my file"}""",
            false, "path" to "/work", "file" to "my file")
        exchange(R.string.git_commit, "POST", "/api/git/review/commit", """{"path":"/work","message":"Review changes","push":false}""",
            false, "path" to "/work", "message" to "Review changes")
    }

    @Test fun existingProjectFoldersArchiveAndSelectionStayOnTheirProfile() = runBlocking {
        val gateway = FakeGateway()
        fixture.dashboard.gateway = gateway
        val folder = mapOf("id" to "P", "path" to "/work/tree")
        suspend fun check(label: Int, method: String, fields: Map<String, String>, json: String) {
            management.execute(catalog.single { it.label == label }, fields)
            assertEquals(Json.parseToJsonElement(json), gateway.calls(method).last())
        }
        check(R.string.project_folder_add, "projects.add_folder", folder + ("is_primary" to "true"),
            """{"id":"P","path":"/work/tree","profile":"research","is_primary":true}""")
        for ((label, rpc) in listOf(R.string.project_folder_remove to "projects.remove_folder",
            R.string.project_folder_primary to "projects.set_primary")) {
            check(label, rpc, folder, """{"id":"P","path":"/work/tree","profile":"research"}""")
        }
        check(R.string.project_archive, "projects.archive", mapOf("id" to "P"),
            """{"id":"P","restore":false,"profile":"research"}""")
        check(R.string.project_set_active, "projects.set_active", mapOf("id" to "P"), """{"id":"P","profile":"research"}""")
        check(R.string.project_set_active, "projects.set_active", emptyMap(), """{"profile":"research"}""")
    }

    @Test fun routingPluginAndToolsetUseTheirActualBodyShapes() = runBlocking {
        exchange(R.string.native_routing_models, "PUT", "/api/delegation/backends/model_map",
            """{"options":[{"model":"tiny","provider":"local"}],"default":"tiny"}""", true,
            "options" to """[{"model":"tiny","provider":"local"}]""", "default" to "tiny")
        exchange(R.string.native_plugin_install, "POST", "/api/dashboard/agent-plugins/install",
            """{"identifier":"vendor/project","catalog_name":"weather"}""", false,
            "identifier" to "vendor/project", "catalog_name" to "weather")
        exchange(R.string.native_tool_model, "PUT", "/api/tools/toolsets/search/model",
            """{"model":"tiny","provider":"local"}""", true, "name" to "search", "model" to "tiny", "provider" to "local")
        exchange(R.string.native_terminal_set, "PUT", "/api/tools/terminal/backend",
            """{"backend":"docker"}""", true, "backend" to "docker")
    }

    @Test fun runtimeSetupKeepsItsProfileWhileModelDownloadsAndUpdatesBelongToTheHost() = runBlocking {
        exchange(R.string.native_local_runtime, "POST", "/api/local-models/runtime/install", """{"backend":"cpu"}""", true, "backend" to "cpu")
        exchange(R.string.native_local_download, "POST", "/api/local-models/download", """{"model_id":"tiny"}""", false, "model_id" to "tiny")
        exchange(R.string.native_restart, "POST", "/api/gateway/restart", "{}", true)
        exchange(R.string.native_update, "POST", "/api/hermes/update", "{}", false)
        exchange(R.string.native_import, "POST", "/api/ops/import",
            """{"archive":"/backups/test.zip","keep_host":true,"force":true}""", true,
            "archive" to "/backups/test.zip", "keep_host" to "true")
    }

    @Test fun messagingPairingWebhookAndMemoryWritesStayWithTheProfile() = runBlocking {
        exchange(R.string.native_whatsapp_pair, "POST", "/api/messaging/whatsapp/onboarding/start",
            """{"mode":"self-chat","allowed_users":"15555550123"}""", true, "mode" to "self-chat", "allowed_users" to "15555550123")
        exchange(R.string.native_telegram_apply, "POST", "/api/messaging/telegram/onboarding/one/apply",
            """{"allowed_user_ids":["10","20"]}""", true, "pairing_id" to "one", "allowed_user_ids" to "10\n20")
        exchange(R.string.native_webhook_create, "POST", "/api/webhooks",
            """{"name":"issues","prompt":"Summarize","events":["opened"],"deliver":"log","signature":"github"}""", true,
            "name" to "issues", "prompt" to "Summarize", "events" to "opened", "signature" to "github")
        exchange(R.string.native_memory_write, "PUT", "/api/memory/providers/local/config",
            """{"values":{"url":"https://fixture.invalid"}}""", true, "name" to "local", "values" to "url=https://fixture.invalid")
    }

    @Test fun boardOrchestrationChangesOnlySelectedFieldsAndDelegationPauseIsHostWide() = runBlocking {
        exchange(R.string.native_board_routing, "PUT", "/api/plugins/kanban/orchestration",
            """{"auto_decompose":true}""", false, "auto_decompose" to "true")
        val gateway = FakeGateway()
        fixture.dashboard.gateway = gateway
        management.execute(catalog.single { it.label == R.string.native_spawn_pause }, mapOf("paused" to "false"))
        assertEquals(Json.parseToJsonElement("""{"paused":false}"""), gateway.calls("delegation.pause").single())
    }

    @Test fun hostedPolicySendsTheMemberRevisionAndTypedChange() = runBlocking {
        val gateway = FakeGateway()
        fixture.dashboard.gateway = gateway
        val op = catalog.single { it.label == R.string.native_policy_access }
        management.execute(op, mapOf("expected_revision" to "REV", "connector" to "calendar", "enabled" to "false"))
        assertEquals(Json.parseToJsonElement("""{"change":{"type":"connector","connector":"calendar","enabled":false},"expected_revision":"REV","profile":"research"}"""),
            gateway.calls("connectors.policy.set").single())
    }
}
