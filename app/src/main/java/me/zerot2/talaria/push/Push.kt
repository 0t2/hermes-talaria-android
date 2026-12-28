package me.zerot2.talaria.push

import android.content.Context
import android.util.Log
import java.security.SecureRandom
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import me.zerot2.talaria.integration.widget.RecentWidget
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.auth.Dashboards
import me.zerot2.talaria.auth.DashboardsState
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.SessionState
import me.zerot2.talaria.integration.RecentChats
import me.zerot2.talaria.integration.label
import me.zerot2.talaria.notify.ChatNotifications
import me.zerot2.talaria.notify.ReplyProgress
import me.zerot2.talaria.notify.ScheduledReports
import org.unifiedpush.android.connector.FailedReason
import org.unifiedpush.android.connector.PushService
import org.unifiedpush.android.connector.UnifiedPush
import org.unifiedpush.android.connector.data.PushEndpoint
import org.unifiedpush.android.connector.data.PushMessage

/**
 * Real-time notifications, without Google's services. Hermes's own mobile connector plugin posts
 * each notification to the Talaria Notify plugin beside it, which sends it on, encrypted for
 * each device registered with it, to a distributor app the user chose (UnifiedPush; ntfy, for
 * one), which hands it to [PushEvents].
 *
 * Each dashboard has a registration of its own with the distributor, named by the dashboard's
 * id, and so an endpoint of its own. The endpoint and its keys are registered with the plugin
 * for every profile, and every profile is paired with the plugin ([NotifyPairer]); what each
 * pairing answers with opens the notification's words ([openPush]).
 *
 * None of it is needed: with it off, or the plugin absent, the app's own checks find the same
 * news some minutes later, and neither tells the user twice.
 *
 * @param inForeground whether an activity of the app is on screen
 */
