package me.zerot2.talaria.capabilities

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.Reply
import me.zerot2.talaria.net.decodeOnDefault
import me.zerot2.talaria.net.failure
import me.zerot2.talaria.net.isAbsentRoute
import me.zerot2.talaria.net.pathSegment

/** One skill of a profile. */
@Serializable
data class Skill(
    val name: String,
    val description: String = "",
    val category: String = "",
    val enabled: Boolean = true,
    /** The agent may not change or remove it. */
    val locked: Boolean = false,
    val usage: Int = 0,
    /** `hub`, `bundled`, `external` or `agent`. */
    val provenance: String = "",
)

@Serializable
class SkillContent(val name: String = "", val content: String = "", val path: String = "")

/** A group of tools that is on or off as a whole: there is no switch for a single tool. */
@Serializable
data class Toolset(
    val name: String,
    val label: String = "",
    val description: String = "",
    @SerialName("platform_label") val platformLabel: String = "",
    val enabled: Boolean = false,
    /** False when it still needs a key or an install on the host. */
    val configured: Boolean = true,
    val tools: List<String> = emptyList(),
)

/** A value a toolset's provider needs, as far as the app looks: whether it is set. The value itself is never read. */
@Serializable
data class ToolsetEnv(val key: String, val prompt: String = "", val url: String? = null, @SerialName("is_set") val isSet: Boolean = false)

/** One way a toolset can be served: a service, with the keys it needs. */
@Serializable
data class ToolsetProvider(
    val name: String,
    /** A short label such as "free" or "paid". */
    val badge: String = "",
    val tag: String = "",
    @SerialName("env_vars") val envVars: List<ToolsetEnv> = emptyList(),
    /** The name of an install the host runs for this provider, or null when it needs none. */
    @SerialName("post_setup") val postSetup: String? = null,
    @SerialName("requires_nous_auth") val needsNous: Boolean = false,
    @SerialName("is_active") val active: Boolean = false,
    /** `ready`, `needs_keys`, `needs_auth` or `needs_setup`. */
    val status: String = "",
)

@Serializable
class ToolsetConfig(val providers: List<ToolsetProvider> = emptyList())

/** The answer to switching a toolset. */
@Serializable
class ToolsetSwitched(@SerialName("post_setup_started") private val postSetupStarted: JsonElement? = null) {
    /** Switching it on started an install on the host, to be followed as the action `tools-post-setup`. */
    val setupStarted: Boolean get() = postSetupStarted != null && postSetupStarted !is JsonNull
}

/**
 * An MCP server as the list shows it. Its `env` is not read: values there can be secrets, and
 * the app has no use for them.
 */
@Serializable
data class McpServer(
    val name: String,
    /** `http` or `stdio`. */
    val transport: String = "",
    val url: String? = null,
    val command: String? = null,
    val args: List<String> = emptyList(),
    /** `none`, `oauth` or `header`. */
    val auth: String? = null,
    val enabled: Boolean = true,
    private val plugin: JsonElement? = null,
    /** The tool filter and other switches, as stored; read through [toolFilter]. */
    private val tools: JsonElement? = null,
) {
    /** Provided by a plugin: it cannot be switched or removed here. */
    val fromPlugin: Boolean get() = plugin != null && plugin !is JsonNull && plugin.toString() !in setOf("false", "\"\"")

    /** Which of its tools the agent gets, or null for all of them. For a plugin's server, with the user's own choice applied. */
    val toolFilter: McpToolFilter? get() = McpToolFilter.of(tools)
}

@Serializable
private class McpServers(val servers: List<McpServer> = emptyList())

@Serializable
class McpTool(val name: String = "", val description: String? = null)

/** What connecting to a server for real showed. */
@Serializable
class McpTest(val ok: Boolean = false, val error: String? = null, val tools: List<McpTool> = emptyList())

@Serializable
class RequiredEnv(val name: String = "", val prompt: String? = null, val required: Boolean = true)

@Serializable
data class McpCatalogEntry(
    val name: String,
    val description: String = "",
    val transport: String = "",
    @SerialName("auth_type") val authType: String? = null,
    @SerialName("required_env") val requiredEnv: List<RequiredEnv> = emptyList(),
    val url: String? = null,
    val command: String? = null,
    val args: List<String> = emptyList(),
    val installed: Boolean = false,
)

@Serializable
private class McpCatalog(val entries: List<McpCatalogEntry> = emptyList())

