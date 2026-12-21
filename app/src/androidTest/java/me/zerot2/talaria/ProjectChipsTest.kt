package me.zerot2.talaria

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Build
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.graphics.asImageBitmap
import androidx.core.view.drawToBitmap
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import me.zerot2.talaria.chat.SessionRow
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.auth.Saved
import me.zerot2.talaria.auth.SavedStore
import me.zerot2.talaria.management.InboxEntry
import me.zerot2.talaria.management.InboxPage
import me.zerot2.talaria.management.InboxService
import me.zerot2.talaria.ui.management.ScheduledInboxPanel
import me.zerot2.talaria.ui.management.ScheduledInboxScreen
import me.zerot2.talaria.bots.Bot
import me.zerot2.talaria.ui.bots.AgentFeedState
import me.zerot2.talaria.ui.bots.BOTS_CACHE_KEY
import me.zerot2.talaria.ui.bots.BotsScreen
import me.zerot2.talaria.ui.bots.BotsViewModel
import me.zerot2.talaria.ui.navigation.rosterViewModel
import me.zerot2.talaria.ui.bots.BotsContent
import me.zerot2.talaria.ui.bots.BotsState
import me.zerot2.talaria.ui.bots.TopicPage
import me.zerot2.talaria.ui.bots.RetryPhase
import me.zerot2.talaria.ui.bots.TopicRetry
import me.zerot2.talaria.ui.bots.TopicRetryStatus
import me.zerot2.talaria.ui.bots.FeedHeader
import me.zerot2.talaria.ui.bots.FeedActions
import me.zerot2.talaria.ui.chats.ChatFilter
import me.zerot2.talaria.ui.chats.ChatListActions
import me.zerot2.talaria.ui.chats.ChatListContent
import me.zerot2.talaria.ui.chats.ChatListState
import me.zerot2.talaria.ui.chats.ChatProject
import me.zerot2.talaria.ui.chats.ProjectAction
import me.zerot2.talaria.ui.chats.ProjectFilter
import me.zerot2.talaria.ui.components.BotChoices
import me.zerot2.talaria.ui.theme.TalariaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The project chips over the chat list: placeholders until the projects are read, the default project first,
 * choosing one filters the list in place, and the menu edits it. The portrait at the top right switches the bot.
 */
class ProjectChipsTest {
    private val test = InstrumentationRegistry.getInstrumentation()
    private val context = test.targetContext

    private val made = ChatProject("p1", "Talaria", path = "/work/talaria", sessionCount = 1)
    private val found = ChatProject("auto:/work/blog", "blog", path = "/work/blog", isAuto = true, sessionCount = 1)
    private val none = ChatProject("__no_project__", "Home", isNoProject = true, sessionCount = 1)

