package me.zerot2.talaria.ui.more

import android.content.Intent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import me.zerot2.talaria.MainActivity
import me.zerot2.talaria.ops.BoardColumn
import me.zerot2.talaria.ops.KanbanTask
import me.zerot2.talaria.ui.theme.TalariaTheme
import org.junit.Assert.*
import org.junit.Test

class BookBoardTest {
    @Test fun theTappedRightHandLaneSurvivesUnfoldAndRefold() {
        val test = InstrumentationRegistry.getInstrumentation()
        val context = test.targetContext
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val book = mutableStateOf(true)
        val selected = mutableStateOf<String?>("ready")
        val columns = listOf("triage", "todo", "ready", "blocked").map { BoardColumn(it, listOf(KanbanTask(it, "Task-$it"))) }
        fun find(node: AccessibilityNodeInfo?, label: String): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.text?.toString() == label && node.isVisibleToUser) return node
            return (0 until node.childCount).firstNotNullOfOrNull { find(node.getChild(it), label) }
        }
        suspend fun waitFor(label: String): AccessibilityNodeInfo {
            while (true) { find(test.uiAutomation.rootInActiveWindow, label)?.let { return it }; delay(50) }
        }
        try {
            test.runOnMainSync {
                val mid = activity.resources.displayMetrics.widthPixels / 2f
                activity.setContent { TalariaTheme {
                    LaneBoard(columns, selected.value, { selected.value = it }, {}, {}, Modifier,
                        if (book.value) Rect(mid - 3, 0f, mid + 3, 900f) else null)
                } }
            }
            runBlocking { withTimeout(15_000) {
                waitFor("Task-ready")
                waitFor("Task-blocked")
                val blocked = context.getString(me.zerot2.talaria.R.string.status_blocked)
                var chip: AccessibilityNodeInfo? = waitFor("$blocked · 1")
                while (chip != null && !chip.isClickable) chip = chip.parent
                assertTrue(chip?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true)
                while (selected.value != "blocked") delay(50)
                test.runOnMainSync { book.value = false }
                waitFor("Task-blocked")
                while (find(test.uiAutomation.rootInActiveWindow, "Task-ready") != null) delay(50)
                test.runOnMainSync { book.value = true }
                waitFor("Task-ready")
                waitFor("Task-blocked")
                assertEquals("blocked", selected.value)
            } }
        } finally { test.runOnMainSync { activity.finish() } }
    }
}