class Push internal constructor(
    appContext: () -> Context,
    private val dashboards: Dashboards,
    private val store: PushStore,
    private val scope: CoroutineScope,
    private val inForeground: () -> Boolean,
    private val io: CoroutineDispatcher,
    private val distributorClient: PushDistributor,
    /** Keeps a step for the record of notifications: fixed words, no word of a push. */
    private val trace: (String) -> Unit = {},
) {
    constructor(
        context: Context,
        dashboards: Dashboards,
        store: PushStore,
        scope: CoroutineScope,
        inForeground: () -> Boolean,
        trace: (String) -> Unit,
        io: CoroutineDispatcher = Dispatchers.IO,
    ) : this({ context.applicationContext }, dashboards, store, scope, inForeground, io,
        UnifiedPushDistributor(context.applicationContext), trace)

    private val app by lazy(appContext)

    /** How [on]'s Hermes is asked to send here; the only line that names the way. */
    private fun pairer(on: Dashboard): PushPairer = NotifyPairer(PushApi(on.dashboard), NotifyApi(on.dashboard))
    private val file = MutableStateFlow<PushFile?>(null)

    /** What is kept for each dashboard; null until read. */
    val state: StateFlow<PushFile?> get() = file

    private val working = MutableStateFlow<Set<String>>(emptySet())

    /** The dashboards being paired or unpaired just now. */
    val busy: StateFlow<Set<String>> get() = working

    private val writes = Mutex()
    private val gates = ConcurrentHashMap<String, Mutex>()

    private suspend fun kept(): PushFile = file.filterNotNull().first()

    private suspend fun change(id: String, change: (PushSetup?) -> PushSetup?): PushSetup? = writes.withLock {
        var now = kept()
        // The file could not be read at start: once more before anything is decided by what it
        // holds, or written over it. What this run has set since has the last word.
        if (store.unread) withContext(io) { store.read() }?.let { late ->
            now = readLate(late, now)
            file.value = now
        }
        val next = change(now.dashboards[id])
        val all = PushFile(if (next == null) now.dashboards - id else now.dashboards + (id to next))
        if (all != now) {
            file.value = all
            withContext(io) { store.write(all) }
        }
        next
    }

    /** Restores registrations and asks the distributor for each enabled dashboard's current endpoint. */
    fun start() = scope.launch {
        // Unreadable just now is shown as nothing kept; [change] reads again before it changes anything.
        file.value = withContext(io) { store.read() } ?: PushFile()
        dashboards.state.first { it is DashboardsState.Ready }
        for ((id, setup) in kept().dashboards) if (setup.enabled) register(id)
    }

    private fun PushSetup.destination(): PushDestination? {
        val endpoint = endpoint ?: return null
        val p256dh = p256dh ?: return null
        val auth = auth ?: return null
        return if (device.isEmpty()) null else PushDestination(device, endpoint, p256dh, auth, activity)
    }

    suspend fun setActivity(id: String, enabled: Boolean) {
        val setup = change(id) { current ->
            if (current?.enabled == true) current.copy(activity = enabled, checkedAtMillis = 0) else current
        }
        if (!enabled) withContext(Dispatchers.Main.immediate) { ReplyProgress.forget(app, id) }
        if (setup?.enabled == true) sync(id, verify = true)
    }

    /** The distributor apps installed, by package name. */
    fun distributors(): List<String> = distributorClient.installed()

    /** The distributor in use, if it is still installed. */
    fun distributor(): String? = distributorClient.saved()?.takeIf { it in distributors() }

    /**
     * What [on]'s Hermes has for real-time notifications.
     *
     * @throws HermesException
     */
    suspend fun host(on: Dashboard): PushHost = pairer(on).host()

    /**
     * Turns real-time notifications on for dashboard [id], or on again with another distributor.
     * Every profile of its Hermes is paired once the distributor has answered: beside the other
     * devices a profile sends to through the plugin, and in place of anything else it was paired with.
     *
     * @param distributor the package name of an installed distributor app; the same one serves every dashboard
     */
    suspend fun turnOn(id: String, distributor: String) {
        val other = distributorClient.saved().let { it != null && it != distributor }
        change(id) { (it ?: PushSetup()).let { known ->
            known.copy(enabled = true, device = known.device.ifEmpty { newDevice() }, problem = null, elsewhere = emptySet(), checkedAtMillis = 0)
        } }
        // Every registration is with the one distributor: with another one, all of them are made anew.
        if (other) distributorClient.remove()
        distributorClient.save(distributor)
        for ((known, setup) in kept().dashboards) {
            if (!setup.enabled || !other && known != id) continue
            if (other) change(known) { it?.copy(endpoint = null, p256dh = null, auth = null, checkedAtMillis = 0) }
            register(known)
        }
    }

    private suspend fun register(id: String) {
        if (distributor() == null) {
            change(id) { it?.copy(endpoint = null, problem = PushProblem.NoDistributor) }
            return
        }
        // Turned on by a version of the app that did not name itself to Hermes.
        change(id) { it?.takeIf { known -> known.device.isEmpty() }?.copy(device = newDevice()) ?: it }
        // The answer comes to [PushEvents]: an endpoint, or why there is none.
        distributorClient.register(id)
    }

    /**
     * Turns real-time notifications off for dashboard [id]: the phone's registration is taken off
     * every profile, a profile no other device is left on is unpaired, and the distributor is
     * told. A Hermes that cannot be reached keeps sending to an endpoint nothing listens on any more.
     */
    suspend fun turnOff(id: String) = working(id) {
        val setup = kept().dashboards[id]
        val on = dashboards.byId(id)
        if (setup != null && on != null) withTimeoutOrNull(UNPAIR_MILLIS) { unpair(on, setup) }
        if (setup?.enabled == true) distributorClient.unregister(id)
        // The phone keeps its name on this Hermes for the next time.
        change(id) { it?.let { PushSetup(device = it.device) } }
        if (setup?.activity == true) withContext(Dispatchers.Main.immediate) { ReplyProgress.forget(app, id) }
    }

    /**
     * Dashboard [on] is about to be signed out of or removed: as [turnOff], while its session can
     * still say so to Hermes.
     */
    suspend fun leaving(on: Dashboard) {
        if (kept().dashboards[on.id]?.enabled == true) turnOff(on.id)
        change(on.id) { null }
    }

    private suspend fun unpair(on: Dashboard, setup: PushSetup) {
        if (on.session.state.value !is SessionState.SignedIn || setup.device.isEmpty()) return
        val api = pairer(on)
        // A profile that sends elsewhere by now still has the phone registered.
        for (profile in setup.pairings.keys + setup.elsewhere) {
            try {
                api.unpair(profile, setup.pairings[profile], setup.device)
            } catch (_: HermesException) {
                // Not reachable, or the profile is gone: nothing more to do from here.
            }
        }
    }

    /**
     * Pairs what is not paired with the endpoint as it is now: every profile after a new
     * endpoint, else only a profile made since. Does nothing while off, or before the
     * distributor has answered. Safe to call at any time.
     *
     * @param verify also ask Hermes whether each profile still sends here. One that sends
     * somewhere else by now is left to it, and shown as such ([PushSetup.elsewhere]).
     */
    suspend fun sync(id: String, verify: Boolean = false, profiles: Set<String>? = null): Unit = gates.getOrPut(id) { Mutex() }.withLock {
        val setup = kept().dashboards[id]?.takeIf { it.enabled } ?: return
        val destination = setup.destination() ?: return
        val on = dashboards.byId(id)?.takeIf { it.session.state.value is SessionState.SignedIn } ?: return
        val api = pairer(on)
        val mark = api.mark(destination)
        if (!verify && setup.pairingsAreCurrent(mark, System.currentTimeMillis(), profiles)) return
        working(id) {
            val host = try {
                api.host()
            } catch (_: HermesException) {
                trace("pair: Hermes not reachable")
                change(id) { it?.copy(problem = PushProblem.Unreachable) }
                return@working
            }
            val absent = when (host) {
                PushHost.NoConnector -> PushProblem.PluginMissing
                PushHost.NoNotify -> PushProblem.NotifyMissing
                is PushHost.Mismatch -> if (host.newer) PushProblem.AppOutdated else PushProblem.NotifyOutdated
                is PushHost.Ready -> null
            }
            if (host !is PushHost.Ready) {
                trace("pair: not possible, $absent")
                change(id) { it?.copy(problem = absent) }
                return@working
            }
            // A profile that is gone has nothing left to open.
            var pairings = setup.pairings.filterKeys { it in host.profiles }
            var elsewhere = setup.elsewhere intersect host.profiles.toSet()
            var problem: PushProblem? = null
            for (profile in host.profiles) {
                try {
                    val known = pairings[profile]
                    if (verify && known != null) {
                        val held = api.holds(profile, known, setup.device)
                        if (held == Held.Yes && known.registration != mark) {
                            api.updateDevice(profile, destination)
                            pairings = pairings + (profile to known.copy(registration = mark))
                        } else if (held != Held.Yes) pairings = pairings - profile
                        // What is gone is made again below; what sends elsewhere is left to that.
                        if (held == Held.Elsewhere) elsewhere = elsewhere + profile
                    }
                    if (profile in elsewhere || pairings[profile]?.registration == mark) continue
                    pairings = pairings + (profile to api.pair(profile, destination))
                } catch (e: HermesException) {
                    trace("pair: $profile refused, ${e.javaClass.simpleName}")
                    problem = problem ?: PushProblem.PairingFailed
                } catch (refused: PushRefused) {
                    trace("pair: $profile refused, ${refused.problem}")
                    problem = refused.problem
                }
            }
            if (problem == null && !host.listening) problem = PushProblem.RelayDown
            trace("pair: checked, paired ${pairings.keys.sorted()}, elsewhere ${elsewhere.sorted()}, problem ${problem ?: "none"}")
            change(id) { now ->
                // Turned off, or given another endpoint, while Hermes was asked: that turn's own sync has the last word.
                if (now?.enabled != true || now.device != setup.device || now.endpoint != setup.endpoint ||
                    now.p256dh != setup.p256dh || now.auth != setup.auth || now.activity != setup.activity) now
                else now.copy(pairings = pairings, elsewhere = elsewhere, problem = problem, checkedAtMillis = System.currentTimeMillis())
            }
        }
    }

    private suspend fun working(id: String, work: suspend () -> Unit) {
        working.value += id
        try {
            work()
        } finally {
            working.value -= id
        }
    }

    /** The distributor gave dashboard [instance] an endpoint: new, or the one it had. */
    internal fun onEndpoint(instance: String, url: String, p256dh: String?, auth: String?) = scope.launch {
        trace("push: distributor gave an endpoint" + if (p256dh == null || auth == null) " without keys" else "")
        val setup = change(instance) { known ->
            if (known?.enabled != true) return@change known
            val keyless = p256dh == null || auth == null
            val same = known.endpoint == url && known.p256dh == p256dh && known.auth == auth
            known.copy(endpoint = url, p256dh = p256dh, auth = auth,
                checkedAtMillis = if (same) known.checkedAtMillis else 0,
                problem = if (keyless) PushProblem.NoKeys else known.problem.takeIf { it !in REGISTRATION_PROBLEMS })
        }
        if (setup?.enabled != true) {
            // Nobody knows whether it is on: the file that says so cannot be read. The registration stays.
            if (store.unread) return@launch
            // Turned off, or its dashboard removed, while the distributor was answering.
            distributorClient.unregister(instance)
            return@launch
        }
        sync(instance)
    }

    internal fun onFailed(instance: String, reason: FailedReason) = scope.launch {
        say("registration failed, $reason")
        change(instance) {
            it?.copy(problem = if (reason == FailedReason.ACTION_REQUIRED) PushProblem.DistributorNeedsUser else PushProblem.RegistrationFailed)
        }
    }

    /** The distributor dropped dashboard [instance]'s registration: its app was removed, or the user took it away there. */
    internal fun onUnregistered(instance: String) = scope.launch {
        trace("push: distributor dropped the registration")
        change(instance) {
            it?.takeIf { known -> known.enabled }?.copy(endpoint = null, p256dh = null, auth = null,
                problem = if (distributor() == null) PushProblem.NoDistributor else PushProblem.RegistrationFailed) ?: it
        }
    }

    /** A message for dashboard [instance], with the Web Push layer already off. */
    internal fun onMessage(instance: String, content: ByteArray, decrypted: Boolean) = scope.launch {
        if (!decrypted) {
            say("ignored, not encrypted for this registration")
            return@launch
        }
        val setup = kept().dashboards[instance]?.takeIf { it.enabled }
        if (setup == null) {
            say("ignored, real-time notifications are off")
            return@launch
        }
        if (ReplyProgress.isSnapshot(content)) {
            if (!setup.activity || setup.pairings.isEmpty()) return@launch
            withTimeoutOrNull(LOAD_MILLIS) { dashboards.state.first { it !is DashboardsState.Loading } }
            withContext(Dispatchers.Main.immediate) {
                if (state.value?.dashboards?.get(instance)?.activity == true &&
                    dashboards.byId(instance)?.session?.state?.value is SessionState.SignedIn &&
                    dashboards.record(instance)?.notify == true
                ) ReplyProgress.receive(app, instance, content)
            }
            return@launch
        }
        val recipient = privateReminder(content)
        val preview = if (recipient == null) openPush(content, setup.pairings.values) else null
        if (preview == null && recipient == null) {
            say("ignored, no pairing opens it")
            return@launch
        }
        withTimeoutOrNull(LOAD_MILLIS) { dashboards.state.first { it !is DashboardsState.Loading } }
        // Looked up by id: the dashboard on screen may be another one.
        val on = dashboards.byId(instance)?.takeIf { it.session.state.value is SessionState.SignedIn }
        if (on == null || dashboards.record(instance)?.notify == false) {
            say(if (on == null) "ignored, signed out" else "ignored, the dashboard is muted")
            return@launch
        }
        if (recipient != null) {
            val account = on.session.accountScope
            if (account.isEmpty() || setup.pairings.isEmpty()) return@launch
            val paired = withContext(io) {
                try { me.zerot2.talaria.privateinbox.InboxKeys(account).load()?.id }
                catch (_: Exception) { null }
            }
            if (recipient == paired && on.session.accountScope == account && state.value?.dashboards?.get(instance)?.enabled == true) {
                ChatNotifications.privateInbox(app, on.id)
            }
            return@launch
        }
        when (val route = routePush(checkNotNull(preview))) {
            is PushRoute.Report -> {
                val told = ScheduledReports.pushed(app, on, route.profile, route.sessionId, route.title, route.text)
                say("report of ${route.profile}, " + if (told) "handed to Android" else "not shown: told before, or its inbox is open")
            }
            is PushRoute.Reply -> reply(on, route, needsAnswer = false)
            is PushRoute.Request -> reply(on, PushRoute.Reply(route.profile, route.sessionId, route.title, route.text), needsAnswer = true)
            is PushRoute.Message -> {
                say("message of ${route.profile.ifBlank { "Hermes" }}, handed to Android")
                message(on, route)
            }
            is PushRoute.Ignored -> say("ignored, ${route.why}")
        }
        // Something moved on Hermes, and no periodic check may be coming to read the boards.
        if (dashboards.active?.id == on.id) RecentWidget.read(app, on)
    }

    /** What became of a push, for the log and for the record the user can read. No word of the push goes in. */
    private fun say(what: String) {
        Log.i(TAG, what)
        trace("push: $what")
    }

    /** A reply, announced as the periodic check announces one, and marked so that the check does not announce it again. */
    private suspend fun reply(on: Dashboard, route: PushRoute.Reply, needsAnswer: Boolean) {
        val what = (if (needsAnswer) "request" else "reply") + " of ${route.profile}"
        // On screen, the chat list and the chat itself show what is new on the dashboard in use.
        if (inForeground() && dashboards.active?.id == on.id) return say("$what, not shown: the app is on screen")
        val session = on.session
        val own = isProfileInUse(session.profile, route.profile)
        val scope = if (own) session.dataScope else session.dataScope(route.profile)
        if (scope.isEmpty()) return
        // A chat of the profile in use is told as the check tells it; another profile's as a bot's own chat is.
        val shownFor = if (own) session.profile.orEmpty() else route.profile
        // Not when the chat's notification says the same already; a request over a reply, or a reply over a request, is news.
        if (!showsPush(needsAnswer, ChatNotifications.shown(app, on.id, route.sessionId, shownFor), TWICE_MILLIS)) return say("$what, not shown: already told")
        say("$what, handed to Android")
        on.seen.sawChat(scope, route.sessionId)
        val title = RecentChats.read(on.cache, scope)?.firstOrNull { it.id == route.sessionId }?.label()?.ifBlank { null } ?: route.title
        val words = ChatNotifications.plain(route.text)
        // As the app's own watch words a request: that Hermes waits first, then what it asks.
        val text = if (needsAnswer) listOfNotNull(app.getString(R.string.notify_needs_answer), words).joinToString("\n")
            else words ?: app.getString(R.string.notify_reply_done)
        if (own) {
            ChatNotifications.post(app, on.id, route.sessionId, title, text, actionProfile = shownFor, needsAnswer = needsAnswer)
        } else {
            ChatNotifications.post(app, on.id, route.sessionId, title, text, profile = route.profile, needsAnswer = needsAnswer)
        }
    }

    /** Words sent to this phone. Where Hermes keeps them in a chat, that chat is marked as told: the periodic check would announce it again. */
    private suspend fun message(on: Dashboard, route: PushRoute.Message) {
        val session = on.session
        val own = route.profile.isBlank() || isProfileInUse(session.profile, route.profile)
        val scope = if (own) session.dataScope else session.dataScope(route.profile)
        val chat = route.sessionId.ifBlank { null }
        if (chat != null && scope.isNotEmpty()) on.seen.sawChat(scope, chat)
        ChatNotifications.postMessage(app, on.id, chat, route.title, ChatNotifications.plain(route.text) ?: route.text,
            if (own) session.profile.orEmpty() else route.profile)
    }

    /** A name for this installation on one Hermes: 22 characters of base64url, as the plugin takes them. */
    private fun newDevice(): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(16).also { SecureRandom().nextBytes(it) })

    private companion object {
        const val TAG = "TalariaPush"
        const val UNPAIR_MILLIS = 8_000L
        const val LOAD_MILLIS = 10_000L
        const val TWICE_MILLIS = 60_000L
        val REGISTRATION_PROBLEMS = setOf(PushProblem.NoDistributor, PushProblem.RegistrationFailed, PushProblem.DistributorNeedsUser, PushProblem.NoKeys)
    }
}