    @Test fun inboxFilterHidesRepeatedOwnerUntilExpanded() {
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val automation = test.uiAutomation
        val flags = automation.serviceInfo.flags
        val all = mutableStateOf(true)
        try {
            automation.serviceInfo = automation.serviceInfo.apply {
                this.flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            test.runOnMainSync { activity.setContent {
                TalariaTheme {
                    androidx.compose.material3.Surface(Modifier.statusBarsPadding()) {
                        me.zerot2.talaria.ui.management.InboxReport(
                            InboxEntry("run", "same", "Daily", "Summary", 100.0, false, true),
                            "alice", false, { "Alice report" }, {}, false, null, {}, {}, showSource = all.value,
                        )
                    }
                }
            } }
            await("Owner in combined inbox") { find("@alice") != null }
            test.runOnMainSync { all.value = false }
            await("Filtered preview") { find("@alice") == null && find("Summary") != null }
            click(context.getString(R.string.report_more))
            await("Expanded owner") { find("@alice") != null && find("Alice report") != null }
        } finally {
            automation.serviceInfo = automation.serviceInfo.apply { this.flags = flags }
            test.runOnMainSync { activity.finish() }
        }
    }

    @Test fun minimalBellOpensOnlyTheChosenRunAndClearsTheNumberWhenRead() {
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val saved = Saved(id = "bell-test")
        val store = object : SavedStore {
            override fun read() = saved
            override fun write(saved: Saved) = Unit
        }
        val folder = java.io.File(context.cacheDir, "bell-test")
        val dash = Dashboard(saved, store, me.zerot2.talaria.net.newHttpClient(), folder, folder)
        val grouped = mutableStateOf(true)
        val count = mutableStateOf(3)
        val open = mutableStateOf<String?>(null)
        val readId = AtomicReference<String>()
        val service = object : InboxService {
            override suspend fun list(limit: Int): InboxPage {
                fun run(id: String) = InboxEntry(id, "same", "Nightly", "Preview $id", 100.0, false, readId.get() != id)
                return InboxPage(listOf(run("latest"), run("older")), if (readId.get() == null) 2 else 1)
            }
            override suspend fun mark(id: String, read: Boolean) {
                check(read && id == "older")
                readId.set(id)
            }
            override suspend fun report(id: String, dashboardHistory: suspend (String) -> String?) = "Full report $id"
        }
        val automation = test.uiAutomation
        val flags = automation.serviceInfo.flags
        try {
            automation.serviceInfo = automation.serviceInfo.apply {
                this.flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            test.runOnMainSync { activity.setContent {
                TalariaTheme {
                    val id = open.value
                    if (id == null) {
                        val actions = FeedActions(dash, grouped.value, { grouped.value = it }, count.value, count.value > 0,
                            { open.value = "older" }, {}, {}, { _, _ -> })
                        androidx.compose.material3.Surface(Modifier.statusBarsPadding()) {
                            androidx.compose.runtime.CompositionLocalProvider(
                                me.zerot2.talaria.ui.navigation.LocalMinimalMode provides true,
                            ) { FeedHeader(actions, null, {}, {}) }
                        }
                    } else ScheduledInboxScreen("Alice", emptyList(), {}, { open.value = null }, { open.value = null }) {
                        ScheduledInboxPanel(service, { null }, profile = "alice", open = id, fill = true, openChat = { _, _ -> })
                    }
                }
            } }
            val badge = context.resources.getQuantityString(R.plurals.notify_summary, 3, 3)
            await("Initial count on Agents") { find(badge) != null }
            assertTrue(find(context.getString(R.string.chats_needs_you)) == null)
            assertTrue(find(context.getString(R.string.chat_new)) == null)
            assertTrue(find(context.getString(R.string.work_search)) != null)
            click(context.getString(R.string.feed_agents))
            click(context.getString(R.string.feed_recent))
            await("Recent chats") { !grouped.value && find(badge) != null }
            click(badge)
            await("The intended run alone") { readId.get() == "older" && find("Full report older") != null }
            assertTrue(find("@alice") != null)
            assertTrue(find("Full report latest") == null && find("Preview latest") == null)
            test.runOnMainSync { open.value = "absent" }
            await("An unlisted report is fetched directly") { find("Full report absent") != null }
            assertEquals("older", readId.get())
            assertTrue(find("Nightly") == null)
            test.runOnMainSync { count.value = 0 }
            click(context.getString(R.string.action_back))
            await("No stale number") { find(context.getString(R.string.notifications_title)) != null && find(badge) == null }
        } finally {
            automation.serviceInfo = automation.serviceInfo.apply { this.flags = flags }
            test.runOnMainSync { activity.finish() }
        }
    }

    @Test fun topicRetryShowsProgressThenOffersAnotherAttemptOrConfirmsSuccess() {
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val retry = TopicRetry()
        val button = context.getString(R.string.feed_topics) + " · " + context.getString(R.string.action_retry)
        fun expect(label: Int) = await(context.getString(label)) { find(context.getString(label)) != null }
        fun advance(phase: RetryPhase) = test.runOnMainSync { retry.progress(retry.request, phase) }
        val automation = test.uiAutomation
        val flags = automation.serviceInfo.flags
        try {
            automation.serviceInfo = automation.serviceInfo.apply {
                this.flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            test.runOnMainSync { activity.setContent {
                TalariaTheme {
                    androidx.compose.foundation.layout.Box(Modifier.statusBarsPadding()) { TopicRetryStatus(retry) }
                }
            } }
            click(button)
            expect(R.string.topics_refreshing)
            assertTrue(clickable(button) == null)
            advance(RetryPhase.Connecting)
            expect(R.string.topics_connecting)
            advance(RetryPhase.Partial)
            expect(R.string.topics_still_partial)
            click(button)
            expect(R.string.topics_refreshing)
            advance(RetryPhase.Updated)
            expect(R.string.topics_updated)
            assertTrue(clickable(button) == null)
        } finally {
            automation.serviceInfo = automation.serviceInfo.apply { this.flags = flags }
            test.runOnMainSync { activity.finish() }
        }
    }

    @Test fun hiddenRepliesMoveBetweenShowMoreAndTheFoldControl() {
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val saved = Saved(id = "agent-unread")
        val store = object : SavedStore {
            override fun read() = saved
            override fun write(saved: Saved) = Unit
        }
        val folder = java.io.File(context.cacheDir, saved.id)
        val dash = Dashboard(saved, store, me.zerot2.talaria.net.newHttpClient(), folder, folder)
        val feed = FeedActions(dash, true, {}, 0, false, {}, {}, {}, { _, _ -> })
        val bot = Bot("alice", "Alice")
        val state = AgentFeedState()
        state.pages["alice"] = TopicPage(List(5) {
            SessionRow("id$it", title = "Topic $it", startedAt = 100.0 - it, unread = it >= 3)
        }, emptyMap(), false)
        val count = activity.getString(R.string.inbox_unread_total, 2)
        val automation = test.uiAutomation
        val flags = automation.serviceInfo.flags
        try {
            automation.serviceInfo = automation.serviceInfo.apply {
                this.flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            test.runOnMainSync { activity.setContent {
                TalariaTheme {
                    BotsContent(feedState = state, feed = feed, state = BotsState(loaded = true, bots = listOf(bot)),
                        avatars = emptyMap(), onOpen = {}, onOpenRoom = {}, onDismissError = {})
                }
            } }
            await("Hidden count") { find(count) != null || find(activity.getString(R.string.feed_topics)) != null }
            if (find(count) != null) click(activity.getString(R.string.action_collapse))
            await("Count moves to arrow") { find("2") != null && find(count) == null }
            click(activity.getString(R.string.feed_topics))
            await("Only preview rows") { find(count) != null && find("Topic 3") == null }
            click(activity.getString(R.string.action_expand))
            await("All replies visible") { find("Topic 4") != null && find(count) == null }
        } finally {
            automation.serviceInfo = automation.serviceInfo.apply { this.flags = flags }
            test.runOnMainSync { activity.finish() }
        }
    }

    @Test fun returningToAgentsKeepsTheSameGroupAndScrollOffset() {
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val saved = Saved(id = "agent-return")
        val store = object : SavedStore {
            override fun read() = saved
            override fun write(saved: Saved) = Unit
        }
        val folder = java.io.File(context.cacheDir, saved.id)
        val dash = Dashboard(saved, store, me.zerot2.talaria.net.newHttpClient(), folder, folder)
        val feed = FeedActions(dash, true, {}, 0, false, {}, {}, {}, { _, _ -> })
        val bots = (1..5).map { Bot("p$it", "Agent $it") }
        val history = bots.associate { bot ->
            bot.profile to TopicPage(List(6) {
                SessionRow("${bot.profile}-$it", title = "Chat ${bot.profile} $it", startedAt = 100.0 - it,
                    pinned = bot == bots.first() && it < 2)
            }, emptyMap(), false)
        }
        val host = object : androidx.lifecycle.LifecycleOwner {
            override val lifecycle = androidx.lifecycle.LifecycleRegistry(this)
        }
        val showing = mutableStateOf(true)
        val current = AtomicReference<BotsViewModel>()
        try {
            kotlinx.coroutines.runBlocking {
                dash.cache.write(dash.session.dataScope, BOTS_CACHE_KEY, kotlinx.serialization.builtins.ListSerializer(Bot.serializer()), bots)
            }
            test.runOnMainSync {
                // Provide the history ourselves and prevent a live refresh from racing the first frame.
                host.lifecycle.currentState = androidx.lifecycle.Lifecycle.State.CREATED
                activity.setContent {
                    TalariaTheme {
                        if (showing.value) androidx.compose.runtime.CompositionLocalProvider(
                            androidx.lifecycle.compose.LocalLifecycleOwner provides host
                        ) {
                            val model = rosterViewModel(dash)
                            androidx.compose.runtime.DisposableEffect(model) {
                                current.set(model)
                                onDispose { current.set(null) }
                            }
                            BotsScreen(feed = feed, viewModel = model, onOpen = { _, _ -> }, onOpenRoom = {})
                        }
                    }
                }
            }
            await("Roster loaded") { current.get()?.state?.loaded == true }
            val model = current.get()
            val scroll = model.listState
            fun position() = scroll.layoutInfo.visibleItemsInfo.firstOrNull()?.let { it.key to it.offset }
            test.runOnMainSync { model.feedState.pages.putAll(history) }
            await("Pins loaded") { scroll.layoutInfo.totalItemsCount == 8 }
            fun roundTrip(index: Int, key: String) {
                test.runOnMainSync { scroll.requestScrollToItem(index, 37) }
                await("Scrolled to $key") { position() == (key to -37) }
                val oldLayout = scroll.layoutInfo
                test.runOnMainSync { showing.value = false }
                await("Left for chat") { current.get() == null }
                test.runOnMainSync { showing.value = true }
                await("Feed redrawn") { current.get() != null && scroll.layoutInfo !== oldLayout }
                test.waitForIdleSync()
                assertEquals("Same history after returning from chat", key to -37, position())
            }
            roundTrip(4, "agent:p2")
            // Without pins even a group several screens down can have a small item index.
            test.runOnMainSync {
                val first = history.getValue("p1")
                model.feedState.pages["p1"] = first.copy(rows = first.rows.map { it.copy(pinned = false) })
                model.feedState.limits["p1"] = 13
            }
            await("Pins removed") { scroll.layoutInfo.totalItemsCount == 6 }
            roundTrip(2, "agent:p2")
            assertEquals(13, model.feedState.limits["p1"])
        } finally {
            test.runOnMainSync { activity.finish() }
        }
    }

    @Test fun agentIsVisibleImmediatelyBelowPinsWhenLateHistoryReordersTheFeed() {
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val saved = Saved(id = "agent-layout")
        val store = object : SavedStore {
            override fun read() = saved
            override fun write(saved: Saved) = Unit
        }
        val folder = java.io.File(context.cacheDir, saved.id)
        val dash = Dashboard(saved, store, me.zerot2.talaria.net.newHttpClient(), folder, folder)
        val feed = FeedActions(dash, true, {}, 0, false, {}, {}, {}, { _, _ -> })
        val bots = listOf(Bot("a", "Alpha"), Bot("b", "Beta"), Bot("c", "Charlie"))
        fun page(time: Double, pins: Int = 0) = TopicPage(
            List(pins + 3) { SessionRow("id$it", title = "Chat $it", startedAt = time - it, pinned = it < pins) },
            emptyMap(), false)
        val feedState = AgentFeedState().apply { pages.putAll(mapOf("a" to page(20.0, 5), "b" to page(10.0))) }
        val list = androidx.compose.foundation.lazy.LazyListState()
        val portrait = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.MAGENTA)
        }.asImageBitmap()
        try {
            test.runOnMainSync { activity.setContent {
                TalariaTheme {
                    BotsContent(feed = feed, state = BotsState(loaded = true, bots = bots), feedState = feedState,
                        avatars = mapOf("c" to portrait), listState = list, onOpen = {}, onOpenRoom = {}, onDismissError = {})
                }
            } }
            fun firstAgent() = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key.toString().startsWith("agent:") }
            // The loading indicator keeps animating until the last page arrives.
            // Wait for the initial frame with a deadline, not an idle main queue.
            val initialFrame = AtomicReference<Boolean>()
            test.runOnMainSync {
                val root = activity.findViewById<android.view.View>(android.R.id.content)
                root.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
                    override fun onPreDraw(): Boolean {
                        if (firstAgent()?.key != "agent:a") return true
                        root.viewTreeObserver.removeOnPreDrawListener(this)
                        initialFrame.set(true)
                        return true
                    }
                })
                root.invalidate()
            }
            await("Initial agent below pins") { initialFrame.get() == true }
            val visible = AtomicReference<Boolean>()
            test.runOnMainSync {
                list.dispatchRawDelta(32f)
                val root = activity.findViewById<android.view.View>(android.R.id.content)
                root.viewTreeObserver.addOnPreDrawListener(object : android.view.ViewTreeObserver.OnPreDrawListener {
                    override fun onPreDraw(): Boolean {
                        if (firstAgent()?.key != "agent:c") return true
                        root.viewTreeObserver.removeOnPreDrawListener(this)
                        // Only the newly promoted agent has a magenta avatar. Check its first frame.
                        val image = root.drawToBitmap()
                        val x = (38 * root.resources.displayMetrics.density).toInt()
                        visible.set((0 until image.height).any { image.getPixel(x, it) == Color.MAGENTA })
                        image.recycle()
                        return true
                    }
                })
                feedState.pages["c"] = page(30.0)
            }
            await("Late agent is laid out") { visible.get() != null }
            assertTrue("Agent was laid out below the pins but drawn off screen", visible.get())
        } finally {
            test.runOnMainSync { activity.finish() }
        }
    }

    @Test fun aTopicRowOpensTheNamedAgentsOwnSession() {
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val automation = test.uiAutomation
        val flags = automation.serviceInfo.flags
        val selected = AtomicReference<String>()
        val portrait = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.MAGENTA)
        }.asImageBitmap()
        val loaded = mutableStateOf(false)
        val menu = mutableStateOf(false)
        val topic = me.zerot2.talaria.ui.bots.Topic(me.zerot2.talaria.bots.Bot("alice", "Alice"),
            SessionRow("id", title = "Release design", pinned = true))
        try {
            automation.serviceInfo = automation.serviceInfo.apply {
                this.flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            test.runOnMainSync { activity.setContent {
                TalariaTheme {
                    me.zerot2.talaria.ui.bots.TopicRow(topic, nested = false, avatar = portrait.takeIf { loaded.value },
                        onMenu = { menu.value = true }) {
                        selected.set(topic.bot.profile + "/" + topic.row.id)
                    }
                    if (menu.value) me.zerot2.talaria.ui.chats.ChatActionMenu(topic.row,
                        me.zerot2.talaria.ui.chats.ChatListActions(onUnread = { row, unread ->
                            selected.set("${topic.bot.profile}/${row.id}/$unread")
                        })) { menu.value = false }
                }
            } }
            await("Agent name before the portrait loads") { find("Alice") != null }
            val pin = activity.getString(R.string.chat_pinned)
            await("Pin remains accessible without a visible label") {
                find(pin)?.let { it.contentDescription?.toString() == pin && it.text?.toString() != pin } == true
            }
            test.runOnMainSync { loaded.value = true }
            // Read only this synthetic row. The portrait should replace the fallback beside the name.
            await("Agent portrait") {
                var displayed = false
                test.runOnMainSync {
                    val view = activity.findViewById<android.view.View>(android.R.id.content)
                    val image = view.drawToBitmap()
                    val x = (37 * view.resources.displayMetrics.density).toInt()
                    displayed = (0 until image.height).any { image.getPixel(x, it) == Color.MAGENTA }
                    image.recycle()
                }
                displayed
            }
            await("Long press without opening the transcript") {
                clickable("Release design")?.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK) == true
            }
            await("Copy ID available") { find(activity.getString(R.string.chat_copy_id)) != null }
            assertEquals(null, selected.get())
            click(activity.getString(R.string.chat_mark_unread))
            await("Menu bound to the original profile") { selected.get() == "alice/id/true" }
            click("Release design")
            await("Session in the right profile") { selected.get() == "alice/id" }
        } finally {
            automation.serviceInfo = automation.serviceInfo.apply { this.flags = flags }
            test.runOnMainSync { activity.finish() }
        }
    }

    @Test fun unreadFilterCanBeClearedWithoutOpeningAChat() {
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val filter = mutableStateOf<ChatFilter?>(null)
        val rows = listOf(SessionRow("a", title = "Read chat"), SessionRow("b", title = "New reply", unread = true))
        val label = context.getString(R.string.chat_unread)
        val returned = AtomicReference(false)
        val automation = test.uiAutomation
        val flags = automation.serviceInfo.flags
        try {
            automation.serviceInfo = automation.serviceInfo.apply {
                this.flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            test.runOnMainSync { activity.setContent {
                TalariaTheme {
                    ChatListContent(
                        state = ChatListState(chats = rows, loaded = true, activityFilter = filter.value),
                        onBackToFeed = { returned.set(true) },
                        actions = ChatListActions(onFilterActivity = { filter.value = it }),
                        onOpenChat = { error("A filter must not open a chat") },
                    )
                }
            } }
            await("Both chats") { find("Read chat") != null && find("New reply") != null }
            click(label)
            await("Only the unread chat") { find("Read chat") == null && find("New reply") != null }
            click(label)
            await("Filter cleared") { find("Read chat") != null }
            await("History title") { find(context.getString(R.string.feed_history)) != null }
            click(context.getString(R.string.action_back))
            await("Return to feed") { returned.get() }
        } finally {
            automation.serviceInfo = automation.serviceInfo.apply { this.flags = flags }
            test.runOnMainSync { activity.finish() }
        }
    }

    @Test fun choosingAProjectShowsItsChatsAndTheMenuEditsIt() {
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val now = System.currentTimeMillis() / 1000.0
        val inProject = SessionRow("in", title = "Project chat", lastActive = now)
        val elsewhere = SessionRow("out", title = "Other chat", lastActive = now - 10)
        val chosen = mutableStateOf<ChatProject?>(null)
        val loaded = mutableStateOf(false)
        val asked = AtomicReference<Pair<ProjectAction, String>?>(null)
        val newProject = AtomicReference(false)
        val started = AtomicInteger()
        val switched = AtomicReference<String?>(null)
        val automation = test.uiAutomation
        val flags = automation.serviceInfo.flags
        try {
            // On Android 9, window-manager updates keep accessibility's active window
            // current when an accessibility click dismisses a Compose popup.
            automation.serviceInfo = automation.serviceInfo.apply {
                this.flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            test.runOnMainSync { activity.setContent {
                TalariaTheme {
                    ChatListContent(
                        state = ChatListState(chats = listOf(inProject, elsewhere), loaded = true),
                        actions = ChatListActions(onNewChat = { started.incrementAndGet() }),
                        projects = ProjectFilter(
                            chips = if (loaded.value) listOf(made, found, none) else emptyList(),
                            defaultId = made.id,
                            selected = chosen.value,
                            chats = chosen.value?.let { listOf(inProject) },
                            onSelect = { id -> chosen.value = listOf(made, found, none).firstOrNull { it.id == id } },
                            onNew = { newProject.set(true) },
                            onAction = { action, project -> asked.set(action to project.id) },
                            loaded = loaded.value,
                        ),
                        bots = BotChoices("alice", listOf("alice", "bob"), mapOf("alice" to "Alice", "bob" to "Bob")) { switched.set(it) },
                        onOpenChat = {},
                    )
                }
            } }
            val all = context.getString(R.string.project_all)
            val loading = context.getString(R.string.projects_loading)
            val activityWindowId = waitFor("Placeholders while the projects are read") {
                activeWindowRoot()?.takeIf { findNode(it, all) != null && findNode(it, loading) != null }
            }.windowId

            fun chooseMenuItem(label: String) {
                click(label)
                await("Activity window active after choosing $label") {
                    activeWindowRoot()?.windowId == activityWindowId
                }
            }

            test.runOnMainSync { loaded.value = true }
            await("Every chat once they are") { find("Talaria") != null && find("Project chat") != null && find("Other chat") != null }
            assertTrue("No placeholders left", find(context.getString(R.string.projects_loading)) == null)
            assertTrue("The default project is marked", find(context.getString(R.string.project_default)) != null)
            // The last chips can be scrolled out of sight on a narrow screen: the row scrolls to them.
            var row = find("blog")
            while (row != null && !row.isScrollable) row = row.parent
            row?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
            await("The chats in no project have a chip of their own") { find(context.getString(R.string.project_unassigned)) != null }
            row?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)
            await("Back at the first chips") { find("Talaria") != null }

            click(context.getString(R.string.chat_new))
            await("New chat started") { started.get() == 1 }

            click("Talaria")
            await("Only the project's chats") { find("Project chat") != null && find("Other chat") == null }

            // The menu at the top right edits the chosen project.
            click(context.getString(R.string.action_more))
            await("Default can be cleared") { find(context.getString(R.string.project_default_unset)) != null }
            assertTrue(find(context.getString(R.string.project_archive_action)) != null)
            chooseMenuItem(context.getString(R.string.project_edit))
            await("Edit asked") { asked.get() == ProjectAction.Edit to "p1" }

            // A project Hermes found can only be made the default.
            click("blog")
            click(context.getString(R.string.action_more))
            await("Default offered") { find(context.getString(R.string.project_default_set)) != null }
            assertTrue("A found project cannot be edited", find(context.getString(R.string.project_edit)) == null)
            assertTrue("A found project cannot be archived", find(context.getString(R.string.project_archive_action)) == null)
            chooseMenuItem(context.getString(R.string.project_default_set))
            await("Default asked") { asked.get() == ProjectAction.SetDefault to "auto:/work/blog" }

            click(all)
            await("Every chat again") { find("Other chat") != null }
            // The + after the chips can be scrolled out of sight; the menu always has the entry.
            click(context.getString(R.string.action_more))
            chooseMenuItem(context.getString(R.string.project_new))
            await("New project asked") { newProject.get() }
            assertEquals(null, chosen.value)

            // The portrait at the top right switches the bot.
            click(context.getString(R.string.bot_switch, "Alice"))
            chooseMenuItem("Bob")
            await("Switched") { switched.get() == "bob" }
        } finally {
            automation.serviceInfo = automation.serviceInfo.apply { this.flags = flags }
            test.runOnMainSync { activity.finish() }
        }
    }

    private fun clickable(label: String): AccessibilityNodeInfo? {
        var target = find(label)
        while (target != null && !target.isClickable) target = target.parent
        return target
    }

    private fun click(label: String) {
        await(label) { clickable(label)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true }
    }

    private fun activeWindowRoot(): AccessibilityNodeInfo? {
        val automation = test.uiAutomation
        // Fetching a window root can still leave Compose descendants in the cache.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) automation.clearCache()
        return automation.windows.firstOrNull { it.isActive && it.isFocused }?.root
    }

    private fun find(text: String): AccessibilityNodeInfo? =
        findNode(activeWindowRoot(), text)

    private fun findNode(node: AccessibilityNodeInfo?, text: String): AccessibilityNodeInfo? {
        if (node == null) return null
        val matches = listOf(node.text, node.contentDescription).any { value ->
            value?.lineSequence()?.any { it == text } == true
        }
        if (node.isVisibleToUser && matches) return node
        return (0 until node.childCount).firstNotNullOfOrNull { findNode(node.getChild(it), text) }
    }

    private fun await(label: String, condition: () -> Boolean) {
        waitFor(label) { Unit.takeIf { condition() } }
    }

    private fun <T : Any> waitFor(label: String, read: () -> T?): T {
        val until = SystemClock.uptimeMillis() + 8000
        while (SystemClock.uptimeMillis() < until) {
            // The loading placeholders animate until the test supplies the projects.
            read()?.let { return it }
            SystemClock.sleep(30)
        }
        throw AssertionError("$label; accessibility windows: ${test.uiAutomation.windows}")
    }
}
