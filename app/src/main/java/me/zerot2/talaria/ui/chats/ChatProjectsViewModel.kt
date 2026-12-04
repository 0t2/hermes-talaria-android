package me.zerot2.talaria.ui.chats

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.decodeFromJsonElement
import me.zerot2.talaria.chat.SessionRow
import me.zerot2.talaria.management.Management
import me.zerot2.talaria.management.moveWorkspace
import me.zerot2.talaria.management.projectSessions
import me.zerot2.talaria.management.projectTree
import me.zerot2.talaria.net.HermesJson

@Serializable
internal data class ChatProject(
    val id: String,
    val label: String,
    val path: String? = null,
    val isNoProject: Boolean = false,
    val sessionCount: Int = 0,
    val repos: List<ProjectRepo> = emptyList(),
) {
    val workspace: String? get() = if (isNoProject) null else
        path?.takeIf(String::isNotBlank) ?: repos.firstNotNullOfOrNull { it.path?.takeIf(String::isNotBlank) }

    val chats: List<SessionRow> get() = repos.flatMap { repo -> repo.groups.flatMap { it.sessions } }
        .distinctBy { it.id }.sortedByDescending { it.lastActive ?: it.startedAt }
}

@Serializable
internal data class ProjectRepo(val path: String? = null, val groups: List<ProjectLane> = emptyList())

@Serializable
internal data class ProjectLane(val sessions: List<SessionRow> = emptyList())

@Serializable
private class ProjectTree(val projects: List<ChatProject>)

@Serializable
private class ProjectDetail(val project: ChatProject?)

/** Hermes computes project membership. Only the opened project's lanes need hydrated rows. */
internal class ChatProjectsViewModel(private val service: Management) : ViewModel() {
    var projects by mutableStateOf(emptyList<ChatProject>())
        private set
    var opened by mutableStateOf<ChatProject?>(null)
        private set
    var loading by mutableStateOf(true)
        private set
    var error by mutableStateOf<Throwable?>(null)
        private set
    var moving by mutableStateOf(false)
        private set
    private var read: Job? = null

    fun load(id: String? = null) {
        read?.cancel()
        loading = true
        error = null
        if (opened?.id != id) opened = null
        read = viewModelScope.launch {
            try {
                if (id == null) {
                    val data = service.execute(projectTree, emptyMap())
                    projects = HermesJson.decodeFromJsonElement<ProjectTree>(data).projects
                } else {
                    val data = service.execute(projectSessions, mapOf("project_id" to id))
                    opened = HermesJson.decodeFromJsonElement<ProjectDetail>(data).project
                }
                loading = false
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e
                loading = false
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