internal interface PushDistributor {
    fun installed(): List<String>
    fun saved(): String?
    fun save(packageName: String)
    fun remove()
    fun register(instance: String)
    fun unregister(instance: String)
}

private class UnifiedPushDistributor(private val app: Context) : PushDistributor {
    override fun installed() = UnifiedPush.getDistributors(app)
    override fun saved() = UnifiedPush.getSavedDistributor(app)
    override fun save(packageName: String) { UnifiedPush.saveDistributor(app, packageName) }
    override fun remove() { UnifiedPush.removeDistributor(app) }
    override fun register(instance: String) { UnifiedPush.register(app, instance) }
    override fun unregister(instance: String) { UnifiedPush.unregister(app, instance) }
}

/** What the file turned out to hold, read after the start could not, under what was set since. */
internal fun readLate(late: PushFile, held: PushFile) = PushFile(late.dashboards + held.dashboards)

/**
 * What the distributor app tells Talaria: an endpoint, a message, a registration that failed or
 * was taken away. Each is named by the dashboard it is for. Not exported: the UnifiedPush
 * library's own receiver starts it.
 */
class PushEvents : PushService() {
    private val push: Push get() = (application as me.zerot2.talaria.TalariaApplication).container.push

    override fun onNewEndpoint(endpoint: PushEndpoint, instance: String) {
        push.onEndpoint(instance, endpoint.url, endpoint.pubKeySet?.pubKey, endpoint.pubKeySet?.auth)
    }

    override fun onMessage(message: PushMessage, instance: String) {
        push.onMessage(instance, message.content, message.decrypted)
    }

    override fun onRegistrationFailed(reason: FailedReason, instance: String) {
        push.onFailed(instance, reason)
    }

    override fun onUnregistered(instance: String) {
        push.onUnregistered(instance)
    }
}
