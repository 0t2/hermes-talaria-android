package me.zerot2.talaria.ui.providers

import me.zerot2.talaria.providers.SharedKey
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.capabilities.SecretRefused
import me.zerot2.talaria.chat.AuxiliaryTask
import me.zerot2.talaria.chat.MemoryStatus
import me.zerot2.talaria.chat.ModelInfo
import me.zerot2.talaria.chat.ModelProvider
import me.zerot2.talaria.chat.SettingsApi
import me.zerot2.talaria.chat.Soul
import me.zerot2.talaria.providers.AccountProvider
import me.zerot2.talaria.providers.Checked
import me.zerot2.talaria.providers.CustomEndpoint
import me.zerot2.talaria.providers.KeyProvider
import me.zerot2.talaria.providers.ProviderDisconnect
import me.zerot2.talaria.providers.ProviderDisconnectResult
import me.zerot2.talaria.providers.ProviderSignIn
import me.zerot2.talaria.providers.ProvidersApi
import me.zerot2.talaria.providers.keyProviders
import me.zerot2.talaria.ui.ModelPickerState
import me.zerot2.talaria.ui.PendingModelPick
import me.zerot2.talaria.ui.components.LoadingViewModel

data class AccountSignIn(
    val provider: AccountProvider,
    val code: ProviderSignIn? = null,
    val status: String = "pending",
    val error: Throwable? = null,
    val submitting: Boolean = false,
    val submitFailed: Boolean = false,
)

/**
 * One profile's model providers. No key is ever read back, and a typed key passes through
 * [saveKey] without being kept in any field here.
 */
class ProvidersViewModel(private val api: ProvidersApi, private val settings: SettingsApi) : LoadingViewModel() {
    val profile: String? = api.profile

    /** The providers that work now, with their quota where the server reports one. */
    var connected by mutableStateOf<List<ModelProvider>>(emptyList())
        private set
    var keys by mutableStateOf<List<KeyProvider>>(emptyList())
        private set
    var accounts by mutableStateOf<List<AccountProvider>>(emptyList())
        private set
    var endpoints by mutableStateOf<List<CustomEndpoint>>(emptyList())
        private set

    /** Keys kept in the default profile for every profile that has none of its own for that provider. */
    var shared by mutableStateOf<List<SharedKey>>(emptyList())
        private set

    /** What a try of a key or an endpoint said. */
    var checked by mutableStateOf<Checked?>(null)
        private set
    var checking by mutableStateOf(false)
        private set

    /** A key was removed: a server that read it at start goes on using it until it restarts. */
    var removedKey by mutableStateOf(false)
        private set
    var signIn by mutableStateOf<AccountSignIn?>(null)
        private set
    var incompleteDisconnect by mutableStateOf<ProviderDisconnectResult?>(null)
        private set
    private var signingIn: Job? = null
    private var submittingCode: Job? = null

    init {
        refresh()
    }

    fun refresh() = load {
        connected = settings.modelOptions().providers
        keys = keyProviders(api.env())
        accounts = api.accounts()
        endpoints = api.customEndpoints()
        shared = api.sharedKeys()
    }

    fun clearChecked() {
        checked = null
        removedKey = false
    }

    /** Tries a key without saving it. Most providers cannot be tried; that is no reason to refuse a key. */
    fun checkKey(variable: String, value: String) = check {
        val result = api.checkKey(variable, value)
        // A provider may echo a rejected key in its explanatory text.
        Checked(ok = result.ok, reachable = result.reachable)
    }

    fun saveKey(variable: String, value: String) = secret { api.setKey(variable, value) }

    /**
     * Keeps a key in the default profile, for every profile without one of its own for
     * [provider]. It does not reach a profile that has its own key.
     */
    fun shareKey(provider: String, value: String, label: String) = secret { api.addSharedKey(provider, value, label) }

    /** Removes a shared key. One at a time: the places of the others shift, and the list is read again after each. */
    fun removeShared(key: SharedKey) = act(::refresh) { api.removeSharedKey(key) }

    fun removeKey(variable: String) = act({
        removedKey = true
        refresh()
    }) { api.removeKey(variable) }

    /** Has the server try a custom endpoint. `localhost` there means the Hermes host. */
    fun checkEndpoint(name: String, baseUrl: String, model: String, key: String) = check { api.checkEndpoint(name, baseUrl, model, key) }

    fun addEndpoint(name: String, baseUrl: String, model: String, key: String) = secret {
        // The server may know the address better than it was typed (a missing /v1).
        api.addEndpoint(name.trim(), checked?.resolvedBaseUrl ?: baseUrl.trim(), model.trim(), key)
    }

    fun removeEndpoint(endpoint: CustomEndpoint) = act(::refresh) { api.removeEndpoint(endpoint.id) }

    /** The endpoint just made the profile's default model, to say so; null once that is read. */
    var activated by mutableStateOf<CustomEndpoint?>(null)
        private set

    /** Makes [endpoint] the profile's default model, for the chats started from now on. */
    fun activateEndpoint(endpoint: CustomEndpoint) = act(::refresh) {
        api.activateEndpoint(endpoint.id)
        activated = endpoint
    }

    fun dismissActivated() {
        activated = null
    }

    private fun check(run: suspend () -> Checked) {
        checking = true
        checked = null
        viewModelScope.launch {
            checked = try {
                run()
            } catch (e: HermesException) {
                Checked(ok = false, reachable = false, message = e.message.orEmpty())
            } catch (_: SecretRefused) {
                Checked(ok = false, reachable = true, message = "")
            }
            checking = false
        }
    }

