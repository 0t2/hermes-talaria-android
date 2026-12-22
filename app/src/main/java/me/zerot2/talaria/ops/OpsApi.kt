package me.zerot2.talaria.ops

import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import me.zerot2.talaria.auth.TaskPlacementFailed
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.Reply
import me.zerot2.talaria.net.decodeOnDefault
import me.zerot2.talaria.net.failure
import me.zerot2.talaria.net.pathSegment

// Scheduled jobs, Kanban boards and files on the Hermes host.
// Protocol reference: docs/api/05-tasks-ops.md (cron, Kanban) and 03-sessions-files.md (files).

internal val creationLanes = setOf("triage", "todo", "ready", "blocked", "done")

/** A scheduled job. */
@Serializable
data class CronJob(
    val id: String,
    val name: String = "",
    val prompt: String = "",
    /** The schedule in words, e.g. "every day at 09:00". */
    @SerialName("schedule_display") val scheduleDisplay: String = "",
    val enabled: Boolean = true,
    /** `scheduled`, `paused`, `completed` or `error`. */
    val state: String = "",
    @SerialName("next_run_at") val nextRunAt: String? = null,
    @SerialName("last_run_at") val lastRunAt: String? = null,
    @SerialName("last_status") val lastStatus: String? = null,
    @SerialName("last_error") val lastError: String? = null,
    /** Non-null while a run is in flight. */
    @SerialName("live_execution") val liveExecution: JsonElement? = null,
    /** The profile the job runs as. With no profile chosen the list holds every profile's jobs. */
    val profile: String? = null,
    /** With [provider], the model the job pins; null when it follows its profile. */
    val model: String? = null,
    val provider: String? = null,
    @SerialName("reasoning_effort") val reasoningEffort: String? = null,
    /** Where the result goes: target ids, as one comma-separated text or a list. Read with [pinsOf]. */
    val deliver: JsonElement? = null,
) {
    val running: Boolean get() = liveExecution != null && liveExecution !is JsonNull
}

/** A place a task's result can be sent. */
@Serializable
data class DeliveryTarget(
    val id: String,
    val name: String = "",
    /** False for a messaging platform that has no home channel yet. */
    @SerialName("home_target_set") val homeTargetSet: Boolean = true,
    @SerialName("home_env_var") val homeEnvVar: String? = null,
)

@Serializable
private class DeliveryTargets(val targets: List<DeliveryTarget> = emptyList())

/** One past run of a scheduled job. */
@Serializable
data class CronRun(
    val id: String,
    val title: String? = null,
    val preview: String? = null,
    /** `cron` for a run that is a chat and can be opened; `cron_output` for a script's output. */
    val source: String = "",
    @SerialName("started_at") val startedAt: Double = 0.0,
    @SerialName("ended_at") val endedAt: Double? = null,
    @SerialName("cron_job_id") val jobId: String? = null,
    @SerialName("scheduler_owned") val schedulerOwned: Boolean? = null,
    val profile: String? = null,
)

// A profile hint can fall through to another owner. Never open that session or a script output.
internal fun List<CronRun>.latestReportRun(job: String, owner: String) = firstOrNull {
    it.source == "cron" && it.jobId == job && it.profile == owner && it.schedulerOwned != true &&
        (it.endedAt ?: 0.0) > 0 && it.id.isNotBlank()
}

@Serializable
private class CronRuns(val runs: List<CronRun> = emptyList())

/** Parses the ISO timestamps of the cron routes into Unix seconds; null when absent or malformed. */
fun isoToEpochSeconds(iso: String?): Double? =
    try {
        iso?.let { OffsetDateTime.parse(it).toEpochSecond().toDouble() }
    } catch (_: DateTimeParseException) {
        null
    }

/**
 * @param profile the profile requests are made for, or null for the dashboard's own
 */
class OpsApi(private val api: DashboardApi, private val profile: () -> String?) {

    // ---- Scheduled jobs

    /** @throws HermesException */
    suspend fun cronJobs(): List<CronJob> =
        api.get("/api/cron/jobs", "profile" to profile()).ok().decodeOnDefault<List<CronJob>>() ?: throw HermesException.NotHermes()

