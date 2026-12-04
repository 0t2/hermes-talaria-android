package me.zerot2.talaria.ui.chats

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import me.zerot2.talaria.chat.SessionRow
import me.zerot2.talaria.management.Management
import me.zerot2.talaria.management.Operation
import me.zerot2.talaria.management.moveWorkspace
import me.zerot2.talaria.management.projectAddFolder
import me.zerot2.talaria.management.projectArchive
import me.zerot2.talaria.management.projectCreate
import me.zerot2.talaria.management.projectDelete
import me.zerot2.talaria.management.projectGet
import me.zerot2.talaria.management.projectRemoveFolder
import me.zerot2.talaria.management.projectRename
import me.zerot2.talaria.management.projectSessions
import me.zerot2.talaria.management.projectSetActive
import me.zerot2.talaria.management.projectSetPrimary
import me.zerot2.talaria.management.projectTree
import me.zerot2.talaria.net.HermesJson
import me.zerot2.talaria.cache.DiskCache

/** One node of Hermes' project tree: a project the user made, one Hermes found from a git root, or the chats in neither. */
@Serializable
internal data class ChatProject(
    val id: String,
    val label: String,
    val path: String? = null,
    /** Found by Hermes from the chats' git roots; not stored, so it cannot be renamed, archived or deleted. */
    val isAuto: Boolean = false,
    val isNoProject: Boolean = false,
    val sessionCount: Int = 0,
    val repos: List<ProjectRepo> = emptyList(),
    /** When a chat in it was last active, in seconds; null when it has none. */
    val lastActive: Double? = null,
) {
    val workspace: String? get() = if (isNoProject) null else
        path?.takeIf(String::isNotBlank) ?: repos.firstNotNullOfOrNull { it.path?.takeIf(String::isNotBlank) }

    /** A project the user made, which the project menu can edit. */
    val editable: Boolean get() = !isAuto && !isNoProject

    val chats: List<SessionRow> get() = repos.flatMap { repo -> repo.groups.flatMap { it.sessions } }
        .distinctBy { it.id }.sortedByDescending { it.lastActive ?: it.startedAt }
}

@Serializable
internal data class ProjectRepo(val path: String? = null, val groups: List<ProjectLane> = emptyList())

@Serializable
internal data class ProjectLane(val sessions: List<SessionRow> = emptyList())

@Serializable
internal class ProjectTree(val projects: List<ChatProject>, @SerialName("active_id") val activeId: String? = null) {
    /** What the phone keeps of it: the projects and where they are, without the chats Hermes may list in them. */
    fun kept() = ProjectTree(projects.map { project -> project.copy(repos = project.repos.map { it.copy(groups = emptyList()) }) }, activeId)
}

/** The key of the project tree in a dashboard's [DiskCache], under the profile's data scope. */
internal const val PROJECTS_KEY = "projects"

@Serializable
private class ProjectDetail(val project: ChatProject?)

/** A folder of a stored project, as `projects.get` answers it. */
@Serializable
internal data class ProjectFolder(val path: String, val label: String? = null, @SerialName("is_primary") val isPrimary: Boolean = false)

/** A project as Hermes stores it: its name and folders. */
@Serializable
internal data class StoredProject(
    val id: String,
    val name: String,
    @SerialName("primary_path") val primaryPath: String? = null,
    val folders: List<ProjectFolder> = emptyList(),
)

@Serializable
private class StoredProjectResult(val project: StoredProject)

/**
 * The project sheet as the user fills it in: a new project when [project] is null, else the project it edits.
 * Kept here, not on the screen, so it is still filled in after a folder is picked on a screen of its own.
 */
internal data class ProjectDraft(
    val project: ChatProject? = null,
    val name: String = "",
    val folder: String = "",
    val makeDefault: Boolean = false,
)

/**
 * The chips over the chat list: which projects there are, which one is chosen, and the chats in it.
 * Hermes works out which project a chat belongs to; only the chosen project's chats are read in full.
 */
