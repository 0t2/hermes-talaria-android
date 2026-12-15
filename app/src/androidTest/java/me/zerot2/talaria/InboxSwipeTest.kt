package me.zerot2.talaria

import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CopyOnWriteArrayList
import me.zerot2.talaria.chat.SessionRow
import me.zerot2.talaria.notify.AttentionItem
import me.zerot2.talaria.notify.NoteKind
import me.zerot2.talaria.ui.notifications.AttentionShelf
import me.zerot2.talaria.ui.chats.ChatListActions
import me.zerot2.talaria.ui.chats.ChatListContent
import me.zerot2.talaria.ui.chats.ChatListState
import me.zerot2.talaria.ui.chats.InboxSwipes
import me.zerot2.talaria.ui.chats.SwipeableChatRow
import me.zerot2.talaria.ui.theme.TalariaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class InboxSwipeTest {
    private val test = InstrumentationRegistry.getInstrumentation()

    @Test fun openingWaitsForContentButTheReadButtonStillMarksAReplyImmediately() {
        val activity = test.startActivitySync(Intent(test.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val items = listOf(
            AttentionItem(NoteKind.Reply, "alice", "one", "First reply"),
            AttentionItem(NoteKind.Request, null, "two", "Pending request"),
            AttentionItem(NoteKind.Report, "alice", "three", "New report"),
        )
        val actions = CopyOnWriteArrayList<String>()
        try {
            test.runOnMainSync { activity.setContent { TalariaTheme {
                Column(Modifier.safeDrawingPadding()) {
                    AttentionShelf(items, items.size, onOpen = { actions += "open-${it.target}" },
                        onRead = { actions += "read-${it.target}" }, onAll = {})
                }
            } } }
            for (item in items) {
                tap(clickBounds(item.title))
                waitFor { "open-${item.target}" in actions }
            }
            // A row click cannot acknowledge content that the destination may fail to load.
            assertEquals(listOf("open-one", "open-two", "open-three"), actions.toList())
            tap(clickBounds(activity.getString(R.string.notify_action_read)))
            waitFor { actions.size == 4 }
            assertEquals(listOf("open-one", "open-two", "open-three", "read-one"), actions.toList())
        } finally { test.runOnMainSync { activity.finish() } }
    }

    @Test fun previewsResumeForNewRowsAfterAVerticalDrag() {
        val activity = test.startActivitySync(Intent(test.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val rows = List(100) { SessionRow("chat-$it", title = "Conversation $it", preview = "List preview") }
        val state = ChatListState(chats = rows, loaded = true, archived = true)
        val requested = CopyOnWriteArrayList<String>()
        val actions = ChatListActions(loadPreview = { requested += it.id })
        try {
            test.runOnMainSync { activity.setContent {
                TalariaTheme { ChatListContent(state, actions, onOpenChat = {}) }
            } }
            val first = clickBounds("Conversation 0")
            waitFor { rows.first().id in requested }
            val initial = requested.toSet()
            val window = Rect().also(test.uiAutomation.rootInActiveWindow::getBoundsInScreen)
            val down = SystemClock.uptimeMillis()
            val start = window.bottom - first.height().toFloat()
            val end = first.exactCenterY()
            touch(down, MotionEvent.ACTION_DOWN, first.exactCenterX(), start)
            for (step in 1..12) {
                SystemClock.sleep(20)
                touch(down, MotionEvent.ACTION_MOVE, first.exactCenterX(), start + (end - start) * step / 12)
            }
            test.waitForIdleSync()
            assertEquals(initial, requested.toSet())
            touch(down, MotionEvent.ACTION_UP, first.exactCenterX(), end)
            // A preview request can precede the accessibility tree update for the new row.
            waitFor {
                requested.any { id ->
                    id !in initial && findClickable("Conversation " + id.removePrefix("chat-")) != null
                }
            }
        } finally { test.runOnMainSync { activity.finish() } }
    }

    @Test fun swipingRevealsOneRowAndOnlyATapChangesTheChat() {
        val context = test.targetContext
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val recorded = CopyOnWriteArrayList<String>()
        val pin = context.getString(R.string.chat_pin)
        val archive = context.getString(R.string.chat_archive)
        val unpin = context.getString(R.string.chat_unpin)
        val restore = context.getString(R.string.chat_unarchive)
        try {
            test.runOnMainSync { activity.setContent { TalariaTheme {
                val swipes = remember { InboxSwipes() }
                Column(Modifier.safeDrawingPadding()) {
                    for ((index, title) in listOf("First conversation", "Other conversation").withIndex()) {
                        val archived = index == 1
                        val chat = SessionRow(id = title, title = title, pinned = archived, archived = archived)
                        SwipeableChatRow(chat, false, archived, swipes,
                            onOpen = { recorded += "open-$index" }, onMore = { recorded += "more-$index" },
                            onPin = { recorded += "pin-$index" }, onArchive = { recorded += "archive-$index" })
                    }
                }
            } } }
            swipe(clickBounds("First conversation"))
            clickBounds(pin)
            clickBounds(archive)
            swipe(clickBounds("Other conversation"))
            clickBounds(unpin)
            clickBounds(restore)
            assertTrue(findClickable(pin) == null)
            assertTrue(recorded.isEmpty())
            tap(clickBounds(restore))
            waitFor { recorded == listOf("archive-1") && findClickable(restore) == null }
            swipe(clickBounds("First conversation"))
            tap(clickBounds(pin))
            waitFor { recorded == listOf("archive-1", "pin-0") && findClickable(pin) == null }
            tap(clickBounds("Other conversation"))
            waitFor { recorded.size == 3 }
            val first = requireNotNull(findClickable("First conversation"))
            assertTrue(first.performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK))
            waitFor { recorded.size == 4 }
            val accessiblePin = first.actionList.single { it.label?.toString() == pin }
            assertTrue(first.performAction(accessiblePin.id))
            waitFor { recorded.size == 5 }
            assertEquals(listOf("archive-1", "pin-0", "open-1", "more-0", "pin-0"), recorded.toList())
        } finally { test.runOnMainSync { activity.finish() } }
    }

    private fun findClickable(label: String): AccessibilityNodeInfo? {
        fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.isVisibleToUser && (node.text?.toString() == label || node.contentDescription?.toString() == label)) {
                var target: AccessibilityNodeInfo? = node
                while (target != null && !target.isClickable) target = target.parent
                if (target?.isEnabled == true) return target
            }
            return (0 until node.childCount).firstNotNullOfOrNull { find(node.getChild(it)) }
        }
        return find(test.uiAutomation.rootInActiveWindow)
    }

    private fun clickBounds(label: String): Rect {
        var result: Rect? = null
        waitFor {
            result = findClickable(label)?.let { node -> Rect().also(node::getBoundsInScreen) }
            result?.isEmpty == false
        }
        return requireNotNull(result)
    }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 8000
        while (SystemClock.uptimeMillis() < deadline) {
            test.waitForIdleSync()
            if (condition()) return
            SystemClock.sleep(40)
        }
        throw AssertionError("Inbox swipe state did not settle")
    }

    private fun tap(rect: Rect) {
        val down = SystemClock.uptimeMillis()
        touch(down, MotionEvent.ACTION_DOWN, rect.exactCenterX(), rect.exactCenterY())
        touch(down, MotionEvent.ACTION_UP, rect.exactCenterX(), rect.exactCenterY())
    }

    private fun swipe(rect: Rect) {
        val down = SystemClock.uptimeMillis()
        val start = rect.left + rect.width() * .84f
        val distance = rect.width() * .65f
        touch(down, MotionEvent.ACTION_DOWN, start, rect.exactCenterY())
        for (step in 1..8) {
            SystemClock.sleep(16)
            touch(down, MotionEvent.ACTION_MOVE, start - distance * step / 8f, rect.exactCenterY())
        }
        touch(down, MotionEvent.ACTION_UP, start - distance, rect.exactCenterY())
    }

    private fun touch(down: Long, action: Int, x: Float, y: Float) {
        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, x, y, 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        try { assertTrue(test.uiAutomation.injectInputEvent(event, true)) } finally { event.recycle() }
    }
}
