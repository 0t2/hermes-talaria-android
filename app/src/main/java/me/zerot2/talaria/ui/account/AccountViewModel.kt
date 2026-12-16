package me.zerot2.talaria.ui.account

import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import me.zerot2.talaria.auth.AuthApi
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.chat.Profile
import me.zerot2.talaria.chat.SettingsApi
import me.zerot2.talaria.chat.visibleSpeed
import me.zerot2.talaria.net.GatewayProbe
import me.zerot2.talaria.ui.ModelPickerState
import me.zerot2.talaria.ui.PendingModelPick

sealed interface ConnectionStatus {
    data object Checking : ConnectionStatus

    /** [sessionAuthority]: the dashboard uses the gateway-hosted session authority. */
    data class Connected(val version: String, val sessionAuthority: Boolean) : ConnectionStatus

    data class Failed(val error: HermesException) : ConnectionStatus
}

/**
 * The default model's provider, the providers set up, and the thinking level and reply speed new chats inherit.
 * [reasoning] is blank when the model's own level applies.
 */
data class ModelSummary(val provider: String, val providers: List<String>, val reasoning: String, val speed: String)

class AccountViewModel(
    private val session: Session,
    private val api: AuthApi,
    private val probe: GatewayProbe,
    private val settings: SettingsApi,
    private val appScope: CoroutineScope,
    /** Signs out of this dashboard and removes what the app kept of it. */
    private val signOutOf: suspend () -> Unit = {},
) : ViewModel() {
    var status by mutableStateOf<ConnectionStatus>(ConnectionStatus.Checking)
        private set

    /** The dashboard's profiles; empty until read. */
    var profiles by mutableStateOf<List<Profile>>(emptyList())
        private set

    /** The profile the dashboard itself runs as, used while the user has not picked one. */
    var ownProfile by mutableStateOf("")
        private set

    /** The default-model picker, while it is open. */
    var picker by mutableStateOf<ModelPickerState?>(null)
        private set

    /** Helper models still pinned to another provider after the main model was last changed here. */
    var staleHelpers by mutableIntStateOf(0)
        private set

    /** What the Models rows show beside the default model; null until read. */
    var modelSummary by mutableStateOf<ModelSummary?>(null)
        private set

    private var checking: Job? = null
    private var modelPickerSettings: SettingsApi? = null
    private var modelPickerLoad: Job? = null

    init {
        check()
        loadProfiles()
    }

    private fun loadProfiles() {
        reloadProfileList()
        viewModelScope.launch {
            modelSummary = try {
                val options = settings.modelOptions()
                val names = options.providers.associate { it.slug to it.name.ifBlank { it.slug } }
                val defaults = settings.agentDefaults()
                ModelSummary(
                    provider = names[options.provider] ?: options.provider,
                    providers = options.providers.map { it.name.ifBlank { it.slug } },
                    reasoning = defaults.reasoning,
                    speed = options.capabilityFor(options.provider, options.model).visibleSpeed(defaults.speed) ?: "normal",
                )
            } catch (_: HermesException) {
                // The rows then show the model alone.
                null
            }
        }
    }

    /** Reads the default model again, for when it may have been changed on another screen (a custom endpoint made the default). */
    fun reloadModels() = loadProfiles()

    /** Reads the profiles again, for when one may have been added or removed on another screen. */
    fun reloadProfileList() {
        viewModelScope.launch {
            try {
                profiles = settings.profiles()
                ownProfile = settings.ownProfile()
            } catch (_: HermesException) {
                // The profile row then shows only the name in use; the connection row reports the problem.
            }
        }
    }

    /** Makes every later request, and every new chat, use this profile. */
    fun chooseProfile(profile: Profile) {
        viewModelScope.launch {
            session.setProfile(profile.name)
            // Counted for the profile left behind.
            staleHelpers = 0
            check()
            loadProfiles()
        }
    }

    /** Opens the picker for the profile's default model. Also the retry after a failure. */
    fun openModelPicker(api: SettingsApi, refresh: Boolean = false) {
        if (modelPickerSettings !== api) closeModelPicker()
        modelPickerSettings = api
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
        modelPickerSettings = null
        picker = null
    }

    fun cancelModelConfirm() {
        picker = picker?.copy(confirm = null)
    }

    /** Saves the profile's default model, used by chats started from now on. */
    fun pickModel(provider: String, model: String, confirmed: Boolean = false, onApplied: () -> Unit = {}) {
        val api = modelPickerSettings ?: return
        picker = picker?.takeUnless { it.busy }?.copy(busy = true, error = null, confirm = null) ?: return
        viewModelScope.launch {
            try {
                val result = api.setDefaultModel(provider, model, confirmed)
                if (result.ok) {
                    staleHelpers = result.staleAux.size
                    if (!result.confirmRequired) onApplied()
                }
                if (modelPickerSettings === api) {
                    if (result.confirmRequired) {
                        picker = picker?.copy(busy = false, confirm = PendingModelPick(provider, model, result.confirmMessage))
                    } else {
                        closeModelPicker()
                    }
                }
                loadProfiles()
            } catch (e: HermesException) {
                if (modelPickerSettings === api) picker = picker?.copy(busy = false, error = e)
            }
        }
    }

    fun pickReasoning(level: String) {
        val api = modelPickerSettings ?: return
        picker = picker?.takeUnless { it.busy }?.copy(busy = true, error = null) ?: return
        viewModelScope.launch {
            try {
                api.setDefaultReasoning(level)
                if (modelPickerSettings === api) picker = picker?.copy(busy = false, reasoning = level)
                modelSummary = modelSummary?.copy(reasoning = level)
            } catch (e: HermesException) {
                if (modelPickerSettings === api) picker = picker?.copy(busy = false, error = e)
            }
        }
    }

    /** Saves the reply speed chats started from now on use. */
    fun pickSpeed(speed: String) {
        val api = modelPickerSettings ?: return
        picker = picker?.takeUnless { it.busy }?.copy(busy = true, error = null) ?: return
        viewModelScope.launch {
            try {
                api.setDefaultSpeed(speed)
                if (modelPickerSettings === api) picker = picker?.copy(busy = false, speed = speed)
                modelSummary = modelSummary?.copy(speed = speed)
            } catch (e: HermesException) {
                if (modelPickerSettings === api) picker = picker?.copy(busy = false, error = e)
            }
        }
    }

    /** Tests the whole chain: dashboard reachable, tokens accepted, chat WebSocket opens. */
    fun check() {
        checking?.cancel()
        status = ConnectionStatus.Checking
        checking = viewModelScope.launch {
            status = try {
                val health = session.authorized { server, token ->
                    api.me(server, token)
                    api.health(server)
                }
                val ready = session.authorized { server, token -> probe.check(server, api.wsTicket(server, token)) }
                ConnectionStatus.Connected(health.version, ready.sessionAuthority)
            } catch (e: HermesException) {
                ConnectionStatus.Failed(e)
            }
        }
    }

    fun signOut() {
        // In the app's scope: revoking the tokens must finish even though this screen goes away.
        appScope.launch { signOutOf() }
    }
}
