package me.zerot2.talaria.ui.capabilities

import me.zerot2.talaria.capabilities.ToolsetConfig
import me.zerot2.talaria.capabilities.ToolsetProvider
import me.zerot2.talaria.capabilities.CatalogPlugin
import me.zerot2.talaria.capabilities.SkillUpdate
import me.zerot2.talaria.capabilities.ConnectorsView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.capabilities.ActionStatus
import me.zerot2.talaria.capabilities.CapabilitiesApi
import me.zerot2.talaria.capabilities.HubScan
import me.zerot2.talaria.capabilities.HubSkill
import me.zerot2.talaria.capabilities.McpCatalogEntry
import me.zerot2.talaria.capabilities.McpFlow
import me.zerot2.talaria.capabilities.McpServer
import me.zerot2.talaria.capabilities.McpTest
import me.zerot2.talaria.capabilities.McpToolFilter
import me.zerot2.talaria.capabilities.McpToolsManaged
import me.zerot2.talaria.capabilities.Plugin
import me.zerot2.talaria.capabilities.PluginSettings
import me.zerot2.talaria.capabilities.PluginSettingsApi
import me.zerot2.talaria.capabilities.PluginSwitch
import me.zerot2.talaria.capabilities.SecretRefused
import me.zerot2.talaria.capabilities.Skill
import me.zerot2.talaria.capabilities.Toolset
import me.zerot2.talaria.ui.components.LoadingViewModel

/** A job that runs on the host (an install, a set-up), as the screen follows it. */
data class HostJob(val title: String, val lines: List<String> = emptyList(), val running: Boolean = true)

/**
 * Follows a job on the host until it ends. The job runs there whether anybody watches or not;
 * how it went is learned by reading the list again, which [done] does.
 */
class JobFollower(private val scope: CoroutineScope, private val status: suspend (String) -> ActionStatus?, private val pollMillis: Long, private val done: () -> Unit) {
    var job by mutableStateOf<HostJob?>(null)
        private set

    fun follow(name: String, title: String) {
        job = HostJob(title)
        scope.launch {
            while (true) {
                val now = try {
                    status(name)
                } catch (_: HermesException) {
                    // Out of reach for a moment: the job goes on, and so does the asking.
                    delay(pollMillis)
                    continue
                }
                // Null: the server was restarted and no longer knows the name. Finished, outcome unknown.
                job = job?.copy(lines = now?.lines ?: job?.lines.orEmpty(), running = now?.running == true)
                if (now?.running != true) break
                delay(pollMillis)
            }
            done()
        }
    }

    fun dismiss() {
        if (job?.running == false) job = null
    }
}

/**
 * What one profile can do: skills, toolsets, MCP servers, plugins.
 *
 * @param ownProfile the profile the dashboard itself runs as: plugins can be switched for that one only
 */
