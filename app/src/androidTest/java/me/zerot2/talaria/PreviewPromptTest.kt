package me.zerot2.talaria

import android.content.Intent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.webkit.WebViewFeature
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.async
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.zerot2.talaria.chat.PageTheme
import me.zerot2.talaria.chat.agentPage
import me.zerot2.talaria.chat.string
import me.zerot2.talaria.ui.transcript.ChatSurfaces
import me.zerot2.talaria.ui.transcript.LocalChatSurfaces
import me.zerot2.talaria.ui.theme.TalariaTheme
import me.zerot2.talaria.ui.transcript.WebContent
import me.zerot2.talaria.ui.transcript.WebPageDialog
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

class PreviewPromptTest {
    @Test fun agentReadsAndScrollsOnlyAnOpenPreview() = runBlocking {
        val test = InstrumentationRegistry.getInstrumentation()
        val context = test.targetContext
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val surfaces = ChatSurfaces()
        val html = """
            <div id="position" style="position:fixed;top:0">Before scrolling</div>
            <div style="height:2200px">Preview body</div>
            <button id="test" onclick="document.getElementById('clicked').textContent = 'Activated'">Test control</button>
            <p id="clicked">Waiting</p>
            <input aria-label="Password" type="password" value="fixture-password">
            <form id="form">
              <input id="name" aria-label="Name"><button id="submit">Submit form</button>
            </form>
            <p id="status">Not submitted</p>
            <a id="jump" href="#last">Jump</a>
            <div style="height:600px"></div><p id="last">Last</p>
            <p id="history">Start here</p>
            <script>
                function setFixtureStatus(text) { document.getElementById("status").textContent = text; }
                document.getElementById("form").onsubmit = event => {
                    event.preventDefault();
                    setFixtureStatus("Submitted " + document.getElementById("name").value);
                };
                document.getElementById("name").onkeyup = event => setFixtureStatus("Pressed " + event.key);
                addEventListener("hashchange", () => document.getElementById("history").textContent = location.hash || "Start here");
                addEventListener("scroll", () => document.getElementById("position").textContent = "Scrolled");
            </script>
        """.trimIndent()
        val content = WebContent(agentPage(html, PageTheme(false, "#222", "#444", "#047", "#ccc", "#fff")), own = false)

        suspend fun request(method: String, payload: JsonObject = JsonObject(emptyMap())) =
            withContext(Dispatchers.Main) { surfaces.request(method, payload) }

        try {
            assertNull(request("preview.read"))
            test.runOnMainSync {
                activity.setContent {
                    TalariaTheme {
                        CompositionLocalProvider(LocalChatSurfaces provides surfaces) {
                            WebPageDialog("Preview", content, null, sendPrompt = null, onDismiss = {}, agentPath = "preview.html")
                        }
                    }
                }
            }
            withTimeout(45_000) {
                while (request("preview.read")?.string("text")?.contains("Before scrolling") != true) delay(75)
                val slice = request("preview.read", buildJsonObject { put("start", 0); put("count", 6) })
                assertEquals("Before", slice?.string("text"))
                val refused = request("preview.act", buildJsonObject { put("action", "click"); put("selector", "#position") })
                assertEquals("false", refused?.get("success")?.toString())
                val elements = request("preview.act", buildJsonObject { put("action", "elements") })
                val entry = (elements?.get("elements") as JsonArray).map { it.jsonObject }.single { it.string("label") == "Test control" }
                assertEquals("Test control", entry.string("label"))
                assertFalse(elements.toString().contains("fixture-password"))
                val ref = entry.string("ref")
                val located = request("preview.act", buildJsonObject { put("action", "locate"); put("selector", "#test") })
                assertEquals("button", located?.string("tag"))
                val targeted = request("preview.act", buildJsonObject { put("action", "scroll"); put("ref", ref) })
                assertEquals("true", targeted?.get("success")?.toString())
                val click = buildJsonObject { put("action", "click"); put("ref", ref) }
                val confirmLabel = context.getString(R.string.web_preview_click_confirm)
                val cancelled = async { request("preview.act", click) }
                clickWhenVisible(test.uiAutomation::getRootInActiveWindow, context.getString(R.string.action_cancel))
                assertEquals("false", cancelled.await()?.get("success")?.toString())
                withTimeout(5000) {
                    while (find(test.uiAutomation.rootInActiveWindow, confirmLabel) != null) delay(75)
                }
                assertTrue(request("preview.read")?.string("text")?.contains("Waiting") == true)
                val confirmed = async { request("preview.act", click) }
                clickWhenVisible(test.uiAutomation::getRootInActiveWindow, confirmLabel)
                val clicked = confirmed.await()
                assertEquals(clicked?.string("error"), "true", clicked?.get("success")?.toString())
                assertTrue(request("preview.read")?.string("text")?.contains("Activated") == true)
                suspend fun act(action: String, selector: String? = null, extras: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit = {}) =
                    request("preview.act", buildJsonObject { put("action", action); put("selector", selector); extras() })

                fun succeeded(answer: JsonObject?) =
                    assertEquals(answer?.string("error"), "true", answer?.get("success")?.toString())
                suspend fun readUntil(value: String) {
                    val found = kotlinx.coroutines.withTimeoutOrNull(5000) {
                        while (request("preview.read")?.string("text")?.contains(value) != true) delay(75)
                        true
                    }
                    assertEquals("Preview did not show $value", true, found)
                }
                val typing = async { act("type", "#name") { put("text", "Sample"); put("submit", true) } }
                val ok = context.getString(R.string.action_ok)
                clickWhenVisible(test.uiAutomation::getRootInActiveWindow, ok)
                succeeded(typing.await())
                readUntil("Submitted Sample")
                withTimeout(5000) { while (find(test.uiAutomation.rootInActiveWindow, ok) != null) delay(75) }
                val pressing = async { act("press", "#name") { put("key", "Escape") } }
                clickWhenVisible(test.uiAutomation::getRootInActiveWindow, ok)
                succeeded(pressing.await())
                readUntil("Pressed Escape")
                val password = act("type", "input[type=password]") { put("text", "refused") }
                assertEquals("false", password?.get("success")?.toString())
                succeeded(act("pin", "#name") { put("text", "Marker") })
                succeeded(act("unpin", "#name"))
                val jumping = async { act("click", "#jump") }
                clickWhenVisible(test.uiAutomation::getRootInActiveWindow, confirmLabel)
                succeeded(jumping.await())
                readUntil("#last")
                succeeded(act("back"))
                readUntil("Start here")
                succeeded(act("forward"))
                readUntil("#last")
                succeeded(act("reload"))
                readUntil("Not submitted")

                val scrolled = request("preview.act", buildJsonObject { put("action", "scroll"); put("to", "bottom") })
                assertEquals("true", scrolled?.get("success")?.toString())
                while (request("preview.read")?.string("text")?.contains("Scrolled") != true) delay(75)
            }
            test.runOnMainSync { activity.setContent {} }
            withTimeout(5000) {
                while (request("preview.read") != null) delay(75)
            }
        } finally {
            test.runOnMainSync { activity.finish() }
        }
    }

