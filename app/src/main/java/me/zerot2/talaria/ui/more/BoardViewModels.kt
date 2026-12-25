package me.zerot2.talaria.ui.more

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import java.io.File
import kotlinx.coroutines.launch
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.ops.Board
import me.zerot2.talaria.ops.BoardColumn
import me.zerot2.talaria.ops.BulkResult
import me.zerot2.talaria.ops.FOCUS_BOARD
import me.zerot2.talaria.ops.HelperOutcome
import me.zerot2.talaria.ops.HomeChannel
import me.zerot2.talaria.ops.KanbanProfile
import me.zerot2.talaria.ops.KanbanProject
import me.zerot2.talaria.ops.KanbanProvider
import me.zerot2.talaria.ops.KanbanTask
import me.zerot2.talaria.ops.NewTask
import me.zerot2.talaria.ops.OpsApi
import me.zerot2.talaria.ops.TaskAttachment
import me.zerot2.talaria.ops.TaskDetail
import me.zerot2.talaria.ops.TaskLog
import me.zerot2.talaria.ops.Workflow
import me.zerot2.talaria.ui.components.LoadingViewModel

/** Who a task can be given to, by name, with the profile behind each name when there is one. */
class AssigneeChoices(val names: List<String> = emptyList(), val profiles: List<KanbanProfile> = emptyList()) {
    fun profile(name: String): KanbanProfile? = profiles.firstOrNull { it.name == name }
}

/** Reads the assignee choices, falling back to what is already known when a route is missing. */
private suspend fun OpsApi.assigneeChoices(board: String, known: List<String> = emptyList()): AssigneeChoices {
    val profiles = try { kanbanProfiles() } catch (_: HermesException) { emptyList() }
    val names = try { assignees(board).map { it.name } } catch (_: HermesException) { known + profiles.map { it.name } }
    return AssigneeChoices((names + profiles.map { it.name }).distinct(), profiles)
}

/** The task's moved copy at the top of [status], so a drop shows at once; the next read corrects it. */
internal fun List<BoardColumn>.moved(task: KanbanTask, status: String): List<BoardColumn> = map { column ->
    val kept = column.tasks.filterNot { it.id == task.id }
    if (column.name == status) column.copy(tasks = listOf(task.copy(status = status)) + kept) else column.copy(tasks = kept)
}

/**
 * @param start slug of the board to open on; null for the Recent page
 * @param remember keeps the page or board that was picked, as [start] for the next time
 */
class BoardViewModel(private val api: OpsApi, start: String?, private val remember: (String?) -> Unit) : LoadingViewModel() {
    /** False when the dashboard has the Kanban plugin switched off. */
    var available by mutableStateOf(true)
        private set
    var boards by mutableStateOf<List<Board>>(emptyList())
        private set

    /** The Recent page is open. [board] is then the one a new task goes to, and is not read. */
    var recent by mutableStateOf(start == null)
        private set

    /** Slug of the board shown. */
    var board by mutableStateOf(start.orEmpty())
        private set
    var columns by mutableStateOf<List<BoardColumn>>(emptyList())
        private set
    var workflow by mutableStateOf(Workflow())
        private set
    var choices by mutableStateOf(AssigneeChoices())
        private set

    /** Also show the archived column. */
    var showArchived by mutableStateOf(false)
        private set

    /** Only the tasks of this assignee; `""` for unassigned ones, null for all. */
    var filter by mutableStateOf<String?>(null)

    /** Tasks picked for a change to all of them at once; null when not picking. */
    var selection by mutableStateOf<Set<String>?>(null)
        private set

    /** Something the server said that is not an error, or the tasks a change to several refused. */
    var notice by mutableStateOf<String?>(null)
    var refused by mutableStateOf<List<BulkResult>>(emptyList())

    private var choicesRead = false

    init {
        refresh()
    }

    fun refresh() = load {
        val found = api.boards()
        if (found == null) {
            available = false
        } else {
            available = true
            boards = found.first.filterNot { it.slug == FOCUS_BOARD }
            if (board.isEmpty() || boards.none { it.slug == board }) board = found.second.takeIf { it != FOCUS_BOARD } ?: "default"
            if (recent) return@load
            if (!choicesRead) {
                workflow = try { api.workflow() } catch (_: HermesException) { Workflow() }
            }
            refreshBoard(board)
            if (!choicesRead) {
                choices = api.assigneeChoices(board, choices.names)
                choicesRead = true
            }
        }
    }

