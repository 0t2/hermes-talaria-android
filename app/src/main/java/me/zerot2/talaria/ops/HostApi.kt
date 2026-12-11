package me.zerot2.talaria.ops

import java.time.LocalDate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.capabilities.ActionStatus
import me.zerot2.talaria.capabilities.actionStatus
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.Reply
import me.zerot2.talaria.net.decodeOnDefault
import me.zerot2.talaria.net.failure

/** Free and used room of the disk Hermes keeps its home on, or of the host's memory. Null where the server could not read it. */
@Serializable
class DiskState(
    /** `ok`, `elevated`, `critical` or `unknown`. */
    val pressure: String = "unknown",
    @SerialName("total_mb") val totalMb: Double? = null,
    @SerialName("free_mb") val freeMb: Double? = null,
    @SerialName("used_percent") val usedPercent: Double? = null,
)

@Serializable
class MemoryState(
    /** `ok`, `elevated`, `critical` or `unknown`. */
    val pressure: String = "unknown",
    @SerialName("gateway_rss_mb") val gatewayMb: Double? = null,
    @SerialName("system_total_mb") val totalMb: Double? = null,
    @SerialName("system_available_mb") val availableMb: Double? = null,
    /**
     * Which life of the gateway this is: the moment it started (the lifecycle sentinel's
     * `started_at`), written by each new gateway process just after it claims its PID file and
     * dropped when it exits cleanly. Null while no gateway has claimed it. Same in 0.23.6 and 1.0.0.
     */
    @SerialName("boot_id") val bootId: String? = null,
)

/** One messaging platform of the gateway, as `/api/status` reports it. */
data class PlatformState(val name: String, val state: String, val error: String?, val needsAttention: Boolean) {
    /** Connected, or told apart as deliberately off: neither needs the user. */
    val healthy get() = !needsAttention && error == null && state.lowercase() in HEALTHY_PLATFORM_STATES + "disabled"
}

/** The states Hermes counts as a working platform (`_HEALTHY_PLATFORM_STATES` in `web_routers/status.py`). */
private val HEALTHY_PLATFORM_STATES = setOf("connected", "running", "ok")

/**
 * The machine Hermes runs on, as `GET /api/status` describes it. The same fields come from Hermes
 * 0.23.6 and 1.0.0; anything a server leaves out takes its default.
 */
