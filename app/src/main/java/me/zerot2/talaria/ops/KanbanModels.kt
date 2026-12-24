package me.zerot2.talaria.ops

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

// What the Kanban plugin's routes return. Protocol reference: docs/api/05-tasks-ops.md, Part 2.

@Serializable
data class Board(val slug: String, val name: String = "", val total: Int = 0, val description: String? = null, val archived: Boolean = false)

@Serializable
internal class BoardList(val boards: List<Board> = emptyList(), val current: String = "")

@Serializable
data class LinkCounts(val parents: Int = 0, val children: Int = 0)

@Serializable
data class TaskProgress(val done: Int = 0, val total: Int = 0)

/** A summary of a task's open problems; [highestSeverity] is `warning`, `error` or `critical`. */
@Serializable
data class TaskWarnings(val count: Int = 0, @SerialName("highest_severity") val highestSeverity: String? = null)

/** Something the server noticed is wrong with a task, such as a worker that keeps crashing. */
@Serializable
data class TaskDiagnostic(
    val kind: String = "",
    val severity: String = "warning",
    val title: String = "",
    val detail: String? = null,
    val count: Int = 1,
    @SerialName("last_seen_at") val lastSeenAt: Long? = null,
)

@Serializable
data class KanbanTask(
    val id: String,
    val title: String = "",
    val body: String? = null,
    /** The profile that works on it, if any. */
    val assignee: String? = null,
    val status: String = "",
    /** Higher comes first in its column. */
    val priority: Int = 0,
    /** The latest progress note from the worker. */
    @SerialName("latest_summary") val latestSummary: String? = null,
    @SerialName("comment_count") val commentCount: Int = 0,
    @SerialName("link_counts") val linkCounts: LinkCounts? = null,
    /** How many of its subtasks are done; null when it has none. */
    val progress: TaskProgress? = null,
    @SerialName("created_at") val createdAt: Long? = null,
    @SerialName("started_at") val startedAt: Long? = null,
    @SerialName("completed_at") val completedAt: Long? = null,
    /** Who made the card: a profile's name when an agent did. */
    @SerialName("created_by") val createdBy: String? = null,
    /** The chat whose agent made the card. Empty for cards made over HTTP or the command line. */
    @SerialName("session_id") val sessionId: String? = null,
    @SerialName("idempotency_key") val idempotencyKey: String? = null,
    /** `scratch`, `worktree` or `dir`. */
    @SerialName("workspace_kind") val workspaceKind: String? = null,
    @SerialName("workspace_path") val workspacePath: String? = null,
    @SerialName("branch_name") val branchName: String? = null,
    val tenant: String? = null,
    @SerialName("project_id") val projectId: String? = null,
    /** What the worker handed back when it finished. */
    val result: String? = null,
    val skills: List<String>? = null,
    @SerialName("model_override") val modelOverride: String? = null,
    @SerialName("provider_override") val providerOverride: String? = null,
    @SerialName("reasoning_effort") val reasoningEffort: String? = null,
    @SerialName("goal_mode") val goalMode: Boolean = false,
    @SerialName("goal_max_turns") val goalMaxTurns: Int? = null,
    @SerialName("max_runtime_seconds") val maxRuntimeSeconds: Long? = null,
    @SerialName("max_retries") val maxRetries: Int? = null,
    @SerialName("current_run_id") val currentRunId: Long? = null,
    @SerialName("current_run_started_at") val currentRunStartedAt: Long? = null,
    @SerialName("last_heartbeat_at") val lastHeartbeatAt: Long? = null,
    @SerialName("worker_pid") val workerPid: Long? = null,
    @SerialName("consecutive_failures") val consecutiveFailures: Int = 0,
    @SerialName("last_failure_error") val lastFailureError: String? = null,
    @SerialName("block_kind") val blockKind: String? = null,
    @SerialName("block_recurrences") val blockRecurrences: Int = 0,
    val warnings: TaskWarnings? = null,
    val diagnostics: List<TaskDiagnostic> = emptyList(),
)

/** One column of a board; [name] is the status its tasks have. */
@Serializable
data class BoardColumn(val name: String, val tasks: List<KanbanTask> = emptyList())

@Serializable
data class BoardView(
    val columns: List<BoardColumn> = emptyList(),
    val tenants: List<String> = emptyList(),
    val assignees: List<String> = emptyList(),
)

@Serializable
data class TaskComment(val id: Long = 0, val author: String? = null, val body: String = "", @SerialName("created_at") val createdAt: Long = 0)

@Serializable
data class TaskEvent(
    val id: Long = 0,
    val kind: String = "",
    val payload: JsonElement? = null,
    @SerialName("created_at") val createdAt: Long = 0,
    @SerialName("run_id") val runId: Long? = null,
)

@Serializable
data class TaskAttachment(
    val id: Long,
    val filename: String = "",
    @SerialName("content_type") val contentType: String? = null,
    val size: Long = 0,
    @SerialName("uploaded_by") val uploadedBy: String? = null,
    @SerialName("created_at") val createdAt: Long = 0,
)