/** An install that may go on in the background on the host. */
@Serializable
class Started(val ok: Boolean = false, private val name: String? = null, private val background: Boolean? = null, private val action: String? = null) {
    /** The name to ask `/api/actions/…/status` about, or null when the work was done before the answer came. */
    val follow: String? get() = if (background == false) null else action ?: name
}

/** A sign-in to an MCP server that the user finishes in a browser. */
@Serializable
class McpFlow(
    @SerialName("flow_id") val flowId: String = "",
    /** `authorization_required`, `pending`, `approved` or `error`. */
    val status: String = "",
    @SerialName("authorization_url") val authorizationUrl: String? = null,
    val error: String? = null,
)

/** Where a job on the host stands. */
@Serializable
class ActionStatus(val running: Boolean = false, @SerialName("exit_code") val exitCode: Int? = null, val lines: List<String> = emptyList())

/**
 * Where a job on the host stands, by the name its start answered with, or null when the server
 * no longer knows the name (it was restarted): finished, outcome unknown. One route serves every
 * job, so it takes no profile.
 */
suspend fun DashboardApi.actionStatus(name: String): ActionStatus? {
    val reply = get("/api/actions/${pathSegment(name)}/status", "lines" to "40")
    if (reply.status == 404) return null
    if (reply.status !in 200..299) throw reply.failure()
    return reply.decode<ActionStatus>() ?: throw HermesException.NotHermes()
}

@Serializable
data class Plugin(
    val name: String,
    val version: String = "",
    val description: String = "",
    val source: String = "",
    /** `enabled`, `disabled` or `inactive`. */
    @SerialName("runtime_status") val runtimeStatus: String? = null,
    @SerialName("user_hidden") val hidden: Boolean = false,
    /** Its folder on the host. */
    val path: String = "",
)

/** What switching a plugin did. [restartRequired]: a running gateway goes on as before until it is restarted. */
@Serializable
class PluginSwitched(val unchanged: Boolean = false, @SerialName("restart_required") val restartRequired: Boolean = false)

@Serializable
private class Plugins(val plugins: List<Plugin> = emptyList())

/** A skill in the hub. */
@Serializable
data class HubSkill(
    val name: String = "",
    val description: String = "",
    val source: String = "",
    val identifier: String = "",
    /** `builtin`, `trusted` or `community`. */
    @SerialName("trust_level") val trustLevel: String = "",
    val category: String = "",
    @SerialName("skill_md") val skillMd: String = "",
)

@Serializable
class HubInstalled(val name: String = "")

@Serializable
class HubFront(val featured: List<HubSkill> = emptyList(), val installed: Map<String, HubInstalled> = emptyMap())

@Serializable
private class HubOfficial(val skills: List<HubSkill> = emptyList())

@Serializable
class HubSearch(val results: List<HubSkill> = emptyList(), @SerialName("timed_out") private val timedOutSources: JsonElement? = null) {
    /** Some sources did not answer in time: the results are not all there is. */
    val timedOut: Boolean get() = timedOutSources != null && timedOutSources !is JsonNull && timedOutSources.toString() !in setOf("false", "[]")
}

@Serializable
class Finding(val severity: String = "", val category: String = "", val file: String = "", val line: Int? = null, val description: String = "")

/** What the host's security scan says about a hub skill. */
@Serializable
class HubScan(
    val verdict: String = "",
    val summary: String = "",
    /** `allow`, `ask` or `block`. The server holds an install to it again; this copy only decides what the app offers. */
    val policy: String = "",
    @SerialName("policy_reason") val policyReason: String = "",
    val findings: List<Finding> = emptyList(),
) {
    /** Only what the scan allows outright is installed from a phone: anything else needs the host's command line. */
    val installable: Boolean get() = policy == "allow"
}

/** A skill installed from the hub that its source has a newer version of. */
@Serializable
data class SkillUpdate(val name: String = "", val identifier: String = "", val source: String = "")

@Serializable
private class SkillUpdates(val updates: List<SkillUpdate> = emptyList())

/** A plugin that could be installed on the host. The app only lists them: installing fetches third-party code into the server. */
@Serializable
data class CatalogPlugin(
    val name: String,
    val description: String = "",
    val maintainer: String = "",
    /** `official`, `verified` or `community`. */
    val tier: String = "",
    val category: String = "",
    val version: String = "",
    val installed: Boolean = false,
)

@Serializable
private class PluginCatalog(val entries: List<CatalogPlugin> = emptyList())