class CapabilitiesViewModel(
    private val api: CapabilitiesApi,
    ownProfile: String,
    pollMillis: Long = 2_000,
    /** Reads the apps connected through Nous Portal; null where there is no way to ask. */
    private val connectors: (suspend () -> ConnectorsView?)? = null,
    /** The settings plugins declare, of the same profile as [api]; null where there is no way to ask. */
    private val settingsApi: PluginSettingsApi? = null,
) : LoadingViewModel() {
    /** The apps connected through Nous Portal; null where the host does not offer them, and there is then no tab for them. */
    var apps by mutableStateOf<ConnectorsView?>(null)
        private set

    val profile: String? = api.profile

    /** Plugin switches act on the dashboard's own profile whatever is asked, so they are offered only there. */
    val pluginsWritable: Boolean = api.profile == null || api.profile == ownProfile

    var skills by mutableStateOf<List<Skill>>(emptyList())
        private set
    var toolsets by mutableStateOf<List<Toolset>>(emptyList())
        private set
    var servers by mutableStateOf<List<McpServer>>(emptyList())
        private set
    var plugins by mutableStateOf<List<Plugin>>(emptyList())
        private set

    /** The names of the plugins whose switch takes effect only when the gateway is restarted. */
    var restartNeeded by mutableStateOf<Set<String>>(emptySet())
        private set
    private var pluginSettings by mutableStateOf<List<PluginSettings>>(emptyList())

    /** The settings being saved, by the keys of plugin and setting, with the value asked for. */
    private var settingsSaving by mutableStateOf<Map<Pair<String, String>, Boolean>>(emptyMap())

    /** One call at a time, so that no answer is older than what is shown. */
    private val settingsCall = Mutex()

    /** The skill whose SKILL.md is open, and its text once read. */
    var reading by mutableStateOf<Pair<Skill, String?>?>(null)
        private set

    /** The server being tried, and what the try showed once it is over. */
    var test by mutableStateOf<Pair<String, McpTest?>?>(null)
        private set

    /** The tried server whose tools can be switched one by one: a Hermes that can save a server's tool filter (1.0.0). */
    var toolSwitches by mutableStateOf<String?>(null)
        private set

    /** A tool's switch is being saved. */
    var toolSaving by mutableStateOf(false)
        private set

    /** Saving a tool's switch failed; shown under the tools. */
    var toolError by mutableStateOf<Throwable?>(null)
        private set
    var catalog by mutableStateOf<List<McpCatalogEntry>?>(null)
        private set

    /** The toolset being set up, and the services it can use once read. */
    var setup by mutableStateOf<Pair<Toolset, ToolsetConfig?>?>(null)
        private set

    fun openSetup(toolset: Toolset) {
        setup = toolset to null
        readSetup(toolset)
    }

    fun closeSetup() {
        setup = null
    }

    private fun readSetup(toolset: Toolset) {
        viewModelScope.launch {
            val config = try {
                api.toolsetConfig(toolset.name)
            } catch (e: HermesException) {
                ToolsetConfig()
            }
            if (setup?.first?.name == toolset.name) setup = toolset to config
        }
    }

    /** Makes [provider] the service the open toolset uses. */
    fun chooseProvider(provider: ToolsetProvider) {
        val toolset = setup?.first ?: return
        act({
            readSetup(toolset)
            refresh()
        }) { api.chooseToolsetProvider(toolset.name, provider.name) }
    }

    /** Saves the keys typed for the open toolset. They are sent once and not kept here. */
    fun saveSetupKeys(values: Map<String, String>) {
        val toolset = setup?.first ?: return
        act({
            readSetup(toolset)
            refresh()
        }) {
            try {
                api.saveToolsetEnv(toolset.name, values.filterValues { it.isNotEmpty() })
            } catch (_: SecretRefused) {
                throw HermesException.Server(422, null)
            }
        }
    }

    /** Runs the install [provider] needs on the host. */
    fun runSetup(provider: ToolsetProvider, title: String) {
        val toolset = setup?.first ?: return
        val key = provider.postSetup ?: return
        act({}) { api.runToolsetSetup(toolset.name, key).follow?.let { jobs.follow(it, title) } }
    }

    /** Every plugin the host could install, once the user asked to see them; null until read. */
    var pluginCatalog by mutableStateOf<List<CatalogPlugin>?>(null)
        private set

    fun openPluginCatalog() {
        if (pluginCatalog != null) return
        load { pluginCatalog = api.pluginCatalog() }
    }

    /** A sign-in to an MCP server under way, with the page to open once. */
    var signIn by mutableStateOf<McpFlow?>(null)
        private set
    var signInUrl by mutableStateOf<String?>(null)
        private set
    private var signingIn: Job? = null

    val jobs = JobFollower(viewModelScope, api::actionStatus, pollMillis) { refresh() }
    private val poll = pollMillis

    init {
        refresh()
        // Beside the lists, and not in their way: most hosts have no connectors.
        viewModelScope.launch { apps = connectors?.invoke() }
    }

    // One after the other: requests for a named profile wait in line on the server anyway.
    fun refresh() = load {
        skills = api.skills()
        toolsets = api.toolsets()
        servers = api.mcpServers()
        plugins = api.plugins()
        readPluginSettings()
    }

    /** Beside the lists, as the connectors are: without an answer the plugins are shown as before. */
    private fun readPluginSettings() {
        val source = settingsApi ?: return
        viewModelScope.launch { settingsCall.withLock { source.read()?.let { pluginSettings = it } } }
    }

    fun setSkill(skill: Skill, enabled: Boolean) = act(::refresh) { api.setSkillEnabled(skill.name, enabled) }

    fun setToolset(toolset: Toolset, enabled: Boolean, setupTitle: String) = act(::refresh) {
        // Switching one on can start an install on the host.
        if (api.setToolsetEnabled(toolset.name, enabled).setupStarted) jobs.follow("tools-post-setup", setupTitle)
    }

    fun setServer(server: McpServer, enabled: Boolean) = act(::refresh) { api.setMcpServerEnabled(server.name, enabled) }

    fun removeServer(server: McpServer) = act(::refresh) { api.removeMcpServer(server.name) }

    fun setPlugin(plugin: Plugin, enabled: Boolean) {
        if (pluginsWritable) act(::refresh) {
            val done = api.setPluginEnabled(plugin.name, enabled)
            // An answer that nothing changed says nothing about a restart still to come.
            if (!done.unchanged) restartNeeded = if (done.restartRequired) restartNeeded + plugin.name else restartNeeded - plugin.name
        }
    }

    /** The on/off settings of [plugin]; null when it has none, or is off. */
    fun settingsOf(plugin: Plugin): PluginSettings? =
        pluginSettings.firstOrNull { it.path == plugin.path }.takeIf { plugin.path.isNotEmpty() && plugin.runtimeStatus == "enabled" }

    /** The value being saved for [setting], or null when it is not being saved. */
    fun saving(plugin: PluginSettings, setting: PluginSwitch): Boolean? = settingsSaving[plugin.key to setting.key]

    /** Works for every profile, unlike [setPlugin]: Hermes saves it in the profile the call names. */
    fun setPluginSetting(plugin: PluginSettings, setting: PluginSwitch, on: Boolean) {
        val source = settingsApi ?: return
        val id = plugin.key to setting.key
        if (id in settingsSaving) return
        settingsSaving += id to on
        act({ settingsSaving -= id }) {
            settingsCall.withLock {
                val now = source.write(plugin.key, setting.key, on)
                pluginSettings = pluginSettings.mapNotNull { if (it.key == plugin.key) now else it }
            }
        }
    }

    fun read(skill: Skill) {
        reading = skill to null
        viewModelScope.launch {
            val text = try {
                api.skillContent(skill.name)
            } catch (e: HermesException) {
                e.message.orEmpty()
            }
            if (reading?.first == skill) reading = skill to text
        }
    }

    fun closeSkill() {
        reading = null
    }

    /**
     * Connects to the server for real, which is the only way to see whether it works. The list
     * it shows has every tool the server offers, the ones its filter keeps from the agent too.
     */
    fun test(server: McpServer) {
        test = server.name to null
        toolError = null
        viewModelScope.launch {
            val result = try {
                api.testMcpServer(server.name)
            } catch (e: HermesException) {
                McpTest(ok = false, error = e.message)
            }
            // Switches only where the server can save them; an older Hermes shows the list alone.
            val switches = result.ok && result.tools.isNotEmpty() && try {
                api.mcpToolsOffered(server.name)
            } catch (_: HermesException) {
                false
            }
            if (test?.first == server.name) {
                toolSwitches = server.name.takeIf { switches }
                test = server.name to result
            }
        }
    }

    fun closeTest() {
        test = null
        toolSwitches = null
        toolError = null
    }

    /** Lets the agent use [tool] of [server], or not, and reads the servers again to show what was saved. */
    fun setTool(server: McpServer, tool: String, on: Boolean) {
        if (toolSaving || toolSwitches != server.name) return
        val current = servers.firstOrNull { it.name == server.name }?.toolFilter ?: McpToolFilter()
        toolSaving = true
        toolError = null
        viewModelScope.launch {
            try {
                api.setMcpTools(server.name, current.with(tool, on))
                servers = api.mcpServers()
            } catch (e: HermesException) {
                toolError = e
            } catch (e: McpToolsManaged) {
                toolError = e
            } finally {
                toolSaving = false
            }
        }
    }

    /** Adds a server by address, or one the host starts with a command. A token is sent once and not kept here. */
    fun addServer(name: String, url: String?, command: String?, args: List<String>, auth: String, token: String?) = secret {
        api.addMcpServer(name.trim(), url?.trim(), command?.trim(), args, auth, token)
    }

    fun openCatalog() {
        catalog = null
        load { catalog = api.mcpCatalog() }
    }

    fun install(entry: McpCatalogEntry, env: Map<String, String>, title: String) = secret {
        api.installFromCatalog(entry.name, env).follow?.let { jobs.follow(it, title) }
    }

    /** Runs something that carries a secret: a refusal is shown in the app's own words. */
    private fun secret(action: suspend () -> Unit) = act(::refresh) {
        try {
            action()
        } catch (_: SecretRefused) {
            throw HermesException.Server(422, null)
        }
    }

    /** Starts a sign-in to [server] and follows it until the browser part is done. */
    fun signIn(server: McpServer) {
        signingIn?.cancel()
        signingIn = viewModelScope.launch {
            try {
                var flow = api.startMcpSignIn(server.name)
                signIn = flow
                signInUrl = flow.authorizationUrl
                while (flow.status != "approved" && flow.status != "error") {
                    delay(poll)
                    flow = api.mcpSignIn(flow.flowId)
                    signIn = flow
                }
            } catch (e: HermesException) {
                signIn = McpFlow(status = "error", error = e.message)
            }
            if (signIn?.status == "approved") refresh()
        }
    }

    /** The page was handed to the browser. */
    fun signInShown() {
        signInUrl = null
    }

    /** Closes the sign-in. One still under way is given up on the server too, or the next would be refused. */
    fun closeSignIn() {
        val flow = signIn
        signingIn?.cancel()
        signIn = null
        signInUrl = null
        if (flow != null && flow.flowId.isNotEmpty() && flow.status != "approved" && flow.status != "error") {
            viewModelScope.launch {
                try {
                    api.cancelMcpSignIn(flow.flowId)
                } catch (_: HermesException) {
                }
            }
        }
    }
}