    private fun secret(action: suspend () -> Unit) = act({
        checked = null
        refresh()
    }) {
        try {
            action()
        } catch (_: SecretRefused) {
            // The server's own words about a refused value may repeat the value.
            throw HermesException.Server(422, null)
        }
    }

    /** Starts the provider's flow and follows the session issued by this profile. */
    fun signIn(provider: AccountProvider) {
        closeSignIn()
        signIn = AccountSignIn(provider)
        signingIn = viewModelScope.launch {
            try {
                val code = api.startAccountSignIn(provider.id)
                signIn = AccountSignIn(provider, code)
                var status = "pending"
                while (status == "pending") {
                    status = api.pollAccountSignIn(provider.id, code.sessionId)
                    signIn = signIn?.copy(status = status)
                }
                if (status == "approved") refresh()
            } catch (e: HermesException) {
                signIn = signIn?.copy(status = "error", error = e)
            }
        }
    }

    fun submitSignIn(value: String) {
        val open = signIn ?: return
        val code = open.code?.takeIf { it.browserPkce } ?: return
        if (open.status != "pending" || open.submitting || value.isBlank()) return
        signIn = open.copy(submitting = true, submitFailed = false)
        submittingCode = viewModelScope.launch {
            val status = try {
                api.submitAccountSignIn(open.provider.id, code.sessionId, value.trim())
            } catch (_: HermesException) {
                null
            }
            val current = signIn?.takeIf { it.code === code } ?: return@launch
            if (current.status != "pending") return@launch
            if (status == "approved") {
                signingIn?.cancel()
                signIn = current.copy(status = status, submitting = false, error = null)
                refresh()
            } else {
                signIn = current.copy(submitting = false, submitFailed = true)
            }
        }
    }

    /** Closes the sign-in. One still waiting is given up on the server too. */
    fun closeSignIn() {
        val open = signIn
        signingIn?.cancel()
        submittingCode?.cancel()
        signIn = null
        val session = open?.code?.sessionId
        if (session != null && (open.status == "pending" || open.error != null)) {
            act(after = {}) { api.cancelAccountSignIn(session) }
        }
    }

    fun disconnect(provider: AccountProvider, mode: ProviderDisconnect? = null, subject: String? = null) = act(::refresh) {
        val splitMode = mode?.takeIf { provider.splitSignOut }
        val result = api.disconnectAccount(provider.id, splitMode, subject?.takeIf { splitMode != null })
        if (!result.ok) throw HermesException.Server(409, null)
        if (splitMode == ProviderDisconnect.Revoke && result.revoked == false) incompleteDisconnect = result
    }

    fun dismissIncompleteDisconnect() {
        incompleteDisconnect = null
    }
}

/** The side models Hermes uses for chat titles, compaction, pictures and more: automatic, or pinned one by one. */
class HelperModelsViewModel(private val settings: SettingsApi) : LoadingViewModel() {
    var tasks by mutableStateOf<List<AuxiliaryTask>>(emptyList())
        private set

    /** The slot a model is being picked for, with the picker's state. */
    var picking by mutableStateOf<Pair<AuxiliaryTask, ModelPickerState>?>(null)
        private set

    init {
        refresh()
    }

    fun refresh() = load { tasks = settings.auxiliaryModels().tasks }

    fun open(task: AuxiliaryTask) {
        picking = task to ModelPickerState(provider = if (task.automatic) "" else task.provider, model = task.model)
        viewModelScope.launch {
            // Only the providers this profile has set up: a helper pin is not checked against its keys.
            val next = try {
                picking?.second?.copy(options = settings.modelOptions())
            } catch (e: HermesException) {
                picking?.second?.copy(error = e)
            }
            if (picking?.first == task && next != null) picking = task to next
        }
    }

    fun close() {
        picking = null
    }

    fun cancelConfirm() {
        picking = picking?.let { (task, state) -> task to state.copy(confirm = null) }
    }

    fun pick(provider: String, model: String, confirmed: Boolean = false, onApplied: () -> Unit = {}) {
        val (task, state) = picking ?: return
        picking = task to state.copy(busy = true, error = null, confirm = null)
        viewModelScope.launch {
            try {
                val result = settings.setAuxiliaryModel(task.task, provider, model, confirmed)
                if (result.ok && !result.confirmRequired) onApplied()
                picking = if (result.confirmRequired) task to state.copy(busy = false, confirm = PendingModelPick(provider, model, result.confirmMessage)) else null
                refresh()
            } catch (e: HermesException) {
                picking = task to state.copy(busy = false, error = e)
            }
        }
    }

    fun automatic(task: AuxiliaryTask) = act(::refresh) { settings.setAuxiliaryModel(task.task, SettingsApi.AUTOMATIC, "") }

    fun resetAll() = act(::refresh) { settings.resetAuxiliaryModels() }
}

/** About a profile, read-only: who the agent is told to be, where its memory is kept, what its model can do. */
class ProfileInfoViewModel(private val settings: SettingsApi, private val profile: String?) : LoadingViewModel() {
    var soul by mutableStateOf<Soul?>(null)
        private set
    var memory by mutableStateOf<MemoryStatus?>(null)
        private set
    var model by mutableStateOf<ModelInfo?>(null)
        private set

    init {
        refresh()
    }

    fun refresh() = load {
        memory = settings.memoryStatus()
        model = settings.modelInfo()
        // SOUL.md is asked for by name; a dashboard without named profiles has none to ask for.
        soul = profile?.let { settings.soul(it) }
    }
}
