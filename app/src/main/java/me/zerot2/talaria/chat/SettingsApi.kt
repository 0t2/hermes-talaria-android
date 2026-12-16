package me.zerot2.talaria.chat

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.zerot2.talaria.net.pathSegment
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.decodeOnDefault
import me.zerot2.talaria.net.failure
import me.zerot2.talaria.net.isAbsentRoute

/** A Hermes profile: its own configuration, model, memory and chats. */
@Serializable
data class Profile(
    val name: String,
    @SerialName("display_name") val displayName: String = "",
    val model: String = "",
    val provider: String = "",
) {
    val label: String get() = displayName.ifBlank { name }
}

@Serializable
private class ProfileList(val profiles: List<Profile> = emptyList())

/** One provider and the models that can be picked from it. */
@Serializable
data class ModelProvider(
    /** The id to send when picking one of its models. */
    val slug: String,
    val name: String = "",
    val models: List<String> = emptyList(),
    val capabilities: Map<String, ModelCapability> = emptyMap(),
    /** Set while the provider's credentials are rate-limited. Read with [quotaLine]. */
    val limit: JsonObject? = null,
    /** Provider-reported usage windows. */
    val usage: JsonObject? = null,
)

@Serializable
data class ModelCapability(
    /** The model can think before answering, so a thinking level applies to it. */
    val reasoning: Boolean? = null,
    @SerialName("can_disable_reasoning") val canDisableReasoning: Boolean? = null,
    /** The route offers the fast (priority) tier, so a reply speed applies to it. */
    val fast: Boolean? = null,
    /** The route also offers the ultrafast tier. */
    val ultrafast: Boolean? = null,
    /** The model's declared thinking levels. An absent or empty list uses the full ladder. */
    @SerialName("reasoning_efforts") val reasoningEfforts: List<String>? = null,
)

/** A tier left over from another model cannot make a route support it. */
internal fun ModelCapability?.visibleSpeed(speed: String?): String? = when {
    this?.fast != true || speed == null -> null
    speed == "ultrafast" && ultrafast != true -> "normal"
    else -> speed
}

/** Reply speeds the server understands, as `agent.service_tier` words. `normal` is the provider's own speed. */
val REPLY_SPEEDS = listOf("normal", "fast", "ultrafast", "auto", "cold")

/**
 * The user-facing word for a stored or announced tier: `priority` is `fast`, and blank or any
 * spelling of "off" is `normal`. An unknown word passes through.
 */
fun replySpeedWord(raw: String?): String = when (val value = raw.orEmpty().trim().lowercase()) {
    "", "normal", "default", "standard", "off", "none" -> "normal"
    "fast", "priority", "on" -> "fast"
    "ultra", "ultrafast" -> "ultrafast"
    else -> value
}

/** `GET /api/model/options`: what can be picked, and the profile's current default. */
@Serializable
data class ModelOptions(
    val providers: List<ModelProvider> = emptyList(),
    val model: String = "",
    val provider: String = "",
) {
    fun capabilityFor(id: String, model: String): ModelCapability? {
        val slug = pickerProvider(id, model)
        return providers.firstOrNull { it.slug == slug }?.capabilities?.get(model)
    }

    /** The legacy model catalog can list a custom provider without the stored `custom:` prefix. */
    fun pickerProvider(id: String, model: String): String {
        if (!id.startsWith("custom:") || providers.any { it.slug == id }) return id
        val alias = id.removePrefix("custom:")
        return providers.firstOrNull { it.slug == alias && model in it.models }?.slug ?: id
    }
}

/** What new chats inherit besides the model: a thinking level (blank for the model's own) and one of [REPLY_SPEEDS]. */
data class AgentDefaults(val reasoning: String, val speed: String)

/** `POST /api/model/set`. */
@Serializable
class ModelSetResult(
    val ok: Boolean = false,
    /** Nothing was saved: the pick needs the user's consent, explained by [confirmMessage]. */
    @SerialName("confirm_required") val confirmRequired: Boolean = false,
    @SerialName("confirm_message") val confirmMessage: String = "",
    /** Helper models still pinned to another provider after the main model changed. */
    @SerialName("stale_aux") val staleAux: List<JsonElement> = emptyList(),
    val provider: String = "",
    val model: String = "",
)