/** A hub skill being looked at: its page, and what the host's scan says, once each is read. */
data class HubDetail(val skill: HubSkill, val preview: HubSkill? = null, val scan: HubScan? = null, val error: Throwable? = null)

/** The skills hub: browse, search, look, and install what the host's scan allows. */
class HubViewModel(private val api: CapabilitiesApi, pollMillis: Long = 2_000, private val searchDelayMillis: Long = 400) : LoadingViewModel() {
    var featured by mutableStateOf<List<HubSkill>>(emptyList())
        private set

    /** What is installed from the hub, by identifier, with the name it has here. */
    var installed by mutableStateOf<Map<String, String>>(emptyMap())
        private set
    var query by mutableStateOf("")
        private set
    var results by mutableStateOf<List<HubSkill>?>(null)
        private set
    var searching by mutableStateOf(false)
        private set

    /** Some sources did not answer in time. */
    var incomplete by mutableStateOf(false)
        private set
    var detail by mutableStateOf<HubDetail?>(null)
        private set

    val jobs = JobFollower(viewModelScope, api::actionStatus, pollMillis) { refresh() }
    private var search: Job? = null

    /** The installed skills that have an update, once asked for; null while that is being found out, or was never asked. */
    var updates by mutableStateOf<List<SkillUpdate>?>(null)
        private set
    var checkingUpdates by mutableStateOf(false)
        private set