/**
 * The plugins of [catalog] that [query] names, in its name, maintainer, category or
 * description; all of them for a blank query. At most [limit]: the catalog has thousands.
 */
fun searchPlugins(catalog: List<CatalogPlugin>, query: String, limit: Int = 60): List<CatalogPlugin> {
    val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    return catalog.asSequence()
        .filter { plugin -> words.all { word -> word in plugin.name.lowercase() || word in plugin.description.lowercase() || word in plugin.maintainer.lowercase() || word in plugin.category.lowercase() } }
        // What is installed first, then a name that starts with what was typed.
        .sortedWith(compareByDescending<CatalogPlugin> { it.installed }.thenByDescending { words.isNotEmpty() && it.name.lowercase().startsWith(words.first()) })
        .take(limit)
        .toList()
}

/**
 * What a profile can do: skills, toolsets, MCP servers, plugins. Protocol reference:
 * docs/features/capabilities-and-providers.md.
 *
 * @param profile the one profile every call is for. Fixed, so that a request can never reach
 *   another profile because the user switched while it was on its way. Null only for a
 *   dashboard that has no named profiles.
 */
class CapabilitiesApi(private val api: DashboardApi, val profile: String?) {
    private val whose get() = "profile" to profile

    private fun body(build: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit): JsonObject = buildJsonObject {
        build()
        // The body wins over the query on the server, so both say the same.
        if (profile != null) put("profile", profile)
    }

    private fun Reply.ok(): Reply = if (status in 200..299) this else throw failure()

    private inline fun <reified T> Reply.read(): T = ok().decode<T>() ?: throw HermesException.NotHermes()

    private suspend inline fun <reified T> Reply.readOnDefault(): T = ok().decodeOnDefault<T>() ?: throw HermesException.NotHermes()

    suspend fun skills(): List<Skill> = api.get("/api/skills", whose).readOnDefault()

    /** The skill's SKILL.md. */
    suspend fun skillContent(name: String): String = api.get("/api/skills/content", "name" to name, whose).readOnDefault<SkillContent>().content

    /** Applies to chats started afterwards. Only a name from [skills]: the server stores any name it is given. */
    suspend fun setSkillEnabled(name: String, enabled: Boolean) {
        api.put("/api/skills/toggle", body { put("name", name); put("enabled", enabled) }, whose).ok()
    }

    suspend fun toolsets(): List<Toolset> = api.get("/api/tools/toolsets", whose).read()

    suspend fun setToolsetEnabled(name: String, enabled: Boolean): ToolsetSwitched =
        api.put("/api/tools/toolsets/${pathSegment(name)}", body { put("enabled", enabled) }, whose).read()

    /** The services a toolset can be served by, and which keys each still needs. Empty for a toolset with nothing to set up. */
    suspend fun toolsetConfig(name: String): ToolsetConfig = api.get("/api/tools/toolsets/${pathSegment(name)}/config", whose).read()

    /** Makes [provider] the service this toolset uses. It decides where the tool's requests go, and who is billed for them. */
    suspend fun chooseToolsetProvider(name: String, provider: String) {
        api.put("/api/tools/toolsets/${pathSegment(name)}/provider", body { put("provider", provider) }, whose).ok()
    }

    /** Saves the keys a toolset's provider needs into the profile's `.env`. Only variables the toolset declares are taken. */
    suspend fun saveToolsetEnv(name: String, env: Map<String, String>) {
        api.put("/api/tools/toolsets/${pathSegment(name)}/env", body { putJsonObject("env") { env.forEach { (key, value) -> put(key, value) } } }, whose).secret()
    }

    /** Starts the install a provider needs on the host, to be followed as a job. */
    suspend fun runToolsetSetup(name: String, key: String): Started =
        api.post("/api/tools/toolsets/${pathSegment(name)}/post-setup", body { put("key", key) }, whose).read()

    suspend fun mcpServers(): List<McpServer> = api.get("/api/mcp/servers", whose).read<McpServers>().servers

    /** Connects to the server for real and says what it offers. Can take two minutes. */
    suspend fun testMcpServer(name: String): McpTest =
        api.postSlow("/api/mcp/servers/${pathSegment(name)}/test", body {}, whose, "refresh" to "true").read()

    suspend fun setMcpServerEnabled(name: String, enabled: Boolean) {
        api.put("/api/mcp/servers/${pathSegment(name)}/enabled", body { put("enabled", enabled) }, whose).ok()
    }

    /** This dashboard already answered that it cannot save a server's tool filter. */
    val mcpToolsRouteMissing: Boolean get() = MCP_TOOLS in api.absentRoutes

