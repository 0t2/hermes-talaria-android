package me.zerot2.talaria

import android.content.ClipData
import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.test.platform.app.InstrumentationRegistry
import androidx.core.content.FileProvider
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.zerot2.talaria.ui.theme.TalariaTheme
import me.zerot2.talaria.ui.transcript.attachmentDropTarget
import org.junit.Assert.assertEquals
import org.junit.Test

class AttachmentDropTest {
    @Test fun aNativeFileDragReachesTheComposerWithoutUsingAnIntentOrSending() = runBlocking {
        val test = InstrumentationRegistry.getInstrumentation()
        val context = test.targetContext
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val imported = AtomicReference<List<String>>()
        val sender = AtomicReference<View>()
        val destination = AtomicReference<Rect>()
        val started = AtomicBoolean()
        val folder = File(context.cacheDir, "shared-snapshots").apply { mkdirs() }
        val sample = File.createTempFile("drag-fixture-", ".txt", folder).apply { writeText("Drag fixture") }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", sample)
        val staging = Job()
        try {
            test.runOnMainSync {
                activity.setContent { TalariaTheme {
                    val owner = LocalView.current
                    Column(Modifier.safeDrawingPadding()) {
                        AndroidView(factory = { host ->
                            Button(host).apply {
                                text = "Drag file fixture"
                                sender.set(this)
                                setOnTouchListener { view, event ->
                                    if (event.actionMasked != MotionEvent.ACTION_DOWN) return@setOnTouchListener true
                                    val file = ClipData.newUri(context.contentResolver, "Sample", uri)
                                    val began = view.startDragAndDrop(file, View.DragShadowBuilder(view), null,
                                        View.DRAG_FLAG_GLOBAL or View.DRAG_FLAG_GLOBAL_URI_READ)
                                    started.set(began)
                                    began
                                }
                            }
                        }, modifier = Modifier.fillMaxWidth().height(80.dp))
                        val drop = Modifier.attachmentDropTarget {
                            imported.set(it)
                            staging
                        }
                        Box(Modifier.fillMaxWidth().height(140.dp).then(drop).onGloballyPositioned { coordinates ->
                            val bounds = coordinates.boundsInRoot()
                            val origin = IntArray(2).also(owner::getLocationOnScreen)
                            destination.set(Rect(bounds.left.toInt() + origin[0], bounds.top.toInt() + origin[1],
                                bounds.right.toInt() + origin[0], bounds.bottom.toInt() + origin[1]))
                        }, contentAlignment = Alignment.Center) {
                            Text("Attachment destination")
                        }
                    }
                } }
            }
            withTimeout(5000) { while (sender.get() == null || destination.get() == null) delay(50) }
            val from = Rect()
            test.runOnMainSync {
                val view = sender.get()
                val origin = IntArray(2).also(view::getLocationOnScreen)
                from.set(origin[0], origin[1], origin[0] + view.width, origin[1] + view.height)
            }
            val to = destination.get()
            val downTime = SystemClock.uptimeMillis()
            fun inject(action: Int, x: Float, y: Float) {
                val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, x, y, 0)
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                try { test.uiAutomation.injectInputEvent(event, true) } finally { event.recycle() }
            }
            inject(MotionEvent.ACTION_DOWN, from.exactCenterX(), from.exactCenterY())
            val dragStarted = kotlinx.coroutines.withTimeoutOrNull(3000) {
                while (!started.get()) delay(50)
                true
            }
            assertEquals("Android drag did not start", true, dragStarted)
            for (step in 1..6) {
                val portion = step / 6f
                inject(MotionEvent.ACTION_MOVE, to.exactCenterX(),
                    from.exactCenterY() + (to.exactCenterY() - from.exactCenterY()) * portion)
                delay(50)
            }
            inject(MotionEvent.ACTION_UP, to.exactCenterX(), to.exactCenterY())
            withTimeout(4000) { while (imported.get() == null) delay(50) }
            assertEquals(listOf(uri.toString()), imported.get())
        } finally {
            staging.cancel()
            sample.delete()
            test.runOnMainSync { activity.finish() }
        }
    }
}
