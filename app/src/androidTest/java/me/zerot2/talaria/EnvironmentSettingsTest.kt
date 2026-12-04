package me.zerot2.talaria

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Intent
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.auth.Saved
import me.zerot2.talaria.auth.SavedStore
import me.zerot2.talaria.auth.SessionState
import me.zerot2.talaria.auth.TokenSet
import me.zerot2.talaria.net.newHttpClient
import me.zerot2.talaria.ui.account.EnvironmentSettings
import me.zerot2.talaria.ui.theme.TalariaTheme
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test

class EnvironmentSettingsTest {
    @Test fun asksBeforeAccessAndClearsARevealedValueOnPause() = runBlocking {
        val test = InstrumentationRegistry.getInstrumentation()
        val context = test.targetContext
        val key = "FIXTURE_VARIABLE"
        val value = "environment-fixture-only"
        val reads = AtomicInteger()
        val reveals = AtomicInteger()
        val http = newHttpClient().newBuilder().addInterceptor { chain ->
            val request = chain.request()
            check(request.url.isHttps && request.url.queryParameter("profile") == "work")
            val json = when (request.url.encodedPath) {
                "/api/env" -> {
                    reads.incrementAndGet()
                    """{"$key":{"is_set":true,"custom":true}}"""
                }
                "/api/env/reveal" -> {
                    reveals.incrementAndGet()
                    """{"key":"$key","value":"$value"}"""
                }
                else -> error("Unexpected request")
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(json.toResponseBody("application/json".toMediaType())).build()
        }.build()
        val initial = Saved(id = "editor-qa", address = "https://fixture.invalid", username = "demo",
            profile = "work", tokens = TokenSet("fixture-token"))
        val store = object : SavedStore {
            @Volatile private var saved = initial
            override fun read() = saved
            override fun write(saved: Saved) { this.saved = saved }
        }
        val folder = File(context.cacheDir, "environment-ui-fixture")
        val dash = Dashboard(initial, store, http, folder, folder)
        dash.session.restore()

        val activity = test.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val lifecycle = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this)
        }

        val automation = test.uiAutomation
        val flags = automation.serviceInfo.flags
        fun tree(node: AccessibilityNodeInfo?): Sequence<AccessibilityNodeInfo> = sequence {
            if (node != null && node.refresh()) {
                yield(node)
                for (index in 0 until node.childCount) yieldAll(tree(node.getChild(index)))
            }
        }
        // API 28 can lose its active accessibility root when a secure dialog closes.
        fun nodes(label: String) = automation.windows.asSequence()
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
            .mapNotNull { it.root?.takeIf { root -> root.packageName == context.packageName } }
            .flatMap(::tree)
            .filter { it.text?.contains(label) == true || it.contentDescription?.contains(label) == true }

        suspend fun visible(label: String) {
            val shown = withTimeoutOrNull(10_000) {
                while (nodes(label).none()) delay(75)
                true
            }
            assertEquals("Expected to see: $label (reads=$reads, reveals=$reveals)", true, shown)
        }

        suspend fun tap(label: String, stage: String = label) {
            fun clickFrom(node: AccessibilityNodeInfo): Boolean {
                var target: AccessibilityNodeInfo? = node
                while (target != null && !target.isClickable) target = target.parent
                return target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
            }
            val clicked = withTimeoutOrNull(10_000) {
                while (!nodes(label).any(::clickFrom)) delay(75)
                true
            }
            if (clicked != true) {
                val matches = nodes(label).map { it.isClickable to it.isVisibleToUser }.toList()
                fail("Expected to tap $stage (reads=$reads, reveals=$reveals, matches=$matches)")
            }
        }

        try {
            automation.serviceInfo = automation.serviceInfo.apply {
                this.flags = flags or AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            }
            test.runOnMainSync {
                lifecycle.lifecycle.currentState = Lifecycle.State.RESUMED
                activity.setContent {
                    TalariaTheme {
                        CompositionLocalProvider(LocalLifecycleOwner provides lifecycle) {
                            val owner by dash.session.state.collectAsStateWithLifecycle()
                            EnvironmentSettings(dash, owner as SessionState.SignedIn, "work", "Fixture") {}
                        }
                    }
                }
            }
            val switch = context.getString(R.string.environment_switch)
            tap(switch, "initial switch")
            val risk = context.getString(R.string.environment_risk)
            visible(risk)
            assertEquals(0, reads.get())
            tap(context.getString(R.string.action_cancel))
            withTimeout(5000) { while (nodes(risk).any()) delay(75) }
            assertEquals(0, reads.get())
            tap(switch, "switch after cancellation")
            visible(risk)
            tap(context.getString(R.string.environment_enable))
            visible(key)
            assertEquals(1, reads.get())
            assertTrue(store.read().environmentEditor)
            assertEquals(0, reveals.get())

            tap(key)
            tap(context.getString(R.string.environment_reveal))
            visible(value)
            assertEquals(1, reveals.get())
            test.runOnMainSync {
                assertTrue(activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
                lifecycle.lifecycle.currentState = Lifecycle.State.STARTED
            }
            withTimeout(5000) { while (nodes(value).any()) delay(75) }
            test.runOnMainSync { lifecycle.lifecycle.currentState = Lifecycle.State.RESUMED }
            visible(key)
            assertEquals(2, reads.get())
            assertTrue(nodes(value).none())
        } finally {
            automation.serviceInfo = automation.serviceInfo.apply { this.flags = flags }
            test.runOnMainSync {
                lifecycle.lifecycle.currentState = Lifecycle.State.DESTROYED
                activity.finish()
            }
            folder.deleteRecursively()
        }
    }
}