    /**
     * @param schedule a cron expression, an interval such as "every 30m", or words such as "every day at 9am"
     * @throws HermesException `Server(400)` with the reason when the schedule or prompt is refused
     */
    suspend fun createCronJob(name: String, prompt: String, schedule: String, pins: CronPins = CronPins()): CronJob {
        val extra = pinUpdates(CronPins(), pins)
        val made = api.post(
            "/api/cron/jobs",
            buildJsonObject {
                put("name", name)
                put("prompt", prompt)
                put("schedule", schedule)
                // Creating takes a model and a destination, but no thinking level: that follows in a change of its own.
                for ((field, value) in extra) if (field != "reasoning_effort") put(field, value)
            },
            "profile" to profile(),
        ).ok().decode<CronJob>() ?: throw HermesException.NotHermes()
        val level = extra["reasoning_effort"] ?: return made
        return changeCronJob(made.id, mapOf("reasoning_effort" to level), made.profile)
    }

    /**
     * @param extra more fields to change, from [pinUpdates]
     * @param jobProfile the profile the job runs as, when the list holds several profiles' jobs
     * @throws HermesException
     */
    suspend fun updateCronJob(id: String, name: String, prompt: String, schedule: String, extra: Map<String, String> = emptyMap(), jobProfile: String? = null): CronJob =
        changeCronJob(id, mapOf("name" to name, "prompt" to prompt, "schedule" to schedule) + extra, jobProfile)

    private suspend fun changeCronJob(id: String, updates: Map<String, String>, jobProfile: String?): CronJob =
        api.put(
            "/api/cron/jobs/${pathSegment(id)}",
            buildJsonObject { putJsonObject("updates") { for ((field, value) in updates) put(field, value) } },
            "profile" to (jobProfile ?: profile()),
        ).ok().decode<CronJob>() ?: throw HermesException.NotHermes()

    /**
     * Where a task's result can go: "save only" first, then each connected messaging platform,
     * then each profile's bot chat.
     *
     * @param jobProfile the profile the task runs as; null for the one in use
     */
    suspend fun deliveryTargets(jobProfile: String? = null): List<DeliveryTarget> =
        api.get("/api/cron/delivery-targets", "profile" to (jobProfile ?: profile())).ok().decode<DeliveryTargets>()?.targets ?: throw HermesException.NotHermes()

    /** Pauses or resumes a job. @throws HermesException */
    suspend fun setCronJobEnabled(id: String, enabled: Boolean, owner: String? = null) {
        api.post("/api/cron/jobs/${pathSegment(id)}/${if (enabled) "resume" else "pause"}", EMPTY, "profile" to (owner ?: profile())).ok()
    }

    /**
     * Runs a job now. The server answers only when the run has finished, which can take minutes.
     *
     * @throws HermesException `Server(409)` when the job is already running
     */
    suspend fun runCronJob(id: String, owner: String? = null) {
        api.postSlow("/api/cron/jobs/${pathSegment(id)}/trigger", EMPTY, "profile" to (owner ?: profile())).ok()
    }

    /** Deletes a job. Its past runs stay as chats. @throws HermesException */
    suspend fun cancelCronJob(id: String, owner: String?) {
        api.post("/api/cron/jobs/${pathSegment(id)}/cancel", EMPTY, "profile" to (owner ?: profile())).ok()
    }

    suspend fun deleteCronJob(id: String, owner: String? = null) {
        api.delete("/api/cron/jobs/${pathSegment(id)}", "profile" to (owner ?: profile())).ok()
    }

    /** Past runs, newest first. @throws HermesException */
    suspend fun cronRuns(id: String, owner: String? = null): List<CronRun> =
        api.get("/api/cron/jobs/${pathSegment(id)}/runs", "profile" to (owner ?: profile()), "limit" to "20").ok()
            .decode<CronRuns>()?.runs ?: throw HermesException.NotHermes()

    // ---- Kanban (a plugin bundled with Hermes; its boards are shared by all profiles)

    /**
     * The boards and the slug of the server's current one, or null when the Kanban plugin is off.
     *
     * @throws HermesException
     */
    suspend fun boards(): Pair<List<Board>, String>? {
        val reply = api.get("/api/plugins/kanban/boards")
        if (reply.status == 404) return null
        val list = reply.ok().decode<BoardList>() ?: throw HermesException.NotHermes()
        return list.boards to list.current
    }

    /** The columns of a board, in workflow order. @throws HermesException */
    suspend fun board(slug: String): List<BoardColumn> = boardView(slug).columns

    /**
     * A board's columns, in workflow order, with the tenants and assignees used on it.
     *
     * @param archived also return the `archived` column
     * @param tenant only the tasks of this tenant
     * @throws HermesException
     */
    suspend fun boardView(slug: String, archived: Boolean = false, tenant: String? = null): BoardView =
        api.get("/api/plugins/kanban/board", "board" to slug, "include_archived" to archived.takeIf { it }?.toString(), "tenant" to tenant)
            .ok().decodeOnDefault<BoardView>() ?: throw HermesException.NotHermes()

