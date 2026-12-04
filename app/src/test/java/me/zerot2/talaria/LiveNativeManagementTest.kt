package me.zerot2.talaria

import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import me.zerot2.talaria.auth.*
import me.zerot2.talaria.chat.SettingsApi
import me.zerot2.talaria.management.*
import me.zerot2.talaria.net.*
import me.zerot2.talaria.ops.Blueprints
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Uses one login. Only the project created here is modified, then removed. */
class LiveNativeManagementTest {
    @Test fun catalogReadsAndProjectRoundTrip() = runBlocking {
        val url = System.getenv("TALARIA_LIVE_URL").orEmpty()
        assumeTrue("Needs the disposable Hermes dashboard", url.isNotBlank())
        val http = newHttpClient()
        val auth = AuthApi(http)
        val session = Session(auth, MemoryStore(), SignInFlow(auth), Dispatchers.IO)
        session.restore()
        session.signIn(ServerAddress.parse(url), System.getenv("HERMES_DASHBOARD_BASIC_AUTH_USERNAME").orEmpty(),
            System.getenv("HERMES_DASHBOARD_BASIC_AUTH_PASSWORD").orEmpty())
        val api = DashboardApi(http, session)
        val profile = SettingsApi(api) { null }.ownProfile().takeUnless { it == "custom" || it.isBlank() }
        val service = Management(api, session, http, profile)
        val catalog = ManagementArea.entries.flatMap { it.operations }
        suspend fun run(label: Int, vararg fields: Pair<String, String>) =
            service.execute(catalog.single { it.label == label }, fields.toMap())
        val voice = me.zerot2.talaria.voice.LiveVoiceApi(api, profile)
        assertTrue(voice.status().mode.isNotBlank())
        val voiceList = voice.voices()
        assertTrue(voiceList.voices.all { it.id.isNotBlank() })
        val blueprints = Blueprints(api, profile)
        val reminder = blueprints.list().single { it.key == "custom-reminder" }
        val ops = me.zerot2.talaria.ops.OpsApi(api) { profile }
        val later = java.time.LocalTime.now(java.time.ZoneOffset.UTC).plusHours(6).plusMinutes(7)
            .format(java.time.format.DateTimeFormatter.ofPattern("HH:mm"))
        val job = blueprints.create(reminder, mapOf("what" to "Talaria QA reminder", "time" to later))
        try {
            assertTrue(ops.cronJobs().any { it.id == job })
            val edited = "Talaria QA revised " + UUID.randomUUID()
            val updates = buildJsonObject { put("name", edited); put("grace_minutes", 11) }
            run(R.string.review_update_job_fields, "job_id" to job, "updates" to updates.toString())
            val detail = run(R.string.review_read_a_scheduled_job, "job_id" to job).jsonObject
            assertEquals(edited, detail.getValue("name").jsonPrimitive.content)
            assertEquals(11, detail.getValue("grace_minutes").jsonPrimitive.int)
            assertTrue(run(R.string.review_browse_job_runs, "job_id" to job, "limit" to "1") is JsonObject)
        } finally { ops.deleteCronJob(job) }
        for (label in listOf(R.string.parity_chat_statistics, R.string.parity_curator_status,
                R.string.parity_pairing_requests_and_approved_users, R.string.parity_dashboard_themes, R.string.parity_board_statistics,
                R.string.native_usage, R.string.native_routing_read, R.string.native_memory_status,
                R.string.native_platforms, R.string.native_installed, R.string.native_terminals, R.string.native_checkpoints)) {
            assertTrue("Expected a structured result for " + catalog.single { it.label == label }.route,
                run(label).let { it is JsonObject || it is JsonArray })
        }
        val suffix = UUID.randomUUID().toString()
        val name = "Talaria QA $suffix"
        val created = run(R.string.native_project_create, "name" to name, "folders" to "/tmp/$suffix").jsonObject
        val id = created.getValue("project").jsonObject.getValue("id").jsonPrimitive.content
        try {
            val extra = "/tmp/$suffix-extra"
            run(R.string.project_folder_add, "id" to id, "path" to extra)
            run(R.string.project_folder_primary, "id" to id, "path" to extra)
            run(R.string.project_folder_primary, "id" to id, "path" to "/tmp/$suffix")
            run(R.string.project_folder_remove, "id" to id, "path" to extra)
            run(R.string.project_archive, "id" to id)
            run(R.string.project_archive, "id" to id, "restore" to "true")
            run(R.string.native_project_rename, "id" to id, "name" to "$name edited")
            val listed = run(R.string.native_project_tree).jsonObject.getValue("projects").jsonArray
            assertTrue(listed.any { it.jsonObject["id"]?.jsonPrimitive?.content == id })
            val detail = run(R.string.native_project_chats, "project_id" to id).jsonObject.getValue("project")
            assertEquals(id, detail.jsonObject["id"]?.jsonPrimitive?.content)
        } finally { run(R.string.native_project_delete, "id" to id) }
    }
}
