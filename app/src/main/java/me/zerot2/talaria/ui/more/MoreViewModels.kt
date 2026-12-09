package me.zerot2.talaria.ui.more

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.chat.ModelOptions
import me.zerot2.talaria.ops.CronJob
import me.zerot2.talaria.ops.CronPins
import me.zerot2.talaria.ops.CronRun
import me.zerot2.talaria.ops.DeliveryTarget
import me.zerot2.talaria.ops.OpsApi
import me.zerot2.talaria.ops.pinUpdates
import me.zerot2.talaria.ops.pinsOf
import me.zerot2.talaria.ui.components.LoadingViewModel

/** What the task editor offers to pin: the models of the task's own profile, and where a result can go. */
class CronChoices(val models: ModelOptions?, val targets: List<DeliveryTarget>)

/**
 * @param onJobs told the tasks each time they are read
 * @param models reads the models of a profile; null where there is no way to ask (the editor then offers no model)
 */
class CronViewModel(
    private val api: OpsApi,
    private val onJobs: (List<CronJob>) -> Unit = {},
    private val models: (suspend (profile: String?) -> ModelOptions)? = null,
) : LoadingViewModel() {
    /** What the open editor can offer, once read; null until then. */
    var choices by mutableStateOf<CronChoices?>(null)
        private set

    /**
     * Reads what the editor offers. Both lists are asked for the task's **own** profile: with no
     * profile chosen the list holds every profile's tasks, and a model of one is no model of another.
     */
    fun openEditor(job: CronJob?) {
        choices = null
        viewModelScope.launch {
            val options = try {
                models?.invoke(job?.profile)
            } catch (_: HermesException) {
                null
            }
            val targets = try {
                api.deliveryTargets(job?.profile)
            } catch (_: HermesException) {
                // "Save only" is always there.
                listOf(DeliveryTarget(CronPins.LOCAL))
            }
            choices = CronChoices(options, targets)
        }
    }

    var jobs by mutableStateOf<List<CronJob>>(emptyList())
        private set

    /** Ids of jobs this screen started with "Run now" and that have not finished. */
    var running by mutableStateOf<Set<String>>(emptySet())
        private set

    var runs by mutableStateOf<List<CronRun>>(emptyList())
        private set
    var runsLoading by mutableStateOf(false)
        private set
    var runsError by mutableStateOf<HermesException?>(null)
        private set
    private var runsRead: Job? = null
    private var runsOwner: Pair<String?, String>? = null

    init {
        refresh()
    }

    private var shown = false
    private var hearingChanges by mutableStateOf(false)

    internal fun setShown(shown: Boolean) {
        this.shown = shown
    }

    internal fun onChangesConnected(connected: Boolean) {
        hearingChanges = connected
    }

    fun refresh() = load { readJobs() }

    private suspend fun readJobs() {
        jobs = api.cronJobs()
        onJobs(jobs)
    }

    /** Changes keep the jobs current where offered. Poll only on the screen, as a fallback. */
    internal suspend fun watchWithoutChanges() {
        snapshotFlow { !hearingChanges && jobs.any { it.running } }.collectLatest { poll ->
            if (poll) withTimeoutOrNull(600_000L) {
                while (true) {
                    delay(3_000)
                    try {
                        readJobs()
                    } catch (_: HermesException) {
                        // Keep what was shown and try again while the fallback is still needed.
                    }
                }
            }
        }
    }

    fun loadRuns(job: CronJob) {
        val owner = job.profile to job.id
        if (runsOwner != owner) runs = emptyList()
        runsOwner = owner
        runsRead?.cancel()
        runsLoading = true
        runsError = null
        runsRead = viewModelScope.launch {
            try {
                runs = api.cronRuns(job.id, job.profile)
            } catch (error: HermesException) {
                runsError = error
            }
            runsLoading = false
        }
    }

    /** Creates a job, or changes [existing]. */
    fun save(existing: CronJob?, name: String, prompt: String, schedule: String, pins: CronPins = pinsOf(existing)) = act(::refresh) {
        if (existing == null) {
            api.createCronJob(name.trim(), prompt.trim(), schedule.trim(), pins)
        } else {
            // Only what was changed is sent: a destination the editor does not list is never rewritten by a save.
            api.updateCronJob(existing.id, name.trim(), prompt.trim(), schedule.trim(), pinUpdates(pinsOf(existing), pins), existing.profile)
        }
    }

    fun setEnabled(job: CronJob, enabled: Boolean) = act(::refresh) { api.setCronJobEnabled(job.id, enabled, job.profile) }

    /** Runs the job now. The request can stay open until the run ends or return once accepted. */
    fun runNow(job: CronJob) {
        running = running + job.id
        act(after = {
            running = running - job.id
            if (shown) refresh()
        }) {
            api.runCronJob(job.id, job.profile)
        }
    }

    fun cancelRun(job: CronJob) = act(::refresh) { api.cancelCronJob(job.id, job.profile) }

    fun delete(job: CronJob) = act(::refresh) { api.deleteCronJob(job.id, job.profile) }
}