    /** The columns and the moves a person may make. @throws HermesException */
    suspend fun workflow(): Workflow =
        api.get("/api/plugins/kanban/workflow").ok().decode<Workflow>() ?: throw HermesException.NotHermes()

    /** Who tasks on [board] can be given to. @throws HermesException */
    suspend fun assignees(board: String): List<Assignee> =
        api.get("/api/plugins/kanban/assignees", "board" to board).ok().decode<AssigneeList>()?.assignees ?: throw HermesException.NotHermes()

    /** The host's profiles, with their models and descriptions. @throws HermesException */
    suspend fun kanbanProfiles(): List<KanbanProfile> =
        api.get("/api/plugins/kanban/profiles").ok().decode<ProfileList>()?.profiles ?: throw HermesException.NotHermes()

    /** The models a task can be pinned to; empty when the server cannot list them. @throws HermesException */
    suspend fun kanbanModels(): List<KanbanProvider> =
        api.get("/api/plugins/kanban/model-options").ok().decode<KanbanModelOptions>()?.providers.orEmpty()

    /** The host's projects; empty when it keeps none or cannot read them. @throws HermesException */
    suspend fun kanbanProjects(): List<KanbanProject> {
        val reply = api.get("/api/plugins/kanban/projects")
        if (reply.status == 500) return emptyList()
        return reply.ok().decode<ProjectList>()?.projects.orEmpty()
    }

    /** @throws HermesException */
    suspend fun task(board: String, id: String): TaskDetail =
        api.get("/api/plugins/kanban/tasks/${pathSegment(id)}", "board" to board).ok().decodeOnDefault<TaskDetail>()
            ?: throw HermesException.NotHermes()

    /** @throws HermesException */
    suspend fun createTask(board: String, title: String, body: String, lane: String = "todo", summary: String = "",
        requestId: String = java.util.UUID.randomUUID().toString()) {
        createTask(board, NewTask(title, body, lane, summary = summary), requestId)
    }

    /**
     * Creates a task in [NewTask.lane]. The server makes a task `ready`, or `todo` while tasks it
     * waits for are unfinished, and promotes a todo task as soon as they are done, so To do and Ready
     * are both left to it. It blocks or completes only a ready task, so one for Blocked or Done is
     * made ready with no one assigned, so that no worker starts it, then moved, then assigned.
     *
     * @return the server's warning, such as no dispatcher running to start a ready task
     * @throws TaskPlacementFailed when the task was made but could not be moved to its column
     * @throws HermesException `Server(400)` with the reason when the task is refused
     */
    suspend fun createTask(board: String, draft: NewTask, requestId: String = java.util.UUID.randomUUID().toString()): String? {
        val lane = draft.lane
        require(lane in creationLanes && (lane != "done" || draft.summary.isNotBlank()))
        val reply = api.post(
            "/api/plugins/kanban/tasks",
            buildJsonObject {
                put("title", draft.title)
                put("idempotency_key", requestId)
                if (draft.body.isNotBlank()) put("body", draft.body)
                val later = lane == "blocked" || lane == "done"
                if (draft.assignee.isNotBlank() && !later) put("assignee", draft.assignee)
                if (draft.priority != 0) put("priority", draft.priority)
                if (draft.parents.isNotEmpty()) put("parents", JsonArray(draft.parents.map(::JsonPrimitive)))
                if (draft.skills.isNotEmpty()) put("skills", JsonArray(draft.skills.map(::JsonPrimitive)))
                if (draft.workspaceKind.isNotBlank()) put("workspace_kind", draft.workspaceKind)
                if (draft.workspacePath.isNotBlank()) put("workspace_path", draft.workspacePath)
                if (draft.tenant.isNotBlank()) put("tenant", draft.tenant)
                if (draft.projectId.isNotBlank()) put("project_id", draft.projectId)
                draft.maxRuntimeSeconds?.let { put("max_runtime_seconds", it) }
                if (draft.goalMode) {
                    put("goal_mode", true)
                    draft.goalMaxTurns?.let { put("goal_max_turns", it) }
                }
                if (draft.model.isNotBlank()) {
                    put("model_override", draft.model)
                    if (draft.provider.isNotBlank()) put("provider_override", draft.provider)
                }
                if (draft.reasoningEffort.isNotBlank()) put("reasoning_effort", draft.reasoningEffort)
                if (lane == "triage") put("triage", true)
            },
            "board" to board,
        ).ok()
        val created = reply.decode<CreatedTask>()
        val task = created?.task
        if (lane == "triage" || lane == "ready" || lane == "todo" || task?.status == lane) return created?.warning
        val id = task?.id?.takeIf { it.isNotBlank() } ?: throw TaskPlacementFailed(null)
        try {
            moveTask(board, id, lane, summary = draft.summary.takeIf { lane == "done" }.orEmpty(), reason = draft.summary.takeIf { lane == "blocked" }.orEmpty())
            if (draft.assignee.isNotBlank() && (lane == "blocked" || lane == "done")) assignTask(board, id, draft.assignee)
        } catch (error: HermesException) { throw TaskPlacementFailed(id, error) }
        return created.warning
    }