    /**
     * Whether this Hermes can save which of a server's tools the agent gets (`PUT
     * /api/mcp/servers/{name}/tools`, Hermes 1.0.0). Asked with a list the route turns down
     * before it looks at the server or the config: an empty name, answered 400. A Hermes without
     * the route answers 405, and that is remembered for this sign-in. Any other answer says
     * neither, and is taken as no for now.
     *
     * @throws HermesException
     */
    suspend fun mcpToolsOffered(name: String): Boolean {
        if (mcpToolsRouteMissing) return false
        val reply = api.put(toolsRoute(name), body { putJsonArray("include") { add(JsonPrimitive("")) } }, whose)
        return when {
            reply.status == 400 && reply.detail() != null -> true
            reply.isAbsentRoute() -> {
                api.absentRoutes += MCP_TOOLS
                false
            }
            else -> false
        }
    }

    /**
     * Saves which of the server's tools the agent gets: [filter]'s include list when it has
     * one, else its exclude list, which the server drops when it is empty. Works for a plugin's
     * server too; Hermes keeps that choice apart from the plugin's own settings.
     *
     * @return the filter as the server stored it, or null for none
     * @throws McpToolsManaged when the install or an administrator fixes the setting
     * @throws HermesException `Server(404)` for a server that is gone, `Server(400)` for a list the server refuses
     */
    suspend fun setMcpTools(name: String, filter: McpToolFilter): McpToolFilter? {
        val reply = api.put(
            toolsRoute(name),
            body {
                putJsonArray(if (filter.include != null) "include" else "exclude") {
                    for (tool in filter.include ?: filter.exclude) add(JsonPrimitive(tool))
                }
            },
            whose,
        )
        when {
            reply.status == 403 && reply.detail() != null -> throw McpToolsManaged(reply.detail().orEmpty())
            reply.isAbsentRoute() -> {
                api.absentRoutes += MCP_TOOLS
                throw reply.failure()
            }
        }
        return McpToolFilter.of(reply.ok().decode<JsonObject>()?.get("tools"))
    }

    private fun toolsRoute(name: String) = "/api/mcp/servers/${pathSegment(name)}/tools"

    /**
     * Adds a server reached at [url], or one the host starts with [command] and [args]: exactly
     * one of the two. A [bearerToken] goes into the profile's `.env`, not into its config.
     *
     * @throws HermesException `Server(400)` with the reason, `Server(409)` when the name is taken
     */
    suspend fun addMcpServer(name: String, url: String?, command: String?, args: List<String>, auth: String, bearerToken: String?) {
        api.post(
            "/api/mcp/servers",
            body {
                put("name", name)
                if (url != null) put("url", url)
                if (command != null) {
                    put("command", command)
                    putJsonArray("args") { args.forEach { add(kotlinx.serialization.json.JsonPrimitive(it)) } }
                }
                put("auth", auth)
                if (bearerToken != null) put("bearer_token", bearerToken)
            },
            whose,
        ).secret()
    }

    suspend fun removeMcpServer(name: String) {
        api.delete("/api/mcp/servers/${pathSegment(name)}", whose).ok()
    }

    suspend fun mcpCatalog(): List<McpCatalogEntry> = api.get("/api/mcp/catalog", whose).readOnDefault<McpCatalog>().entries

    /** Installs a catalog entry. The values of [env] are secrets the entry asks for; the server puts them in `.env`. */
    suspend fun installFromCatalog(name: String, env: Map<String, String>): Started =
        api.post(
            "/api/mcp/catalog/install",
            body {
                put("name", name)
                putJsonObject("env") { env.forEach { (key, value) -> put(key, value) } }
                put("enable", true)
            },
            whose,
        ).secret().decode<Started>() ?: throw HermesException.NotHermes()

    /**
     * Starts a sign-in to an MCP server. The answer has the page to open in a browser.
     *
     * @throws HermesException `Server(409)` when one is already under way for this server
     */
    suspend fun startMcpSignIn(name: String): McpFlow = api.postSlow("/api/mcp/servers/${pathSegment(name)}/auth", body {}, whose).read()

    /**
     * Hermes 1.0.0 finds a flow only under the profile it was started for, so this sends the
     * same profile as [startMcpSignIn]. Without it the server looks under its own profile.
     *
     * @throws HermesException `Server(404)` when the sign-in has run out (15 minutes)
     */
    suspend fun mcpSignIn(flowId: String): McpFlow = api.get("/api/mcp/oauth/flows/${pathSegment(flowId)}", whose).read()

