package me.zerot2.talaria

import android.content.Intent
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import me.zerot2.talaria.ui.files.PdfPages
import me.zerot2.talaria.ui.theme.TalariaTheme
import org.junit.Assert.fail
import org.junit.Test

class PdfViewerTest {
    private val test = InstrumentationRegistry.getInstrumentation()

    @Test fun aTallPageRendersAndTheViewerCanBeReopenedAfterDismissal() {
        val context = test.targetContext
        val pdf = File.createTempFile("tall-page", ".pdf", context.cacheDir)
        val document = PdfDocument()
        try {
            val page = document.startPage(PdfDocument.PageInfo.Builder(600, 12000, 1).create())
            page.canvas.drawRect(12f, 12f, 588f, 11988f, Paint().apply { color = Color.BLUE })
            document.finishPage(page)
            pdf.outputStream().use(document::writeTo)
        } finally {
            document.close()
        }

        val activity = test.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val source = mutableStateOf<File?>(pdf)
        val invalid = File.createTempFile("invalid", ".pdf", context.cacheDir).apply { writeText("invalid PDF") }
        val failed = context.getString(R.string.files_pdf_failed)
        val firstPage = context.getString(R.string.files_pdf_page, 1)
        try {
            test.runOnMainSync {
                activity.setContent {
                    TalariaTheme { source.value?.let { PdfPages(it) } ?: Text("Viewer closed") }
                }
            }
            waitFor(firstPage)
            test.runOnMainSync { source.value = null }
            waitFor("Viewer closed")
            test.runOnMainSync { source.value = pdf }
            // Dismiss as the replacement viewer begins its first render.
            test.waitForIdleSync()
            test.runOnMainSync { source.value = null }
            waitFor("Viewer closed")

            test.runOnMainSync { source.value = invalid }
            waitFor(failed)
        } finally {
            test.runOnMainSync { activity.finish() }
            pdf.delete()
            invalid.delete()
        }
    }

    private fun waitFor(label: String) {
        fun contains(node: AccessibilityNodeInfo): Boolean =
            node.text?.toString() == label || node.contentDescription?.toString() == label ||
                (0 until node.childCount).any { node.getChild(it)?.let(::contains) == true }

        val until = SystemClock.uptimeMillis() + 10_000
        while (SystemClock.uptimeMillis() < until) {
            if (test.uiAutomation.rootInActiveWindow?.let(::contains) == true) return
            SystemClock.sleep(75)
        }
        fail("Missing PDF viewer element: $label")
    }
}
