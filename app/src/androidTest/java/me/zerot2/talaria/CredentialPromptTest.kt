package me.zerot2.talaria
import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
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
import me.zerot2.talaria.ui.transcript.ConnectorActions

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

    @Test fun longSudoCommandLeavesThePasswordAndButtonsOnScreen() {
        val context = test.targetContext
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val answers = CopyOnWriteArrayList<String>()
        val command = (1..120).joinToString(" && ") { "sudo install -m 0644 file$it.conf /etc/example/file$it.conf" }
        try {
            test.runOnMainSync { activity.setContent {
                TalariaTheme { SecretCard(SecretRequest("qa", "sudo", command, ""), onAnswer = { answers.add(it) }) }
            } }
            val skip = context.getString(R.string.clarify_skip)
            fun fits() = findClickable(skip) != null &&
                findNode(context.getString(R.string.secret_hint_sudo), clickable = false) != null
            waitFor { fits() }
            waitFor { findClickable(context.getString(R.string.approval_show_all))
                ?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true }
            waitFor { findClickable(context.getString(R.string.approval_show_less)) != null }
            assertTrue(fits())
            assertTrue(findClickable(skip)!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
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

    @Test fun connectorOpensThePrivateLoginLinkOnlyOnTapAndCanStillBeSkipped() {
        val context = test.targetContext
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val actions = CopyOnWriteArrayList<String>()
        val host = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this)
        }
        val url = "https://login.example.invalid/oauth?state=sample"
        val row = kotlinx.serialization.json.Json.parseToJsonElement(
            """{"action":"authorize","state":"initiated","launch":{"target":"https://example.invalid/mcp/"},"connect_url":"$url"}"""
        ) as kotlinx.serialization.json.JsonObject
        try {
            test.runOnMainSync {
                host.lifecycle.currentState = Lifecycle.State.RESUMED
                activity.setContent {
                    CompositionLocalProvider(LocalLifecycleOwner provides host) {
                        TalariaTheme { androidx.compose.foundation.layout.Column {
                            ConnectorActions(row, busy = false, ready = true,
                                skip = { actions.add("skip") }, approve = { actions.add("approve") },
                                onReturn = { actions.add("refresh") }, open = { actions.add(it.toString()) })
                        } }
                    }
                }
            }
            val login = context.getString(R.string.action_sign_in)
            waitFor { findClickable(login) != null }
            assertTrue(actions.isEmpty())
            assertTrue(findNode("https://login.example.invalid", clickable = false) != null)
            assertTrue(findNode(url, clickable = false) == null)
            assertTrue(findClickable(context.getString(R.string.parity_f_approve)) == null)
            assertTrue(findClickable(login)!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            waitFor { findNode(context.getString(R.string.caps_sign_in_waiting), clickable = false) != null }
            assertEquals(listOf(url), actions.toList())
            // Returning from the browser checks once. An unrelated resume must not check again.
            repeat(2) {
                test.runOnMainSync {
                    host.lifecycle.currentState = Lifecycle.State.STARTED
                    host.lifecycle.currentState = Lifecycle.State.RESUMED
                }
                waitFor { "refresh" in actions }
            }
            assertTrue(findClickable(context.getString(R.string.clarify_skip))!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            waitFor { "skip" in actions }
            assertEquals(listOf(url, "refresh", "skip"), actions.toList())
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
