package me.zerot2.talaria.ui.more

import android.content.Intent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.zerot2.talaria.MainActivity
import me.zerot2.talaria.R
import me.zerot2.talaria.ops.Board
import me.zerot2.talaria.ops.FOCUS_BOARD
import me.zerot2.talaria.ops.KanbanTask
import me.zerot2.talaria.ops.RecentApi
import me.zerot2.talaria.ops.TaskDetail
import me.zerot2.talaria.ops.askText
import me.zerot2.talaria.ui.theme.TalariaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentPageTest {
    @Test fun aNumberOpensItsIssueAndTheRestOfTheRowOpensTheTimeline() {
        val test = InstrumentationRegistry.getInstrumentation()
        val context = test.targetContext
        val now = System.currentTimeMillis() / 1000
        val address = "https://multica.example/w/issues/LAB-1"
        val card = KanbanTask("t_1", "LAB-1 New login", status = "running", createdAt = now - 60)
        val issue = """{"id":"i","code":"LAB-1","title":"New login","url":"$address","state":"doing","at":${now - 30},"card":"t_1","steps":[]}"""
        val data = KanbanTask("t_2", "data", status = "blocked", body = """{"talaria":"recent","v":1,"page":0,"at":$now,"items":[$issue]}""")
        val api = object : RecentApi {
            override suspend fun boards() = listOf(Board("main"), Board(FOCUS_BOARD))
            override suspend fun cards(board: String) = listOf(if (board == FOCUS_BOARD) data else card)
            override suspend fun task(board: String, id: String) = TaskDetail(card)
        }
        val opened = CopyOnWriteArrayList<String>()
        val asked = CopyOnWriteArrayList<String>()
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        fun find(node: AccessibilityNodeInfo?, matches: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.isVisibleToUser && matches(node)) return node
            return (0 until node.childCount).firstNotNullOfOrNull { find(node.getChild(it), matches) }
        }
        suspend fun waitFor(label: String): AccessibilityNodeInfo {
            while (true) {
                find(test.uiAutomation.rootInActiveWindow) { it.text?.toString() == label || it.contentDescription?.toString() == label }?.let { return it }
                delay(50)
            }
        }
        fun click(node: AccessibilityNodeInfo) {
            var target: AccessibilityNodeInfo? = node
            while (target != null && !target.isClickable) target = target.parent
            assertTrue(target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true)
        }
        try {
            lateinit var model: RecentViewModel
            test.runOnMainSync {
                model = RecentViewModel(api) { _, _ -> false }
                activity.setContent { TalariaTheme {
                    CompositionLocalProvider(LocalUriHandler provides object : UriHandler { override fun openUri(uri: String) { opened += uri } }) {
                        RecentPage(model, "default", openCard = { _, _ -> }, openChat = { _, _ -> }, ask = { asked += it }) {}
                    }
                } }
            }
            runBlocking { withTimeout(15_000) {
                click(waitFor(context.getString(R.string.recent_issue, "LAB-1")))
                while (opened.isEmpty()) delay(50)
                assertEquals(listOf(address), opened.toList())
                assertNull(model.open)
                click(waitFor("New login"))
                waitFor(context.getString(R.string.recent_timeline))
                assertEquals("main/t_1", model.open?.key)
                click(waitFor(context.getString(R.string.recent_ask)))
                while (asked.isEmpty()) delay(50)
                assertEquals(listOf(model.open!!.askText(context.getString(R.string.recent_ask_text))), asked.toList())
            } }
        } finally { test.runOnMainSync { activity.finish() } }
    }
}