/**
 * Something wrong in a profile's `config.yaml` that Hermes reports at start and then works
 * around, often by ignoring a section (`GET /api/config/issues`, Hermes 1.0.0).
 */
@Serializable
data class ConfigIssue(
    /** `error` or `warning`. */
    val severity: String = "",
    val message: String = "",
    /** What to change, in Hermes's words; may be empty. */
    val hint: String = "",
) {
    val isError: Boolean get() = severity == "error"
}

@Serializable
private class ConfigIssues(val issues: List<ConfigIssue> = emptyList())

/**
 * Profiles and models over REST. Protocol reference: docs/api/04-profiles-models-capabilities.md.
 *
 * @param profile the profile requests are made for, or null for the dashboard's own
 */
class SettingsApi(private val api: DashboardApi, private val profile: () -> String?) {

    /** @throws HermesException */
    suspend fun profiles(): List<Profile> {
        val reply = api.get("/api/profiles")
        if (reply.status != 200) throw reply.failure()
        return reply.decode<ProfileList>()?.profiles ?: throw HermesException.NotHermes()
    }

    /**
     * The name of the profile the dashboard itself runs as: what requests without a profile reach.
     *
     * @throws HermesException
     */
    suspend fun ownProfile(): String {
        val reply = api.get("/api/profiles/active")
        if (reply.status != 200) throw reply.failure()
        return reply.string("current").orEmpty()
    }

    /**
     * The models of the providers the user has set up.
     *
     * @param refresh ask the providers again instead of using the server's cached lists
     * @throws HermesException
     */
    suspend fun modelOptions(refresh: Boolean = false): ModelOptions {
        val reply = api.get(
            "/api/model/options",
            "profile" to profile(),
            "explicit_only" to "true",
            "refresh" to if (refresh) "true" else null,
        )
        if (reply.status != 200) throw reply.failure()
        val options = reply.decodeOnDefault<ModelOptions>() ?: throw HermesException.NotHermes()
        return options.copy(provider = options.pickerProvider(options.provider, options.model))
    }

    /**
     * Saves the profile's default model. It applies to chats started afterwards, not to open ones.
     *
     * @param confirmed the user accepted the warning of an earlier [ModelSetResult.confirmRequired]
     * @throws HermesException
     */
    suspend fun setDefaultModel(provider: String, model: String, confirmed: Boolean = false): ModelSetResult {
        val name = profile()
        val reply = api.post(
            "/api/model/set",
            buildJsonObject {
                put("scope", "main")
                put("provider", provider)
                put("model", model)
                if (name != null) put("profile", name)
                if (confirmed) put("confirm_expensive_model", true)
            },
            "profile" to name,
        )
        if (reply.status != 200) throw reply.failure()
        return reply.decode<ModelSetResult>() ?: throw HermesException.NotHermes()
    }

    /** The voice Edge reads out with, empty when the profile sets none. */
    suspend fun edgeVoice(): String {
        val reply = api.get("/api/config", "profile" to profile())
        if (reply.status != 200) throw reply.failure()
        val config = reply.decodeOnDefault<JsonObject>() ?: throw HermesException.NotHermes()
        val edge = (config["tts"] as? JsonObject)?.get("edge") as? JsonObject
        return (edge?.get("voice") as? JsonPrimitive)?.contentOrNull.orEmpty()
    }

    /** The thinking level inherited by new chats. */
    suspend fun defaultReasoning(): String = reasoningOf(agentConfig())

    /** The thinking level and reply speed new chats inherit, read together. */
    suspend fun agentDefaults(): AgentDefaults {
        val agent = agentConfig()
        return AgentDefaults(reasoningOf(agent), speedOf(agent))
    }

    private suspend fun agentConfig(): JsonObject? {
        val reply = api.get("/api/config", "profile" to profile())
        if (reply.status != 200) throw reply.failure()
        val config = reply.decodeOnDefault<JsonObject>() ?: throw HermesException.NotHermes()
        return config["agent"] as? JsonObject
    }

