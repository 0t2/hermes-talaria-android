package me.zerot2.talaria

import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.annotation.SuppressLint
import android.webkit.WebView
import androidx.activity.compose.setContent
import androidx.compose.ui.unit.dp
import androidx.core.view.allViews
import me.zerot2.talaria.ui.transcript.WebCard
import me.zerot2.talaria.ui.theme.TalariaTheme
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.core.content.FileProvider
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import me.zerot2.talaria.auth.KeystoreSealer
import me.zerot2.talaria.auth.AuthApi
import me.zerot2.talaria.auth.Saved
import me.zerot2.talaria.auth.SavedStore
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.auth.SignInFlow
import me.zerot2.talaria.chat.MediaApi
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.ui.MediaLoader
import okhttp3.OkHttpClient
import me.zerot2.talaria.chat.ASSET_HOST
import me.zerot2.talaria.chat.PageTheme
import me.zerot2.talaria.chat.agentPage
import me.zerot2.talaria.ui.transcript.drawHtmlDiagrams
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.Dispatchers
import me.zerot2.talaria.chat.mathPage
import me.zerot2.talaria.chat.mermaidPage
import me.zerot2.talaria.integration.Launch
import me.zerot2.talaria.notify.watchIntent
import me.zerot2.talaria.integration.ChatShortcuts
import me.zerot2.talaria.integration.LaunchExtras
import me.zerot2.talaria.integration.internalChatComponent
import me.zerot2.talaria.integration.chatOfShortcut
import me.zerot2.talaria.integration.parseLaunch
import me.zerot2.talaria.chat.ApprovalRequest
import me.zerot2.talaria.notify.ChatNotifications
import me.zerot2.talaria.ui.transcript.SandboxClient
import me.zerot2.talaria.ui.transcript.WebContent
import me.zerot2.talaria.ui.transcript.relative
import java.util.Locale
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.fail
import org.junit.Test
import javax.crypto.AEADBadTagException

class AndroidRuntimeTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val theme = PageTheme(false, "#111", "#444", "#35c", "#ccc", "#fff")

    @Test
    fun aResetTimeReadsInTheMiddleOfASentence() {
        // The Usage sheet puts it after "resets": the platform's own relative times begin a sentence.
        val now = 1_800_000_000_000L
        val half = now + 30 * 60_000L
        assertEquals("in 30 minutes", relative(half, now, Locale.ENGLISH))
        assertEquals("in 5 hours", relative(now + 5 * 3_600_000L, now, Locale.ENGLISH))
        assertEquals("in 30 Minuten", relative(half, now, Locale.GERMAN))
        assertEquals("dans 30 minutes", relative(half, now, Locale.FRENCH))
        assertEquals("tra 30 minuti", relative(half, now, Locale.ITALIAN))
        assertEquals("em 30 minutos", relative(half, now, Locale.forLanguageTag("pt-BR")))
        assertTrue(relative(half, now, Locale.forLanguageTag("es")).first().isLowerCase())
    }

    @Test
    fun stagedPictureIsVisibleOnlyInItsChat() {
        val http = OkHttpClient()
        val auth = AuthApi(http)
        val store = object : SavedStore {
            override fun read() = Saved()
            override fun write(saved: Saved) = Unit
        }
        val session = Session(auth, store, SignInFlow(auth))
        fun loader(profile: String) = MediaLoader(MediaApi(DashboardApi(http, session)) { profile }, session.pictures, profile)
        val media = loader("work")
        val path = "pictures/plot.png"
        val first = android.graphics.Bitmap.createBitmap(1, 1, android.graphics.Bitmap.Config.ARGB_8888)
        val second = android.graphics.Bitmap.createBitmap(2, 2, android.graphics.Bitmap.Config.ARGB_8888)
        media.remember(path, first, "first")
        media.remember(path, second, "second")
        assertTrue(media.forSession("first").cached(path)?.asAndroidBitmap() === first)
        assertTrue(media.forSession("second").cached(path)?.asAndroidBitmap() === second)
        assertEquals(null, media.cached(path))
        assertTrue(loader("work").forSession("first").cached(path)?.asAndroidBitmap() === first)
        assertEquals(null, loader("home").forSession("first").cached(path))
        kotlinx.coroutines.runBlocking { session.signOut() }
        assertEquals(null, media.forSession("first").cached(path))
        media.remember(path, first, "first")
        assertEquals(null, media.forSession("first").cached(path))
    }

    @Test
    fun secureWindowStaysProtectedUntilItsLastOwnerLeaves() {
        instrumentation.runOnMainSync {
            val window = android.app.Dialog(instrumentation.targetContext).window!!
            val flag = android.view.WindowManager.LayoutParams.FLAG_SECURE
            val first = me.zerot2.talaria.ui.protectWindow(window)
            val second = me.zerot2.talaria.ui.protectWindow(window)
            first()
            assertTrue(window.attributes.flags and flag != 0)
            second()
            assertEquals(0, window.attributes.flags and flag)
            window.addFlags(flag)
            me.zerot2.talaria.ui.protectWindow(window).invoke()
            assertTrue(window.attributes.flags and flag != 0)
        }
    }

    @Test
    fun replyWatchOpensOnlyTheIntendedTargetOrTheRunningList() {
        val context = instrumentation.targetContext
        val chat = Launch.Chat("session", "Trip plans", "work", dashboard = "office")
        val open = watchIntent(context, chat)
        assertEquals(chat, parseLaunch(context, open))
        for (other in listOf(chat.copy(dashboard = "home"), chat.copy(profile = "other"),
            chat.copy(room = true, profile = null), chat.copy(id = "other"))) {
            val intent = watchIntent(context, other)
            assertFalse(open.filterEquals(intent))
            assertEquals(other, parseLaunch(context, intent))
        }
        val list = watchIntent(context, null)
        assertFalse(open.filterEquals(list))
        assertTrue(parseLaunch(context, list) is Launch.Running)
        assertEquals(null, parseLaunch(context, list.setClass(context, MainActivity::class.java)))
    }

    @Test
    fun onlyThePrivateEntryPointAcceptsNotificationRouting() {
        val context = instrumentation.targetContext
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("talaria://chat/session"), context, MainActivity::class.java)
            .putExtra(LaunchExtras.CHAT, "session")
            .putExtra(LaunchExtras.TITLE, "Trip plans")
            .putExtra(LaunchExtras.PROFILE, "work")
            .putExtra(LaunchExtras.DASHBOARD, "office")
        intent.putExtra(LaunchExtras.REPLY, true)
        assertEquals(Launch.Chat("session"), parseLaunch(context, intent))
        val component = internalChatComponent(context)
        @Suppress("DEPRECATION")
        val info = context.packageManager.getActivityInfo(component, 0)
        assertFalse(info.exported)
        assertEquals(MainActivity::class.java.name, info.targetActivity)
        assertEquals(Launch.Chat("session", "Trip plans", "work", dashboard = "office"),
            parseLaunch(context, intent.setComponent(component)))
        assertEquals(Launch.Chat("session", "Trip plans", "work", dashboard = "office", reply = true),
            parseLaunch(context, intent.setData(null)))
        val report = Intent().setComponent(component)
            .putExtra(LaunchExtras.REPORT, "run-2")
            .putExtra(LaunchExtras.PROFILE, "work")
            .putExtra(LaunchExtras.DASHBOARD, "office")
        assertEquals(Launch.Report("run-2", profile = "work", dashboard = "office"), parseLaunch(context, report))
        val shortcut = parseLaunch(context, ChatShortcuts.chatIntent(context, "profile A", "session", "Trip plans")) as Launch.Chat
        assertEquals("session", chatOfShortcut(requireNotNull(shortcut.shortcut), "profile A"))
        assertEquals(null, chatOfShortcut(requireNotNull(shortcut.shortcut), "profile B"))
    }

    @Test
    fun savedSessionCiphertextCanBeReopenedAndRejectsCorruption() {
        val sample = "synthetic session".encodeToByteArray()
        val sealer = KeystoreSealer()
        val first = sealer.seal(sample)
        assertFalse(first.contentEquals(sealer.seal(sample)))
        assertArrayEquals(sample, KeystoreSealer().open(first))
        first[first.lastIndex] = (first.last().toInt() xor 1).toByte()
        assertThrows(AEADBadTagException::class.java) { sealer.open(first) }
    }

    @Test
    fun androidCreatesEveryNotificationChannel() {
        val manager = instrumentation.targetContext.getSystemService(NotificationManager::class.java)
        assertEquals(NotificationManager.IMPORTANCE_DEFAULT, manager.getNotificationChannel(ChatNotifications.CHANNEL_REPLIES).importance)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, manager.getNotificationChannel(ChatNotifications.CHANNEL_REQUESTS).importance)
        assertEquals(NotificationManager.IMPORTANCE_LOW, manager.getNotificationChannel(ChatNotifications.CHANNEL_WATCHING).importance)
    }

    @Test
    fun whatWaitsForTheUserGoesOnItsOwnChannelAndAReplyDoesNot() {
        val context = instrumentation.targetContext
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 33) instrumentation.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        val dashboard = "qa-request-channel"
        fun channelOf(chat: String, room: Boolean = false): String? {
            repeat(50) {
                manager.activeNotifications.firstOrNull { it.tag == ChatNotifications.notificationTag(dashboard, chat, "", room) }
                    ?.let { return it.notification.channelId }
                Thread.sleep(100)
            }
            return null
        }
        try {
            ChatNotifications.post(context, dashboard, "reply", "Reply", "done", profile = "")
            assertEquals(ChatNotifications.CHANNEL_REPLIES, channelOf("reply"))
            ChatNotifications.postRequest(context, dashboard, "asks", "Asks", "",
                ApprovalRequest("r1", "Q1", "command", "ls", "", listOf("once", "deny")))
            assertEquals(ChatNotifications.CHANNEL_REQUESTS, channelOf("asks"))
            ChatNotifications.post(context, dashboard, "room", "Room", "waits", room = true, needsAnswer = true)
            assertEquals(ChatNotifications.CHANNEL_REQUESTS, channelOf("room", room = true))
        } finally { ChatNotifications.cancelAll(context, dashboard) }
    }

    @Test
    fun answeringTheAgentFromANotificationNeedsTheLockAndRefusingACommandDoesNot() {
        // Before Android 12 a notification's button cannot ask for the lock.
        if (Build.VERSION.SDK_INT < 31) return
        val context = instrumentation.targetContext
        val manager = context.getSystemService(NotificationManager::class.java)
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        val dashboard = "qa-request-lock"
        fun actionsOf(chat: String): List<Notification.Action> {
            repeat(50) {
                manager.activeNotifications.firstOrNull { it.tag == ChatNotifications.notificationTag(dashboard, chat, "", false) }
                    ?.let { return it.notification.actions.orEmpty().toList() }
                Thread.sleep(100)
            }
            error("Android did not post the QA notification")
        }
        val question = me.zerot2.talaria.chat.ClarifyQuestion("q", "Which branch?", listOf("main", "develop"), multiSelect = false)
        try {
            ChatNotifications.postRequest(context, dashboard, "command", "Asks", "",
                ApprovalRequest("r1", "Q1", "command", "ls", "", listOf("once", "deny")))
            val deny = context.getString(R.string.approval_deny)
            val command = actionsOf("command")
            assertEquals(2, command.size)
            assertEquals(listOf(deny), command.filterNot { it.isAuthenticationRequired }.map { it.title.toString() })

            ChatNotifications.postRequest(context, dashboard, "choice", "Asks", "",
                me.zerot2.talaria.chat.ClarifyRequest("c1", listOf(question)))
            val choice = actionsOf("choice")
            assertEquals(listOf("main", "develop"), choice.map { it.title.toString() })
            assertTrue(choice.all { it.isAuthenticationRequired })

            ChatNotifications.postRequest(context, dashboard, "typed", "Asks", "",
                me.zerot2.talaria.chat.ClarifyRequest("c2", listOf(question.copy(choices = emptyList()))))
            val typed = actionsOf("typed").single()
            assertTrue(typed.remoteInputs.single().allowFreeFormInput)
            assertTrue(typed.isAuthenticationRequired)
        } finally { ChatNotifications.cancelAll(context, dashboard) }
    }
    @Test
    fun whereAButtonCannotAskForTheLockAQuestionsAnswersAreNotOnItsNotification() {
        // From Android 12 on the buttons are there and ask for the lock: the test above.
        if (Build.VERSION.SDK_INT >= 31) return
        val context = instrumentation.targetContext
        val manager = context.getSystemService(NotificationManager::class.java)
        val prefs = (context.applicationContext as TalariaApplication).container.preferences
        val locked = prefs.appLock
        val dashboard = "qa-request-no-lock"
        fun actionsOf(chat: String): List<Notification.Action> {
            repeat(50) {
                manager.activeNotifications.firstOrNull { it.tag == ChatNotifications.notificationTag(dashboard, chat, "", false) }
                    ?.let { return it.notification.actions.orEmpty().toList() }
                Thread.sleep(100)
            }
            error("Android did not post the QA notification")
        }
        val question = me.zerot2.talaria.chat.ClarifyQuestion("q", "Which branch?", listOf("main", "develop"), multiSelect = false)
        try {
            // With the app lock on no notification has a button, and the test would say nothing.
            prefs.useAppLock(false)
            ChatNotifications.postRequest(context, dashboard, "choice", "Asks", "",
                me.zerot2.talaria.chat.ClarifyRequest("c1", listOf(question)))
            assertEquals(emptyList<String>(), actionsOf("choice").map { it.title.toString() })

            ChatNotifications.postRequest(context, dashboard, "command", "Asks", "",
                ApprovalRequest("r1", "Q1", "command", "ls", "", listOf("once", "deny")))
            assertEquals(listOf(context.getString(R.string.approval_deny)), actionsOf("command").map { it.title.toString() })

            ChatNotifications.postRequest(context, dashboard, "typed", "Asks", "",
                me.zerot2.talaria.chat.ClarifyRequest("c2", listOf(question.copy(choices = emptyList()))))
            assertTrue(actionsOf("typed").single().remoteInputs.single().allowFreeFormInput)
        } finally { ChatNotifications.cancelAll(context, dashboard); prefs.useAppLock(locked) }
    }

    @Test
    fun aChatsNotificationTellsWhetherItAsksOrOnlyReports() {
        val context = instrumentation.targetContext
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 33) instrumentation.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        val dashboard = "qa-shown"
        val tag = ChatNotifications.notificationTag(dashboard, "chat", "", false)
        fun active() = manager.activeNotifications.filter { it.tag == tag }
        fun shownId(channel: String): Int {
            repeat(50) {
                active().singleOrNull()?.takeIf { it.notification.channelId == channel }?.let { return it.id }
                Thread.sleep(100)
            }
            error("Expected one $channel notification for $tag, found ${active().map { it.notification.channelId }}")
        }
        try {
            assertEquals(null, ChatNotifications.shown(context, dashboard, "chat", ""))
            ChatNotifications.post(context, dashboard, "chat", "Chat", "done", profile = "")
            val replyId = shownId(ChatNotifications.CHANNEL_REPLIES)
            val reply = ChatNotifications.shown(context, dashboard, "chat", "")
            assertEquals(false, reply?.asks)
            assertTrue(reply!!.ageMillis in 0 until 60_000)
            // Android must see a new key when the chat moves to another channel.
            ChatNotifications.postRequest(context, dashboard, "chat", "Chat", "",
                ApprovalRequest("r1", "Q1", "command", "ls", "", listOf("once", "deny")))
            assertTrue(replyId != shownId(ChatNotifications.CHANNEL_REQUESTS))
            assertEquals(true, ChatNotifications.shown(context, dashboard, "chat", "")?.asks)
            ChatNotifications.post(context, dashboard, "chat", "Chat", "done after all", profile = "")
            assertEquals(replyId, shownId(ChatNotifications.CHANNEL_REPLIES))
            assertEquals(false, ChatNotifications.shown(context, dashboard, "chat", "")?.asks)
            assertEquals("another profile's chat of the same id is another notification", null, ChatNotifications.shown(context, dashboard, "chat", "work"))
        } finally { ChatNotifications.cancelAll(context, dashboard) }
    }

    @Test
    fun eachDashboardsSingleItemSummaryUsesItsOwnTapAction() {
        val context = instrumentation.targetContext
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 33) instrumentation.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        val items = mapOf(
            "qa-report" to ChatNotifications.reportTag("qa-report", "writer", "same"),
            "qa-room" to ChatNotifications.notificationTag("qa-room", "same", "", true),
            "qa-request" to ChatNotifications.notificationTag("qa-request", "same", "writer", false),
        )
        try {
            ChatNotifications.postReport(context, "qa-report", "writer", "same", "Report", "Done")
            ChatNotifications.post(context, "qa-room", "same", "Room", "Reply", room = true)
            ChatNotifications.post(context, "qa-request", "same", "Request", "Waiting", profile = "writer", needsAnswer = true)
            fun matches(): Boolean {
                val taps = manager.activeNotifications.associate { it.tag to it.notification.contentIntent }
                return items.all { (dashboard, tag) ->
                    taps[tag] != null && taps[tag] == taps["${ChatNotifications.SUMMARY_TAG}:$dashboard"]
                }
            }
            repeat(50) { if (matches()) return else Thread.sleep(100) }
            assertTrue(matches())
        } finally {
            items.keys.forEach { ChatNotifications.cancelAll(context, it) }
        }
    }

    @Test
    fun sameChatAcrossProfilesRetainsSeparateNotificationsAndActions() {

        val context = instrumentation.targetContext
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 33) instrumentation.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        val prefs = (context.applicationContext as TalariaApplication).container.preferences
        val locked = prefs.appLock
        val dashboard = "qa-profile-notifications"
        fun tag(profile: String) = ChatNotifications.notificationTag(dashboard, "same", profile, false)
        fun shown() = manager.activeNotifications.associateBy { it.tag }
        fun await(condition: () -> Boolean) {
            repeat(50) { if (condition()) return else Thread.sleep(100) }
            assertTrue(condition())
        }
        try {
            prefs.useAppLock(false)
            for (profile in listOf("alice", "bob")) ChatNotifications.post(context, dashboard, "same", profile, "reply", profile)
            await { tag("alice") in shown() && tag("bob") in shown() }
            val first = shown().getValue(tag("alice")).notification
            val second = shown().getValue(tag("bob")).notification
            assertTrue(first.contentIntent != second.contentIntent)
            assertTrue(first.actions.last().actionIntent != second.actions.last().actionIntent)
            ChatNotifications.cancel(context, dashboard, "same", "alice")
            await { tag("alice") !in shown() }
            assertTrue(tag("bob") in shown())
        } finally { ChatNotifications.cancelAll(context, dashboard); prefs.useAppLock(locked) }
    }

    @Test
    fun lockedNotificationsHideTheChatAndRemoveQuickActions() {
        val context = instrumentation.targetContext
        if (Build.VERSION.SDK_INT >= 33) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        }
        val prefs = (context.applicationContext as TalariaApplication).container.preferences
        val originalLock = prefs.appLock
        val originalHide = prefs.hideNotificationText
        val manager = context.getSystemService(NotificationManager::class.java)
        val title = "QA private title"
        val body = "QA private message"
        val tag = "qa-notification"
        fun notification(chat: String): Notification {
            ChatNotifications.post(context, tag, chat, title, body)
            repeat(50) {
                manager.activeNotifications.firstOrNull { it.tag == ChatNotifications.notificationTag(tag, chat, "", false) }?.let { return it.notification }
                Thread.sleep(100)
            }
            error("Android did not post the QA notification")
        }
        try {
            prefs.useAppLock(false)
            val visible = notification("unlocked")
            val reply = visible.actions.single { action -> action.remoteInputs?.any { it.resultKey == ChatNotifications.KEY_ANSWER } == true }
            assertTrue(reply.remoteInputs.single().allowFreeFormInput)
            assertTrue(visible.actions.any { it.title == context.getString(R.string.notify_action_read) })
            if (Build.VERSION.SDK_INT >= 31) assertTrue(reply.isAuthenticationRequired)
            prefs.hideNotifications(true)
            prefs.useAppLock(true)
            val locked = notification("locked")
            assertFalse(manager.activeNotifications.any { it.tag == ChatNotifications.notificationTag(tag, "unlocked", "", false) })
            assertEquals(true, locked.actions.isNullOrEmpty())
            assertEquals(null, locked.shortcutId)
            val extras = locked.extras
            assertFalse(extras.getCharSequence(Notification.EXTRA_TITLE).toString().contains(title))
            assertFalse(extras.getCharSequence(Notification.EXTRA_TEXT).toString().contains(body))
            assertFalse(extras.getCharSequence(Notification.EXTRA_TEXT).isNullOrBlank())
        } finally {
            ChatNotifications.cancelAll(context, tag)
            prefs.hideNotifications(originalHide)
            prefs.useAppLock(originalLock)
        }
    }

    @Test
    fun filesForTheCameraAndShareSheetRoundTripThroughContentUris() {
        val context = instrumentation.targetContext
        val sample = "content URI sample".encodeToByteArray()
        val authority = context.packageName + ".files"
        assertThrows(IllegalArgumentException::class.java) {
            FileProvider.getUriForFile(context, authority, File(context.cacheDir, "shared/legacy.jpg"))
        }
        for (directory in listOf("camera", "shared-snapshots")) {
            val folder = File(context.cacheDir, directory).also { it.mkdirs() }
            val file = File.createTempFile("qa-", ".jpg", folder)
            try {
                val uri = FileProvider.getUriForFile(context, authority, file)
                context.contentResolver.openOutputStream(uri)!!.use { it.write(sample) }
                assertArrayEquals(sample, context.contentResolver.openInputStream(uri)!!.use { it.readBytes() })
            } finally {
                file.delete()
            }
        }
    }

    @Test
    fun bundledKatexProducesMathMarkup() {
        rendered(mathPage("x^2", theme), "document.querySelector('.katex math msup') !== null")
    }

    @Test
    fun mermaidReportsItsResultToTheNativeCard() {
        // The stock API 28 image ships Chromium 66. It cannot parse the bundled Mermaid library.
        // That WebView must finish with an error so the native card can show the diagram source.
        val chromium = WebView.getCurrentWebViewPackage()?.versionName?.substringBefore('.')
        if (chromium == "66") {
            rendered(mermaidPage("graph LR\nA[Alpha] --> B[Beta]", theme),
                "window.__done === true && typeof mermaid === 'undefined' && /mermaid/.test(window.__error) && !document.querySelector('#out svg')")
            return
        }
        rendered(mermaidPage("graph LR\nA[Alpha] --> B[Beta]", theme),
            "Array.from(document.querySelectorAll('#out svg .node')).length === 2 && document.querySelector('#out svg').textContent.includes('Beta')")
    }

    @Test
    @SuppressLint("SetJavaScriptEnabled")
    fun htmlDiagramsRenderOfflineWithoutReplacingTheLegendOrExistingSvg() {
        val html = agentPage("""
            <p id="legend">Legend</p>
            <script src="https://cdn.example.org/mermaid.min.js"></script>
            <pre class="mermaid">flowchart TD
              A[規劃&lt;br/&gt;方向] --&gt; B[實作]:::team
              classDef team fill:#10b981</pre>
            <div class="mermaid">invalid diagram</div>
            <pre><code class="language-mermaid">sequenceDiagram
              Alice-&gt;&gt;Bob: Ready</code></pre>
            <pre class="mermaid"><svg id="original"></svg></pre>
            <pre id="snippet">print(123)</pre>
        """.trimIndent(), theme)
        val ready = CompletableFuture<Unit>()
        lateinit var view: WebView
        instrumentation.runOnMainSync {
            view = WebView(instrumentation.targetContext)
            view.settings.javaScriptEnabled = true
            view.settings.allowFileAccess = false
            view.settings.blockNetworkLoads = true
            val content = WebContent(html, own = false)
            view.tag = content
            view.webViewClient = SandboxClient(content, null, onLoaded = { ready.complete(Unit) }) {}
            view.loadDataWithBaseURL(null, html, "text/html", "utf-8", null)
        }
        try {
            ready.get(20, TimeUnit.SECONDS)
            val sources = runBlocking(Dispatchers.Main) { view.drawHtmlDiagrams() }
            assertEquals(3, sources.size)
            assertTrue(sources.first().contains("方向] --> B"))
            val old = WebView.getCurrentWebViewPackage()?.versionName?.startsWith("66.") == true
            val condition = if (old) {
                "document.querySelectorAll('[data-talaria-chart=failed] pre').length === 3"
            } else {
                "document.querySelectorAll('[data-talaria-chart=drawn] > svg').length === 2 && " +
                    "document.querySelectorAll('.mermaid svg .node').length === 2 && " +
                    "document.querySelector('[data-talaria-chart=failed] pre').textContent === 'invalid diagram'"
            }
            checkDom(view, "document.getElementById('legend').textContent === 'Legend' && " +
                "document.getElementById('original') !== null && document.getElementById('snippet').textContent === 'print(123)' && " +
                "window.origin === 'null' && " + condition)
        } finally {
            instrumentation.runOnMainSync { view.destroy() }
        }
    }

    @Test
    fun inlineHtmlCardDrawsFlowchartAndKeepsPageOffline() {
        val context = instrumentation.targetContext
        val activity = instrumentation.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val html = agentPage("""
            <p>Legend</p>
            <script src="https://cdn.example.org/mermaid.min.js"></script>
            <pre class="mermaid">flowchart TD
              A[Plan] --> B{Review}
              B -- Yes --> C[Deliver]:::team
              B -- No --> A
              classDef team fill:#10b981
            </pre>
        """.trimIndent(), theme)
        val content = WebContent(html, own = false)
        try {
            instrumentation.runOnMainSync {
                activity.setContent { TalariaTheme { WebCard(content, 440.dp, {}, {}) } }
            }
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
            var page: WebView? = null
            while (page == null && System.nanoTime() < deadline) {
                instrumentation.runOnMainSync {
                    page = activity.window.decorView.allViews.filterIsInstance<WebView>().firstOrNull { it.tag === content }
                }
                if (page == null) Thread.sleep(80)
            }
            val view = checkNotNull(page)
            instrumentation.runOnMainSync { assertTrue(view.settings.blockNetworkLoads) }
            if (WebView.getCurrentWebViewPackage()?.versionName?.startsWith("66.") == true) {
                checkDom(view, "document.querySelector('[data-talaria-chart=failed] pre') !== null")
            } else {
                checkDom(view, "document.querySelectorAll('.mermaid svg .node').length === 3 && " +
                    "document.querySelector('.mermaid svg').getBoundingClientRect().width > 0 && " +
                    "getComputedStyle(document.querySelector('.mermaid pre')).display === 'none'")
            }
        } finally {
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun rendered(html: String, condition: String) {
        lateinit var view: WebView
        instrumentation.runOnMainSync {
            view = WebView(instrumentation.targetContext)
            view.settings.javaScriptEnabled = true
            view.settings.allowFileAccess = false
            view.webViewClient = SandboxClient(WebContent(html, own = true), dashboardHost = null) {}
            view.loadDataWithBaseURL("https://$ASSET_HOST/", html, "text/html", "utf-8", null)
        }
        try {
            checkDom(view, condition)
        } finally {
            instrumentation.runOnMainSync { view.destroy() }
        }
    }

    private fun checkDom(view: WebView, condition: String) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20)
        while (System.nanoTime() < deadline) {
            val value = CompletableFuture<String>()
            instrumentation.runOnMainSync { view.evaluateJavascript(condition) { value.complete(it) } }
            if (value.get(5, TimeUnit.SECONDS) == "true") return
            Thread.sleep(150)
        }
        fail("Android WebView did not render the expected DOM: $condition")
    }
}
