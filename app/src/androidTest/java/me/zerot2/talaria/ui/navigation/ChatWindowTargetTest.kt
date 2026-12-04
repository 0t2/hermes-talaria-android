package me.zerot2.talaria.ui.navigation

import android.content.Intent
import androidx.activity.compose.setContent
import android.os.Parcel
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class ChatWindowTargetTest {
    @Test fun secondaryContentReceivesItsOwnHardwareSendShortcut() {
        val test = InstrumentationRegistry.getInstrumentation()
        val context = test.targetContext
        val activity = test.startActivitySync(Intent(context, me.zerot2.talaria.MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as me.zerot2.talaria.MainActivity
        val ready = java.util.concurrent.CountDownLatch(1)
        val received = java.util.concurrent.atomic.AtomicBoolean()
        try {
            test.runOnMainSync { activity.setContent { me.zerot2.talaria.ui.theme.TalariaTheme {
                me.zerot2.talaria.ui.TalariaApp(windowContent = {
                    me.zerot2.talaria.ui.chatShortcuts { shortcut ->
                        (shortcut == me.zerot2.talaria.integration.Shortcut.Send).also(received::set)
                    }
                    androidx.compose.runtime.SideEffect { ready.countDown() }
                })
            } } }
            assertTrue(ready.await(10, java.util.concurrent.TimeUnit.SECONDS))
            test.runOnMainSync {
                val now = android.os.SystemClock.uptimeMillis()
                for (action in listOf(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.ACTION_UP))
                    activity.dispatchKeyEvent(android.view.KeyEvent(now, now, action, android.view.KeyEvent.KEYCODE_ENTER, 0, android.view.KeyEvent.META_CTRL_ON))
            }
            assertTrue(received.get())
        } finally { test.runOnMainSync { activity.finish() } }
    }

    @Test fun androidRestoresEachWindowsOwnerEvenWhenTheChatIdsMatch() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        for (owner in listOf(ChatWindowTarget("a", "account-a", "", "same", "A"),
            ChatWindowTarget("b", "account-b", "research", "same", "B"))) {
            val parcel = Parcel.obtain()
            try {
                owner.intent(context).writeToParcel(parcel, 0)
                parcel.setDataPosition(0)
                val restored = Intent.CREATOR.createFromParcel(parcel)
                assertEquals(owner, ChatWindowTarget.read(restored))
                restored.removeExtra("profile")
                assertNull(ChatWindowTarget.read(restored))
            } finally { parcel.recycle() }
        }
    }
}
