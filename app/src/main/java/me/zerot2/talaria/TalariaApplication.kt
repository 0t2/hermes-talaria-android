package me.zerot2.talaria

import me.zerot2.talaria.ui.navigation.HomeMenu

import android.os.SystemClock
import androidx.compose.runtime.mutableIntStateOf
import me.zerot2.talaria.security.AppLock
import androidx.compose.runtime.mutableFloatStateOf
import androidx.work.Configuration
import android.app.Activity
import android.app.Application
import android.os.Bundle
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import android.content.Context
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.auth.Dashboards
import me.zerot2.talaria.auth.DashboardsState
import me.zerot2.talaria.auth.FileDashboardStore
import me.zerot2.talaria.auth.KeystoreSealer
import me.zerot2.talaria.auth.SessionState
import me.zerot2.talaria.notify.ReplyWatchService
import me.zerot2.talaria.integration.ChatShortcuts
import me.zerot2.talaria.integration.Inbox
import me.zerot2.talaria.integration.Launch
import me.zerot2.talaria.integration.RecentChats
import me.zerot2.talaria.integration.widget.ChatsWidget
import me.zerot2.talaria.net.networkAvailable
import me.zerot2.talaria.net.newHttpClient
import me.zerot2.talaria.notify.ActivityCheckJob
import me.zerot2.talaria.notify.CheckPace
import me.zerot2.talaria.notify.checkPace
import me.zerot2.talaria.notify.chosenChecks
import me.zerot2.talaria.notify.pushCovers
import me.zerot2.talaria.notify.trace
import me.zerot2.talaria.notify.ReportAlarms
import me.zerot2.talaria.notify.ChatNotifications
import me.zerot2.talaria.notify.ReportWatch
import me.zerot2.talaria.ops.FileCache
import me.zerot2.talaria.push.Push
import me.zerot2.talaria.push.PushStore
import me.zerot2.talaria.ui.AttachmentPreparer
import me.zerot2.talaria.ui.minimal.MinimalTarget
import me.zerot2.talaria.ui.theme.AppPalette
import me.zerot2.talaria.ui.voice.VoiceCharacter
import me.zerot2.talaria.ui.theme.AppAppearance
import me.zerot2.talaria.ui.theme.ColorMode
import me.zerot2.talaria.voice.CallOutputMemory
import me.zerot2.talaria.voice.SpeechGate

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class TalariaApplication : Application(), Configuration.Provider {
    /**
     * The home-screen widget is drawn by Glance, which works through WorkManager, which schedules
     * jobs by number. So do the app's own checks ([ActivityCheckJob], job 1; `ReportWakeJob`, job 2), and
     * two jobs with one number replace each other. WorkManager gets numbers of its own.
     */
    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setJobSchedulerJobIdRange(WORK_JOBS_FROM, WORK_JOBS_TO).build()

    lateinit var container: AppContainer
        private set

    /** An activity of the app is on screen. */
    val inForeground: Boolean get() = startedActivities > 0
    private var startedActivities = 0

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        ChatNotifications.createChannels(this)
        container.notificationLog.start()
        container.appScope.launch {
            withContext(Dispatchers.IO) {
                container.dropUnscopedFiles()
                // Chat categories were kept on this phone only; projects in Hermes took their place.
                deleteSharedPreferences("chat-categories")
            }
            container.dashboards.restore(askWhich = container.preferences.askAtLaunch)
        }
        container.appScope.launch {
            // Whoever is on screen: the dashboard in use, and whether it is signed in.
            container.dashboards.state
                .flatMapLatest { all -> (all as? DashboardsState.Ready)?.active?.let { shown -> shown.session.state.map { shown to it } } ?: flowOf(null to null) }
                .collect { (shown, state) ->
                    if (container.dashboards.state.value is DashboardsState.Loading) return@collect
                    // What was fetched for one account is not left on the phone for the next.
                    if (shown != null && state is SessionState.SignedOut && container.dashboards.record(shown.id)?.tokens == null) {
                        shown.fileCache.clear()
                    }
                    // The launcher's shortcuts show chat titles outside the app: they follow whoever is signed in,
                    // also when the server ends the session, the profile is switched or another dashboard is shown.
                    if (shown != null && state is SessionState.SignedIn) {
                        ChatShortcuts.publish(this@TalariaApplication, shown.session.dataScope, RecentChats.read(shown.cache, shown.session.dataScope).orEmpty())
                    } else {
                        ChatShortcuts.clear(this@TalariaApplication)
                    }
                    // The widget names chats too, and says "Open Talaria" when nobody is signed in.
                    ChatsWidget.followAccount(this@TalariaApplication, shown?.session?.dataScope?.takeIf { state is SessionState.SignedIn })
                }
        }
        ActivityCheckJob.schedule(this, container.preferences.checkPace)
        // Where real-time notifications are on, the distributor is asked for the endpoint as it is now.
        container.push.start()
        container.appScope.launch {
            combine(container.dashboards.state, container.push.state) { all, push ->
                if (all is DashboardsState.Ready && push != null) pushCovers(all, push) else null
            }.filterNotNull().distinctUntilChanged().collect { covers ->
                withContext(Dispatchers.Main.immediate) { container.preferences.followPush(this@TalariaApplication, covers) }
            }
        }
        // Between two of those checks: a wake-up shortly after each scheduled task is due.
        ReportAlarms.follow(this, container)
        // Scheduled reports are in no list on screen: while the app is, it listens for them.
        val reports = ReportWatch(this, container).also { it.start() }
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: Activity) {
                if (startedActivities++ == 0) container.appLock.onForeground()
                reports.onScreen(true)
            }

            override fun onActivityStopped(activity: Activity) {
                // A screen that only turns is not the app being left.
                if (--startedActivities == 0 && !activity.isChangingConfigurations) container.appLock.onBackground()
                reports.onScreen(startedActivities > 0)
            }

            override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
            override fun onActivityResumed(activity: Activity) = container.appLock.finishExpectedReturn()
            override fun onActivityPaused(activity: Activity) = Unit
            override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
            override fun onActivityDestroyed(activity: Activity) = Unit
        })
    }
}