    private fun reasoningOf(agent: JsonObject?): String {
        val effort = (agent?.get("reasoning_effort") as? JsonPrimitive)?.contentOrNull.orEmpty()
        return if (effort == "false" || effort == "disabled") "none" else effort
    }

    private fun speedOf(agent: JsonObject?): String = replySpeedWord((agent?.get("service_tier") as? JsonPrimitive)?.contentOrNull)

    suspend fun setDefaultReasoning(level: String) {
        val reply = api.put("/api/config", buildJsonObject {
            profile()?.let { put("profile", it) }
            putJsonObject("config") { putJsonObject("agent") { put("reasoning_effort", level) } }
        }, "preserve_language" to "true")
        if (reply.status !in 200..299) throw reply.failure()
    }

    /** The reply speed inherited by new chats: one of [REPLY_SPEEDS]. */
    suspend fun defaultSpeed(): String = speedOf(agentConfig())

    /**
     * Saves the reply speed new chats start with. The chat's own `/fast` only changes that chat,
     * so this is the one place the default is kept.
     */
    suspend fun setDefaultSpeed(speed: String) {
        val reply = api.put("/api/config", buildJsonObject {
            profile()?.let { put("profile", it) }
            putJsonObject("config") { putJsonObject("agent") { put("service_tier", speed) } }
        }, "preserve_language" to "true")
        if (reply.status !in 200..299) throw reply.failure()
    }

    // ---- helper models: the side models Hermes uses for titles, compaction, pictures and more

    suspend fun auxiliaryModels(): AuxiliaryModels {
        val reply = api.get("/api/model/auxiliary", "profile" to profile())
        if (reply.status != 200) throw reply.failure()
        return reply.decode<AuxiliaryModels>() ?: throw HermesException.NotHermes()
    }

    /**
     * Pins the helper model for one [task]. `provider` "auto" with an empty `model` puts it back
     * to automatic.
     *
     * @param task one slot's name. Never blank: to the server a blank name means every slot at once.
     * @throws HermesException
     */
    suspend fun setAuxiliaryModel(task: String, provider: String, model: String, confirmed: Boolean = false): ModelSetResult {
        require(task.isNotBlank() && task != RESET_ALL) { "A helper model is set for one named slot" }
        return setAuxiliary(task, provider, model, confirmed)
    }

    /** Puts every helper model back to automatic. */
    suspend fun resetAuxiliaryModels() {
        setAuxiliary(RESET_ALL, "", "", confirmed = false)
    }

    private suspend fun setAuxiliary(task: String, provider: String, model: String, confirmed: Boolean): ModelSetResult {
        val name = profile()
        val reply = api.post(
            "/api/model/set",
            buildJsonObject {
                put("scope", "auxiliary")
                put("task", task)
                // Both are required in every body, a reset included.
                put("provider", provider)
                put("model", model)
                if (provider == AUTOMATIC) put("reasoning_effort", JsonNull)
                if (name != null) put("profile", name)
                if (confirmed) put("confirm_expensive_model", true)
            },
            "profile" to name,
        )
        if (reply.status != 200) throw reply.failure()
        return reply.decode<ModelSetResult>() ?: throw HermesException.NotHermes()
    }

    // ---- about a profile, read-only

    /** The model in use and what it can do. Can take five seconds; unknown values come as zero. */
    suspend fun modelInfo(): ModelInfo {
        val reply = api.get("/api/model/info", "profile" to profile())
        if (reply.status != 200) throw reply.failure()
        return reply.decode<ModelInfo>() ?: throw HermesException.NotHermes()
    }

    /** The profile's SOUL.md: who the agent is told to be. */
    suspend fun soul(name: String): Soul {
        val reply = api.get("/api/profiles/${pathSegment(name)}/soul")
        if (reply.status != 200) throw reply.failure()
        return reply.decodeOnDefault<Soul>() ?: throw HermesException.NotHermes()
    }

