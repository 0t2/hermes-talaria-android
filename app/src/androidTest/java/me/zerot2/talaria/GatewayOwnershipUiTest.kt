package me.zerot2.talaria

import android.content.Intent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.*
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import me.zerot2.talaria.chat.ClarifyQuestion
import me.zerot2.talaria.chat.ClarifyRequest
import me.zerot2.talaria.chat.GatewayNotice
import me.zerot2.talaria.ui.theme.TalariaTheme
import me.zerot2.talaria.ui.transcript.ClarifyCard
import me.zerot2.talaria.ui.transcript.GatewayNoticeList
import org.junit.Assert.*
import org.junit.Test

class GatewayOwnershipUiTest {
    @Test fun dismissingANoticeLeavesThePluginAnswerCardUsable() {
        val test = InstrumentationRegistry.getInstrumentation()
        val context = test.targetContext
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val notice = GatewayNotice("credits", "Low balance", "Usage details", null)
        val long = "Blue or green with a long description. ".repeat(8) + "(Recommended)"
        val question = ClarifyRequest("request", listOf(ClarifyQuestion("q0", "Choose a color", listOf(long), false)), owner = "command")
        val answer = CompletableDeferred<Map<String, String?>>()
        fun find(node: AccessibilityNodeInfo?, label: String): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.text?.toString() == label || node.contentDescription?.toString() == label) return node
            return (0 until node.childCount).firstNotNullOfOrNull { find(node.getChild(it), label) }
        }
        suspend fun awaitLabel(label: String): AccessibilityNodeInfo {
            while (true) {
                find(test.uiAutomation.rootInActiveWindow, label)?.let { return it }
                delay(50)
            }
        }
        suspend fun tap(label: String) {
            // Selection and the enabled submit button can arrive in separate accessibility updates.
            while (true) {
                var button: AccessibilityNodeInfo? = awaitLabel(label)
                while (button != null && !button.isClickable) button = button.parent
                if (button?.isEnabled == true && button.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return
                delay(50)
            }
        }
        try {
            test.runOnMainSync { activity.setContent {
                var visible by remember { mutableStateOf(listOf(notice)) }
                TalariaTheme { Column {
                    GatewayNoticeList(visible) { visible = visible - it }
                    ClarifyCard(question, onAnswer = { answer.complete(it) })
                } }
            } }
            runBlocking { withTimeout(15_000) {
                awaitLabel(notice.detail)
                tap(context.getString(R.string.gateway_notice_dismiss))
                while (find(test.uiAutomation.rootInActiveWindow, notice.text) != null) delay(50)
                awaitLabel(context.getString(R.string.gateway_plugin_question))
                awaitLabel(context.getString(R.string.prompt_recommended))
                tap(context.getString(R.string.prompt_expand))
                awaitLabel(context.getString(R.string.prompt_collapse))
                assertFalse(answer.isCompleted)
                tap(context.getString(R.string.prompt_collapse))
                tap(context.getString(R.string.prompt_recommended))
                awaitLabel(context.getString(R.string.prompt_collapse))
                tap(context.getString(R.string.clarify_submit))
                assertEquals(mapOf("q0" to long), answer.await())
            } }
        } finally { test.runOnMainSync { activity.finish() } }
    }
}