@Serializable
class HostStatus(
    val version: String = "",
    @SerialName("release_date") val releaseDate: String = "",
    /** `ok` when every part of [components] is, else `degraded`. */
    val overall: String = "",
    @SerialName("gateway_running") val gatewayRunning: Boolean = false,
    @SerialName("gateway_state") val gatewayState: String = "",
    @SerialName("gateway_mode") val gatewayMode: String = "",
    @SerialName("gateway_exit_reason") val exitReason: String = "",
    /** Replies being written now. */
    @SerialName("active_agents") val activeAgents: Int = 0,
    @SerialName("active_sessions") val activeSessions: Int = 0,
    val disk: DiskState? = null,
    val memory: MemoryState? = null,
    @SerialName("gateway_platforms") private val platformRows: Map<String, JsonElement> = emptyMap(),
    private val components: Map<String, JsonElement> = emptyMap(),
) {
    /** The gateway's messaging platforms, by name. */
    val platforms: List<PlatformState>
        get() = platformRows.mapNotNull { (name, row) -> (row as? JsonObject)?.let { name to it } }.map { (name, row) ->
            PlatformState(
                name = name,
                state = row.text("state") ?: row.text("status") ?: "",
                error = row.text("error_message")?.ifBlank { null },
                needsAttention = (row["needs_attention"] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull == true,
            )
        }.sortedBy { it.name }

    /** The parts Hermes checks (`gateway`, `dashboard`, `storage`, `platforms`) that are not `ok`. */
    val degradedParts: List<String>
        get() = components.filter { (_, part) -> (part as? JsonObject)?.text("status").let { it != null && it != "ok" } }.keys.sorted()

    private fun JsonObject.text(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
}

/** One day of usage. [day] is `YYYY-MM-DD` in the host's time zone. */
@Serializable
data class UsageDay(
    val day: String,
    @SerialName("input_tokens") val input: Long = 0,
    @SerialName("output_tokens") val output: Long = 0,
    @SerialName("cache_read_tokens") val cacheRead: Long = 0,
    @SerialName("estimated_cost") val estimatedCost: Double = 0.0,
    @SerialName("actual_cost") val actualCost: Double = 0.0,
    val sessions: Int = 0,
    @SerialName("api_calls") val apiCalls: Int = 0,
) {
    val tokens get() = input + output
}

/** One model's share of the period. [model] is empty for chats whose model was not recorded. */
@Serializable
class ModelUsage(
    val model: String = "",
    @SerialName("input_tokens") val input: Long = 0,
    @SerialName("output_tokens") val output: Long = 0,
    @SerialName("estimated_cost") val estimatedCost: Double = 0.0,
    val sessions: Int = 0,
    @SerialName("api_calls") val apiCalls: Int = 0,
)

@Serializable
class UsageTotals(
    @SerialName("total_input") val input: Long = 0,
    @SerialName("total_output") val output: Long = 0,
    @SerialName("total_cache_read") val cacheRead: Long = 0,
    @SerialName("total_estimated_cost") val estimatedCost: Double = 0.0,
    @SerialName("total_actual_cost") val actualCost: Double = 0.0,
    @SerialName("total_sessions") val sessions: Int = 0,
    @SerialName("total_api_calls") val apiCalls: Int = 0,
) {
    /** What the provider billed where it said, else Hermes's estimate; [estimated] tells which. */
    val cost get() = if (actualCost > 0) actualCost else estimatedCost
    val estimated get() = actualCost <= 0
}

/** One profile's chats over the last [periodDays] days, as `GET /api/analytics/usage` sums them. */
@Serializable
class Usage(
    val daily: List<UsageDay> = emptyList(),
    @SerialName("by_model") val byModel: List<ModelUsage> = emptyList(),
    val totals: UsageTotals = UsageTotals(),
    @SerialName("period_days") val periodDays: Int = 0,
)

/** The periods the usage screen offers, as the web client and Hermes's own dashboard do. */
val USAGE_PERIODS = listOf(7, 30, 90)

/**
 * The dates from [today] minus [days] to [today], oldest first: [days] + 1 dates, with an empty
 * day wherever [rows] have none, so that the bars stand for days.
 *
 * Hermes counts the chats started in the last [days] × 24 hours and groups them by the host's
 * local date, so its answer can hold [days] + 1 dates: the first is the date the period starts
 * in, counted only from that hour on. It gets a bar like the others, as on Hermes's own
 * dashboard. Rows that still fall outside those dates (a host in another time zone) are kept as
 * they came, and nothing is filled. No rows stay no rows.
 */
fun fillDays(rows: List<UsageDay>, days: Int, today: LocalDate): List<UsageDay> {
    if (rows.isEmpty()) return rows
    val byDay = rows.associateBy { it.day }
    val filled = (days downTo 0).map { back ->
        val key = today.minusDays(back.toLong()).toString()
        byDay[key] ?: UsageDay(key)
    }
    val keys = filled.mapTo(HashSet()) { it.day }
    return if (rows.all { it.day in keys }) filled else rows
}

/**
 * The host Hermes runs on: its status, its gateway, and how much each profile's chats used.
 * Protocol reference: docs/api/05-tasks-ops.md.
 *
 * The status and the restart are about the machine and the gateway the dashboard runs, as on the
 * web client, so they name no profile. The usage is read from one profile's chats, named by the caller.
 */
class HostApi(private val api: DashboardApi) {
    private suspend inline fun <reified T> Reply.read(): T {
        if (status !in 200..299) throw failure()
        return decodeOnDefault<T>() ?: throw HermesException.NotHermes()
    }

    suspend fun status(): HostStatus = api.get("/api/status").read()

    /**
     * The usage of [profile]'s chats (null: the profile the dashboard runs as) over the last [days]
     * days. The server takes 1 to 365.
     */
    suspend fun usage(days: Int, profile: String?): Usage =
        api.getSlow("/api/analytics/usage", "days" to days.toString(), "profile" to profile).read()

    /**
     * Has the host restart the gateway (`hermes gateway restart --interrupt`), which cuts off the
     * replies the gateway is writing. Answers at once, before the restart is done.
     *
     * @return the name of the job to follow with [actionStatus]
     */
    suspend fun restartGateway(): String =
        api.post("/api/gateway/restart", JsonObject(emptyMap())).read<Started>().name.ifBlank { RESTART_JOB }

    suspend fun actionStatus(name: String): ActionStatus? = api.actionStatus(name)

    @Serializable
    private class Started(val name: String = "")

    private companion object {
        /** What Hermes calls the job when it does not say. */
        const val RESTART_JOB = "gateway-restart"
    }
}