    /**
     * Gives a sign-in up. Without this the next one for the same server is refused until the first
     * runs out. Sends the profile for the same reason as [mcpSignIn]: under another one, Hermes
     * 1.0.0 answers `expired` and leaves the flow running.
     */
    suspend fun cancelMcpSignIn(flowId: String) {
        api.delete("/api/mcp/oauth/flows/${pathSegment(flowId)}", whose)
    }

    /**
     * Those installed from a repository first, then the other installed ones, which include the few
     * that Hermes installs by itself, and last the fifty or so that it comes with.
     */
    suspend fun plugins(): List<Plugin> =
        api.get("/api/dashboard/plugins/hub", whose).readOnDefault<Plugins>().plugins.filterNot { it.hidden }.sortedBy {
            when (it.source) {
                "git" -> 0
                "bundled" -> 2
                else -> 1
            }
        }

    /**
     * Switches a plugin of the profile **the dashboard itself runs as**: this call takes no
     * profile. Enabling loads the plugin's code into the running server at once.
     */
    suspend fun setPluginEnabled(name: String, enabled: Boolean): PluginSwitched {
        // A name may contain slashes; each part is a path segment of its own.
        val path = name.split('/').joinToString("/") { pathSegment(it) }
        return api.post("/api/dashboard/agent-plugins/$path/${if (enabled) "enable" else "disable"}", buildJsonObject {}).ok().decode<PluginSwitched>() ?: PluginSwitched()
    }

    /**
     * Where a job on the host stands, or null when the server no longer knows the name (it was
     * restarted): finished, outcome unknown, and the list has to be read again to learn it.
     */
    suspend fun actionStatus(name: String): ActionStatus? = api.actionStatus(name)

    // ---- the skills hub

    suspend fun hubFront(): HubFront = api.get("/api/skills/hub/sources", whose).readOnDefault()

    suspend fun hubOfficial(): List<HubSkill> = api.get("/api/skills/hub/official", whose).readOnDefault<HubOfficial>().skills

    /** @throws HermesException `Server(502)` when the host cannot reach the hub */
    suspend fun hubSearch(query: String): HubSearch = api.getSlow("/api/skills/hub/search", "q" to query, "source" to "all", "limit" to "20", whose).readOnDefault()

    suspend fun hubPreview(identifier: String): HubSkill = api.getSlow("/api/skills/hub/preview", "identifier" to identifier, whose).readOnDefault()

    suspend fun hubScan(identifier: String): HubScan = api.getSlow("/api/skills/hub/scan", "identifier" to identifier, whose).read()

    /** Starts the install on the host, which scans the skill again and refuses what it does not allow. */
    suspend fun hubInstall(identifier: String): Started = api.post("/api/skills/hub/install", body { put("identifier", identifier) }, whose).read()

    suspend fun hubUninstall(name: String): Started = api.post("/api/skills/hub/uninstall", body { put("name", name) }, whose).read()

    /** The installed hub skills whose source has something newer. Asks every source: can take two minutes. */
    suspend fun hubUpdates(): List<SkillUpdate> = api.getSlow("/api/skills/hub/updates", whose).read<SkillUpdates>().updates

    /** Updates every hub skill that has an update, as one job on the host. */
    suspend fun hubUpdateAll(): Started = api.post("/api/skills/hub/update", body {}, whose).read()

    /**
     * Every plugin the host could install. Not per profile, and large (about 10 MB): read only
     * when asked for, and decoded off the main thread.
     */
    suspend fun pluginCatalog(): List<CatalogPlugin> {
        val reply = api.getLarge("/api/dashboard/plugins/catalog").ok()
        return withContext(Dispatchers.Default) { reply.decode<PluginCatalog>() }?.entries ?: throw HermesException.NotHermes()
    }

    /** A request that carried a secret: a refusal's own words may repeat it, so they are not passed on. */
    private fun Reply.secret(): Reply = if (status == 422) throw SecretRefused() else ok()

    private companion object {
        const val MCP_TOOLS = "/api/mcp/servers/{name}/tools"
    }
}

/** Hermes refused to change an MCP server's tools: a managed install, or a setting an administrator fixed. */
class McpToolsManaged(detail: String) : Exception(detail)

/** The server refused a request that carried a key or a token. Its own message is not shown: it can repeat what was sent. */
class SecretRefused : Exception("The server refused the value")