    suspend fun refreshBoard(slug: String) {
        val updated = api.boardView(slug, archived = showArchived)
        if (slug == board) {
            columns = updated.columns
            if (!choicesRead) choices = AssigneeChoices(updated.assignees, choices.profiles)
        }
    }

    /** @param keep the user picked it, so the tab opens on it from now on; false for a request from outside */
    fun showRecent(keep: Boolean = true) {
        recent = true
        selection = null
        if (keep) remember(null)
    }

    fun showBoard(slug: String) {
        recent = false
        loaded = false
        remember(slug)
        board = slug
        columns = emptyList()
        selection = null
        filter = null
        choicesRead = false
        refresh()
    }

    fun toggleArchived() {
        showArchived = !showArchived
        refresh()
    }

    /**
     * @param summary what was done; needed to move a task to `done`
     * @param reason why it waits; for `blocked`
     */
    fun move(task: KanbanTask, status: String, summary: String = "", reason: String = "") {
        if (task.status == status) return
        columns = columns.moved(task, status)
        act(::refresh) { api.moveTask(board, task.id, status, summary.trim(), reason.trim()) }
    }

    fun assign(task: KanbanTask, assignee: String) = act(::refresh) {
        if (task.status == "running") api.reassignTask(board, task.id, assignee) else api.assignTask(board, task.id, assignee)
    }

    fun select(task: KanbanTask) {
        val picked = selection ?: emptySet()
        selection = if (task.id in picked) picked - task.id else picked + task.id
    }

    fun startSelecting(task: KanbanTask? = null) {
        selection = setOfNotNull(task?.id)
    }

    fun stopSelecting() {
        selection = null
    }

    private fun bulk(status: String? = null, assignee: String? = null, archive: Boolean = false) {
        val ids = selection?.toList().orEmpty()
        if (ids.isEmpty()) return
        selection = null
        act(::refresh) { refused = api.bulkUpdate(board, ids, status, assignee, archive) }
    }

    fun moveSelected(status: String) = bulk(status = status)
    fun assignSelected(assignee: String) = bulk(assignee = assignee)
    fun archiveSelected() = bulk(archive = true)

    /** Starts ready tasks now instead of on the server's next tick. */
    fun dispatch() = act(::refresh) { api.dispatch(board) }

    fun createBoard(slug: String, name: String, description: String) = act(after = {
        if (actionError == null) showBoard(slug.trim()) else refresh()
    }) { api.createBoard(slug.trim(), name.trim(), description.trim()) }

    fun renameBoard(name: String) = act(::refresh) { api.renameBoard(board, name.trim()) }

    fun archiveBoard() {
        val gone = board
        act(after = {
            board = ""
            choicesRead = false
            refresh()
        }) { api.archiveBoard(gone) }
    }
}

/** One task's page: everything about it, and every change the server allows. */
class TaskViewModel(private val api: OpsApi, val board: String, val id: String) : LoadingViewModel() {
    var detail by mutableStateOf<TaskDetail?>(null)
        private set
    var workflow by mutableStateOf(Workflow())
        private set
    var choices by mutableStateOf(AssigneeChoices())
        private set
    var models by mutableStateOf<List<KanbanProvider>>(emptyList())
        private set
    var channels by mutableStateOf<List<HomeChannel>>(emptyList())
        private set

    /** The other tasks on the board, to link this one to. */
    var boardTasks by mutableStateOf<List<KanbanTask>>(emptyList())
        private set
    var log by mutableStateOf<TaskLog?>(null)
        private set

    /** An AI helper is working on the task; it can take a minute. */
    var helping by mutableStateOf(false)
        private set
    var helped by mutableStateOf<HelperOutcome?>(null)

    /** True once the task is deleted, to leave the page. */
    var deleted by mutableStateOf(false)
        private set
    var notice by mutableStateOf<String?>(null)
    var uploading by mutableStateOf(false)
        private set

    private var choicesRead = false

    init {
        refresh()
    }

    fun refresh() = load {
        detail = api.task(board, id)
        channels = try { api.homeChannels(board, id) } catch (_: HermesException) { emptyList() }
        if (!choicesRead) {
            workflow = try { api.workflow() } catch (_: HermesException) { Workflow() }
            choices = api.assigneeChoices(board)
            models = try { api.kanbanModels() } catch (_: HermesException) { emptyList() }
            choicesRead = true
        }
    }

    private val task get() = detail?.task

    /** Reads the task again without showing a load, after a change on the board. */
    suspend fun reload() {
        try { detail = api.task(board, id) } catch (_: HermesException) { /* What was read is still shown. */ }
    }

