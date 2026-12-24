package me.zerot2.talaria

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.os.Bundle
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.platform.LocalDensity
import me.zerot2.talaria.chat.GatewayPreview
import me.zerot2.talaria.ui.navigation.HomeTab
import me.zerot2.talaria.ui.navigation.HomeMenu
import me.zerot2.talaria.ui.navigation.HomeFrame
import me.zerot2.talaria.ui.navigation.LocalHomeMenu
import me.zerot2.talaria.ui.navigation.LocalMenuWriter
import me.zerot2.talaria.ui.navigation.LocalInboxUnread
import me.zerot2.talaria.ui.account.MenuEditor
import me.zerot2.talaria.chat.GatewayNotice
import me.zerot2.talaria.ui.transcript.GatewayNoticeList
import me.zerot2.talaria.ui.transcript.ChatFileLayout
import me.zerot2.talaria.ui.transcript.ChatModelNotice
import me.zerot2.talaria.ui.transcript.TranscriptViewModel.ModelNotice
import me.zerot2.talaria.chat.Link
import me.zerot2.talaria.ui.components.ChatChrome
import me.zerot2.talaria.ui.components.LocalChatChrome
import me.zerot2.talaria.ui.transcript.LocalNewChatStart
import me.zerot2.talaria.ui.transcript.commonGreetings
import me.zerot2.talaria.ui.transcript.greetingsFor
import me.zerot2.talaria.ui.transcript.NewChatStart
import me.zerot2.talaria.ui.transcript.TranscriptContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.serialization.json.JsonPrimitive
import me.zerot2.talaria.chat.AssistantItem
import me.zerot2.talaria.chat.ContextUsage
import me.zerot2.talaria.chat.MessageRow
import me.zerot2.talaria.chat.PromptTimelineEntry
import me.zerot2.talaria.chat.ModelCapability
import me.zerot2.talaria.chat.ModelOptions
import me.zerot2.talaria.chat.ModelProvider
import me.zerot2.talaria.ui.ModelPickerState
import me.zerot2.talaria.ui.ModelSheet
import me.zerot2.talaria.chat.UserItem
import me.zerot2.talaria.chat.NoticeItem
import me.zerot2.talaria.chat.ToolReceipt
import me.zerot2.talaria.ui.transcript.LocalOpenReceipt
import me.zerot2.talaria.ui.transcript.LocalJobReport
import me.zerot2.talaria.ui.transcript.JobReport
import me.zerot2.talaria.chat.ToolItem
import me.zerot2.talaria.chat.buildTranscript
import me.zerot2.talaria.groups.Member
import me.zerot2.talaria.ops.TextFile
import me.zerot2.talaria.ui.files.DocumentPreview
import me.zerot2.talaria.ui.files.LocalOpenPath
import me.zerot2.talaria.ui.transcript.LocalReplyCommands
import me.zerot2.talaria.ui.transcript.ReplyCommands
import me.zerot2.talaria.ui.groups.RoomMemberName
import me.zerot2.talaria.ui.components.LocalOpenBotDetails
import me.zerot2.talaria.ui.theme.AppAppearance
import me.zerot2.talaria.ui.theme.TalariaTheme
import me.zerot2.talaria.ui.transcript.Messages
import me.zerot2.talaria.ui.transcript.ReadingKey
import me.zerot2.talaria.ui.transcript.UsageButton
import me.zerot2.talaria.ui.transcript.PromptTimelineDialog
import me.zerot2.talaria.ui.transcript.PromptTimelineState
import me.zerot2.talaria.ui.transcript.QuoteReviewDialog
import me.zerot2.talaria.ui.transcript.ReplyBody
import me.zerot2.talaria.ui.transcript.TranscriptState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import me.zerot2.talaria.notify.Attention
import me.zerot2.talaria.notify.AttentionItem
import me.zerot2.talaria.ui.notifications.AttentionViewModel
import me.zerot2.talaria.notify.NoteKind
import me.zerot2.talaria.ui.notifications.NotificationRow
import org.junit.Test

@androidx.compose.runtime.Composable
internal fun BellRows(rows: List<AttentionItem>, onOpen: (AttentionItem) -> Unit, onRead: (AttentionItem) -> Unit) {
    androidx.compose.foundation.layout.Column {
        for (item in rows) androidx.compose.runtime.key(item.profile, item.target) {
            NotificationRow(item.kind, item.title, item.text, item.owner, null, waiting = true, profile = item.profile,
                onOpen = { onOpen(item) }, onRead = if (item.kind == NoteKind.Request) null else ({ onRead(item) }))
        }
    }
}

class TranscriptDetailsTest {
    @Test fun returningFromAReadBotReplyDoesNotRestoreItsBellRow() {
        val reply = AttentionItem(NoteKind.Reply, "writer", "b", "Ready draft", at = 10.0, ownChat = true)
        val request = AttentionItem(NoteKind.Request, "writer", "a", "Approve export")
        val written = java.util.concurrent.atomic.AtomicReference<AttentionItem>()
        val model = AttentionViewModel(
            selected = null, isCurrent = { true },
            load = { Attention(listOf(request, reply)) }, // Even the next refresh still says unread.
            write = { written.set(it) }, sawBot = { _, _ -> }, forget = {},
        )
        val opened = mutableStateOf<AttentionItem?>(null)
        test.runOnMainSync { model.refresh() }
        withTranscriptDialog({
            val item = opened.value
            if (item == null) {
                val rows = model.state.attention?.items.orEmpty()
                BellRows(rows, { model.opening(it); opened.value = it }, {})
            } else {
                androidx.compose.material3.Text("Visible reply")
                androidx.compose.runtime.LaunchedEffect(item) { model.opened(item.target, item.profile) }
            }
        }) {
            tap(bounds(waitFor { it.text?.toString() == "Ready draft" }))
            waitFor { it.text?.toString() == "Visible reply" }
            test.runOnMainSync { opened.value = null; model.refresh() }
            waitFor { it.text?.toString() == "Approve export" }
            test.uiAutomation.waitForIdle(300, 3000)
            assertTrue(written.get() == reply)
            assertNull(current { it.text?.toString() == "Ready draft" })
        }
    }

    @Test fun notificationGesturesOnlyDismissReadableRows() {
        val rows = androidx.compose.runtime.mutableStateListOf(
            AttentionItem(NoteKind.Request, null, "a", "Approve export"),
            AttentionItem(NoteKind.Reply, "writer", "b", "Ready draft"),
            AttentionItem(NoteKind.Report, null, "c", "Daily report"),
        )
        val opened = java.util.concurrent.atomic.AtomicInteger()
        withTranscriptDialog({
            BellRows(rows, { opened.incrementAndGet() }, { rows.remove(it) })
        }) {
            fun find(title: String): Rect {
                val text = waitFor { it.text?.contains(title) == true }
                return bounds(generateSequence(text) { it.parent }.first { it.isClickable })
            }
            fun gesture(title: String, fraction: Float) {
                val rect = find(title)
                val time = SystemClock.uptimeMillis()
                fun send(action: Int, distance: Float) {
                    val x = if (fraction == 0f) rect.exactCenterX() else rect.left + rect.width() * (0.85f - distance)
                    val event = MotionEvent.obtain(time, SystemClock.uptimeMillis(), action, x, rect.exactCenterY(), 0)
                    event.source = InputDevice.SOURCE_TOUCHSCREEN
                    try { assertTrue(test.uiAutomation.injectInputEvent(event, true)) } finally { event.recycle() }
                }
                send(MotionEvent.ACTION_DOWN, 0f)
                if (fraction == 0f) SystemClock.sleep(1100) else for (i in 1..10) {
                    SystemClock.sleep(24)
                    send(MotionEvent.ACTION_MOVE, fraction * i / 10)
                }
                send(MotionEvent.ACTION_UP, fraction)
                test.uiAutomation.waitForIdle(450, 3000)
            }
            test.uiAutomation.waitForIdle(400, 3000)
            gesture("Approve export", 0.65f)
            assertTrue("drag opened the request", opened.get() == 0)
            gesture("Ready draft", 0.2f)
            assertTrue(rows.size == 3)
            waitFor { it.text?.contains("@default") == true }
            gesture("Daily report", 0f)
            tap(bounds(waitFor { it.text?.toString() == test.targetContext.getString(R.string.notify_action_read) }))
            test.uiAutomation.waitForIdle(450, 3000)
            assertTrue(rows.map { it.target } == listOf("a", "b"))
            gesture("Ready draft", 0.65f)
            assertTrue(rows.single().kind == NoteKind.Request)
            assertTrue(opened.get() == 0)
            tap(find("Approve export"))
            test.waitForIdleSync()
            assertTrue(opened.get() == 1)
        }
    }

    private val test = InstrumentationRegistry.getInstrumentation()