/** The few choices the user makes about the app itself, kept on the device. */
class Preferences(context: Context) {
    private val stored = context.getSharedPreferences("preferences", Context.MODE_PRIVATE)
    private val application = context.applicationContext

    /** Exact HTTPS hosts (including non-default ports), never a full chat link. */
    internal var trustedDomains by mutableStateOf(stored.getStringSet("trusted_domains", emptySet()).orEmpty().toSet())
        private set

    internal fun trustDomain(host: String, trusted: Boolean) {
        trustedDomains = if (trusted) trustedDomains + host else trustedDomains - host
        stored.edit { putStringSet("trusted_domains", trustedDomains) }
    }

    internal var welcomeFinished by mutableStateOf(stored.getBoolean(WELCOME_FINISHED, false))
        private set

    internal fun finishWelcome() {
        if (welcomeFinished) return
        stored.edit { putBoolean(WELCOME_FINISHED, true) }
        welcomeFinished = true
    }

    /** The last chat layout, reusing the earlier choice of opening tab. */
    var botsHome by mutableStateOf(stored.getBoolean("bots_home", true))
        private set

    fun chooseBotsHome(enabled: Boolean) {
        stored.edit { putBoolean("bots_home", enabled) }
        botsHome = enabled
    }

    /**
     * The minimal interface: one bot's or one group's conversation, without the tabs. Off unless
     * chosen; someone who had the app open on the Voice tab, or on nothing but it, gets it.
     */
    var minimal by mutableStateOf(
        if (stored.contains(MINIMAL)) stored.getBoolean(MINIMAL, false)
        else stored.getBoolean("voice_only", false) || (stored.getBoolean("voice_home", false) && !stored.getBoolean("bots_home", false)),
    )
        private set

    fun chooseMinimal(enabled: Boolean) {
        stored.edit { putBoolean(MINIMAL, enabled) }
        minimal = enabled
    }

    /**
     * Whose conversation the minimal interface shows on [dashboard]: [MinimalTarget.encode]d, or
     * null until one was picked.
     */
    fun minimalTarget(dashboard: String): MinimalTarget? = MinimalTarget.decode(minimalTargets[dashboard])

