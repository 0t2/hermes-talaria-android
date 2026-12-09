package me.zerot2.talaria

import android.content.Intent
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.ui.Alignment
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.*
import me.zerot2.talaria.ui.components.ChatScaffold
import me.zerot2.talaria.ui.theme.TalariaTheme
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicReference

class ChatPostureTest {
    @Test fun retryingConnectionNoticeCanBeTapped() {
        val test = InstrumentationRegistry.getInstrumentation()
        val activity = test.startActivitySync(Intent(test.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val retried = java.util.concurrent.atomic.AtomicBoolean()
        val bounds = AtomicReference(Rect.Zero)
        try {
            test.runOnMainSync {
                activity.setContent {
                    TalariaTheme {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Box(Modifier.onGloballyPositioned { bounds.set(it.boundsInWindow()) }) {
                                me.zerot2.talaria.ui.transcript.LinkNotice(
                                    me.zerot2.talaria.chat.Link.Offline(
                                        me.zerot2.talaria.auth.HermesException.Unreachable(java.io.IOException()),
                                        final = false,
                                    ),
                                    onRetry = { retried.set(true) },
                                )
                            }
                        }
                    }
                }
            }
            runBlocking {
                withTimeout(10_000) {
                    while (bounds.get().isEmpty) delay(25)
                    val centre = bounds.get().center
                    val down = SystemClock.uptimeMillis()
                    for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
                        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, centre.x, centre.y, 0)
                        event.source = InputDevice.SOURCE_TOUCHSCREEN
                        try {
                            test.uiAutomation.injectInputEvent(event, true)
                        } finally {
                            event.recycle()
                        }
                    }
                    while (!retried.get()) delay(25)
                }
            }
        } finally {
            test.runOnMainSync { activity.finish() }
        }
    }

    @Test fun transcriptAndSingleDraftSurviveTabletopTransitions() {
        val test = InstrumentationRegistry.getInstrumentation()
        val activity = test.startActivitySync(Intent(test.targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val fold = mutableStateOf<Rect?>(null)
        val transcript = AtomicReference(Rect.Zero)
        val composer = AtomicReference(Rect.Zero)
        val field = AtomicReference<Any>()
        try {
            test.runOnMainSync { activity.setContent { TalariaTheme {
                ChatScaffold(hinge = fold.value, topBar = {}, bottomBar = {
                    val identity = remember { Any() }
                    SideEffect { field.set(identity) }
                    Text("Draft", Modifier.onGloballyPositioned { composer.set(it.boundsInWindow()) })
                }) { padding ->
                    Box(Modifier.fillMaxSize().padding(padding).onGloballyPositioned { transcript.set(it.boundsInWindow()) })
                }
            } } }
            runBlocking { withTimeout(10000) {
                while (composer.get().height == 0f) delay(25)
                val identity = field.get()
                val middle = composer.get().top / 2
                test.runOnMainSync { fold.value = Rect(0f, middle, 1000f, middle + 8) }
                while (transcript.get().bottom > middle + 1 || composer.get().top < middle + 7) delay(25)
                assertSame(identity, field.get())
                test.runOnMainSync { fold.value = null }
                while (transcript.get().bottom < middle + 16) delay(25)
                assertSame(identity, field.get())
            } }
        } finally { test.runOnMainSync { activity.finish() } }
    }
}