    private fun current(match: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            // UiAutomation can keep pre-sheet nodes after the live transcript has changed.
            if (node == null || !node.refresh()) return null
            if (match(node)) return node
            return (0 until node.childCount).firstNotNullOfOrNull { find(node.getChild(it)) }
        }
        // On older Android versions the active accessibility window can be null after a dialog closes.
        return test.uiAutomation.windows.filter {
            it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.root?.packageName == test.targetContext.packageName
        }.firstNotNullOfOrNull { find(it.root) }
    }

    private fun waitFor(match: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo {
        val until = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < until) {
            current(match)?.let { return it }
            SystemClock.sleep(75)
        }
        throw AssertionError("Transcript control did not appear")
    }

    private fun bounds(node: AccessibilityNodeInfo) = Rect().also(node::getBoundsInScreen)

    private fun tap(rect: Rect) {
        val time = SystemClock.uptimeMillis()
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(time, SystemClock.uptimeMillis(), action, rect.exactCenterX(), rect.exactCenterY(), 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try {
                assertTrue(test.uiAutomation.injectInputEvent(event, true))
            } finally {
                event.recycle()
            }
        }
    }

    @Test fun queuedPromptCanBeEditedOrWithdrawnById() {
        val changes = java.util.concurrent.CopyOnWriteArrayList<Pair<String, String?>>()
        val prompt = me.zerot2.talaria.chat.QueuedPrompt("q", "queued text", true, steerable = true)
        withTranscriptDialog({
            me.zerot2.talaria.ui.transcript.QueuedBubble(prompt,
                me.zerot2.talaria.chat.UserItem("k", prompt.text, emptyList()), true,
                onSteer = { changes.add(prompt.id to "steer") }) { row, text ->
                changes.add(row.id to text)
            }
        }) { activity ->
            fun press(resource: Int) = tap(bounds(waitFor { it.text?.toString() == activity.getString(resource) }))
            press(R.string.action_edit)
            waitFor { it.isEditable && it.text?.toString() == prompt.text }
            press(R.string.action_cancel)
            assertTrue(changes.isEmpty())
            press(R.string.action_edit)
            waitFor { it.isEditable }.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, android.os.Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "changed")
            })
            waitFor { it.isEditable && it.text?.toString() == "changed" }
            press(R.string.action_save)
            press(R.string.queue_steer)
            press(R.string.queue_withdraw)
            test.waitForIdleSync()
            assertEquals(listOf("q" to "changed", "q" to "steer", "q" to null), changes.toList())
        }
    }

    @Test fun secretCardNeedsExplicitActionAndCancelDoesNotDecline() {
        val answers = java.util.concurrent.CopyOnWriteArrayList<String>()
        val request = me.zerot2.talaria.chat.SecretRequest("qa", "secret", "TALARIA_TEST_KEY", "Test prompt")
        withTranscriptDialog({
            me.zerot2.talaria.ui.transcript.SecretCard(request, { answers.add(it) })
        }) { activity ->
            fun press(resource: Int) = tap(bounds(waitFor { it.text?.toString() == activity.getString(resource) }))
            waitFor { it.text?.toString() == request.subject }
            assertTrue(current { it.isEditable } == null)
            press(R.string.web_open)
            waitFor { it.isPassword && it.isEditable }
            press(R.string.action_cancel)
            press(R.string.web_open)
            assertTrue(answers.isEmpty())
            val field = waitFor { it.isPassword && it.isEditable }
            field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, android.os.Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "qa-fixture")
            })
            val masked = waitFor { it.isPassword && !it.text.isNullOrEmpty() }
            assertEquals("•".repeat("qa-fixture".length), masked.text.toString())
            press(R.string.secret_submit)
            press(R.string.clarify_skip)
            test.waitForIdleSync()
            assertEquals(listOf("qa-fixture", ""), answers.toList())
        }
    }

    @Test fun botNotificationStartsOpenAndCanBeCollapsedAndReopenedWithoutLosingLinks() {
        val heading = test.targetContext.getString(R.string.notice_other)
        val web = "https://example.org/status"
        val notice = me.zerot2.talaria.chat.MessageRow(
            id = 42, role = "user", displayKind = "internal_notification",
            content = kotlinx.serialization.json.JsonPrimitive("**Build finished**\n\n[View update]($web)"),
        )
        val items = me.zerot2.talaria.chat.buildTranscript(listOf(notice))
        val state = mutableStateOf(TranscriptState(loaded = true, items = items))
        withTranscriptDialog({ Messages(state.value, {}, {}, { _, _ -> }, null, {}, {}, {}) }) {
            waitFor { it.text?.toString() == "Build finished" }
            tap(bounds(waitFor { it.text?.toString() == heading }))
            val expand = test.targetContext.getString(R.string.action_expand)
            waitFor { it.contentDescription?.toString() == expand }
            assertNull(current { it.text?.toString() == "View update" })
            test.runOnMainSync { state.value = state.value.copy(running = true, items = items + AssistantItem("live", "Next", "", false)) }
            waitFor { it.text?.toString() == "Next" }
            assertNull(current { it.text?.toString() == "Build finished" })
            tap(bounds(waitFor { it.contentDescription?.toString() == expand }))
            val link = bounds(waitFor { it.text?.toString() == "View update" })
            link.right = minOf(link.right, link.left + 48)
            tap(link)
            waitFor { it.text?.toString() == web }
            test.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        }
    }

    @Test fun usageOpensBeforeAndAfterHermesReportsContext() {
        val label = test.targetContext.getString(R.string.usage_action)
        val reading = mutableStateOf<ContextUsage?>(null)
        val taps = AtomicInteger()
        withTranscriptDialog({
            Box(Modifier.safeDrawingPadding()) {
                UsageButton(reading.value, inline = true) {
                    taps.incrementAndGet()
                    reading.value = ContextUsage(30, 100, 30, true)
                }
            }
        }) {
            tap(bounds(waitFor { it.contentDescription?.toString() == label }))
            waitFor { it.text?.toString() == "~30%" }
            tap(bounds(waitFor { it.contentDescription?.toString() == label }))
            test.waitForIdleSync()
            assertEquals(2, taps.get())
        }
    }

    @Test fun gatewayRestartRequiresExplicitConfirmation() {
        val actions = java.util.concurrent.CopyOnWriteArrayList<String>()
        withTranscriptDialog({
            me.zerot2.talaria.ui.host.RestartConfirmation(
                busy = 1, dismiss = { actions.add("cancel") }, confirm = { actions.add("confirm") },
            )
        }) { activity ->
            fun press(id: Int) = tap(bounds(waitFor { it.text?.toString() == activity.getString(id) }))
            waitFor { it.text?.toString() == activity.getString(R.string.host_restart_body) }
            assertTrue(actions.isEmpty())
            press(R.string.action_cancel)
            test.waitForIdleSync()
            assertEquals(listOf("cancel"), actions.toList())
            press(R.string.host_restart_confirm)
            test.waitForIdleSync()
            assertEquals(listOf("cancel", "confirm"), actions.toList())
        }
    }

    @Test fun replyCommandsAreSeparateFromFiles() {
        val command = AtomicReference<String>()
        val file = AtomicReference<String>()
        withTranscriptDialog({
            CompositionLocalProvider(LocalOpenPath provides file::set, LocalReplyCommands provides ReplyCommands(null, command::set)) {
                ReplyBody("`/model`\n\n`/restart`\n\n`/tmp/report.md`", key = "commands", modifier = Modifier.safeDrawingPadding())
            }
        }) {
            for (label in listOf("/model", "/restart", "/tmp/report.md")) {
                val area = bounds(waitFor { it.text?.contains(label) == true })
                area.right = minOf(area.right, area.left + 48)
                tap(area)
                test.waitForIdleSync()
                if (label != "/tmp/report.md") {
                    assertEquals(label, command.get())
                    assertNull(file.get())
                } else assertEquals(label, file.get())
            }
        }
    }

    @Test fun replyLinksConfirmWebAddressesAndKeepHostPathsInTheApp() {
        val context = test.targetContext
        val opened = AtomicReference<String>()
        val hostFile = AtomicReference<String>()
        val web = "https://example.com/docs"
        val links = object : UriHandler {
            override fun openUri(uri: String) = opened.set(uri)
        }
        withTranscriptDialog({
            CompositionLocalProvider(LocalUriHandler provides links, LocalOpenPath provides hostFile::set) {
                ReplyBody(
                    "[Unsupported link](custom:example)\n\n[Host file](/tmp/result.pdf)\n\n[Documentation]($web)",
                    key = "links", modifier = Modifier.safeDrawingPadding(),
                )
            }
        }) {
            fun tapLink(label: String) {
                val area = bounds(waitFor { it.text?.toString() == label })
                area.right = minOf(area.right, area.left + 48)
                tap(area)
            }
            tapLink("Unsupported link")
            test.waitForIdleSync()
            assertNull(opened.get())
            assertNull(current { it.text?.toString() == context.getString(R.string.group_link_title) })

            tapLink("Host file")
            test.waitForIdleSync()
            assertEquals("/tmp/result.pdf", hostFile.get())

            tapLink("Documentation")
            waitFor { it.text?.toString() == web }
            assertNull(opened.get())
            clickLabel(context.getString(R.string.group_link_open))
            test.waitForIdleSync()
            assertEquals(web, opened.get())
        }
    }

    @Test fun trustingAChatLinkRequiresOpenAndCanBeRevoked() {
        val prefs = (test.targetContext.applicationContext as TalariaApplication).container.preferences
        val host = "trusted-links.example.org"
        val url = "https://$host/docs"
        val opened = AtomicReference<String>()
        val links = object : UriHandler {
            override fun openUri(uri: String) = opened.set(uri)
        }
        val trustedBefore = host in prefs.trustedDomains
        test.runOnMainSync { prefs.trustDomain(host, false) }
        try {
            withTranscriptDialog({
                CompositionLocalProvider(LocalUriHandler provides links) {
                    ReplyBody("[Docs]($url)\n\n[More](https://$host/other)", key = "trust", modifier = Modifier.safeDrawingPadding())
                }
            }) { activity ->
                fun follow(label: String) {
                    // The transcript is still in the accessibility tree while a dialog is closing.
                    val area = bounds(waitFor { it.text?.toString() == label && activity.hasWindowFocus() })
                    area.right = minOf(area.right, area.left + 48)
                    tap(area)
                }
                val trust = activity.getString(R.string.link_trust, host)
                follow("Docs")
                clickLabel(trust)
                clickLabel(activity.getString(R.string.action_cancel))
                test.waitForIdleSync()
                assertNull(opened.get())
                assertTrue(host !in prefs.trustedDomains)
                follow("Docs")
                clickLabel(trust)
                clickLabel(activity.getString(R.string.group_link_open))
                test.waitForIdleSync()
                assertEquals(url, opened.get())
                assertTrue(host in Preferences(activity).trustedDomains)
                follow("More")
                test.waitForIdleSync()
                assertEquals("https://$host/other", opened.get())
                test.runOnMainSync { prefs.trustDomain(host, false) }
                follow("Docs")
                waitFor { it.text?.toString() == url }
            }
        } finally {
            test.runOnMainSync { prefs.trustDomain(host, trustedBefore) }
        }
    }

    @Test fun timelineDialogCanRequestMoreAndOpenTheSelectedPrompt() {
        val context = test.targetContext
        val selected = AtomicLong()
        val timeline = mutableStateOf(PromptTimelineState("chat", listOf(PromptTimelineEntry(10, "First prompt")), next = 10))
        withTranscriptDialog({
            PromptTimelineDialog(
                timeline.value, timeline.value.entries,
                onMore = {
                    timeline.value = timeline.value.copy(entries = timeline.value.entries + PromptTimelineEntry(42, "Second prompt"), next = null)
                },
                onOpen = selected::set,
                onClose = {},
            )
        }) {
            clickLabel(context.getString(R.string.prompt_timeline_more))
            clickLabel("Second prompt")
            test.waitForIdleSync()
            assertEquals(42L, selected.get())
        }
    }

    @Test fun quoteDialogOpensOnlyACandidateFromBeforeTheQuote() {
        val context = test.targetContext
        val selected = AtomicReference<String>()
        val quoted = UserItem("m3", "> A repeated answer", emptyList())
        val items = listOf(
            UserItem("m1", "Earlier question", emptyList()),
            AssistantItem("m2", "A repeated answer", "", false),
            quoted,
            UserItem("m4", "Later question", emptyList()),
            AssistantItem("m5", "A repeated answer", "", false),
        )
        withTranscriptDialog({
            QuoteReviewDialog(quoted, items, readHistory = { true }, close = {}, jump = selected::set)
        }) {
            waitFor { it.text?.toString() == "Earlier question" }
            assertTrue(current { it.text?.toString() == "Later question" } == null)
            clickLabel(context.getString(R.string.reply_pins_jump))
            test.waitForIdleSync()
            assertEquals("m2", selected.get())
        }
    }

    @Test fun streamingFollowsTheBottomAndRespectsTheReadingPosition() {
        val questions = (1..30).map { UserItem("m$it", "Reading position $it", emptyList()) }
        fun reply(lines: Int) = TranscriptState(loaded = true, running = true, items = questions +
            AssistantItem("live2", "Paragraph\n\n".repeat(lines) + "Last line $lines", "", false))
        val state = mutableStateOf(reply(1))
        val label = test.targetContext.getString(R.string.chat_back_to_bottom)
        withTranscriptDialog({
            Box(Modifier.safeDrawingPadding()) {
                Messages(state.value, {}, {}, { _, _ -> }, null, {}, {}, {})
            }
        }) {
            fun visible(line: Int) = waitFor { it.text?.toString() == "Last line $line" && it.isVisibleToUser }
            visible(1)
            test.runOnMainSync { state.value = reply(5) }
            visible(5)
            val list = waitFor { it.isScrollable }
            assertTrue(list.performAction(AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD))
            waitFor { it.contentDescription?.toString() == label }
            // Accessibility can report an idle window while the last frames of a page
            // scroll are still moving. Establish a stationary baseline before appending.
            val text = waitFor { it.isVisibleToUser && it.text?.startsWith("Reading position") == true }.text.toString()
            var top = Int.MIN_VALUE
            var lastChange = SystemClock.uptimeMillis()
            waitFor { node ->
                if (node.text?.toString() != text) return@waitFor false
                val y = bounds(node).top
                if (y != top) {
                    top = y
                    lastChange = SystemClock.uptimeMillis()
                }
                SystemClock.uptimeMillis() - lastChange >= 300
            }
            test.runOnMainSync { state.value = reply(20) }
            val until = SystemClock.uptimeMillis() + 500
            do {
                SystemClock.sleep(50)
                assertEquals(top, bounds(waitFor { it.text?.toString() == text }).top)
            } while (SystemClock.uptimeMillis() < until)
            tap(bounds(waitFor { it.contentDescription?.toString() == label }))
            visible(20)
            test.runOnMainSync { state.value = reply(28) }
            visible(28)
        }
    }

    @Test fun shortTouchDragHoldsALongReplyUntilScrollingBackToTheBottom() {
        fun reply(lines: Int) = TranscriptState(loaded = true, running = true, items = listOf(
            UserItem("m1", "Question", emptyList()),
            AssistantItem("live2", (1..lines).joinToString("\n\n") { "Line $it" }, "", false),
        ))
        val state = mutableStateOf(reply(40))
        val label = test.targetContext.getString(R.string.chat_back_to_bottom)
        val density = test.targetContext.resources.displayMetrics.density
        withTranscriptDialog({ Messages(state.value, {}, {}, { _, _ -> }, null, {}, {}, {}) }) {
            // Streaming indicators keep accessibility busy even when scrolling is idle.
            fun settle() {
                val center = bounds(waitFor { it.isScrollable }).centerY()
                val line = waitFor {
                    it.isVisibleToUser && it.text?.startsWith("Line ") == true && bounds(it).centerY() >= center
                }.text.toString()
                var top = Int.MIN_VALUE
                var changed = SystemClock.uptimeMillis()
                waitFor { node ->
                    if (node.text?.toString() != line || !node.isVisibleToUser) return@waitFor false
                    val position = bounds(node).top
                    if (top != position) {
                        top = position
                        changed = SystemClock.uptimeMillis()
                    }
                    SystemClock.uptimeMillis() - changed >= 300
                }
            }
            fun visible(line: Int) = waitFor { it.text?.toString() == "Line $line" && it.isVisibleToUser }
            visible(40)
            settle()
            val viewport = bounds(waitFor { it.isScrollable })
            fun drag(distance: Float) {
                val down = SystemClock.uptimeMillis()
                fun touch(action: Int, dy: Float) {
                    val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action,
                        viewport.exactCenterX(), viewport.exactCenterY() + dy, 0)
                    event.source = InputDevice.SOURCE_TOUCHSCREEN
                    try { assertTrue(test.uiAutomation.injectInputEvent(event, true)) } finally { event.recycle() }
                }
                touch(MotionEvent.ACTION_DOWN, 0f)
                for (step in 1..8) {
                    SystemClock.sleep(16)
                    touch(MotionEvent.ACTION_MOVE, distance * step / 8)
                }
                // Release without flinging.
                SystemClock.sleep(150)
                touch(MotionEvent.ACTION_UP, distance)
                settle()
            }
            drag(40 * density)
            waitFor { it.contentDescription?.toString() == label }
            val anchor = waitFor {
                it.text?.startsWith("Line ") == true && it.isVisibleToUser &&
                    bounds(it).centerY() in viewport.centerY()..(viewport.bottom - viewport.height() / 4)
            }
            val text = anchor.text.toString()
            val top = bounds(anchor).top
            for (line in 41..43) {
                test.runOnMainSync { state.value = reply(line) }
                settle()
                assertEquals(top, bounds(waitFor { it.text?.toString() == text }).top)
            }
            drag(-viewport.height() * .43f)
            visible(43)
            assertTrue(current { it.contentDescription?.toString() == label } == null)
            test.runOnMainSync { state.value = reply(46) }
            visible(46)
        }
    }

    @Test fun replySpeakerTargetsTheExactVisibleAssistantMessage() {
        val context = test.targetContext
        val played = AtomicReference<String>()
        withTranscriptDialog({
            Messages(
                TranscriptState(items = listOf(UserItem("m1", "Earlier question", emptyList()),
                    AssistantItem("m2", "Read this reply", "", false))), {}, {}, { _, _ -> }, null, {}, {}, {},
                onReadAloud = { played.set(it.key) },
            )
        }) {
            val label = context.getString(R.string.read_aloud_reply)
            val speaker = waitFor { it.contentDescription?.toString() == label }
            val button = generateSequence(speaker) { it.parent }.first { it.isClickable }
            assertTrue(button.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            test.waitForIdleSync()
            assertEquals("m2", played.get())
        }
    }

    @Test fun usageShowsModelThinkingAndSpeedBeforeCountersAndOpensSettings() {
        val taps = AtomicInteger()
        withTranscriptDialog({
            me.zerot2.talaria.ui.transcript.UsageSheet(
                state = me.zerot2.talaria.ui.transcript.UsageSheetState(loading = false),
                usage = me.zerot2.talaria.chat.UsageSnapshot(model = "QA model", provider = "QA provider", averageTps = 35.0),
                model = "QA model", reasoning = "high", speed = "fast", onModel = { taps.incrementAndGet() },
                lastContextUsage = null, canReadDetails = true, canCompress = false,
                onBreakdown = {}, onCompress = {}, onDismiss = {},
            )
        }) { activity ->
            fun label(resource: Int) = bounds(waitFor { it.text?.toString() == activity.getString(resource) })
            // Wait for the sheet to finish entering before comparing coordinates from different nodes.
            label(R.string.chat_context_details)
            test.uiAutomation.waitForIdle(300, 5000)
            val name = bounds(waitFor { it.text?.toString() == "QA model" })
            val high = label(R.string.reasoning_high)
            val fast = label(R.string.speed_fast)
            val details = label(R.string.chat_context_details)
            assertTrue(name.bottom <= high.top && high.bottom <= details.top && fast.bottom <= details.top)
            clickLabel("QA model")
            test.waitForIdleSync()
            assertEquals(1, taps.get())
        }
    }

    @Test fun newTopicCanChangeFolderAboveTheDraftUntilTheFirstMessage() {
        val place = mutableStateOf("First project")
        val state = mutableStateOf(TranscriptState(loaded = true, link = Link.Ready))
        val draft = "Keep this draft"
        withTranscriptDialog({
            val start = NewChatStart("Writer", "writer", place.value) { place.value = "Second project" }
            CompositionLocalProvider(LocalNewChatStart provides start) {
                Box(Modifier.widthIn(max = 380.dp)) {
                    TranscriptContent(
                        state = state.value, draft = draft, onDraftChange = {}, picked = emptyList(), files = emptyList(),
                        onPickImages = {}, onPickFiles = {}, onCamera = null,
                        onEditPaste = { _, _ -> }, onPutBackPaste = {}, onRemoveImage = {}, onRemoveFile = {},
                        onSend = {}, onStop = {}, onApproval = { _, _ -> }, onClarify = { _, _, _ -> },
                        onSecret = { _, _ -> }, onLoadOlder = {}, onModel = {}, onUsage = {},
                        onFiles = {}, onRevealed = {}, onQuote = {}, onReact = { _, _ -> }, onBranch = null,
                        onEditWaiting = {}, onRemoveWaiting = {}, onSendWaiting = {}, onBack = {},
                    )
                }
            }
        }) { activity ->
            val greetings = (commonGreetings + (0..23).flatMap(::greetingsFor).distinct())
                .map { activity.getString(it) }
            waitFor { it.text?.toString() == "Writer · @writer" }
            val greeting = waitFor { it.text?.toString() in greetings }.text.toString()
            clickLabel(activity.getString(R.string.start_in, "First project"))
            val label = activity.getString(R.string.start_in, "Second project")
            val button = bounds(waitFor { it.text?.toString() == label })
            val field = bounds(waitFor { it.text?.toString() == draft })
            assertTrue(button.bottom <= field.top)
            waitFor { it.text?.toString() == greeting }
            test.runOnMainSync { state.value = state.value.copy(items = listOf(UserItem("1", "Sent", emptyList()))) }
            waitFor { it.text?.toString() == "Sent" }
            assertTrue(current { it.text?.toString() == label } == null)
            assertTrue(current { it.text?.toString() == greeting } == null)
        }
    }

    @Test fun branchAfterReplyIsOfferedOnlyOnSavedRepliesAndCanBeCancelled() {
        val state = mutableStateOf(TranscriptState(loaded = true, link = Link.Ready, running = true,
            items = listOf(AssistantItem("m2", "Saved reply", "", false), UserItem("m3", "Next", emptyList()),
                AssistantItem("live", "Still writing", "", false))))
        withTranscriptDialog({
            TranscriptContent(
                threadId = "saved", state = state.value, draft = "", onDraftChange = {}, picked = emptyList(), files = emptyList(),
                onPickImages = {}, onPickFiles = {}, onCamera = null,
                onEditPaste = { _, _ -> }, onPutBackPaste = {}, onRemoveImage = {}, onRemoveFile = {},
                onSend = {}, onStop = {}, onApproval = { _, _ -> }, onClarify = { _, _, _ -> },
                onSecret = { _, _ -> }, onLoadOlder = {}, onModel = {}, onUsage = {},
                onFiles = {}, onRevealed = {}, onQuote = {}, onReact = { _, _ -> },
                onBranch = { key -> if (key == "m2") state.value = state.value.copy(pendingBranch = 2L) },
                onCancelBranch = { state.value = state.value.copy(pendingBranch = null) },
                onEditWaiting = {}, onRemoveWaiting = {}, onSendWaiting = {}, onBack = {},
            )
        }) { activity ->
            fun press(text: String) {
                val node = waitFor { it.text?.toString() == text }
                val bubble = generateSequence(node) { it.parent }.first { it.isLongClickable }
                assertTrue(bubble.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK))
            }
            val action = activity.getString(R.string.action_branch_after)
            val waiting = activity.getString(R.string.branch_waiting)
            press("Saved reply")
            clickLabel(action)
            waitFor { it.text?.toString() == waiting }
            clickLabel(activity.getString(R.string.action_cancel))
            // The reply spinner continues after cancellation. Wait for the
            // request to clear without waiting for the animation to stop.
            waitFor { state.value.pendingBranch == null && it.text?.toString() == "Still writing" }
            assertTrue(state.value.pendingBranch == null)
            press("Still writing")
            waitFor { it.text?.toString() == activity.getString(R.string.action_copy) }
            assertTrue(current { it.text?.toString() == action } == null)
        }
    }

    @Test fun phoneBarShowsUsageBeforeTheFirstReadingAndMovesCallIntoMore() {
        val actions = AtomicInteger()
        withTranscriptDialog({
            CompositionLocalProvider(LocalChatChrome provides ChatChrome(onCall = { actions.set(R.string.minimal_call) })) {
                Box(Modifier.widthIn(max = 380.dp)) {
                    TranscriptContent(
                        threadId = "saved", state = TranscriptState(loaded = true, link = Link.Ready),
                        draft = "", onDraftChange = {}, picked = emptyList(), files = emptyList(),
                        onPickImages = {}, onPickFiles = {}, onCamera = null,
                        onEditPaste = { _, _ -> }, onPutBackPaste = {}, onRemoveImage = {}, onRemoveFile = {},
                        onSend = {}, onStop = {}, onApproval = { _, _ -> }, onClarify = { _, _, _ -> },
                        onSecret = { _, _ -> }, onLoadOlder = {}, onModel = {}, onUsage = { actions.set(R.string.usage_action) },
                        onFiles = {}, onRevealed = {}, onQuote = {}, onReact = { _, _ -> }, onBranch = null,
                        onEditWaiting = {}, onRemoveWaiting = {}, onSendWaiting = {}, onBack = {},
                    )
                }
            }
        }) { activity ->
            // Use the launched activity’s language when the app locale differs from the system.
            val usage = activity.getString(R.string.usage_action)
            val call = activity.getString(R.string.minimal_call)
            val more = activity.getString(R.string.action_more)
            tap(bounds(waitFor { it.contentDescription?.toString() == usage }))
            test.waitForIdleSync()
            assertEquals(R.string.usage_action, actions.get())
            assertNull(current { it.contentDescription?.toString() == call || it.text?.toString() == call })
            tap(bounds(waitFor { it.contentDescription?.toString() == more }))
            clickLabel(call)
            test.waitForIdleSync()
            assertEquals(R.string.minimal_call, actions.get())
        }
    }

    @Test fun openingAShortReplyKeepsFollowingTheNextStoredTurn() {
        val items = listOf(UserItem("m1", "First prompt", emptyList()), AssistantItem("m2", "Short reply", "", false))
        val state = mutableStateOf(TranscriptState(loaded = true, items = items))
        val list = androidx.compose.foundation.lazy.LazyListState()
        val key = ReadingKey("qa", "reader", "default", System.nanoTime().toString())
        withTranscriptDialog({
            Box(Modifier.safeDrawingPadding()) {
                Messages(state.value, {}, {}, { _, _ -> }, null, {}, {}, {}, listState = list, readingKey = key)
            }
        }) {
            waitFor { it.text?.toString() == "Short reply" }
            assertTrue(!list.canScrollForward)
            test.runOnMainSync {
                state.value = state.value.copy(items = items + UserItem("m3", "From another client", emptyList()) +
                    AssistantItem("m4", "Paragraph\n\n".repeat(60) + "End of reply", "", false))
            }
            waitFor { it.text?.toString() == "End of reply" && it.isVisibleToUser }
            val end = SystemClock.uptimeMillis() + 5000
            while (list.canScrollForward && SystemClock.uptimeMillis() < end) SystemClock.sleep(50)
            assertTrue(!list.canScrollForward)
        }
    }

    @Test fun openingALongReplyStartsAtItsTextAndKeepsTheJumpButton() {
        val reply = AssistantItem("m2", "One line of text.\n".repeat(150), "", false)
        val state = mutableStateOf(TranscriptState(loaded = true, running = true, items = listOf(reply)))
        val list = androidx.compose.foundation.lazy.LazyListState()
        val key = ReadingKey("qa", "reader", "default", System.nanoTime().toString())
        withTranscriptDialog({
            Box(Modifier.safeDrawingPadding()) {
                Messages(state.value, {}, {}, { _, _ -> }, null, {}, {}, {}, listState = list, readingKey = key)
            }
        }) {
            val jump = test.targetContext.getString(R.string.chat_back_to_bottom)
            val deadline = SystemClock.uptimeMillis() + 5000
            while (!list.canScrollForward && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(50)
            assertTrue("The opening should leave more text below: ${list.firstVisibleItemScrollOffset}, ${list.layoutInfo.visibleItemsInfo.map { it.size }}", list.canScrollForward)
            waitFor { it.contentDescription?.toString() == jump }
            test.runOnMainSync { state.value = state.value.copy(items = listOf(reply.copy(text = reply.text + "More"))) }
            test.waitForIdleSync()
            assertEquals(0, list.firstVisibleItemScrollOffset)
            tap(bounds(waitFor { it.contentDescription?.toString() == jump }))
            val end = SystemClock.uptimeMillis() + 5000
            while (list.canScrollForward && SystemClock.uptimeMillis() < end) SystemClock.sleep(50)
            assertTrue(!list.canScrollForward)
        }
    }

    @Test fun readingInsideALongReplySurvivesStreamingAndCompletion() {
        val reply = AssistantItem("answer", "One line of text.\n".repeat(150), "", false)
        val state = mutableStateOf(TranscriptState(loaded = true, running = true, items = listOf(reply)))
        val list = androidx.compose.foundation.lazy.LazyListState()
        val seen = mutableListOf<String>()
        fun position() = list.layoutInfo.visibleItemsInfo.firstOrNull { it.key == reply.key }?.let {
            val item = "${it.index}:${it.size}:${it.offset}"
            if (seen.lastOrNull() != item) seen += item
            it.offset
        }
        fun waitUntil(check: () -> Boolean) {
            val deadline = SystemClock.uptimeMillis() + 5000
            while (!check()) {
                assertTrue("Expected reading position, got ${position()} after $seen", SystemClock.uptimeMillis() < deadline)
                SystemClock.sleep(40)
            }
        }
        withTranscriptDialog({
            // As in the chat screen, keep the jump button above the system navigation bar.
            Box(Modifier.safeDrawingPadding()) {
                Messages(state.value, {}, {}, { _, _ -> }, null, {}, {}, {}, listState = list)
            }
        }) {
            waitUntil { (position() ?: 0) < -420 && !list.canScrollForward }
            // A small drag inside a tall reply pauses following even with the spinner visible.
            val working = test.targetContext.getString(R.string.transcript_working)
            val label = bounds(waitFor { it.text?.toString() == working })
            val area = bounds(waitFor { it.isScrollable })
            var start = 0L
            fun touch(action: Int, distance: Int) {
                if (action == MotionEvent.ACTION_DOWN) start = SystemClock.uptimeMillis()
                val event = MotionEvent.obtain(start, SystemClock.uptimeMillis(), action,
                    area.exactCenterX(), area.exactCenterY() + distance, 0)
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                try {
                    assertTrue(test.uiAutomation.injectInputEvent(event, true))
                } finally {
                    event.recycle()
                }
            }
            touch(MotionEvent.ACTION_DOWN, 0)
            for (step in 1..5) {
                SystemClock.sleep(25)
                touch(MotionEvent.ACTION_MOVE, label.height() * step / 5)
            }
            SystemClock.sleep(150)
            touch(MotionEvent.ACTION_UP, label.height())
            val jump = test.targetContext.getString(R.string.chat_back_to_bottom)
            val button = bounds(waitFor { it.contentDescription?.toString() == jump })
            assertTrue("The arrow is centered over the transcript", kotlin.math.abs(button.centerX() - area.centerX()) <= 2)
            waitUntil { !list.isScrollInProgress && list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset > 0 }
            val nearBottom = position()
            val initialSize = list.layoutInfo.visibleItemsInfo.first { it.key == reply.key }.size
            val expanded = reply.copy(text = reply.text + "One more line.\n".repeat(4))
            test.runOnMainSync { state.value = state.value.copy(items = listOf(expanded)) }
            waitUntil { list.layoutInfo.visibleItemsInfo.any { it.key == reply.key && it.size > initialSize } && position() == nearBottom }
            // Wait through the rest of the markdown height animation before the next jump.
            SystemClock.sleep(650)
            assertEquals(nearBottom, position())

            // Swipe to the actual end while the spinner is present. The next chunk must
            // follow without an extra tap, even if the reply is much taller than the screen.
            touch(MotionEvent.ACTION_DOWN, 0)
            for (step in 1..5) {
                SystemClock.sleep(25)
                touch(MotionEvent.ACTION_MOVE, -area.height() * step / 15)
            }
            touch(MotionEvent.ACTION_UP, -area.height() / 3)
            waitUntil { !list.isScrollInProgress && !list.canScrollForward &&
                current { it.contentDescription?.toString() == jump } == null }
            val resumed = expanded.copy(text = expanded.text + "Following again.\n".repeat(6))
            val height = list.layoutInfo.visibleItemsInfo.first { it.key == reply.key }.size
            test.runOnMainSync { state.value = state.value.copy(items = listOf(resumed)) }
            waitUntil { list.layoutInfo.visibleItemsInfo.any { it.key == reply.key && it.size > height } }
            SystemClock.sleep(650)
            assertTrue(!list.canScrollForward)
            assertNull(current { it.contentDescription?.toString() == jump })
            test.runOnMainSync { list.requestScrollToItem(0, 420) }
            waitUntil { list.layoutInfo.visibleItemsInfo.any { it.key == reply.key && it.offset == -420 } }
            waitFor { it.contentDescription?.toString() == jump }
            val before = position()
            val oldHeight = list.layoutInfo.visibleItemsInfo.first { it.key == reply.key }.size
            // Check the frames during growth, not just where the row settles afterwards.
            repeat(12) { step ->
                val longer = resumed.copy(text = resumed.text + "Another line.\n".repeat(step + 1))
                test.runOnMainSync { state.value = state.value.copy(items = listOf(longer)) }
                repeat(4) {
                    SystemClock.sleep(16)
                    assertEquals("Moved during chunk $step", before, position())
                }
            }
            waitUntil { list.layoutInfo.visibleItemsInfo.any { it.key == reply.key && it.size > oldHeight } }
            SystemClock.sleep(650)
            assertEquals(before, position())
            test.runOnMainSync { state.value = state.value.copy(running = false) }
            waitUntil { list.firstVisibleItemIndex == 0 && position() == before }
            test.waitForIdleSync()
            assertEquals(before, position())
            tap(bounds(waitFor { it.contentDescription?.toString() == jump }))
            waitUntil { !list.canScrollForward && current { it.contentDescription?.toString() == jump } == null }
        }
    }

    @Test fun partialReplyShowsASyncNoteUntilFullTextArrives() {
        val reply = AssistantItem("stream", "world!", "", false, incomplete = true)
        val state = mutableStateOf(TranscriptState(loaded = true, running = true, items = listOf(reply)))
        withTranscriptDialog({ Messages(state.value, {}, {}, { _, _ -> }, null, {}, {}, {}) }) {
            val note = test.targetContext.getString(R.string.transcript_incomplete)
            waitFor { it.text?.toString() == note }
            waitFor { it.text?.toString() == "world!" }
            test.runOnMainSync {
                state.value = state.value.copy(running = false, items = listOf(reply.copy(text = "Hello world!", incomplete = false)))
            }
            waitFor { it.text?.toString() == "Hello world!" }
            assertNull(current { it.text?.toString() == note })
        }
    }

    @Test fun olderMessageStaysPutUntilTheReaderReturnsToTheBottom() {
        val old = UserItem("question", "Read this earlier message", emptyList())
        val first = AssistantItem("stream", "Start", "", false)
        val state = mutableStateOf(TranscriptState(loaded = true, running = true,
            items = List(40) { old.copy(key = "old$it", text = "Previous message $it") } + old + first))
        val list = androidx.compose.foundation.lazy.LazyListState()
        fun waitUntil(check: () -> Boolean) {
            val deadline = SystemClock.uptimeMillis() + 5000
            while (!check()) {
                assertTrue("Expected the reading position to settle", SystemClock.uptimeMillis() < deadline)
                SystemClock.sleep(50)
            }
        }
        withTranscriptDialog({ Messages(state.value, {}, {}, { _, _ -> }, null, {}, {}, {}, listState = list) }) {
            val jump = test.targetContext.getString(R.string.chat_back_to_bottom)
            waitUntil { list.layoutInfo.totalItemsCount == 43 && !list.canScrollForward }
            assertNull(current { it.contentDescription?.toString() == jump })
            test.runOnMainSync { list.requestScrollToItem(20, 12) }
            waitUntil { list.layoutInfo.visibleItemsInfo.any { it.key == "old20" && it.offset == -12 } }
            waitFor { it.contentDescription?.toString() == jump }
            val baseline = bounds(waitFor { it.text?.toString() == "Previous message 22" }).top
            repeat(3) { step ->
                test.runOnMainSync {
                    val reply = first.copy(text = "More words.\n".repeat((step + 1) * 15))
                    val tool = ToolItem("tool$step", "search", "", "term", "", "ok")
                    state.value = state.value.copy(items = state.value.items.take(41) + reply + tool)
                }
                test.waitForIdleSync()
                assertEquals(baseline, bounds(waitFor { it.text?.toString() == "Previous message 22" }).top)
            }
            // A new user message from another device must leave the old row in place too.
            // This fixed-height row lets us swipe to the end without the reply growing there.
            test.runOnMainSync {
                state.value = state.value.copy(running = false, items = state.value.items + old.copy(key = "remote", text = "Other device"))
            }
            test.waitForIdleSync()
            assertEquals(baseline, bounds(waitFor { it.text?.toString() == "Previous message 22" }).top)
            test.runOnMainSync { list.requestScrollToItem(list.layoutInfo.totalItemsCount - 1) }
            waitUntil { !list.canScrollForward && list.layoutInfo.visibleItemsInfo.any { it.key == "remote" } }
            // Reaching the end is enough to hide the arrow and follow a newly inserted row.
            waitUntil { current { it.contentDescription?.toString() == jump } == null }
            test.runOnMainSync { state.value = state.value.copy(items = state.value.items + first.copy(key = "final", text = "Latest")) }
            waitFor { it.text?.toString() == "Latest" }
            test.waitForIdleSync()
            assertTrue(!list.canScrollForward)
        }
    }

    @Test fun quotedDraftExpandsAndCanBeRemovedWithoutLosingTheReply() {
        val draft = mutableStateOf("> First\n> Second\n> Last\n\nMy reply")
        withTranscriptDialog({
            Column {
                me.zerot2.talaria.ui.transcript.Composer(
                    draft = draft.value, onDraftChange = { draft.value = it }, hasAttachments = false,
                    onPickImages = {}, onPickFiles = {}, onCamera = null,
                    blockSend = false, ready = true, running = false,
                    onSend = {}, onStop = {},
                )
            }
        }) { activity ->
            waitFor { it.isEditable && it.text?.toString() == "My reply" }
            tap(bounds(waitFor { it.text?.toString() == "First Second Last" }))
            waitFor { it.text?.toString() == "First\nSecond\nLast" }
            tap(bounds(waitFor { it.contentDescription?.toString() == activity.getString(R.string.action_remove) }))
            test.waitForIdleSync()
            assertEquals("My reply", draft.value)
        }
    }

    @Test fun traditionalChineseReplyActionsMatchTheirStatusLabels() {
        val config = android.content.res.Configuration(test.targetContext.resources.configuration)
        config.setLocale(java.util.Locale.TAIWAN)
        val context = test.targetContext.createConfigurationContext(config)
        val actions = listOf(R.string.send_steer, R.string.send_redirect, R.string.send_queue, R.string.action_stop)
            .map { context.getString(it) }
        assertEquals(listOf("補充", "改做", "排隊", "停止"), actions)
        assertEquals("已" + actions[0], context.getString(R.string.tag_steered))
        assertEquals("已" + actions[1], context.getString(R.string.tag_redirected))
    }

    @Test fun returnedDraftPlacesCaretAtEnd() {
        val draft = mutableStateOf("Draft")
        withTranscriptDialog({
            me.zerot2.talaria.ui.transcript.Composer(
                draft = draft.value, onDraftChange = { draft.value = it }, hasAttachments = false,
                onPickImages = {}, onPickFiles = {}, onCamera = null,
                blockSend = false, ready = true, running = true, onSend = {}, onStop = {},
            )
        }) {
            tap(bounds(waitFor { it.isEditable && it.text?.toString() == "Draft" }))
            val restored = "Draft\nReturned message"
            test.runOnMainSync { draft.value = restored }
            waitFor { it.isEditable && it.text?.toString() == restored &&
                it.textSelectionStart == restored.length && it.textSelectionEnd == restored.length }
        }
    }

    @Test fun runningComposerSwitchesBetweenStopAndSend() {
        val draft = mutableStateOf("")
        withTranscriptDialog({
            me.zerot2.talaria.ui.transcript.Composer(
                draft = draft.value, onDraftChange = { draft.value = it }, hasAttachments = false,
                onPickImages = {}, onPickFiles = {}, onCamera = null,
                blockSend = false, ready = true, running = true, onSend = {}, onStop = {},
            )
        }) {
            fun action(label: Int) = waitFor { it.contentDescription?.toString() == test.targetContext.getString(label) }
            action(R.string.action_stop)
            test.runOnMainSync { draft.value = "Follow up" }
            action(R.string.action_send)
            test.runOnMainSync { draft.value = "  " }
            action(R.string.action_stop)
        }
    }

    @Test fun pausedComposerKeepsTheStopTargetDisabledEvenWithADraft() {
        val context = test.targetContext
        val paused = mutableStateOf(true)
        withTranscriptDialog({
            me.zerot2.talaria.ui.transcript.Composer(
                draft = "Kept draft", onDraftChange = {}, hasAttachments = false,
                onPickImages = {}, onPickFiles = {}, onCamera = null,
                blockSend = false, ready = true, running = true,
                paused = paused.value, onSend = {}, onStop = { error("Unexpected stop") },
            )
        }) {
            waitFor { it.text?.toString() == context.getString(R.string.prompt_waiting) }
            val stop = waitFor { it.contentDescription?.toString() == context.getString(R.string.action_stop) }
            assertTrue(generateSequence(stop) { it.parent }.any { !it.isEnabled })
            test.runOnMainSync { paused.value = false }
            waitFor { it.text?.toString() == "Kept draft" }
        }
    }

    @Test fun aNewStoredUserRowWithLongAttachedTextAppearsOnTheOpenScreen() {
        val state = mutableStateOf(TranscriptState(loaded = true, items = listOf(UserItem("m1", "Earlier message", emptyList()))))
        withTranscriptDialog({ Messages(state.value, {}, {}, { _, _ -> }, null, {}, {}, {}) }) {
            waitFor { it.text?.toString() == "Earlier message" }
            // The gateway change notice is tested by ViewModelTest; here the same state update
            // must redraw the open screen, with the attached context out of the user bubble.
            val content = "Sent from web\n@file:notes.txt\n\n--- Attached Context ---\n" + "x".repeat(5 * 1024 * 1024)
            val item = buildTranscript(listOf(MessageRow(2, role = "user", content = JsonPrimitive(content)))).single()
            test.runOnMainSync { state.value = state.value.copy(items = state.value.items + item) }
            waitFor { it.text?.toString() == "Sent from web" }
            waitFor { it.text?.toString()?.contains("notes.txt") == true }
        }
    }

    @Test fun modelPickerSearchPreservesTheProviderOfADuplicateName() {
        val applied = AtomicReference<String>()
        val options = ModelOptions(providers = listOf(
            ModelProvider(slug = "first", name = "First provider", models = listOf("Shared model")),
            ModelProvider(slug = "second", name = "Second provider", models = listOf("Shared model")),
        ))
        withTranscriptDialog({
            ModelSheet(
                title = "Choose a model",
                state = ModelPickerState(options),
                onApply = { provider, model, _, selected -> applied.set("$provider/$model"); selected() },
                onCancelConfirm = {},
                onRetry = {},
                onDismiss = {},
            )
        }) {
            val field = waitFor { it.isEditable }
            val arguments = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "Second provider") }
            assertTrue(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments))
            waitFor { it.isEditable && it.text?.toString() == "Second provider" }
            waitFor {
                it.isVisibleToUser && !it.isEditable && it.text?.toString() == "Second provider" &&
                    current { other -> other.isVisibleToUser && other.text?.toString() == "First provider" } == null
            }
            clickLabel("Shared model")
            test.waitForIdleSync()
            assertEquals("second/Shared model", applied.get())
        }
    }

    @Test fun modelPickerOpensAtTheCurrentModelAndKeepsOtherProvidersCollapsed() {
        val context = test.targetContext
        val selectedModel = "Current model"
        val options = ModelOptions(providers = listOf(
            ModelProvider(slug = "first", name = "First provider", models = List(30) { "Model $it" } + selectedModel),
            ModelProvider(slug = "second", name = "Second provider", models = listOf("Another model")),
        ))
        withTranscriptDialog({
            ModelSheet(
                title = "Choose a model",
                state = ModelPickerState(options, provider = "custom:first", model = selectedModel),
                onApply = { _, _, _, _ -> },
                onCancelConfirm = {},
                onRetry = {},
                onDismiss = {},
            )
        }) {
            waitFor { it.isVisibleToUser && it.text?.toString() == selectedModel }
            test.waitForIdleSync()
            val selected = bounds(waitFor { it.isVisibleToUser && it.text?.toString() == selectedModel })
            assertTrue(current { it.isVisibleToUser && it.text?.toString() == "Model 0" } == null)
            assertTrue(current { it.isVisibleToUser && it.text?.toString() == "Another model" } == null)
            val star = waitFor {
                it.isVisibleToUser && it.isClickable && it.isEnabled &&
                    it.contentDescription?.toString() == context.getString(R.string.model_favorite) &&
                    bounds(it).let { star -> star.top < selected.bottom && star.bottom > selected.top }
            }
            assertTrue(star.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            waitFor { it.isVisibleToUser && it.contentDescription?.toString() == context.getString(R.string.model_unfavorite) }
            clickLabel("Second provider")
            waitFor { it.isVisibleToUser && it.text?.toString() == "Another model" }
        }
    }

    @Test fun chatModelNoticeNamesOnlyTheChangedChatSettingAndExplainsDeferredSwitches() {
        val context = test.targetContext
        val change = mutableStateOf<ModelNotice?>(null)
        withTranscriptDialog({
            ChatModelNotice(change.value)
            if (change.value == null) androidx.compose.material3.Text("Chat ready")
        }) {
            for ((kind, label) in listOf(ModelNotice.Model to R.string.model_action,
                ModelNotice.Reasoning to R.string.reasoning_title, ModelNotice.Speed to R.string.speed_title)) {
                test.runOnMainSync { change.value = kind }
                val scope = context.getString(R.string.chat_setting_scope, context.getString(label))
                waitFor { it.text?.toString() == scope }
            }
            test.runOnMainSync { change.value = ModelNotice.NextReply }
            val later = context.getString(R.string.chat_model_next)
            waitFor { it.text?.toString() == later }
            test.runOnMainSync { change.value = null }
            waitFor { it.text?.toString() == "Chat ready" }
            assertNull(current { it.text?.toString() == later })
        }
    }

    @Test fun switchingModelsHidesAndRestoresTheSpeedPicker() {
        val selected = mutableStateOf("Fast route")
        val models = listOf("Fast route", "Plain route")
        val options = ModelOptions(providers = listOf(ModelProvider(slug = "provider", models = models,
            capabilities = mapOf(models[0] to ModelCapability(fast = true), models[1] to ModelCapability(fast = false)))))
        withTranscriptDialog({
            ModelSheet(
                title = "Using ${selected.value}",
                state = ModelPickerState(options, provider = "provider", model = selected.value, speed = "fast"),
                onApply = { _, model, _, _ -> selected.value = model },
                onCancelConfirm = {}, onRetry = {}, onDismiss = {},
            )
        }) { activity ->
            val label = activity.getString(R.string.speed_title) + " · " + activity.getString(R.string.speed_fast)
            waitFor { it.text?.toString() == label }
            clickLabel(models[1])
            waitFor { it.text?.toString() == "Using ${models[1]}" }
            assertNull(current { it.text?.toString() == label })
            // The list follows the selected model. Bring the previous route
            // back into view even on displays that fit just one row.
            val query = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "Fast")
            }
            assertTrue(waitFor { it.isEditable }.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, query))
            waitFor { it.isEditable && it.text?.toString() == "Fast" }
            tap(bounds(waitFor { it.isVisibleToUser && it.text?.toString() == models[0] }))
            waitFor { it.text?.toString() == "Using ${models[0]}" }
            waitFor { it.text?.toString() == label }
        }
    }

    @Test fun modelPickerUpdatesThinkingWithoutChoosingADifferentModel() {
        val context = test.targetContext
        val level = mutableStateOf("low")
        val options = ModelOptions(providers = listOf(ModelProvider(slug = "provider", models = listOf("Current model"))))
        withTranscriptDialog({
            ModelSheet(
                title = "Choose a model",
                state = ModelPickerState(options, provider = "provider", model = "Current model", reasoning = level.value),
                onApply = { _, _, _, _ -> error("Changing thinking should not switch models") },
                onCancelConfirm = {},
                onRetry = {},
                onDismiss = {},
                onReasoning = { level.value = it },
            )
        }) {
            val thinking = context.getString(R.string.reasoning_title)
            val low = context.getString(R.string.reasoning_low)
            val high = context.getString(R.string.reasoning_high)
            clickLabel("$thinking · $low")
            clickLabel(high)
            waitFor { it.text?.toString() == "$thinking · $high" }
            assertEquals("high", level.value)
        }
    }

    @Test fun customMenuCanReorderHideAndReopenInbox() {
        val menu = mutableStateOf(HomeMenu())
        val selected = mutableStateOf(HomeTab.Settings)
        val update: (HomeMenu) -> Unit = { menu.value = it }
        withTranscriptDialog({
            CompositionLocalProvider(LocalHomeMenu provides menu.value, LocalMenuWriter provides update, LocalInboxUnread provides 7) {
                HomeFrame(selected.value, { selected.value = it }) {
                    if (selected.value == HomeTab.Settings) {
                        androidx.compose.foundation.layout.Column(Modifier.safeDrawingPadding()) { MenuEditor(menu.value, update) }
                    } else androidx.compose.material3.Text(selected.value.name)
                }
            }
        }) { activity ->
            val inbox = activity.getString(R.string.tab_inbox)
            val up = activity.getString(R.string.menu_up)
            val more = activity.getString(R.string.action_more)
            tap(bounds(waitFor { it.contentDescription?.toString() == "$up · $inbox" }))
            test.waitForIdleSync()
            assertEquals(HomeTab.Inbox, menu.value.order.first())
            fun inboxRow() = bounds(waitFor { it.contentDescription?.toString() == "$up · $inbox" })
            val topRow = inboxRow()
            val handle = bounds(waitFor { it.text?.toString() == "⠿" && bounds(it).centerY() in topRow.top..topRow.bottom })
            val chats = activity.getString(R.string.tab_chats)
            val end = bounds(waitFor { it.contentDescription?.toString() == "$up · $chats" }).exactCenterY()
            val down = SystemClock.uptimeMillis()
            fun drag(action: Int, y: Float) {
                val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, handle.exactCenterX(), y, 0)
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                try { assertTrue(test.uiAutomation.injectInputEvent(event, true)) } finally { event.recycle() }
            }
            drag(MotionEvent.ACTION_DOWN, handle.exactCenterY())
            SystemClock.sleep(android.view.ViewConfiguration.getLongPressTimeout() + 150L)
            for (step in 1..8) {
                drag(MotionEvent.ACTION_MOVE, handle.exactCenterY() + (end - handle.exactCenterY()) * step / 8)
                SystemClock.sleep(20)
            }
            drag(MotionEvent.ACTION_UP, end)
            test.waitForIdleSync()
            assertEquals(HomeTab.Inbox, menu.value.order[1])
            val moved = inboxRow()
            tap(bounds(waitFor { it.contentDescription?.toString() == inbox && bounds(it).centerY() in moved.top..moved.bottom }))
            test.waitForIdleSync()
            assertTrue(HomeTab.Inbox in menu.value.hidden)
            val trigger = waitFor { it.contentDescription?.toString()?.contains(more) == true || it.text?.toString() == more }
            waitFor { it.text?.toString()?.contains("7") == true }
            tap(bounds(trigger))
            val option = waitFor { it.text?.toString() == inbox && bounds(it).top > moved.bottom }
            test.waitForIdleSync()
            tap(bounds(option))
            test.waitForIdleSync()
            assertEquals(HomeTab.Inbox, selected.value)
            assertTrue(HomeTab.Inbox in menu.value.hidden)
            test.runOnMainSync { selected.value = HomeTab.Settings }
            tap(bounds(waitFor { it.text?.toString() == activity.getString(R.string.menu_reset) }))
            test.waitForIdleSync()
            assertEquals(HomeMenu(), menu.value)
        }
    }

    @Test fun websitePreviewWaitsForATapAndUsesABrowserTab() {
        val local = GatewayPreview("http://localhost:3010/report?q=demo#part", "Fleet", replayed = true)
        val public = GatewayPreview("https://preview.example/report", "Report")
        val preview = mutableStateOf<GatewayPreview?>(local)
        val opened = java.util.concurrent.atomic.AtomicReference<Intent>()
        val copied = java.util.concurrent.atomic.AtomicReference<String>()
        val clipboard = object : androidx.compose.ui.platform.ClipboardManager {
            override fun setText(annotatedString: androidx.compose.ui.text.AnnotatedString) { copied.set(annotatedString.text) }
            override fun getText(): androidx.compose.ui.text.AnnotatedString? = null
        }
        withTranscriptDialog({
            val activity = androidx.compose.ui.platform.LocalContext.current
            val capture = object : android.content.ContextWrapper(activity) {
                override fun startActivity(intent: Intent, options: android.os.Bundle?) { opened.set(intent) }
                override fun startActivity(intent: Intent) { opened.set(intent) }
            }
            CompositionLocalProvider(androidx.compose.ui.platform.LocalContext provides capture,
                androidx.compose.ui.platform.LocalClipboardManager provides clipboard) {
                Box(Modifier.safeDrawingPadding()) {
                    preview.value?.let {
                        me.zerot2.talaria.ui.transcript.GatewayPreviewLink(it, onDismiss = { preview.value = null }) {
                            error("Website used file viewer")
                        }
                    }
                }
            }
        }) { activity ->
            fun open(label: String) = tap(bounds(waitFor { it.text?.toString()?.contains(label) == true }))
            open("Fleet")
            waitFor { it.text?.toString() == local.target }
            assertNull(opened.get())
            clickLabel(activity.getString(R.string.preview_copy))
            test.waitForIdleSync()
            assertEquals(local.target, copied.get())
            clickLabel(activity.getString(R.string.action_cancel))
            test.waitForIdleSync()
            assertNull(opened.get())
            open("Fleet")
            clickLabel(activity.getString(R.string.preview_open_here))
            test.waitForIdleSync()
            assertEquals(local.target, opened.getAndSet(null).dataString)
            open("Fleet")
            waitFor { it.text?.toString() == local.target }
            test.runOnMainSync { preview.value = public }
            open("preview.example")
            test.waitForIdleSync()
            assertEquals(public.target, opened.get().dataString)
            assertTrue(opened.get().hasExtra(androidx.browser.customtabs.CustomTabsIntent.EXTRA_SESSION))
            tap(bounds(waitFor { it.contentDescription?.toString() == activity.getString(R.string.preview_dismiss) }))
            test.waitForIdleSync()
            assertNull(preview.value)
        }
    }

    @Test fun restoredPreviewShowsAButtonUntilTapped() {
        val preview = GatewayPreview("file:///tmp/interactive.html", "", replayed = true)
        val opened = mutableStateOf<String?>(null)
        val label = test.targetContext.getString(R.string.files_preview) + " · interactive.html"
        withTranscriptDialog({
            Box(Modifier.safeDrawingPadding()) {
                me.zerot2.talaria.ui.transcript.GatewayPreviewLink(preview, onDismiss = {}) { opened.value = it }
            }
        }) {
            val button = waitFor { it.text?.toString() == label }
            assertNull(opened.value)
            tap(bounds(button))
            test.waitForIdleSync()
            assertEquals("/tmp/interactive.html", opened.value)
        }
    }

    @Test fun liveHtmlOfferUsesTheRightHalfOfAWideChatAndClosesWithTheOffer() {
        val offered = mutableStateOf<GatewayPreview?>(null)
        val requested = mutableStateOf<GatewayPreview?>(null)
        withTranscriptDialog({
            // Give this chat tablet-sized constraints on the phone test AVD.
            CompositionLocalProvider(LocalDensity provides Density(0.75f)) {
                ChatFileLayout("fixture", null, offered.value, requested.value, { requested.value = null },
                    { requested.value = it }, null, { false }) { modifier ->
                    androidx.compose.material3.Text("Chat remains visible", modifier.safeDrawingPadding())
                }
            }
        }) { activity ->
            waitFor { it.text?.toString() == "Chat remains visible" && activity.hasWindowFocus() }
            val preview = GatewayPreview("file:///tmp/interactive.html", "")
            test.runOnMainSync { offered.value = preview.copy(replayed = true) }
            test.waitForIdleSync()
            assertNull(requested.value)
            test.runOnMainSync { offered.value = preview }
            val title = bounds(waitFor { it.text?.toString() == "interactive.html" })
            val chat = bounds(waitFor { it.text?.toString() == "Chat remains visible" })
            assertTrue(title.left >= chat.right)
            test.runOnMainSync { offered.value = null }
            waitFor { it.text?.toString() == "Chat remains visible" && requested.value == null }
            assertNull(current { it.text?.toString() == "interactive.html" })
        }
    }

    @Test fun replyDocumentOpensOnTapAndShowsItsOriginalSourceOnRequest() {
        val opened = mutableStateOf<String?>(null)
        withTranscriptDialog({
            Box(Modifier.safeDrawingPadding()) {
                if (opened.value == null) {
                    CompositionLocalProvider(LocalOpenPath provides { path: String -> opened.value = path }) {
                        ReplyBody("::preview{file=\"docs/plan.md\"}", key = "document")
                    }
                } else {
                    DocumentPreview(TextFile("# Preview heading", byteSize = 17), "md", null)
                }
            }
        }) { activity ->
            clickLabel("plan.md")
            waitFor { it.text?.toString() == "Preview heading" }
            assertEquals("docs/plan.md", opened.value)
            clickLabel(activity.getString(R.string.files_show_source))
            waitFor { it.text?.toString() == "# Preview heading" }
            clickLabel(activity.getString(R.string.files_show_rendered))
            waitFor { it.text?.toString() == "Preview heading" }
        }
    }

    private fun clickLabel(label: String) {
        // The sheet can publish its new title before the previously selected row
        // becomes clickable. Resolve both from the same accessibility snapshot.
        var target: AccessibilityNodeInfo? = null
        waitFor { node ->
            if (node.text?.toString() != label) return@waitFor false
            target = generateSequence(node) { it.parent }.firstOrNull { it.isClickable && it.isEnabled }
            target != null
        }
        val button = requireNotNull(target)
        assertTrue(button.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    private fun withTranscriptDialog(content: @androidx.compose.runtime.Composable () -> Unit, verify: (MainActivity) -> Unit) {
        val context = test.targetContext
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val automation = test.uiAutomation
        val flags = automation.serviceInfo.flags
        try {
            automation.serviceInfo = automation.serviceInfo.apply {
                this.flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            test.runOnMainSync { activity.setContent { TalariaTheme { content() } } }
            verify(activity)
        } finally {
            automation.serviceInfo = automation.serviceInfo.apply { this.flags = flags }
            test.runOnMainSync { activity.finish() }
        }
    }

    @Test fun scrolledDetailsCloseInOneTapWithoutMovingTheReply() = checkDetails(AppAppearance.Material)
    @Test fun zerot2SheetKeepsCollapseVisible() = checkDetails(AppAppearance.ZeroT2)
    @Test fun airySheetKeepsCollapseVisible() = checkDetails(AppAppearance.Airy)

    @Test fun longGatewayNoticesCanBeClosedWithoutScrollingToTheEnd() {
        val updates = GatewayNotice("plugins", "Plugins updated automatically: " + "plugin (old → new) ".repeat(50), "", null)
        val remaining = GatewayNotice("usage", "Usage details", "Details\n".repeat(25), null)
        val notices = androidx.compose.runtime.mutableStateListOf(updates, remaining)
        withTranscriptDialog({
            Column(Modifier.safeDrawingPadding().widthIn(max = 320.dp)) {
                GatewayNoticeList(notices) { notices.remove(it) }
            }
        }) { activity ->
            val label = activity.getString(R.string.gateway_notice_dismiss)
            fun closeButton() = bounds(waitFor { it.isVisibleToUser && it.contentDescription?.toString() == label })
            waitFor { it.isVisibleToUser && it.text?.toString() == updates.text }
            tap(closeButton())
            waitFor { it.isVisibleToUser && it.text?.toString() == remaining.text }
            assertEquals(listOf(remaining), notices.toList())
            val button = closeButton()
            assertTrue(waitFor { it.isScrollable }.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD))
            test.uiAutomation.waitForIdle(400, 3000)
            assertEquals(button, closeButton())
            tap(button)
            test.waitForIdleSync()
            assertTrue(notices.isEmpty())
        }
    }

    @Test fun internalNoticeOpensItsOwnBoardAndTask() {
        val notice = NoticeItem("n", "internal_notification", "[kanban] Task t_1234 blocked; needs attention.\nBoard: ops")
        val state = TranscriptState(loaded = true, items = listOf(notice))
        val opened = mutableStateOf<ToolReceipt?>(null)
        withTranscriptDialog({
            CompositionLocalProvider(LocalOpenReceipt provides { opened.value = it }) {
                Box(Modifier.safeDrawingPadding()) { Messages(state, {}, {}, { _, _ -> }, null, {}, {}, {}) }
            }
        }) { activity ->
            clickLabel(activity.getString(R.string.notice_view_task))
            test.waitForIdleSync()
            val task = opened.value as ToolReceipt.Task
            assertTrue(task.board == "ops" && task.id == "t_1234")
        }
    }

    @Test fun messageTimesDistinguishYesterdayFromToday() {
        val today = java.time.LocalDate.now()
        fun stamp(days: Long, hour: Int) = today.minusDays(days).atTime(hour, 42)
            .atZone(java.time.ZoneId.systemDefault()).toEpochSecond().toDouble()
        val state = TranscriptState(loaded = true, items = listOf(
            UserItem("one", "Earlier", emptyList(), time = stamp(400, 9)),
            AssistantItem("two", "Yesterday's answer", "", false, time = stamp(1, 10)),
            UserItem("three", "Same day", emptyList(), time = stamp(1, 11)),
            AssistantItem("four", "Today", "", false, time = stamp(0, 12)),
        ))
        withTranscriptDialog({
            Box(Modifier.safeDrawingPadding()) { Messages(state, {}, {}, { _, _ -> }, null, {}, {}, {}) }
        }) { activity ->
            val yesterday = activity.getString(R.string.inbox_yesterday)
            fun time(days: Long, hour: Int) = android.text.format.DateFormat.getTimeFormat(activity)
                .format(java.util.Date((stamp(days, hour) * 1000).toLong()))
            waitFor { it.text?.toString() == time(0, 12) }
            waitFor { it.text?.toString() == "$yesterday " + time(1, 11) }
            waitFor { it.text?.toString() == "$yesterday " + time(1, 10) }
            waitFor { it.text?.toString()?.let { s -> s.contains(today.minusDays(400).year.toString()) && s.contains("9:42") } == true }
        }
    }

    @Test fun latestJobReportLoadsOnlyOnExpansionAndRefreshesAfterCollapse() {
        val tool = ToolItem("tool", "tool_call", "", "",
            """{"calls":[{"name":"cronjob_manage","arguments":{"action":"create"}}]}""",
            """{"success":true,"job":{"job_id":"abc","name":"Original"}}""")
        val state = TranscriptState(loaded = true, items = listOf(tool))
        val reads = java.util.concurrent.atomic.AtomicInteger()
        val load: suspend (String) -> JobReport? = { id ->
            check(id == "abc")
            if (reads.incrementAndGet() == 1) JobReport("run", "Renamed", 1700000000.0, "Delivered report") else null
        }
        withTranscriptDialog({
            CompositionLocalProvider(LocalJobReport provides load, LocalOpenReceipt provides {}) {
                Box(Modifier.safeDrawingPadding()) { Messages(state, {}, {}, { _, _ -> }, null, {}, {}, {}) }
            }
        }) { activity ->
            waitFor { it.text?.toString() == activity.getString(R.string.latest_report) }
            assertTrue(reads.get() == 0)
            clickLabel(activity.getString(R.string.latest_report))
            waitFor { it.text?.toString()?.contains("Renamed") == true }
            waitFor { it.text?.toString()?.contains("Delivered report") == true }
            clickLabel(activity.getString(R.string.report_less))
            clickLabel(activity.getString(R.string.latest_report))
            waitFor { it.text?.toString() == activity.getString(R.string.latest_report_empty) }
            assertTrue(reads.get() == 2)
            assertTrue(current { it.text?.toString()?.contains("Delivered report") == true } == null)
        }
    }

    @Test fun stagedMemoryShowsScopeWithoutRevealingContent() {
        val tool = ToolItem("tool", "memory", "", "private", """{"target":"user","action":"add","content":"private"}""",
            """{"success":true,"staged":true,"pending_id":"abc"}""")
        val state = TranscriptState(loaded = true, items = listOf(tool))
        withTranscriptDialog({
            Box(Modifier.safeDrawingPadding()) { Messages(state, {}, {}, { _, _ -> }, null, {}, {}, {}) }
        }) { activity ->
            waitFor { it.text?.toString() == activity.getString(R.string.receipt_memory_pending) }
            waitFor { it.text?.toString() == activity.getString(R.string.receipt_memory_user) }
            assertTrue(current { it.text?.toString()?.contains("private") == true } == null)
            clickLabel(activity.getString(R.string.reply_details))
            waitFor { it.text?.toString()?.contains("private") == true }
        }
    }

    @Test fun completedClarificationShowsAnswerBeforeRawDetails() {
        val result = """{"responses":[{"question":"Which colour?","status":"answered","user_response":"Blue"}]}"""
        val tool = ToolItem("tool", "clarify", "", "", "Raw arguments", result)
        val state = TranscriptState(loaded = true, items = listOf(tool))
        withTranscriptDialog({
            Box(Modifier.safeDrawingPadding()) { Messages(state, {}, {}, { _, _ -> }, null, {}, {}, {}) }
        }) {
            waitFor { it.text?.toString() == "Which colour?" }
            waitFor { it.text?.toString() == "Blue" }
            assertTrue(current { it.text?.toString() == "Raw arguments" } == null)
            clickLabel(it.getString(R.string.reply_details))
            waitFor { it.text?.toString() == "Raw arguments" }
        }
    }

    @Test fun materialShowsToolsAndAStreamingReplyWithoutASpeakerGutter() {
        val context = test.targetContext
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val tool = ToolItem("tool", "read_file", "Read itinerary", "", "{}", "Local result")
        val state = mutableStateOf(TranscriptState(
            loaded = true, running = true, status = "Checking itinerary", items = listOf(tool),
        ))
        val automation = test.uiAutomation
        val flags = automation.serviceInfo.flags
        val start = AtomicInteger()
        val density = context.resources.displayMetrics.density
        try {
            automation.serviceInfo = automation.serviceInfo.apply {
                this.flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            test.runOnMainSync { activity.setContent {
                TalariaTheme(appearance = AppAppearance.Material) {
                    Box(Modifier.safeDrawingPadding().onGloballyPositioned { start.set(it.boundsInWindow().left.roundToInt()) }) {
                        Messages(state.value, {}, {}, { _, _ -> }, null, {}, {}, {})
                    }
                }
            } }
            val details = context.getString(R.string.photo_reply_details)
            val status = bounds(waitFor { it.text?.toString() == "Checking itinerary" })
            val tools = bounds(waitFor { it.contentDescription?.toString() == details })
            assertTrue(tools.top >= status.bottom)
            tap(tools)
            waitFor { it.text?.toString() == "Local result" }
            // The sheet exposes its text before its entrance animation finishes. Activate the
            // button itself, since its screen coordinates are still moving.
            val collapse = context.getString(R.string.action_collapse)
            val label = waitFor { it.text?.toString() == collapse }
            val button = generateSequence(label) { it.parent }.first { it.isClickable }
            assertTrue(button.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            val deadline = SystemClock.uptimeMillis() + 5_000
            while (current { it.text?.toString() == collapse } != null && SystemClock.uptimeMillis() < deadline) {
                SystemClock.sleep(50)
            }
            assertTrue("The detail sheet must close before the stream advances", current { it.text?.toString() == collapse } == null)
            test.runOnMainSync { state.value = state.value.copy(
                status = "Writing itinerary", items = listOf(tool, AssistantItem("reply", "Partial reply", "", false)),
            ) }
            val writing = bounds(waitFor { it.text?.toString() == "Writing itinerary" })
            val reply = bounds(waitFor { it.text?.toString() == "Partial reply" })
            assertTrue(reply.left - start.get() < 48 * density)
            assertTrue(writing.left - start.get() < 60 * density)
            assertTrue(bounds(waitFor { it.contentDescription?.toString() == details }).top >= reply.bottom)
            assertTrue(current { it.contentDescription?.toString() == context.getString(R.string.transcript_copy_message) } == null)
        } finally {
            automation.serviceInfo = automation.serviceInfo.apply { this.flags = flags }
            test.runOnMainSync { activity.finish() }
        }
    }

    @Test fun everyAppearanceKeepsTheReplyAndItsActionsTogether() {
        val context = test.targetContext
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val appearance = mutableStateOf(AppAppearance.Classic)
        val start = AtomicInteger()
        val density = context.resources.displayMetrics.density
        val automation = test.uiAutomation
        val flags = automation.serviceInfo.flags
        try {
            automation.serviceInfo = automation.serviceInfo.apply {
                this.flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            test.runOnMainSync { activity.setContent {
                val theme = appearance.value
                TalariaTheme(appearance = theme) {
                    Box(Modifier.safeDrawingPadding().onGloballyPositioned { start.set(it.boundsInWindow().left.roundToInt()) }) {
                        val state = TranscriptState(loaded = true, items = listOf(
                            ToolItem("shell", "terminal", "", "", "{}", "Command output"),
                            AssistantItem("reply", "Reply in ${theme.key}", "", false),
                        ))
                        Messages(state, {}, {}, { _, _ -> }, null, {}, {}, {})
                    }
                }
            } }
            for (theme in AppAppearance.entries) {
                test.runOnMainSync { appearance.value = theme }
                val reply = bounds(waitFor { it.text?.toString() == "Reply in ${theme.key}" })
                val copy = bounds(waitFor { it.contentDescription?.toString() == context.getString(R.string.transcript_copy_message) })
                val detail = bounds(waitFor { it.contentDescription?.toString() == context.getString(R.string.photo_reply_details) })
                assertTrue(theme.key, reply.left - start.get() < 48 * density)
                assertTrue(theme.key, copy.top >= reply.bottom && detail.top >= reply.bottom)
                assertTrue(theme.key, copy.right <= detail.left)
                assertTrue(theme.key, current { it.contentDescription?.toString() == context.getString(R.string.bot_details) } == null)
            }
            tap(bounds(waitFor { it.contentDescription?.toString() == context.getString(R.string.photo_reply_details) }))
            waitFor { it.text?.toString() == "Command output" }
        } finally {
            automation.serviceInfo = automation.serviceInfo.apply { this.flags = flags }
            test.runOnMainSync { activity.finish() }
        }
    }

    @Test fun roomSenderNamesOpenTheirOwnMemberEvenWhenProfilesShareANameAcrossHosts() {
        val context = test.targetContext
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val members = listOf(
            Member("a", "alice", "alice", "Alice"),
            Member("b", "bob", "bob", "Bob"),
            Member("away", "alice", "away", "Remote Alice", peer = true),
        )
        val opened = java.util.concurrent.CopyOnWriteArrayList<String>()
        val automation = test.uiAutomation
        val flags = automation.serviceInfo.flags
        try {
            automation.serviceInfo = automation.serviceInfo.apply {
                this.flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            test.runOnMainSync { activity.setContent { TalariaTheme {
                CompositionLocalProvider(LocalOpenBotDetails provides { profile, _ -> opened.add(profile); Unit }) {
                    Column(Modifier.safeDrawingPadding()) {
                        for (member in members) RoomMemberName(member, member.profile, member.displayName, member.displayName)
                    }
                }
            } } }
            for (member in members) {
                tap(bounds(waitFor { it.text?.toString() == member.displayName }))
            }
            waitFor { it.text?.toString() == context.getString(R.string.group_member_elsewhere, "away") }
            assertEquals(listOf("alice", "bob"), opened.toList())
        } finally {
            automation.serviceInfo = automation.serviceInfo.apply { this.flags = flags }
            test.runOnMainSync { activity.finish() }
        }
    }

    private fun checkDetails(appearance: AppAppearance) {
        val context = test.targetContext
        val intent = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val activity = test.startActivitySync(intent) as MainActivity
        fun longText(prefix: String) = (1..200).joinToString("\n") { "$prefix $it" }
        val state = TranscriptState(loaded = true, items = listOf(
            AssistantItem("earlier", "Earlier reply", "", false),
            ToolItem("single-shell", "terminal", "", "", "{}", "Single command output"),
            AssistantItem("single", "Single detail", "", false),
            ToolItem("task", "delegate_task", "", "", "{}", longText("Task")),
            ToolItem("shell", "terminal", "", "", "{}", longText("Shell")),
            AssistantItem("reply", "Reply", longText("Thought"), false),
        ))
        val start = AtomicInteger()
        val automation = test.uiAutomation
        val originalFlags = automation.serviceInfo.flags
        fun settle() {
            test.waitForIdleSync()
            automation.waitForIdle(500, 4000)
        }
        try {
            automation.serviceInfo = automation.serviceInfo.apply {
                flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            test.runOnMainSync { activity.setContent {
                TalariaTheme(appearance = appearance) {
                    Box(Modifier.safeDrawingPadding().onGloballyPositioned { start.set(it.boundsInWindow().left.roundToInt()) }) {
                        Messages(state, {}, {}, { _, _ -> }, null, {}, {}, {})
                    }
                }
            } }
            settle()
            val collapse = context.getString(R.string.action_collapse)
            val details = context.getString(R.string.photo_reply_details)
            fun footerAction(description: String, reply: Rect, next: Rect? = null) = bounds(waitFor {
                val frame = bounds(it)
                it.contentDescription?.toString() == description && frame.centerY() >= reply.bottom &&
                    (next == null || frame.centerY() < next.top)
            })
            val reply = bounds(waitFor { it.text?.toString() == "Reply" })
            val earlier = bounds(waitFor { it.text?.toString() == "Earlier reply" })
            val single = bounds(waitFor { it.text?.toString() == "Single detail" })
            assertEquals(earlier.left, single.left)
            assertEquals(earlier.left, reply.left)
            // This allows the theme's bubble padding, but fails if a portrait column is added.
            assertTrue(reply.left - start.get() < 48 * context.resources.displayMetrics.density)
            val singleDetails = footerAction(details, single, reply)
            val replyDetails = footerAction(details, reply)
            val copyLabel = context.getString(R.string.transcript_copy_message)
            val copy = footerAction(copyLabel, single, reply)
            assertEquals(copy.centerY().toFloat(), singleDetails.centerY().toFloat(), 2 * context.resources.displayMetrics.density)
            assertTrue(copy.right <= singleDetails.left)
            assertTrue(replyDetails.top >= reply.bottom)
            val density = context.resources.displayMetrics.density
            // A new reply follows the preceding footer without a second row of controls.
            val gap = reply.top - singleDetails.bottom
            assertTrue("Gap after the footer was ${gap}px", gap in 0..(32 * density).roundToInt())
            tap(singleDetails)
            waitFor { it.text?.toString() == "Single command output" }
            settle()
            tap(bounds(waitFor { it.text?.toString() == collapse }))
            settle()
            assertEquals(reply, bounds(waitFor { it.text?.toString() == "Reply" }))
            val tabs = listOf(R.string.transcript_thinking to "Thought", R.string.transcript_delegation to "Task", R.string.transcript_terminal to "Shell")
            for ((label, prefix) in tabs) {
                tap(footerAction(details, reply))
                waitFor { it.text?.startsWith("Thought 1\n") == true }
                settle()
                tap(bounds(waitFor { it.text?.toString() == context.getString(label) }))
                waitFor { it.text?.startsWith("$prefix 1\n") == true }
                settle()
                val close = bounds(waitFor { it.text?.toString() == collapse })
                val panel = waitFor { it.text?.startsWith("$prefix 1\n") == true }
                val scroll = waitFor { it.windowId == panel.windowId && it.isScrollable && Rect.intersects(bounds(it), bounds(panel)) }
                assertTrue(scroll.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD))
                settle()
                assertEquals(close, bounds(waitFor { it.text?.toString() == collapse }))
                // Tap the text in the middle of the scrolled panel, just as a reader would.
                tap(bounds(waitFor { it.text?.startsWith("$prefix 1\n") == true }))
                settle()
                assertEquals(reply, bounds(waitFor { it.text?.toString() == "Reply" }))
                assertEquals(replyDetails, footerAction(details, reply))
            }
        } finally {
            automation.serviceInfo = automation.serviceInfo.apply { flags = originalFlags }
            test.runOnMainSync { activity.finish() }
        }
    }
}
