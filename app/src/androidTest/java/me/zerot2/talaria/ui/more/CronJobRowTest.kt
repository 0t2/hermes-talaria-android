package me.zerot2.talaria.ui.more

import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.test.platform.app.InstrumentationRegistry
import me.zerot2.talaria.MainActivity
import me.zerot2.talaria.R
import me.zerot2.talaria.ops.CronJob
import me.zerot2.talaria.ui.theme.TalariaTheme
import org.junit.Test

class CronJobRowTest {
    @Test fun previousFailureAndNextOccurrenceAreIndependentOfTheCurrentState() {
        val test = InstrumentationRegistry.getInstrumentation()
        val context = test.targetContext
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val recurring = CronJob("report", "Report", state = "scheduled",
            nextRunAt = "2026-12-03T09:00:00+08:00", lastStatus = "error")
        val job = mutableStateOf(recurring)
        fun text(node: AccessibilityNodeInfo?): String = buildString {
            if (node == null) return@buildString
            node.text?.let { appendLine(it) }
            for (index in 0 until node.childCount) append(text(node.getChild(index)))
        }
        val noNext = context.getString(R.string.cron_no_next)
        val nextPrefix = context.getString(R.string.cron_next, "NEXT").substringBefore("NEXT")
        fun check(state: Int, failure: Int, hasNext: Boolean) {
            val until = SystemClock.uptimeMillis() + 8000
            do {
                test.waitForIdleSync()
                val words = text(test.uiAutomation.rootInActiveWindow)
                if (context.getString(state) in words && context.getString(failure) in words &&
                    (noNext in words) == !hasNext && (!hasNext || nextPrefix in words)) return
                SystemClock.sleep(50)
            } while (SystemClock.uptimeMillis() < until)
            throw AssertionError("Missing schedule state or next occurrence for ${job.value}")
        }
        try {
            test.runOnMainSync { activity.setContent { TalariaTheme { CronJobRow(job.value, false) {} } } }
            check(R.string.cron_state_scheduled, R.string.cron_last_failed, true)
            test.runOnMainSync { job.value = recurring.copy(enabled = false, state = "completed", lastStatus = "delivery_failed") }
            check(R.string.cron_state_completed, R.string.cron_delivery_failed, false)
            test.runOnMainSync { job.value = recurring.copy(lastStatus = "ok") }
            check(R.string.cron_state_scheduled, R.string.work_success, true)
        } finally { test.runOnMainSync { activity.finish() } }
    }
}