    fun chooseMinimalTarget(dashboard: String, target: MinimalTarget) {
        val value = target.encode()
        stored.edit { putString("$MINIMAL_TARGET:$dashboard", value) }
        minimalTargets = minimalTargets + (dashboard to value)
    }

    private var minimalTargets by mutableStateOf(
        stored.all.mapNotNull { (key, value) ->
            if (key.startsWith("$MINIMAL_TARGET:") && value is String) key.removePrefix("$MINIMAL_TARGET:") to value else null
        }.toMap(),
    )

    /** The board the Boards tab opens on [dashboard]; null for the Recent page, which it opens until a board is picked. */
    fun shownBoard(dashboard: String): String? = stored.getString("$SHOWN_BOARD:$dashboard", null)

    fun chooseShownBoard(dashboard: String, board: String?) = stored.edit {
        if (board == null) remove("$SHOWN_BOARD:$dashboard") else putString("$SHOWN_BOARD:$dashboard", board)
    }

    /** What the Recent page of [dashboard] showed last; see the ops' Seen. */
    fun recentSeen(dashboard: String): String? = stored.getString("$RECENT_SEEN:$dashboard", null)

    fun keepRecentSeen(dashboard: String, seen: String) = stored.edit { putString("$RECENT_SEEN:$dashboard", seen) }

    internal var homeMenu by mutableStateOf(
        HomeMenu.read(stored.getString("home_menu", null), stored.getBoolean("board_tab", true))
    )
        private set

    internal fun chooseHomeMenu(menu: HomeMenu) {
        stored.edit { putString("home_menu", menu.encode()) }
        homeMenu = menu
    }

    /** Ask before a file too large for a message is uploaded to the host. Off: upload at once, except on a metered connection. */
    var askBeforeHostUpload by mutableStateOf(stored.getBoolean("ask_host_upload", true))
        private set

    fun chooseAskBeforeHostUpload(ask: Boolean) {
        askBeforeHostUpload = ask
        stored.edit { putBoolean("ask_host_upload", ask) }
    }

    private val hostUploadFolders = androidx.compose.runtime.mutableStateMapOf<String, String>()

    /** The folder on the host large files go to for [account] (`Session.accountScope`), or null for the default. */
    fun hostUploadFolder(account: String): String? =
        hostUploadFolders[account] ?: stored.getString(hostFolderKey(account), null)?.also { hostUploadFolders[account] = it }

