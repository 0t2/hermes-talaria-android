package me.zerot2.talaria.ui.host

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.ops.HostApi
import me.zerot2.talaria.ops.HostStatus
import me.zerot2.talaria.ops.USAGE_PERIODS
import me.zerot2.talaria.ops.Usage
import me.zerot2.talaria.ui.components.LoadingViewModel

/** A restart of the gateway, as the status screen follows it. */
data class GatewayRestart(
    val stage: Stage,
    /** The last lines of the restart's log on the host. */
    val lines: List<String> = emptyList(),
    val exitCode: Int? = null,
    /** Why the restart could not be asked for. */
    val error: Throwable? = null,
) {
    enum class Stage {
        /** Asked for; the host has not answered yet. */
        Asking,

        /** The host is restarting the gateway. */
        Restarting,

        /** The restart job is over; a new gateway has not been seen running since. */
        Waiting,

        /** A new gateway runs, and the app's connections were told to reconnect. */
        Back,

        /**
         * No new gateway seen within [HostStatusViewModel]'s wait, counted from the request,
         * whether the host answered meanwhile or not. The status is still read while the screen is
         * shown, and a new gateway turns this into [Back].
         */
        Late,

        /** The restart could not be asked for, or ended with an error. */
        Failed,
    }

    val busy get() = stage == Stage.Asking || stage == Stage.Restarting || stage == Stage.Waiting
}

/**
 * The host's status, read again every [refreshMillis] while the screen is shown, and the restart
 * of its gateway.
 *
 * @param onGatewayBack tells the dashboard's waiting connections to reconnect now
 * @param outliving the app's scope: a restart is followed to its end, and waiting connections are
 *   told, even when the screen goes away in the meantime
 */
class HostStatusViewModel(
    private val api: HostApi,
    private val onGatewayBack: () -> Unit,
    private val outliving: CoroutineScope,
    private val refreshMillis: Long = 10_000,
    private val pollMillis: Long = 2_000,
    /** How long, from the request, a restart may take before it is said to be late. */
    private val backWithinMillis: Long = 120_000,
) : LoadingViewModel() {
    var status by mutableStateOf<HostStatus?>(null)
        private set
    var restart by mutableStateOf<GatewayRestart?>(null)
        private set

    private var watching: Job? = null

    /** The life of the gateway that ran before the restart (`memory.boot_id`), when there was one. */
    private var lifeBefore: String? = null

    /** Whether a read since the restart was asked for found no gateway running. */
    private var seenDown = false

    fun refresh() {
        viewModelScope.launch { read() }
    }

    /** Reads the status now and then every [refreshMillis] while [on]; the screen turns it on while it is shown. */
    fun watch(on: Boolean) {
        watching?.cancel()
        watching = if (!on) null else viewModelScope.launch {
            while (true) {
                read()
                delay(refreshMillis)
            }
        }
    }

    /** The last read is kept when a read fails: the host may be restarting. */
    private suspend fun read() {
        error = try {
            val now = api.status()
            status = now
            val stage = restart?.stage
            if (!now.gatewayRunning && (stage == GatewayRestart.Stage.Restarting || stage == GatewayRestart.Stage.Waiting || stage == GatewayRestart.Stage.Late)) {
                seenDown = true
            }
            if (stage == GatewayRestart.Stage.Late && isNewGateway(now)) back()
            null
        } catch (e: HermesException) {
            e
        }
        loaded = true
    }

    /**
     * Whether [now] shows a gateway other than the one that ran before the restart. The status
     * says so by the gateway's `boot_id`. The old gateway still reads as running while it winds
     * down (on the Docker image's s6, after the restart job has already ended), and a new one
     * reads as running before it has written its own `boot_id`. Without a `boot_id`, a gateway
     * seen stopped since the request is new when it runs again.
     */
    private fun isNewGateway(now: HostStatus): Boolean =
        now.gatewayRunning && (now.memory?.bootId?.let { it != lifeBefore } ?: seenDown)

    /**
     * Restarts the gateway and follows it until a new gateway runs: the host's job, and the status
     * beside it. Replies the gateway is writing are cut off, and chats that run on the gateway
     * drop meanwhile; they are told to reconnect once it is back. One wait, from the request,
     * bounds the whole restart, however slowly the host answers.
     */
    fun restartGateway() {
        if (restart?.busy == true) return
        restart = GatewayRestart(GatewayRestart.Stage.Asking)
        outliving.launch {
            withTimeoutOrNull(backWithinMillis) { follow() }
            if (restart?.busy == true) restart = restart?.copy(stage = GatewayRestart.Stage.Late)
        }
    }

    private suspend fun follow() {
        // The gateway before the restart; the last read stands in when the host does not answer now.
        read()
        lifeBefore = status?.takeIf { it.gatewayRunning }?.memory?.bootId
        seenDown = status?.gatewayRunning == false
        val job = try {
            api.restartGateway()
        } catch (e: HermesException) {
            restart = GatewayRestart(GatewayRestart.Stage.Failed, error = e)
            return
        }
        restart = GatewayRestart(GatewayRestart.Stage.Restarting)
        while (true) {
            val ended = try {
                val now = api.actionStatus(job)
                // Null: the server forgot the job, as a restarted one does. Over, outcome unknown.
                restart = restart?.copy(lines = now?.lines ?: restart?.lines.orEmpty(), exitCode = now?.exitCode)
                now?.running != true
            } catch (_: HermesException) {
                // The dashboard itself may be out of reach while the gateway restarts.
                false
            }
            if (ended) break
            // On a host without a service manager the restart job runs the new gateway itself, so
            // it never ends: the new gateway is the sign the restart is over.
            read()
            if (error == null && status?.let(::isNewGateway) == true) {
                back()
                return
            }
            delay(pollMillis)
        }
        val code = restart?.exitCode
        if (code != null && code != 0) {
            restart = restart?.copy(stage = GatewayRestart.Stage.Failed)
            read()
            return
        }
        restart = restart?.copy(stage = GatewayRestart.Stage.Waiting)
        while (true) {
            read()
            if (error == null && status?.let(::isNewGateway) == true) {
                back()
                return
            }
            delay(pollMillis)
        }
    }

    private fun back() {
        restart = restart?.copy(stage = GatewayRestart.Stage.Back)
        onGatewayBack()
    }

    /** Puts away the outcome of a restart that is over. */
    fun dismissRestart() {
        if (restart?.busy != true) restart = null
    }
}

/**
 * One profile's usage over a period the user picks. A slower answer for the period picked before
 * never replaces the one for the period picked now.
 *
 * @param profile the profile the screen was opened for; null for the one the dashboard runs as
 */
class UsageViewModel(private val api: HostApi, val profile: String?) : LoadingViewModel() {
    var days by mutableIntStateOf(USAGE_PERIODS.first())
        private set
    var usage by mutableStateOf<Usage?>(null)
        private set

    private var reading: Job? = null

    init {
        refresh()
    }

    fun choose(period: Int) {
        if (period == days && usage != null) return
        days = period
        refresh()
    }

    fun refresh() {
        reading?.cancel()
        usage = null
        loaded = false
        error = null
        val period = days
        reading = viewModelScope.launch {
            error = try {
                usage = api.usage(period, profile)
                null
            } catch (e: HermesException) {
                e
            }
            loaded = true
        }
    }
}
