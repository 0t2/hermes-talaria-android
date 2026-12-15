package me.zerot2.talaria
import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CopyOnWriteArrayList
import me.zerot2.talaria.ui.theme.TalariaTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import me.zerot2.talaria.chat.SecretRequest
import me.zerot2.talaria.ui.transcript.SecretCard
import me.zerot2.talaria.ui.providers.CredentialInput
import me.zerot2.talaria.ui.providers.CredentialField

class CredentialPromptTest {
    private val test = InstrumentationRegistry.getInstrumentation()

    @Test fun vaultPromptNamesTheRightBotAndDeclinesWithoutCredentials() {
        val context = test.targetContext
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val answers = CopyOnWriteArrayList<String>()
        val prompt = SecretRequest("qa", "vault.save_login", "https://example.invalid", "ignored")
        try {
            test.runOnMainSync { activity.setContent {
                TalariaTheme { SecretCard(prompt, onAnswer = { answers.add(it) }, profile = "work") }
            } }
            val title = context.getString(R.string.parity_vault_login) + " · work"
            waitFor { findClickable(title)?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true }
            val cancel = context.getString(R.string.clarify_skip)
            waitFor { findClickable(cancel) != null }
            waitFor { findNode("https://example.invalid", clickable = false) != null }
            assertTrue(answers.isEmpty())
            assertTrue(findClickable(cancel)!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            waitFor { answers.isNotEmpty() }
            assertEquals(listOf(""), answers.toList())
        } finally { test.runOnMainSync { activity.finish() } }
    }

    @Test fun pickedCredentialStaysOutsideTheEditableFieldAndCanBeRemoved() {
        val context = test.targetContext
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val input = CredentialInput()
        val picked = "sample-credential"
        try {
            test.runOnMainSync {
                input.typed.edit { append("earlier") }
                input.replace(picked)
                activity.setContent { TalariaTheme { CredentialField(input, "Password", null) } }
            }
            val remove = context.getString(R.string.action_remove)
            waitFor { findClickable(remove) != null }
            assertTrue(input.typed.text.isEmpty())
            assertEquals(picked, input.value())
            assertTrue(findNode(picked, clickable = false) == null)
            assertTrue(findClickable(remove)!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            waitFor { !input.hasValue && findClickable(remove) == null }
            assertTrue(input.value().isEmpty())
        } finally { test.runOnMainSync { activity.finish() } }
    }

    private fun findClickable(label: String) = findNode(label, clickable = true)

    private fun findNode(label: String, clickable: Boolean): AccessibilityNodeInfo? {
        fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            if (node == null) return null
            if (node.isVisibleToUser && node.text?.toString() == label) {
                if (!clickable) return node
                var target: AccessibilityNodeInfo? = node
                while (target != null && !target.isClickable) target = target.parent
                if (target?.isEnabled == true) return target
            }
            return (0 until node.childCount).firstNotNullOfOrNull { find(node.getChild(it)) }
        }
        return find(test.uiAutomation.rootInActiveWindow)
    }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 8000
        while (SystemClock.uptimeMillis() < deadline) {
            test.waitForIdleSync()
            if (condition()) return
            SystemClock.sleep(40)
        }
        throw AssertionError("The protected login prompt did not settle")
    }
}