    /**
     * Moves a task to another column.
     *
     * @param status `triage`, `todo`, `scheduled`, `ready`, `blocked`, `review`, `done` or `archived`
     * @param summary what was done; the server requires it for `done` when the task has no result yet
     * @param reason why it is blocked or scheduled
     * @throws HermesException `Server(400)` or `Server(409)` with a reason meant for the user when the move is refused
     */
    suspend fun moveTask(board: String, id: String, status: String, summary: String = "", reason: String = "") {
        updateTask(board, id) {
            put("status", status)
            if (summary.isNotBlank()) put("summary", summary)
            if (reason.isNotBlank()) put("block_reason", reason)
        }
    }

    /** Gives a task to [assignee], or to no one when blank. @throws HermesException */
    suspend fun assignTask(board: String, id: String, assignee: String) {
        updateTask(board, id) { put("assignee", assignee) }
    }

    /**
     * Gives a running task to someone else, stopping its worker first.
     *
     * @throws HermesException `Server(409)` when the task cannot be reassigned
     */
    suspend fun reassignTask(board: String, id: String, assignee: String) {
        api.post("/api/plugins/kanban/tasks/${pathSegment(id)}/reassign",
            buildJsonObject {
                put("profile", assignee)
                put("reclaim_first", true)
            }, "board" to board).ok()
    }

    /** @throws HermesException */
    suspend fun setTaskPriority(board: String, id: String, priority: Int) {
        updateTask(board, id) { put("priority", priority) }
    }

    /** @throws HermesException `Server(400)` when the title is blank */
    suspend fun editTask(board: String, id: String, title: String, body: String) {
        updateTask(board, id) {
            put("title", title)
            put("body", body)
        }
    }

    /**
     * Pins the model and thinking level the task's worker uses; blank values follow the profile.
     *
     * @throws HermesException `Server(400)` when the model is refused
     */
    suspend fun setTaskModel(board: String, id: String, provider: String, model: String, effort: String) {
        updateTask(board, id) {
            if (model.isBlank()) put("clear_model_override", true) else {
                put("model_override", model)
                if (provider.isNotBlank()) put("provider_override", provider)
            }
            if (effort.isBlank()) put("clear_reasoning_effort", true) else put("reasoning_effort", effort)
        }
    }

    private suspend fun updateTask(board: String, id: String, fields: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit) {
        api.patch("/api/plugins/kanban/tasks/${pathSegment(id)}", buildJsonObject(fields), "board" to board).ok()
    }

    /** @throws HermesException */
    suspend fun deleteTask(board: String, id: String) {
        api.delete("/api/plugins/kanban/tasks/${pathSegment(id)}", "board" to board).ok()
    }

    /**
     * Changes several tasks at once. One refusal does not stop the rest.
     *
     * @param assignee a profile, `""` for no one, or null to leave as it is
     * @return the tasks that were refused, with the reasons
     * @throws HermesException
     */
    suspend fun bulkUpdate(board: String, ids: List<String>, status: String? = null, assignee: String? = null, archive: Boolean = false): List<BulkResult> =
        api.post(
            "/api/plugins/kanban/tasks/bulk",
            buildJsonObject {
                put("ids", JsonArray(ids.map(::JsonPrimitive)))
                status?.let { put("status", it) }
                assignee?.let { put("assignee", it) }
                if (archive) put("archive", true)
            },
            "board" to board,
        ).ok().decode<BulkResults>()?.results.orEmpty().filterNot { it.ok }

    /** @throws HermesException */
    suspend fun commentOnTask(board: String, id: String, body: String) {
        api.post("/api/plugins/kanban/tasks/${pathSegment(id)}/comments", buildJsonObject { put("body", body) }, "board" to board).ok()
    }

    /**
     * Stops the worker on a running task and puts the task back to be picked up again.
     *
     * @throws HermesException `Server(409)` when the task is not running
     */
    suspend fun reclaimTask(board: String, id: String) {
        api.post("/api/plugins/kanban/tasks/${pathSegment(id)}/reclaim", EMPTY, "board" to board).ok()
    }