    fun chooseHostUploadFolder(account: String, folder: String?) {
        val chosen = folder?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() }
        if (chosen == null) hostUploadFolders.remove(account) else hostUploadFolders[account] = chosen
        stored.edit { if (chosen == null) remove(hostFolderKey(account)) else putString(hostFolderKey(account), chosen) }
    }

    private fun hostFolderKey(account: String) = "host_upload_folder:" + account.replace('\n', ' ')

    var autoReadReplies by mutableStateOf(stored.getBoolean("auto_read_replies", false))
        private set

    fun chooseAutoReadReplies(enabled: Boolean) {
        autoReadReplies = enabled
        stored.edit { putBoolean("auto_read_replies", enabled) }
    }

    internal var voiceCharacter by mutableStateOf(VoiceCharacter.fromKey(stored.getString("voice_character", null)))
        private set

    internal fun chooseVoiceCharacter(character: VoiceCharacter) {
        stored.edit { putString("voice_character", character.key) }
        voiceCharacter = character
    }

    /** How long the Voice tab waits in silence before it sends what was said; zero sends only on a press. */
    var voicePause by mutableIntStateOf(stored.getInt("voice_pause", SpeechGate.DEFAULT_PAUSE).takeIf { it in SpeechGate.PAUSES } ?: SpeechGate.DEFAULT_PAUSE)
        private set

    fun chooseVoicePause(millis: Int) {
        stored.edit { putInt("voice_pause", millis) }
        voicePause = millis
    }

    /** Whether a pause that sounds like the end of a sentence sends it at once, before [voicePause]. */
    var voiceSmartTurn by mutableStateOf(stored.getBoolean("voice_smart_turn", true))
        private set

    fun chooseVoiceSmartTurn(enabled: Boolean) {
        stored.edit { putBoolean("voice_smart_turn", enabled) }
        voiceSmartTurn = enabled
    }

    /** The profile of the bot the Voice tab talks to; empty until one was chosen. */
    var voiceBot by mutableStateOf(stored.getString("voice_bot", "").orEmpty())
        private set

    fun chooseVoiceBot(profile: String) {
        stored.edit { putString("voice_bot", profile) }
        voiceBot = profile
    }

    /** Where the Voice tab's conversations are to come out, where the user picked. */
    internal val voiceOutput: CallOutputMemory = object : CallOutputMemory {
        private fun key(headset: Boolean) = if (headset) "voice_output_headset" else "voice_output"

        // Held as state too, so that the switch and a conversation in progress follow a change.
        private var alone by mutableStateOf(stored.getInt(key(false), 0))
        private var withHeadset by mutableStateOf(stored.getInt(key(true), 0))

        override fun picked(headset: Boolean): Int? = (if (headset) withHeadset else alone).takeIf { it != 0 }

        override fun pick(headset: Boolean, type: Int?) {
            stored.edit { if (type == null) remove(key(headset)) else putInt(key(headset), type) }
            if (headset) withHeadset = type ?: 0 else alone = type ?: 0
        }
    }

    private var voiceLiveBots by mutableStateOf(stored.getStringSet("voice_live_bots", emptySet()).orEmpty().toSet())

    /** Whether a press of the face starts a live call for this bot rather than taking turns. */
    fun voiceLive(bot: String): Boolean = bot in voiceLiveBots

    /** Kept bot by bot: what a live call needs is set up profile by profile. */
    fun chooseVoiceLive(bot: String, live: Boolean) {
        val bots = if (live) voiceLiveBots + bot else voiceLiveBots - bot
        stored.edit { putStringSet("voice_live_bots", bots) }
        voiceLiveBots = bots
    }

    internal var palette by mutableStateOf(
        AppPalette.fromKey(stored.getString(PALETTE, null), stored.getFloat(CUSTOM_HUE, -1f).takeIf { it >= 0f }),
    )
        private set

    internal var appearance by mutableStateOf(AppAppearance.fromKey(stored.getString(APPEARANCE, null)))
        private set

    internal fun selectAppearance(context: Context, selected: AppAppearance) {
        if (selected == appearance) return
        stored.edit { putString(APPEARANCE, selected.key) }
        appearance = selected
        ChatsWidget.refresh(context)
    }

    /** Light or dark: the phone's choice unless the user picks one for the app. */
    internal var colorMode by mutableStateOf(ColorMode.fromKey(stored.getString(COLOR_MODE, null)))
        private set

    internal fun chooseColorMode(selected: ColorMode) {
        stored.edit { putString(COLOR_MODE, selected.key) }
        colorMode = selected
    }

    /** At night another appearance takes the place of the chosen one. */
    var nightSwitch by mutableStateOf(stored.getBoolean(NIGHT_SWITCH, false))
        private set

    internal var nightAppearance by mutableStateOf(AppAppearance.fromKey(stored.getString(NIGHT_APPEARANCE, null)))
        private set

    /** Whether it is night by the clock; kept current by [followClock] while the app is on screen. */
    internal var night by mutableStateOf(isNight())
        private set

    /** The appearance to draw with now. [appearance] stays what the user chose for the day. */
    internal val shownAppearance: AppAppearance get() = if (nightSwitch && night) nightAppearance else appearance

    fun chooseNightSwitch(context: Context, enabled: Boolean) {
        stored.edit { putBoolean(NIGHT_SWITCH, enabled) }
        nightSwitch = enabled
        ChatsWidget.refresh(context)
    }

    internal fun selectNightAppearance(context: Context, selected: AppAppearance) {
        if (selected == nightAppearance) return
        stored.edit { putString(NIGHT_APPEARANCE, selected.key) }
        nightAppearance = selected
        ChatsWidget.refresh(context)
    }

    /** Reads the clock again. True when day turned to night or back. */
    internal fun followClock(): Boolean {
        val now = isNight()
        if (now == night) return false
        night = now
        return true
    }

    /** From seven in the evening until seven in the morning. */
    private fun isNight(): Boolean = java.time.LocalTime.now().hour !in NIGHT_ENDS until NIGHT_BEGINS

    /** The hue last picked for a custom accent, to start the picker from. */
    internal val lastCustomHue: Float get() = stored.getFloat(CUSTOM_HUE, 250f)

    internal fun selectPalette(context: Context, selected: AppPalette) {
        if (selected == palette) return
        stored.edit {
            putString(PALETTE, selected.key)
            selected.customHue?.let { putFloat(CUSTOM_HUE, it) }
        }
        palette = selected
        ChatsWidget.refresh(context)
    }

    var expandedReports by mutableStateOf(stored.getBoolean("expanded_reports", false))
        private set

    fun changeReportExpansion(expanded: Boolean) {
        stored.edit { putBoolean("expanded_reports", expanded) }
        expandedReports = expanded
    }

    internal var notificationOfferSeen by mutableStateOf(stored.getBoolean(NOTIFICATION_OFFER_SEEN, false))
        private set

    internal fun markNotificationOfferSeen() {
        stored.edit { putBoolean(NOTIFICATION_OFFER_SEEN, true) }
        notificationOfferSeen = true
    }

    /**
     * What the user set the background checks to; null leaves it to the app. Versions before this
     * one kept "on" too when the switch was set back to where it started: only "off" was a choice.
     */
    private var checksChosen: Boolean? by mutableStateOf(
        if (stored.contains(CHECKS_CHOSEN)) stored.getBoolean(CHECKS_CHOSEN, true)
        else false.takeIf { !stored.getBoolean(BACKGROUND_CHECKS, true) },
    )

    /** Real-time notifications bring the news of every dashboard ([pushCovers]). Kept, so that a start need not wait to know. */
    var pushCovers: Boolean by mutableStateOf(stored.getBoolean(PUSH_COVERS, false))
        private set

    /** How often to look for new replies while the app is closed. */
    val checkPace: CheckPace get() = checkPace(checksChosen, pushCovers)

    /** Look for new replies while the app is closed, about every quarter of an hour. */
    val backgroundChecks: Boolean get() = checkPace == CheckPace.Regular

    fun setBackgroundChecks(context: Context, enabled: Boolean) = changeChecks(context) {
        val chosen = chosenChecks(enabled, pushCovers)
        stored.edit {
            remove(BACKGROUND_CHECKS)
            if (chosen == null) remove(CHECKS_CHOSEN) else putBoolean(CHECKS_CHOSEN, chosen)
        }
        checksChosen = chosen
    }

    /** Real-time notifications came to cover every dashboard, or no longer do: the checks follow, unless the user chose. */
    fun followPush(context: Context, covers: Boolean) {
        if (covers == pushCovers) return
        changeChecks(context) {
            stored.edit { putBoolean(PUSH_COVERS, covers) }
            pushCovers = covers
        }
    }

    private fun changeChecks(context: Context, change: () -> Unit) {
        val before = backgroundChecks
        change()
        ActivityCheckJob.schedule(context, checkPace)
        trace(context, "check: pace ${checkPace.name.lowercase()}, push covers all: $pushCovers")
        if (backgroundChecks != before) ReportAlarms.switched(context, backgroundChecks)
    }

    /**
     * Show chat titles where other people may see them without opening the app: the launcher's
     * shortcuts, the share sheet, the home-screen widget.
     */
    var titlesOutside: Boolean by mutableStateOf(stored.getBoolean(TITLES_OUTSIDE, true))
        private set

    fun showTitlesOutside(enabled: Boolean) {
        stored.edit { putBoolean(TITLES_OUTSIDE, enabled) }
        titlesOutside = enabled
    }

    /** How large the text of a chat is drawn, as a factor on the system's own text size. */
    var transcriptScale: Float by mutableFloatStateOf(stored.getFloat(TRANSCRIPT_SCALE, 1f).coerceIn(MIN_SCALE, MAX_SCALE))
        private set

    /** Makes a chat's text one step larger (positive [steps]) or smaller; 0 puts it back to the system's size. */
    fun stepTranscriptScale(steps: Int) {
        val scale = if (steps == 0) 1f else (transcriptScale + steps * SCALE_STEP).coerceIn(MIN_SCALE, MAX_SCALE)
        stored.edit { putFloat(TRANSCRIPT_SCALE, scale) }
        transcriptScale = scale
    }

    /** The app's screens are behind the phone's fingerprint, face or screen lock. */
    var appLock: Boolean by mutableStateOf(stored.getBoolean(APP_LOCK, false))
        private set

    fun useAppLock(enabled: Boolean) {
        if (enabled == appLock) return
        stored.edit { putBoolean(APP_LOCK, enabled) }
        appLock = enabled
        if (enabled) ChatNotifications.privacyTightened(application)
    }

    /** How long the app may be away before it locks, in seconds; 0 locks at once. */
    var lockAfterSeconds: Int by mutableIntStateOf(stored.getInt(LOCK_AFTER, 60))
        private set

    fun lockAfter(seconds: Int) {
        stored.edit { putInt(LOCK_AFTER, seconds) }
        lockAfterSeconds = seconds
    }

    /** With the app lock on: notifications name the dashboard and say there is something, and no more. */
    var hideNotificationText: Boolean by mutableStateOf(stored.getBoolean(HIDE_NOTIFICATIONS, true))
        private set

    fun hideNotifications(hide: Boolean) {
        if (hide == hideNotificationText) return
        stored.edit { putBoolean(HIDE_NOTIFICATIONS, hide) }
        hideNotificationText = hide
        if (appLock && hide) ChatNotifications.privacyTightened(application)
    }

    /** With several dashboards saved: show the list at start and connect to none until one is picked. */
    var askAtLaunch: Boolean by mutableStateOf(stored.getBoolean(ASK_AT_LAUNCH, false))
        private set

    fun askWhichAtLaunch(enabled: Boolean) {
        stored.edit { putBoolean(ASK_AT_LAUNCH, enabled) }
        askAtLaunch = enabled
    }

    private companion object {
        const val WELCOME_FINISHED = "welcome_finished"
        const val MINIMAL = "interface_minimal"
        const val MINIMAL_TARGET = "minimal_target"
        const val SHOWN_BOARD = "shown_board"
        const val RECENT_SEEN = "recent_seen"
        const val PALETTE = "palette"
        const val CUSTOM_HUE = "palette_custom_hue"
        const val APPEARANCE = "appearance"
        const val NIGHT_SWITCH = "night_switch"
        const val COLOR_MODE = "color_mode"
        const val NIGHT_APPEARANCE = "night_appearance"
        const val NIGHT_ENDS = 7
        const val NIGHT_BEGINS = 19
        const val ASK_AT_LAUNCH = "ask_at_launch"
        const val APP_LOCK = "app_lock"
        const val LOCK_AFTER = "lock_after_seconds"
        const val HIDE_NOTIFICATIONS = "hide_notification_text"
        const val NOTIFICATION_OFFER_SEEN = "notification_offer_seen"
        const val BACKGROUND_CHECKS = "background_checks"
        const val CHECKS_CHOSEN = "background_checks_chosen"
        const val PUSH_COVERS = "push_covers"
        const val TITLES_OUTSIDE = "titles_outside"
        const val TRANSCRIPT_SCALE = "transcript_scale"
        const val MIN_SCALE = 0.85f
        const val MAX_SCALE = 1.6f
        const val SCALE_STEP = 0.15f
    }
}

