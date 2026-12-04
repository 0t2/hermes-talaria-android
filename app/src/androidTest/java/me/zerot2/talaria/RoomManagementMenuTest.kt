package me.zerot2.talaria

import android.content.Intent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import me.zerot2.talaria.management.advertisedRoomOperations
import me.zerot2.talaria.ui.management.OperationMenu
import me.zerot2.talaria.ui.theme.TalariaTheme
import org.junit.Assert.assertNull
import org.junit.Test

class RoomManagementMenuTest {
    @Test fun authorityMenuShowsGrantRegistrationAndOmitsReplicaPromotion() {
        val test = InstrumentationRegistry.getInstrumentation()
        val context = test.targetContext
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val capabilities = Json.parseToJsonElement("""{"driver":true,"methods":["groups.peer.register","groups.list"]}""").jsonObject
        fun find(node: AccessibilityNodeInfo?, text: String): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.text?.toString()?.removeSuffix("▾")?.trim() == text) return node
            return (0 until node.childCount).firstNotNullOfOrNull { find(node.getChild(it), text) }
        }
        try {
            test.runOnMainSync { activity.setContent { TalariaTheme {
                OperationMenu(advertisedRoomOperations(capabilities), R.string.parity_rooms, true) {}
            } } }
            runBlocking { withTimeout(10_000) {
                val title = context.getString(R.string.parity_rooms)
                while (true) {
                    var button = find(test.uiAutomation.rootInActiveWindow, title)
                    while (button != null && !button.isClickable) button = button.parent
                    if (button?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) break
                    delay(60)
                }
                val registration = context.getString(R.string.parity_register_a_peer_member)
                while (find(test.uiAutomation.rootInActiveWindow, registration) == null) delay(60)
                assertNull(find(test.uiAutomation.rootInActiveWindow, context.getString(R.string.parity_promote_a_room_replica)))
            } }
        } finally { test.runOnMainSync { activity.finish() } }
    }
}
