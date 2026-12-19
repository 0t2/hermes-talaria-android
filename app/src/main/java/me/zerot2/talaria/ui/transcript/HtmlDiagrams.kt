package me.zerot2.talaria.ui.transcript

import android.webkit.WebView
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import me.zerot2.talaria.R
import me.zerot2.talaria.chat.jsonForHtml
import kotlin.coroutines.resume

internal const val MAX_DIAGRAM_LENGTH = 20_000

/** Only fixed app scripts run here. Diagram text stays in the untrusted document and is never code. */
private suspend fun WebView.evaluateChartScript(script: String): String? =
    suspendCancellableCoroutine { result ->
        evaluateJavascript(script) { if (result.isActive) result.resume(it) }
    }

internal fun diagramSources(result: String): List<String> =
    runCatching { Json.decodeFromString<List<String>>(result) }.getOrNull().orEmpty()
        .take(12).filter { it.isNotBlank() && it.length <= MAX_DIAGRAM_LENGTH }

/** No new origin, asset access, network permission or JavaScript bridge for the document. */
internal suspend fun WebView.drawHtmlDiagrams(): List<String> {
    if (evaluateChartScript("!!document.querySelector('.mermaid, pre, code.language-mermaid, [data-lang=mermaid]')") != "true") {
        return emptyList()
    }
    val assets = context.assets
    val helper = withContext(Dispatchers.IO) {
        assets.open("web/html-mermaid.js").bufferedReader().use { it.readText() }
    }
    val failed = jsonForHtml(context.getString(R.string.web_diagram_failed))
    val unsupported = jsonForHtml(context.getString(R.string.web_diagram_unsupported))
    val result = evaluateChartScript("$helper($failed, $unsupported, $MAX_DIAGRAM_LENGTH)") ?: return emptyList()
    val sources = diagramSources(result)
    if (sources.isEmpty()) return emptyList()

    // The offline bundle is large. Only read it for a document with an undrawn diagram.
    if (evaluateChartScript("!!window.mermaid && typeof window.mermaid.render === 'function'") != "true") {
        val library = withContext(Dispatchers.IO) {
            assets.open("web/mermaid.min.js").bufferedReader().use { it.readText() }
        }
        evaluateChartScript(library)
    }
    evaluateChartScript("window.__talariaDrawCharts()")
    return sources
}

@Composable
internal fun HtmlDiagramControls(view: WebView, sources: List<String>) {
    var fit by remember { mutableStateOf(false) }
    var source by remember { mutableStateOf(false) }
    Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
        TextButton(enabled = !source, onClick = {
            fit = !fit
            @Suppress("DEPRECATION")
            view.zoomBy((view.resources.displayMetrics.density / view.scale).coerceIn(0.01f, 100f))
            view.evaluateJavascript("""
                document.documentElement.toggleAttribute('data-talaria-fit', $fit);
                document.querySelector('[data-talaria-chart]').scrollIntoView({block:'start'});
            """.trimIndent(), null)
        }) {
            Text(stringResource(if (fit) R.string.web_fit_width else R.string.web_fit_diagram))
        }
        TextButton(onClick = {
            source = !source
            view.evaluateJavascript("document.documentElement.toggleAttribute('data-talaria-source', $source)", null)
        }) {
            Text(stringResource(if (source) R.string.files_preview else R.string.files_show_source))
        }
        CopyButton(remember(sources) { sources.joinToString("\n\n") }, R.string.web_copy_source)
    }
}
