package me.zerot2.talaria

import android.content.Intent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.zerot2.talaria.chat.ModelCapability
import me.zerot2.talaria.chat.ModelOptions
import me.zerot2.talaria.chat.ModelProvider
import me.zerot2.talaria.ui.ModelPickerState
import me.zerot2.talaria.ui.ModelSheet
import me.zerot2.talaria.ui.theme.TalariaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ModelSheetTest {
    @Test fun thinkingMenuShowsDeclaredLevelsAndKeepsTheCurrentLevel() {
        val test = InstrumentationRegistry.getInstrumentation()
        val context = test.targetContext
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val capability = ModelCapability(canDisableReasoning = false, reasoningEfforts = listOf("none", "low", "high"))
        val provider = ModelProvider("fixture", models = listOf("model"), capabilities = mapOf("model" to capability))
        val state = ModelPickerState(ModelOptions(listOf(provider)), provider = "fixture", model = "model", reasoning = "medium")
        val picked = CompletableDeferred<String>()
        fun find(node: AccessibilityNodeInfo?, text: String): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.text?.toString() == text) return node
            return (0 until node.childCount).firstNotNullOfOrNull { find(node.getChild(it), text) }
        }
        fun find(text: String) = find(test.uiAutomation.rootInActiveWindow, text)
        suspend fun click(text: String) {
            while (true) {
                var node = find(text)
                while (node != null && !node.isClickable) node = node.parent
                if (node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return
                delay(60)
            }
        }

        try {
            test.runOnMainSync {
                activity.setContent {
                    TalariaTheme {
                        ModelSheet("Model", state, { _, _, _, _ -> }, {}, {}, {}, onReasoning = { picked.complete(it) })
                    }
                }
            }
            runBlocking {
                withTimeout(10_000) {
                    val medium = context.getString(R.string.reasoning_medium)
                    click("${context.getString(R.string.reasoning_title)} · $medium")
                    val low = context.getString(R.string.reasoning_low)
                    val high = context.getString(R.string.reasoning_high)
                    while (find(low) == null || find(high) == null || find(medium) == null) delay(60)
                    assertNull(find(context.getString(R.string.reasoning_none)))
                    assertNull(find(context.getString(R.string.reasoning_ultra)))
                    click(high)
                    assertEquals("high", picked.await())
                }
            }
        } finally {
            test.runOnMainSync { activity.finish() }
        }
    }
}