    /** Asks every skill's source whether it has something newer. Can take two minutes. */
    fun checkUpdates() {
        checkingUpdates = true
        updates = null
        viewModelScope.launch {
            try {
                updates = api.hubUpdates()
            } catch (e: HermesException) {
                // Shown where the list would be.
                updates = null
                closeUpdates()
                act({}) { throw e }
            }
            checkingUpdates = false
        }
    }

    fun closeUpdates() {
        checkingUpdates = false
        updates = null
    }

    /** Updates everything that has an update, as one job on the host. */
    fun updateAll(title: String) {
        closeUpdates()
        act({}) { api.hubUpdateAll().follow?.let { jobs.follow(it, title) } ?: refresh() }
    }

    init {
        refresh()
    }

    fun refresh() = load {
        val front = api.hubFront()
        featured = front.featured
        installed = front.installed.mapValues { it.value.name }
    }

    fun onQuery(text: String) {
        query = text
        search?.cancel()
        if (text.trim().length < 2) {
            results = null
            searching = false
            return
        }
        searching = true
        search = viewModelScope.launch {
            delay(searchDelayMillis)
            try {
                val found = api.hubSearch(text.trim())
                results = found.results
                incomplete = found.timedOut
            } catch (e: HermesException) {
                results = emptyList()
                incomplete = true
            }
            searching = false
        }
    }

    /** Opens a skill's page. The scan always runs before anything is offered. */
    fun open(skill: HubSkill) {
        detail = HubDetail(skill)
        viewModelScope.launch {
            try {
                val preview = api.hubPreview(skill.identifier)
                if (detail?.skill == skill) detail = detail?.copy(preview = preview)
                val scan = api.hubScan(skill.identifier)
                if (detail?.skill == skill) detail = detail?.copy(scan = scan)
            } catch (e: HermesException) {
                if (detail?.skill == skill) detail = detail?.copy(error = e)
            }
        }
    }

    fun close() {
        detail = null
    }

    /** Installs the open skill, if the scan allows it outright. The host scans again and has the last word. */
    fun install(title: String) {
        val open = detail ?: return
        if (open.scan?.installable != true) return
        detail = null
        act({}) { api.hubInstall(open.skill.identifier).follow?.let { jobs.follow(it, title) } ?: refresh() }
    }

    fun uninstall(name: String, title: String) {
        detail = null
        act({}) { api.hubUninstall(name).follow?.let { jobs.follow(it, title) } ?: refresh() }
    }
}