    @Test fun pageCannotSendUntilTheNativeDialogConfirmsTheExactText() = runBlocking {
        val test = InstrumentationRegistry.getInstrumentation()
        assumeTrue("WebView does not offer a message listener", WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER))
        val context = test.targetContext
        val activity = test.startActivitySync(Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val submitted = CompletableDeferred<String>()
        val prompt = "Use the blue sample"
        val page = agentPage("""<p>Preview</p><script>window.hermes.send('$prompt');</script>""",
            PageTheme(false, "#222", "#444", "#047", "#ccc", "#fff"), previewPrompts = true)
        try {
            test.runOnMainSync { activity.setContent {
                TalariaTheme {
                    WebPageDialog("Preview", WebContent(page, own = false), null, sendPrompt = {
                        submitted.complete(it)
                        true
                    }, onDismiss = {})
                }
            } }
            withTimeout(15_000) {
                while (find(test.uiAutomation.rootInActiveWindow, prompt) == null) delay(75)
                assertFalse(submitted.isCompleted)
                clickWhenVisible(test.uiAutomation::getRootInActiveWindow, context.getString(R.string.web_preview_send))
                assertEquals(prompt, submitted.await())
            }
        } finally {
            test.runOnMainSync { activity.finish() }
        }
    }

    private suspend fun clickWhenVisible(root: () -> AccessibilityNodeInfo?, text: String) {
        val clicked = kotlinx.coroutines.withTimeoutOrNull(5_000) {
            while (true) {
                var target = find(root(), text)
                while (target != null && !target.isClickable) target = target.parent
                if (target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) break
                delay(75)
            }
            true
        }
        assertEquals("Could not activate $text", true, clicked)
    }

    private fun find(node: AccessibilityNodeInfo?, text: String): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.text?.toString() == text) return node
        return (0 until node.childCount).firstNotNullOfOrNull { find(node.getChild(it), text) }
    }
}