    /** Asks an AI helper to turn a rough task into a clear spec. Slow. @throws HermesException */
    suspend fun specifyTask(board: String, id: String): HelperOutcome =
        api.postSlow("/api/plugins/kanban/tasks/${pathSegment(id)}/specify", EMPTY, "board" to board).ok().decode<HelperOutcome>()
            ?: throw HermesException.NotHermes()

    /** Asks an AI helper to split a task into subtasks. Slow. @throws HermesException */
    suspend fun decomposeTask(board: String, id: String): HelperOutcome =
        api.postSlow("/api/plugins/kanban/tasks/${pathSegment(id)}/decompose", EMPTY, "board" to board).ok().decode<HelperOutcome>()
            ?: throw HermesException.NotHermes()

    /**
     * Makes [child] wait for [parent].
     *
     * @return true when the link moved a ready child back to todo
     * @throws HermesException `Server(400)` with the reason when the link would make a loop
     */
    suspend fun linkTasks(board: String, parent: String, child: String): Boolean {
        val reply = api.post("/api/plugins/kanban/links", buildJsonObject {
            put("parent_id", parent)
            put("child_id", child)
        }, "board" to board).ok()
        return (reply.decode<JsonObject>()?.get("gated") as? JsonPrimitive)?.booleanOrNull == true
    }

    /** @throws HermesException */
    suspend fun unlinkTasks(board: String, parent: String, child: String) {
        api.delete("/api/plugins/kanban/links", "parent_id" to parent, "child_id" to child, "board" to board).ok()
    }

    /** The end of the worker's log. @throws HermesException */
    suspend fun taskLog(board: String, id: String, tail: Int = 64 * 1024): TaskLog {
        val reply = api.getLarge("/api/plugins/kanban/tasks/${pathSegment(id)}/log", "board" to board, "tail" to tail.toString())
        return withContext(Dispatchers.Default) {
            reply.ok().decode<TaskLog>() ?: throw HermesException.NotHermes()
        }
    }

    /** @throws HermesException `Server(413)` over the server's size limit */
    suspend fun attachToTask(board: String, id: String, name: String, mime: String, length: Long, open: () -> java.io.InputStream) {
        api.upload("/api/plugins/kanban/tasks/${pathSegment(id)}/attachments", listOf("uploaded_by" to "talaria"), name, mime, length, open,
            listOf("board" to board)).ok()
    }

    /** Writes an attachment to [target]. @throws HermesException */
    suspend fun downloadAttachment(board: String, attachment: Long, target: java.io.File) {
        api.download("/api/plugins/kanban/attachments/$attachment", listOf("board" to board), target).ok()
    }

    /** @throws HermesException */
    suspend fun deleteAttachment(board: String, attachment: Long) {
        api.delete("/api/plugins/kanban/attachments/$attachment", "board" to board).ok()
    }

    /** The messaging channels that can be told about the task, and whether they are. @throws HermesException */
    suspend fun homeChannels(board: String, id: String): List<HomeChannel> =
        api.get("/api/plugins/kanban/home-channels", "task_id" to id, "board" to board).ok().decode<HomeChannelList>()?.homeChannels.orEmpty()

    /** @throws HermesException */
    suspend fun setHomeSubscription(board: String, id: String, platform: String, subscribed: Boolean) {
        val route = "/api/plugins/kanban/tasks/${pathSegment(id)}/home-subscribe/${pathSegment(platform)}"
        (if (subscribed) api.post(route, EMPTY, "board" to board) else api.delete(route, "board" to board)).ok()
    }

    /** Starts the ready tasks that have someone to work on them now, instead of on the next tick. @throws HermesException */
    suspend fun dispatch(board: String) {
        api.post("/api/plugins/kanban/dispatch", EMPTY, "board" to board).ok()
    }

    /** @throws HermesException `Server(400)` when the slug is not allowed */
    suspend fun createBoard(slug: String, name: String, description: String) {
        api.post("/api/plugins/kanban/boards", buildJsonObject {
            put("slug", slug)
            put("name", name)
            if (description.isNotBlank()) put("description", description)
        }).ok()
    }

    /** @throws HermesException */
    suspend fun renameBoard(slug: String, name: String) {
        api.patch("/api/plugins/kanban/boards/${pathSegment(slug)}", buildJsonObject { put("name", name) }).ok()
    }

    /** Archives a board; its tasks are kept. @throws HermesException `Server(400)` for the default board */
    suspend fun archiveBoard(slug: String) {
        api.delete("/api/plugins/kanban/boards/${pathSegment(slug)}").ok()
    }

    private fun Reply.ok(): Reply = if (status == 200) this else throw failure()

    private companion object {
        val EMPTY = buildJsonObject {}
    }
}
