package me.zerot2.talaria

import android.app.Notification
import android.app.NotificationManager
import android.os.Build
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import me.zerot2.talaria.notify.ChatNotifications
import me.zerot2.talaria.privateinbox.*
import org.junit.Assert.*
import org.junit.Test

class PrivateInboxTest {
    @Test fun remindersContainOnlyLocalLabelsAndCollapsePerDashboard() {
        val runner = InstrumentationRegistry.getInstrumentation()
        val context = runner.targetContext
        if (Build.VERSION.SDK_INT >= 33) {
            runner.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        }
        val manager = context.getSystemService(NotificationManager::class.java)
        val dashboard = UUID.randomUUID().toString()
        val tag = "talaria-private-inbox:$dashboard"
        try {
            repeat(2) { ChatNotifications.privateInbox(context, dashboard) }
            for (i in 1..50) {
                if (manager.activeNotifications.any { it.tag == tag }) break
                Thread.sleep(50)
            }
            val note = manager.activeNotifications.single { it.tag == tag }.notification
            assertEquals(Notification.VISIBILITY_SECRET, note.visibility)
            assertEquals(context.getString(R.string.private_inbox), note.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
            assertEquals(context.getString(R.string.private_message), note.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
            assertTrue(note.flags and Notification.FLAG_AUTO_CANCEL != 0)
            assertNotNull(note.contentIntent)
            assertNull(note.actions)
        } finally {
            manager.cancel(tag, 0)
        }
    }

    @Test fun importedKeyIsNonExportableAndAccountBound() {
        val account = "test-" + UUID.randomUUID()
        val keys = InboxKeys(account)
        val device = keys.pair("talaria1.AAECAwQFBgcICQoLDA0ODxAREhMUFRYXGBkaGxwdHh8")
        try {
            val restored = InboxKeys(account).load()!!
            assertNull(restored.key.encoded)
            assertNull(InboxKeys("$account-other").load())
            val row = Row.parse("/inbox", restored.id, "630dcd2966c4336691125448.2000086400.00000000-0000-4000-8000-000000000001.jwe")!!
            assertEquals("你好\n", decrypt(restored, row, "eyJhbGciOiJkaXIiLCJlbmMiOiJBMjU2R0NNIiwia2lkIjoiNjMwZGNkMjk2NmM0MzM2NjkxMTI1NDQ4In0..BwcHBwcHBwcHBwcH.dEjDJB8t7cb2rSOwuGfAq5Fwrxrpg6MjzItuyjTuAisXdN1c6CTWqCDOkc3yJ-kWi2WDeeWRLD-t2NHPVYizwGiVwAK5-BrxfOsHcNahPPirVjFFlJQ_RppfS3wcQn__7LWtSWPr8SryIKYEvOKCON9d6xQXYUYKiteOvw.qvxPqAQzSj0JTDnFQcwkaw").text)
        } finally {
            keys.forget(device)
        }
        assertNull(keys.load())
    }
}
