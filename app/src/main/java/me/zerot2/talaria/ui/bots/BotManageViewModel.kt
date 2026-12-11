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
import me.zerot2.talaria.bots.BotMetaNotSaved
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

    /** The colour the bot was given (`#rrggbb` or as another client wrote it); blank for the one made from its name. */
    var color by mutableStateOf("")
        private set

    /** The bot is hidden from the Bots tab. */
    var hidden by mutableStateOf(false)
        private set

    /** What the bot is for, as the profile keeps it. */
    var description by mutableStateOf("")
        private set

    /**
     * Whether the bot's colour, visibility and description were read: true once read, false when
     * they could not be, null while reading. They are not offered for change before, so that an
     * unread description is never saved over the stored one.
     */
    var details by mutableStateOf<Boolean?>(null)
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
    private var renamed = false

    init {
        if (profile != null) {
            run { soul = admin.soul(profile) }
            readDetails()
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

    /** Reads the bot's name, colour, visibility and description from the roster, again after a failure. */
    fun readDetails() {
        val profile = profile ?: return
        nameRead?.cancel()
        details = null
        nameRead = viewModelScope.launch {
            details = try {
                admin.bot(profile)?.let { bot ->
                    // A name saved here while this was read is newer than what was read.
                    if (!renamed) title = bot.title
                    color = bot.color
                    hidden = bot.hidden
                    description = bot.description
                }
                true
            } catch (_: HermesException) {
                // Keep the name passed by the chat or roster when offline.
                false
            } catch (_: RpcException) {
                false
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
            renamed = true
            title = name.trim()
        }
    }

    /** Gives the bot [chosen], one of the palette's colours, or null for the one made from its name. */
    fun chooseColor(chosen: String?) {
        val id = profile ?: return
        run {
            admin.setColor(id, chosen)
            color = chosen.orEmpty()
        }
    }

    /** Hides the bot from the Bots tab, or shows it there again. */
    fun hide(hide: Boolean) {
        val id = profile ?: return
        run {
            admin.setHidden(id, hide)
            hidden = hide
        }
    }

    fun saveDescription(text: String) {
        val id = profile ?: return
        run { description = admin.setDescription(id, text) }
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
            } catch (e: BotMetaNotSaved) {
                error = e
            }
            busy = false
        }
    }
}