private const val WORK_JOBS_FROM = 100_000
private const val WORK_JOBS_TO = 200_000

/** The app's long-lived objects, created once per process. What belongs to one dashboard is in its [Dashboard]. */
class AppContainer(context: Context) {
    /** For work that must outlive a screen, such as revoking tokens at sign-out. */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val connectivity = context.applicationContext.getSystemService(android.net.ConnectivityManager::class.java)

    /** The connection is paid for by the megabyte. */
    fun metered(): Boolean = connectivity?.isActiveNetworkMetered == true

    private val http = newHttpClient()
    private val cacheRoot = File(context.cacheDir, "chats")
    private val sharedRoot = File(context.cacheDir, "shared-snapshots")
    private val legacyShared = File(context.cacheDir, "shared")
    private val journalRoot = File(context.noBackupFilesDir, "group-sends")
    val preferences = Preferences(context)

    /** The saved dashboards. Everything that talks to a server is reached through one of them. */
    val dashboards = Dashboards(
        store = FileDashboardStore(
            file = File(context.noBackupFilesDir, "dashboards.bin"),
            legacy = File(context.noBackupFilesDir, "session.bin"),
            sealer = KeystoreSealer(),
            newId = { UUID.randomUUID().toString() },
        ),
        baseHttp = http,
        // In the cache folder: the system may empty it, and nothing in it is needed to work. The journal of
        // messages to group chats is not: losing one of those is how a message would get posted twice.
        make = { record, store ->
            Dashboard(record, store, http, File(cacheRoot, record.id), File(journalRoot, record.id), File(sharedRoot, record.id)).also {
                connectivity?.let { manager -> it.session.networkAvailable = manager.networkAvailable() }
            }
        },
        onGone = { id ->
            ReplyWatchService.forget(context, id)
            ReportAlarms.forget(context, id)
            ChatNotifications.cancelAll(context, id)
            notificationLog.forget(id)
            // It names that dashboard's profiles.
            notifyTrace.clear()
        },
        // While its session still stands: Hermes is told to stop pushing to this phone.
        onLeaving = { push.leaving(it) },
    )