    fun move(status: String, summary: String = "", reason: String = "") = act(::refresh) {
        api.moveTask(board, id, status, summary.trim(), reason.trim())
    }

    fun assign(assignee: String) = act(::refresh) {
        if (task?.status == "running") api.reassignTask(board, id, assignee) else api.assignTask(board, id, assignee)
    }

    fun setPriority(priority: Int) = act(::refresh) { api.setTaskPriority(board, id, priority) }

    fun edit(title: String, body: String) = act(::refresh) { api.editTask(board, id, title.trim(), body.trim()) }

    fun setModel(provider: String, model: String, effort: String) = act(::refresh) { api.setTaskModel(board, id, provider, model, effort) }

    fun comment(body: String) = act(::refresh) { api.commentOnTask(board, id, body.trim()) }

    fun reclaim() = act(::refresh) { api.reclaimTask(board, id) }

    fun delete() = act(after = {}) {
        api.deleteTask(board, id)
        deleted = true
    }

    fun specify() = help { api.specifyTask(board, id) }

    fun decompose() = help { api.decomposeTask(board, id) }

    private fun help(call: suspend () -> HelperOutcome) {
        helping = true
        act(after = {
            helping = false
            refresh()
        }) { helped = call() }
    }

    fun readBoardTasks() {
        viewModelScope.launch {
            boardTasks = try { api.board(board).flatMap { it.tasks }.filterNot { it.id == id } } catch (_: HermesException) { emptyList() }
        }
    }

    /** Makes this task wait for [other] when [asParent], else makes [other] wait for this one. */
    fun link(other: String, asParent: Boolean) = act(::refresh) {
        val gated = if (asParent) api.linkTasks(board, other, id) else api.linkTasks(board, id, other)
        if (gated) notice = GATED
    }

    fun unlink(other: String, isParent: Boolean) = act(::refresh) {
        if (isParent) api.unlinkTasks(board, other, id) else api.unlinkTasks(board, id, other)
    }

    fun readLog() {
        viewModelScope.launch {
            log = try { api.taskLog(board, id) } catch (_: HermesException) { TaskLog() }
        }
    }

    fun subscribe(channel: HomeChannel, on: Boolean) = act(::refresh) { api.setHomeSubscription(board, id, channel.platform, on) }

    fun attach(name: String, mime: String, length: Long, open: () -> java.io.InputStream) {
        uploading = true
        act(after = {
            uploading = false
            refresh()
        }) { api.attachToTask(board, id, name, mime, length, open) }
    }

    /** Fetches an attachment into [target], then hands it to [opened]. */
    fun download(attachment: TaskAttachment, target: File, opened: suspend (File) -> Unit) = act(after = {}) {
        api.downloadAttachment(board, attachment.id, target)
        opened(target)
    }

    fun deleteAttachment(attachment: TaskAttachment) = act(::refresh) { api.deleteAttachment(board, attachment.id) }

    companion object {
        /** [notice] after a link that sent this task back to todo; the screen words it. */
        const val GATED = "gated"
    }
}

/** The new-task page: what it can offer, and the task once made. */
class NewTaskViewModel(private val api: OpsApi, val board: String) : LoadingViewModel() {
    var choices by mutableStateOf(AssigneeChoices())
        private set
    var models by mutableStateOf<List<KanbanProvider>>(emptyList())
        private set
    var projects by mutableStateOf<List<KanbanProject>>(emptyList())
        private set
    var tenants by mutableStateOf<List<String>>(emptyList())
        private set

    /** Tasks the new one can wait for. */
    var tasks by mutableStateOf<List<KanbanTask>>(emptyList())
        private set
    var saving by mutableStateOf(false)
        private set

    /** Set once the task is made: the server's warning, or `""` when it had none. */
    var created by mutableStateOf<String?>(null)
        private set

    init {
        load {
            val view = api.boardView(board)
            tasks = view.columns.flatMap { it.tasks }
            tenants = view.tenants
            choices = api.assigneeChoices(board, view.assignees)
            models = try { api.kanbanModels() } catch (_: HermesException) { emptyList() }
            projects = try { api.kanbanProjects() } catch (_: HermesException) { emptyList() }
        }
    }

    fun create(draft: NewTask, requestId: String) {
        if (saving) return
        saving = true
        act(after = { saving = false }) {
            created = api.createTask(board, draft.copy(title = draft.title.trim(), body = draft.body.trim(), summary = draft.summary.trim()), requestId).orEmpty()
        }
    }
}