/** One attempt at a task by a worker. */
@Serializable
data class TaskRun(
    val id: Long,
    val profile: String? = null,
    val status: String? = null,
    val outcome: String? = null,
    val summary: String? = null,
    val error: String? = null,
    @SerialName("started_at") val startedAt: Long = 0,
    @SerialName("ended_at") val endedAt: Long? = null,
)

@Serializable
data class TaskLinks(val parents: List<String> = emptyList(), val children: List<String> = emptyList())

@Serializable
data class LinkedTask(val id: String, val title: String = "", val status: String = "")

@Serializable
data class ChildResult(
    val id: String,
    val title: String = "",
    val status: String = "",
    @SerialName("latest_summary") val latestSummary: String? = null,
    val result: String? = null,
)

@Serializable
data class TaskDetail(
    val task: KanbanTask,
    val comments: List<TaskComment> = emptyList(),
    val events: List<TaskEvent> = emptyList(),
    val attachments: List<TaskAttachment> = emptyList(),
    val links: TaskLinks = TaskLinks(),
    @SerialName("link_tasks") val linkTasks: List<LinkedTask> = emptyList(),
    @SerialName("child_results") val childResults: List<ChildResult> = emptyList(),
    val runs: List<TaskRun> = emptyList(),
)

/** A column of the server's workflow. Tasks cannot be dropped into one that is not a [dragTarget]. */
@Serializable
data class WorkflowColumn(val key: String, val label: String = "", @SerialName("drag_target") val dragTarget: Boolean = true)

/** The board's columns, and for each status the statuses a person may move a task to. */
@Serializable
data class Workflow(val columns: List<WorkflowColumn> = emptyList(), val manual: Map<String, List<String>> = emptyMap()) {
    /** Where a task in [from] may be moved by hand; with no workflow read, every status but its own and `running`. */
    fun targets(from: String): List<String> =
        manual[from] ?: (FALLBACK_TARGETS - from)

    fun canDrop(from: String, to: String): Boolean =
        from != to && to in targets(from) && (columns.firstOrNull { it.key == to }?.dragTarget ?: (to != "running"))

    companion object {
        val FALLBACK_TARGETS = listOf("triage", "todo", "ready", "blocked", "review", "done", "archived")
    }
}

/** Someone a task can be given to: a profile on the host, or a name already used on the board. */
@Serializable
data class Assignee(val name: String, @SerialName("on_disk") val onDisk: Boolean = true, val counts: Map<String, Int> = emptyMap())

@Serializable
internal class AssigneeList(val assignees: List<Assignee> = emptyList())

@Serializable
data class KanbanProfile(
    val name: String,
    @SerialName("is_default") val isDefault: Boolean = false,
    val model: String? = null,
    val provider: String? = null,
    val description: String? = null,
)

@Serializable
internal class ProfileList(val profiles: List<KanbanProfile> = emptyList())

@Serializable
data class KanbanProvider(val slug: String, val label: String = "", val models: List<String> = emptyList())

@Serializable
internal class KanbanModelOptions(val providers: List<KanbanProvider> = emptyList())

@Serializable
data class KanbanProject(val id: String, val name: String = "", val slug: String = "")

@Serializable
internal class ProjectList(val projects: List<KanbanProject> = emptyList())

/** A messaging channel that can be told when a task finishes. */
@Serializable
data class HomeChannel(val platform: String, val name: String? = null, val subscribed: Boolean = false)

@Serializable
internal class HomeChannelList(@SerialName("home_channels") val homeChannels: List<HomeChannel> = emptyList())

@Serializable
data class TaskLog(val exists: Boolean = false, val content: String = "", val truncated: Boolean = false, @SerialName("size_bytes") val sizeBytes: Long = 0)

/** What an AI helper (specify, decompose) did; a refusal is [ok] false with a [reason], not an error. */
@Serializable
data class HelperOutcome(
    val ok: Boolean = false,
    val reason: String? = null,
    @SerialName("new_title") val newTitle: String? = null,
    @SerialName("child_ids") val childIds: List<String> = emptyList(),
)

@Serializable
data class BulkResult(val id: String, val ok: Boolean = false, val error: String? = null)

@Serializable
internal class BulkResults(val results: List<BulkResult> = emptyList())

@Serializable
internal class CreatedTask(val task: KanbanTask? = null, val warning: String? = null)

/**
 * A task to create. Blank text fields and null numbers are left out, so the server's defaults apply.
 *
 * @param lane the column to put it in: `triage`, `todo`, `ready`, `blocked` or `done`
 * @param summary what was done, for `done` (where it is needed); why it waits, for `blocked`
 */
data class NewTask(
    val title: String,
    val body: String = "",
    val lane: String = "todo",
    val assignee: String = "",
    val priority: Int = 0,
    val parents: List<String> = emptyList(),
    val skills: List<String> = emptyList(),
    val workspaceKind: String = "",
    val workspacePath: String = "",
    val tenant: String = "",
    val projectId: String = "",
    val maxRuntimeSeconds: Long? = null,
    val goalMode: Boolean = false,
    val goalMaxTurns: Int? = null,
    val provider: String = "",
    val model: String = "",
    val reasoningEffort: String = "",
    val summary: String = "",
)