    /** The notifications this phone showed lately, for the list of them. */
    val notificationLog = me.zerot2.talaria.notify.NotificationLog(
        me.zerot2.talaria.notify.NotificationLogStore(File(context.noBackupFilesDir, "notifications.bin"), KeystoreSealer()),
        appScope,
    )

    /** What became of each notification, for finding out why one did not come. */
    val notifyTrace = me.zerot2.talaria.notify.NotifyTrace(File(context.noBackupFilesDir, "notify-trace.txt"), appScope)

    /** Real-time notifications through a distributor app, for the dashboards that have them on. */
    val push: Push = Push(
        context = context,
        dashboards = dashboards,
        store = PushStore(File(context.noBackupFilesDir, "push.bin"), KeystoreSealer()),
        scope = appScope,
        inForeground = { (context.applicationContext as? TalariaApplication)?.inForeground == true },
        trace = notifyTrace::add,
    )

    /** The gate in front of the app's screens. One for the whole app and every dashboard. */
    val appLock = AppLock({ preferences.appLock }, { preferences.lockAfterSeconds }, { SystemClock.elapsedRealtime() })

    /** The dashboard on screen, or null: none saved, none picked yet, or the list not read yet. */
    val active: Dashboard? get() = dashboards.active

    /** The dashboard on screen once the saved ones are read, if somebody is signed in to it. For what runs outside the app's own screens. */
    suspend fun signedIn(): Dashboard? {
        withTimeoutOrNull(10_000) { dashboards.state.first { it !is DashboardsState.Loading } }
        return active?.takeIf { it.session.state.value is SessionState.SignedIn }
    }

    val attachments = AttachmentPreparer(context.contentResolver)

    /** Content from other apps and from links, waiting for the chat it is meant for. */
    val inbox = Inbox()

    /** The Recent page was asked for from outside, until the Boards tab has opened it. */
    internal var recentAsked by mutableStateOf<Launch.Recent?>(null)

    /**
     * Before there could be several dashboards, what the app kept was not filed by dashboard.
     * Those files cannot be told apart (their names are hashes), so they go: one start without
     * offline content.
     */
    fun dropUnscopedFiles() {
        legacyShared.deleteRecursively()
        sharedRoot.listFiles()?.forEach { FileCache.pruneShares(it) }
        for (root in listOf(cacheRoot, journalRoot)) root.listFiles()?.filter { it.isFile }?.forEach { it.delete() }
    }
}
