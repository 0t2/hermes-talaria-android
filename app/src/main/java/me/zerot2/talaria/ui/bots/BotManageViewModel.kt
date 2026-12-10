package me.zerot2.talaria.ui.bots

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.bots.BotAdmin
import me.zerot2.talaria.bots.BotNameNotSaved
import me.zerot2.talaria.chat.ConfigIssue
import me.zerot2.talaria.chat.SettingsApi
import me.zerot2.talaria.gateway.RpcException
import me.zerot2.talaria.ui.ModelPickerState
import me.zerot2.talaria.ui.PendingModelPick

/**
 * One bot being made or managed.
 *
 * @param profile the bot's profile; null while a new bot is being made
 * @param settings the model calls of this bot's profile; unused for a new bot
 */
class BotManageViewModel(
    private val admin: BotAdmin, private val settings: SettingsApi?, val profile: String?, title: String,
    private val loadAvatar: suspend (String) -> ImageBitmap?,
) : ViewModel() {
    var avatar by mutableStateOf<ImageBitmap?>(null)
        private set
    var title by mutableStateOf(title)
        private set

    /** The bot's SOUL.md once read; null until then. */
    var soul by mutableStateOf<String?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<Throwable?>(null)
        private set

    /** The bot was made or deleted: the screen has nothing left to show. */
    var finished by mutableStateOf(false)
        private set
    var picker by mutableStateOf<ModelPickerState?>(null)
        private set

    var defaultModel by mutableStateOf<Result<String>?>(null)
        private set

    /** What Hermes found wrong in the bot's config. Empty while unread, on an older Hermes, or when it cannot be read. */
    var configIssues by mutableStateOf<List<ConfigIssue>>(emptyList())
        private set
    private var modelRead: Job? = null
    private var issuesRead: Job? = null
    private var nameRead: Job? = null

    init {
        if (profile != null) {
            run { soul = admin.soul(profile) }
            nameRead = viewModelScope.launch {
                try {
                    admin.displayName(profile)?.let { this@BotManageViewModel.title = it }
                } catch (_: HermesException) {
                    // Keep the name passed by the chat or roster when offline.
                } catch (_: RpcException) {
                }
            }
            viewModelScope.launch {
                try {
                    avatar = loadAvatar(profile)
                } catch (_: HermesException) {
                    // Editing the profile remains available when its portrait cannot be loaded.
                } catch (_: RpcException) {
                }
            }
        }
    }

    fun dismissError() {
        error = null
    }

    /** Makes a bot called [name], told to be [personality] (blank: as the default profile). */
    fun create(id: String, name: String, personality: String) = run {
        admin.create(id, personality)
        // The id is what the roster shows until the bot has a name of its own.
        if (name.trim().isNotEmpty() && name.trim() != id) admin.setTitle(id, name)
        finished = true
    }

    fun rename(name: String) {
        val id = profile ?: return
        run {
            admin.setTitle(id, name)
            nameRead?.cancel()
            title = name.trim()
        }
    }

    fun setAvatar(data: String?) {
        val id = profile ?: return
        run {
            admin.setAvatar(id, data)
            avatar = loadAvatar(id)
        }
    }

    fun editSoul(onReady: () -> Unit) {
        val id = profile ?: return
        if (soul != null) onReady() else run {
            soul = admin.soul(id)
            onReady()
        }
    }

    fun saveSoul(content: String) {
        val id = profile ?: return
        run {
            admin.setSoul(id, content)
            soul = content
        }
    }

    fun delete() {
        val id = profile ?: return
        run {
            admin.delete(id)
            finished = true
        }
    }

    fun refreshDefaultModel() {
        val api = settings ?: return
        modelRead?.cancel()
        modelRead = viewModelScope.launch {
            defaultModel = try {
                Result.success(api.modelInfo().model)
            } catch (e: HermesException) {
                Result.failure(e)
            }
        }
    }

    /** Reads the config warnings again. Advisory: a failed read shows none rather than an error. */
    fun refreshConfigIssues() {
        val api = settings ?: return
        issuesRead?.cancel()
        issuesRead = viewModelScope.launch {
            configIssues = try {
                api.configIssues()
            } catch (_: HermesException) {
                emptyList()
            }
        }
    }

    private var modelPickerLoad: Job? = null

    fun openModelPicker(refresh: Boolean = false) {
        val api = settings ?: return
        picker = (picker ?: ModelPickerState()).copy(error = null, reasoning = null, speed = null)
        modelPickerLoad?.cancel()
        modelPickerLoad = viewModelScope.launch {
            try {
                val options = api.modelOptions(refresh)
                picker = picker?.copy(options = options, provider = options.provider, model = options.model)
                val reasoning = api.defaultReasoning()
                picker = picker?.copy(reasoning = reasoning)
                val speed = api.defaultSpeed()
                picker = picker?.copy(speed = speed)
            } catch (e: HermesException) {
                picker = picker?.copy(error = e)
            }
        }
    }

    fun closeModelPicker() {
        modelPickerLoad?.cancel()
        picker = null
    }

    fun cancelModelConfirm() {
        picker = picker?.copy(confirm = null)
    }

    /** Saves the bot's default model, used by chats started from now on. */
    fun pickModel(provider: String, model: String, confirmed: Boolean = false, onApplied: () -> Unit = {}) {
        val api = settings ?: return
        picker = picker?.takeUnless { it.busy }?.copy(busy = true, error = null, confirm = null) ?: return
        viewModelScope.launch {
            try {
                val result = api.setDefaultModel(provider, model, confirmed)
                if (result.confirmRequired) {
                    picker = picker?.copy(busy = false, confirm = PendingModelPick(provider, model, result.confirmMessage))
                } else if (result.ok) {
                    modelRead?.cancel()
                    defaultModel = Result.success(result.model.ifBlank { model })
                    onApplied()
                    closeModelPicker()
                } else throw HermesException.NotHermes()
            } catch (e: HermesException) {
                picker = picker?.copy(busy = false, error = e)
            }
        }
    }

    fun pickReasoning(level: String) {
        val api = settings ?: return
        picker = picker?.takeUnless { it.busy }?.copy(busy = true, error = null) ?: return
        viewModelScope.launch {
            try {
                api.setDefaultReasoning(level)
                picker = picker?.copy(busy = false, reasoning = level)
            } catch (e: HermesException) {
                picker = picker?.copy(busy = false, error = e)
            }
        }
    }

    /** Saves the reply speed the bot's new chats use. */
    fun pickSpeed(speed: String) {
        val api = settings ?: return
        picker = picker?.takeUnless { it.busy }?.copy(busy = true, error = null) ?: return
        viewModelScope.launch {
            try {
                api.setDefaultSpeed(speed)
                picker = picker?.copy(busy = false, speed = speed)
            } catch (e: HermesException) {
                picker = picker?.copy(busy = false, error = e)
            }
        }
    }

    private fun run(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        viewModelScope.launch {
            try {
                action()
            } catch (e: HermesException) {
                error = e
            } catch (e: RpcException) {
                error = HermesException.Server(e.code, e.message)
            } catch (e: BotNameNotSaved) {
                error = e
            }
            busy = false
        }
    }
}