internal class ChatProjectsViewModel(
    private val service: Management,
    /** Where the tree read last time is kept, so the chips stand at once next time; null keeps nothing. */
    private val cache: DiskCache? = null,
    /** Whose tree it is: the dashboard, user and profile. */
    private val scope: String = "",
) : ViewModel() {
    var projects by mutableStateOf(emptyList<ChatProject>())
        private set
    /** The project whose chats are read, for the chat list's filter or for the screens that move a chat. */
    var opened by mutableStateOf<ChatProject?>(null)
        private set
    var selectedId by mutableStateOf<String?>(null)
        private set
    var loading by mutableStateOf(true)
        private set
    var error by mutableStateOf<Throwable?>(null)
        private set
    var moving by mutableStateOf(false)
        private set
    /** A change to a project is on its way to Hermes. */
    var busy by mutableStateOf(false)
        private set
    /** A change to a project failed; shown until dismissed. */
    var actionError by mutableStateOf<Throwable?>(null)
        private set
    /** Chats archived or deleted from the chosen project's list, hidden until Hermes says so itself. */
    var gone by mutableStateOf(emptySet<String>())
        private set
    /** The profile's default project on Hermes, where a new chat starts when no project is chosen; null for none. */
    var activeId by mutableStateOf<String?>(null)
        private set
    /** The tree has been read once, so the chips stand where they will stay. */
    var loaded by mutableStateOf(false)
        private set
    /** The project sheet, while it is open. */
    var draft by mutableStateOf<ProjectDraft?>(null)
        private set
    private var read: Job? = null
    private var readOpened: Job? = null
    /** Hermes has answered with the tree at least once; until then [projects] may be what the phone kept from last time. */
    var answered by mutableStateOf(false)
        private set

    init {
        // The tree read last time, until Hermes answers: the chips stand at once instead of after a round trip.
        if (cache != null && scope.isNotEmpty()) viewModelScope.launch {
            val kept = cache.read(scope, PROJECTS_KEY, ProjectTree.serializer()) ?: return@launch
            if (answered) return@launch
            projects = kept.projects
            activeId = kept.activeId
            loaded = true
        }
    }

    /** The chosen project's chats, newest first; null while they are read. */
    val selectedChats: List<SessionRow>?
        get() = opened?.takeIf { it.id == selectedId }?.chats?.filter { !it.archived && it.id !in gone }

    val selected: ChatProject? get() = projects.firstOrNull { it.id == selectedId } ?: opened?.takeIf { it.id == selectedId }

    /** The default project, when Hermes still has it. */
    val defaultProject: ChatProject? get() = activeId?.let { id -> projects.firstOrNull { it.id == id && !it.isNoProject } }

    /**
     * The chips, as Hermes' own dashboard orders its projects: the default project first, then the rest by their
     * latest chat. The user's projects always show; those Hermes found, and the chats in none, only with chats.
     */
    val chips: List<ChatProject>
        get() {
            val first = defaultProject
            val rest = projects.filter { it != first && (it.editable || it.sessionCount > 0) }
                .sortedByDescending { it.lastActive ?: 0.0 }
            return listOfNotNull(first) + rest
        }

    /** Where a new chat starts: the chosen project's folder, else the default project's; null for Hermes' default folder. */
    val newChatFolder: String?
        get() = if (selectedId != null) selected?.workspace else defaultProject?.workspace

    /** Reads the tree unless Hermes has already answered or is being asked: for a screen that needs it once. */
    fun loadOnce() {
        if (!answered && read?.isActive != true) load()
    }

    /** Reads the tree again unless it is being read already: for the list coming back into view. */
    fun refresh() {
        if (read?.isActive != true) load() else selectedId?.let(::loadOpened)
    }

    /** Reads the tree, and the chosen project's chats with it. */
    fun load(id: String? = null) {
        if (id != null) {
            loadOpened(id)
            return
        }
        read?.cancel()
        loading = true
        error = null
        read = viewModelScope.launch {
            try {
                val tree = HermesJson.decodeFromJsonElement<ProjectTree>(service.execute(projectTree, emptyMap()))
                answered = true
                projects = tree.projects
                activeId = tree.activeId
                loading = false
                loaded = true
                if (cache != null && scope.isNotEmpty()) cache.keep(scope, PROJECTS_KEY, ProjectTree.serializer(), tree.kept())
                // The chosen project is gone (deleted elsewhere, or Hermes no longer finds it): back to every chat.
                if (selectedId != null && projects.none { it.id == selectedId }) select(null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e
                loading = false
            }
        }
        selectedId?.let(::loadOpened)
    }

    private fun loadOpened(id: String) {
        readOpened?.cancel()
        if (opened?.id != id) opened = null
        readOpened = viewModelScope.launch {
            try {
                opened = HermesJson.decodeFromJsonElement<ProjectDetail>(service.execute(projectSessions, mapOf("project_id" to id))).project
                gone = emptySet()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e
            }
        }
    }

    /** Opens the project sheet for a new project, or to edit [project]. */
    fun openSheet(project: ChatProject? = null) {
        draft = if (project == null) ProjectDraft() else
            ProjectDraft(project, project.label, project.workspace.orEmpty(), makeDefault = activeId == project.id)
    }

    fun editSheet(change: ProjectDraft) {
        if (draft != null) draft = change
    }

    /** Takes the folder picked for the sheet; a name not typed yet, or still the old folder's, follows the folder. */
    fun pickFolder(path: String) {
        val current = draft ?: return
        val named = current.name.isNotBlank() && current.name.trim() != folderName(current.folder)
        draft = current.copy(folder = path, name = if (named) current.name else folderName(path))
    }

    fun closeSheet() {
        draft = null
    }

    /** Creates or saves the project in the sheet, and closes it once Hermes has it. */
    fun submitSheet() {
        val sheet = draft ?: return
        if (sheet.name.isBlank() || sheet.folder.isBlank()) return
        val project = sheet.project
        if (project == null) create(sheet.name, sheet.folder, sheet.makeDefault) { draft = null }
        else save(project, sheet.name, sheet.folder, sheet.makeDefault) { draft = null }
    }

    /** Shows the chats of one project, or of every project with null. */
    fun select(id: String?) {
        if (id == selectedId) return
        selectedId = id
        gone = emptySet()
        if (id == null) {
            readOpened?.cancel()
            opened = null
        } else {
            loadOpened(id)
        }
    }

    /** Hides a chat that was archived or deleted until the project is read again. */
    fun forget(chat: String) {
        gone = gone + chat
    }

    /** Makes a new project of [folder], shows its chats, and makes it the default project with [makeDefault]. */
    fun create(name: String, folder: String, makeDefault: Boolean = false, onCreated: (String) -> Unit = {}) = changeAll {
        val id = createProject(name, folder, makeDefault)
        if (id != null) {
            selectedId = id
            gone = emptySet()
            onCreated(id)
        }
    }

    /**
     * Saves the project sheet for a project the user made: its name, its one folder, and whether it is the default.
     * A project with several folders keeps the others unless [folder] changed, when [folder] becomes its only one.
     */
    fun save(project: ChatProject, name: String, folder: String, makeDefault: Boolean, onSaved: () -> Unit = {}) = changeAll {
        val trimmed = name.trim()
        if (trimmed.isNotEmpty() && trimmed != project.label) service.execute(projectRename, mapOf("id" to project.id, "name" to trimmed))
        if (folder.isNotBlank() && folder != project.workspace) {
            val before = HermesJson.decodeFromJsonElement<StoredProjectResult>(service.execute(projectGet, mapOf("id" to project.id))).project
            if (before.folders.none { it.path == folder }) {
                service.execute(projectAddFolder, mapOf("id" to project.id, "path" to folder, "is_primary" to "true"))
            } else {
                service.execute(projectSetPrimary, mapOf("id" to project.id, "path" to folder))
            }
            before.folders.filter { it.path != folder }.forEach { old ->
                service.execute(projectRemoveFolder, mapOf("id" to project.id, "path" to old.path))
            }
        }
        if (makeDefault != (activeId == project.id)) setActive(project.id.takeIf { makeDefault })
        onSaved()
    }

    /** Makes [project] the default project, or clears the default. A project Hermes found is stored first, as its dashboard does. */
    fun setDefault(project: ChatProject?, makeDefault: Boolean = true) = changeAll {
        when {
            project == null || !makeDefault -> if (project == null || activeId == project.id) setActive(null)
            project.isAuto -> {
                val folder = project.workspace ?: return@changeAll
                val id = createProject(project.label, folder, use = true)
                if (id != null && selectedId == project.id) {
                    selectedId = id
                    loadOpened(id)
                }
            }
            !project.isNoProject -> setActive(project.id)
        }
    }

    private suspend fun createProject(name: String, folder: String, use: Boolean): String? {
        val reply = service.execute(projectCreate, mapOf("name" to name.trim(), "folders" to folder, "primary_path" to folder, "use" to use.toString()))
        val id = reply.jsonObject["project"]?.jsonObject?.get("id")?.jsonPrimitive?.content
        if (use && id != null) activeId = id
        return id
    }

    private suspend fun setActive(id: String?) {
        service.execute(projectSetActive, if (id == null) emptyMap() else mapOf("id" to id))
        activeId = id
    }

    fun archive(id: String) = change(projectArchive, mapOf("id" to id)) { if (selectedId == id) select(null) }

    fun delete(id: String) = change(projectDelete, mapOf("id" to id)) { if (selectedId == id) select(null) }

    fun dismissActionError() {
        actionError = null
    }

    /** Sends one change, then reads the tree again so the chips follow it. */
    private fun change(op: Operation, values: Map<String, String>, after: (JsonElement) -> Unit = {}) = changeAll {
        after(service.execute(op, values))
    }

    /** Sends the changes [block] makes, one after another, then reads the tree again so the chips follow them. */
    private fun changeAll(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        actionError = null
        viewModelScope.launch {
            try {
                block()
                load()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                actionError = e
            } finally {
                busy = false
            }
        }
    }

    fun move(chat: String, target: ChatProject, onMoved: () -> Unit) {
        val cwd = target.workspace ?: return
        if (moving) return
        moving = true
        error = null
        viewModelScope.launch {
            try {
                service.execute(moveWorkspace, mapOf("session_key" to chat, "cwd" to cwd))
                onMoved()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e
            } finally {
                moving = false
            }
        }
    }
}

/** The last part of [path], as a project of that folder would be called. */
internal fun folderName(path: String): String = path.trimEnd('/', '\\').substringAfterLast('/').substringAfterLast('\\')