    /**
     * What Hermes found wrong in the profile's config, errors first. Empty when nothing is
     * wrong, when this Hermes does not check (older than 1.0.0: remembered for the sign-in), or
     * when it cannot read its config just now (503).
     *
     * @throws HermesException
     */
    suspend fun configIssues(): List<ConfigIssue> {
        if (CONFIG_ISSUES in api.absentRoutes) return emptyList()
        val reply = api.get(CONFIG_ISSUES, "profile" to profile())
        return when {
            reply.status == 200 -> reply.decode<ConfigIssues>()?.issues.orEmpty()
                .filter { it.message.isNotBlank() }
                .sortedBy { if (it.isError) 0 else 1 }
            reply.isAbsentRoute() -> {
                api.absentRoutes += CONFIG_ISSUES
                emptyList()
            }
            reply.status == 503 -> emptyList()
            else -> throw reply.failure()
        }
    }

    suspend fun memoryStatus(): MemoryStatus {
        val reply = api.get("/api/memory", "profile" to profile())
        if (reply.status != 200) throw reply.failure()
        return reply.decode<MemoryStatus>() ?: throw HermesException.NotHermes()
    }

    companion object {
        /** The provider value of a helper model that is not pinned. */
        const val AUTOMATIC = "auto"
        private const val RESET_ALL = "__reset__"
        private const val CONFIG_ISSUES = "/api/config/issues"
    }
}

/** One helper-model slot. */
@Serializable
data class AuxiliaryTask(
    val task: String,
    val provider: String = SettingsApi.AUTOMATIC,
    val model: String = "",
    /** A plugin's own slot names itself; the built-in ones are named by the app. */
    val label: String? = null,
    val hint: String? = null,
) {
    val automatic: Boolean get() = provider.isBlank() || provider == SettingsApi.AUTOMATIC
}

@Serializable
class MainModel(val provider: String = "", val model: String = "")

@Serializable
class AuxiliaryModels(val tasks: List<AuxiliaryTask> = emptyList(), val main: MainModel = MainModel())

@Serializable
class ModelAbilities(
    @SerialName("supports_tools") val tools: Boolean? = null,
    @SerialName("supports_vision") val vision: Boolean? = null,
    @SerialName("supports_reasoning") val reasoning: Boolean? = null,
    @SerialName("max_output_tokens") val maxOutput: Long = 0,
)

@Serializable
class ModelInfo(
    val model: String = "",
    val provider: String = "",
    @SerialName("effective_context_length") val contextLength: Long = 0,
    val capabilities: ModelAbilities = ModelAbilities(),
)

@Serializable
class Soul(val content: String = "", val exists: Boolean = false)

@Serializable
class MemoryBackend(val name: String = "", val description: String = "", val status: String = "")

@Serializable
class MemoryFiles(val memory: Long = 0, val user: Long = 0)

@Serializable
class MemoryStatus(
    /** The backend in use; empty for the built-in files. */
    val active: String = "",
    val providers: List<MemoryBackend> = emptyList(),
    @SerialName("builtin_files") val files: MemoryFiles = MemoryFiles(),
)

/** How much of a provider's allowance is used, or that it is held back just now, as the server reports it. Null when it reports nothing. */
data class Quota(val limited: Boolean, val windows: List<Pair<String, Int>>)

/**
 * Reads the quota a model provider's row carries. All of it is optional and comes from a cache
 * the read itself refreshes, so a second read may show what the first did not.
 */
fun quotaOf(provider: ModelProvider): Quota? {
    if (provider.slug.equals("nous", ignoreCase = true)) return null
    fun windows(from: JsonObject?): List<Pair<String, Int>> = (from?.get("windows") as? JsonArray).orEmpty().mapNotNull { row ->
        val fields = row as? JsonObject ?: return@mapNotNull null
        val used = (fields["used_percent"] as? JsonPrimitive)?.content?.toDoubleOrNull() ?: return@mapNotNull null
        ((fields["label"] as? JsonPrimitive)?.content.orEmpty()) to used.toInt().coerceIn(0, 100)
    }
    val accounts = (provider.usage?.get("accounts") as? JsonArray).orEmpty().flatMap { windows(it as? JsonObject) }
    val all = windows(provider.usage) + accounts
    return if (provider.limit == null && all.isEmpty()) null else Quota(provider.limit != null, all)
}
