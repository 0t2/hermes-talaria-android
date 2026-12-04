package me.zerot2.talaria

import android.content.Intent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.zerot2.talaria.chat.ScheduledReport
import me.zerot2.talaria.ui.theme.TalariaTheme
import me.zerot2.talaria.ui.transcript.ScheduledReportCard
import org.junit.Assert.assertTrue
import org.junit.Test

class ScheduledReportCardTest {
    @Test fun expandedDefaultSurvivesReopeningAndTheReaderCanCollapseOneReport() {
        val test = InstrumentationRegistry.getInstrumentation()
        val context = test.targetContext
        val preferences = (context.applicationContext as TalariaApplication).container.preferences
        val original = preferences.expandedReports
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        fun find(node: AccessibilityNodeInfo?, label: String): AccessibilityNodeInfo? {
            if (node == null || node.text?.toString() == label) return node
            return (0 until node.childCount).firstNotNullOfOrNull { find(node.getChild(it), label) }
        }
        suspend fun button(label: Int): AccessibilityNodeInfo = withTimeout(10_000) {
            var node: AccessibilityNodeInfo?
            do {
                delay(60)
                node = find(test.uiAutomation.rootInActiveWindow, context.getString(label))
                while (node != null && !node.isClickable) node = node.parent
            } while (node == null)
            requireNotNull(node)
        }
        try {
            test.runOnMainSync {
                preferences.changeReportExpansion(true)
                assertTrue(Preferences(context).expandedReports)
                activity.setContent { TalariaTheme {
                    ScheduledReportCard(ScheduledReport("Daily", "One\nTwo\nThree\nFour"), "daily")
                } }
            }
            runBlocking {
                assertTrue(button(R.string.report_less).performAction(AccessibilityNodeInfo.ACTION_CLICK))
                button(R.string.report_more)
            }
            assertTrue(preferences.expandedReports)
        } finally {
            test.runOnMainSync { preferences.changeReportExpansion(original); activity.finish() }
        }
    }
}
