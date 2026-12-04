package me.zerot2.talaria

import android.content.Intent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.zerot2.talaria.chat.*
import me.zerot2.talaria.ui.theme.TalariaTheme
import me.zerot2.talaria.ui.transcript.ClarifyCard
import me.zerot2.talaria.ui.transcript.GatewayEventCard
import me.zerot2.talaria.ui.transcript.ToolRiskDetails
import org.junit.Test

class GatewayEventDetailsUiTest {
    @Test fun restoredChoiceAndStructuredDetailsAreAccessible() {
        val test = InstrumentationRegistry.getInstrumentation()
        val context = test.targetContext
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        fun hasText(node: AccessibilityNodeInfo?, text: String): Boolean {
            if (node == null) return false
            return node.text?.toString() == text || (0 until node.childCount).any { hasText(node.getChild(it), text) }
        }
        fun visible(text: String) = runBlocking {
            withTimeout(10_000) { while (!hasText(test.uiAutomation.rootInActiveWindow, text)) delay(50) }
        }
        try {
            val batch = ClarifyRequest("batch", listOf(ClarifyQuestion("q","Destination", emptyList(),false)),
                answers = mapOf("q" to "Taipei"))
            test.runOnMainSync { activity.setContent { TalariaTheme { ClarifyCard(batch, onAnswer = {}) } } }
            visible(context.getString(R.string.batch_saved))
            visible("Taipei")
            val details = EventDetails.Plugin("triage", "run-4", "review", mapOf("state" to "ready"))
            val card = NoticeItem("card", "plugin.card", "Review request", details)
            test.runOnMainSync { activity.setContent { TalariaTheme { Column {
                GatewayEventCard(card, details)
                ToolRiskDetails(ToolOutputRisk("call-7", "high", listOf("Secret detected"), true))
            } } } }
            visible(context.getString(R.string.detail_attribute, "state", "ready"))
            visible(context.getString(R.string.detail_call_id, "call-7"))
            visible("Secret detected")
            visible(context.getString(R.string.detail_redacted))
        } finally { test.runOnMainSync { activity.finish() } }
    }
}
