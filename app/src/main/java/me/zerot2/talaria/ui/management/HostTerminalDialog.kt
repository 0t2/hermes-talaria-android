package me.zerot2.talaria.ui.management

import android.annotation.SuppressLint
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.io.ByteArrayInputStream
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.management.DashboardTerminal
import me.zerot2.talaria.management.HostTerminal
import me.zerot2.talaria.ui.transcript.ChatSurfaces
import me.zerot2.talaria.net.BinarySocket
import me.zerot2.talaria.net.HermesJson
import me.zerot2.talaria.net.SocketFrame
import me.zerot2.talaria.ui.SECURE_DIALOG
import me.zerot2.talaria.ui.components.BackBar
import me.zerot2.talaria.ui.replyToPage
import me.zerot2.talaria.ui.theme.Spacing
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8

private const val TERMINAL_ORIGIN = "https://appassets.androidplatform.net"
private const val TERMINAL_PAGE = "$TERMINAL_ORIGIN/assets/terminal/index.html"

@Serializable
private class TerminalMessage(val ready: Boolean = false, val received: Boolean = false, val cols: Int = 0,
    val rows: Int = 0, val text: String? = null, val readId: Int? = null, val result: JsonObject? = null)

/** Only this app-owned document can use the terminal bridge. Output is paced by xterm's write callback. */
private class TerminalPage(val reply: JavaScriptReplyProxy) {
    var cols = 80
    var rows = 24
    var outputWritten: CompletableDeferred<Unit>? = null

    private var readId = 0
    private var pendingRead: CompletableDeferred<JsonObject?>? = null

    suspend fun read(start: Int?, count: Int?): JsonObject? {
        if (pendingRead != null) return null
        val id = ++readId
        val result = CompletableDeferred<JsonObject?>()
        pendingRead = result
        return try {
            reply.replyToPage("""{"readId":$id,"start":${start ?: "null"},"count":${count ?: "null"}}""")
            withTimeoutOrNull(1500) { result.await() }
        } finally {
            pendingRead = null
        }
    }

    fun received(id: Int, result: JsonObject?) {
        if (id == readId) pendingRead?.complete(result)
    }

    suspend fun display(bytes: ByteString) {
        if (bytes.size == 0) return
        val written = CompletableDeferred<Unit>()
        outputWritten = written
        try {
            reply.replyToPage("""{"bytes":${JsonPrimitive(bytes.base64())}}""")
            if (withTimeoutOrNull(10_000) { written.await() } == null) throw IOException("Terminal output timed out")
        } finally { outputWritten = null }
    }

    fun resize(socket: BinarySocket) = socket.send("\u001b[RESIZE:$cols;$rows]")
}

@Composable
internal fun HostTerminalDialog(service: HostTerminal, onDismiss: () -> Unit) =
    TerminalDialog(service, R.string.host_terminal_title, service::open, service::end, null, onDismiss)

@Composable
internal fun DashboardTuiDialog(service: DashboardTerminal, surfaces: ChatSurfaces? = null, onDismiss: () -> Unit) =
    TerminalDialog(service, R.string.dashboard_tui, { _, _, _ -> service.tui() }, null, surfaces, onDismiss)

@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun TerminalDialog(
    service: Any,
    title: Int,
    open: suspend (String?, Int, Int) -> BinarySocket,
    end: (suspend (String) -> Boolean)?,
    surfaces: ChatSurfaces?,
    onDismiss: () -> Unit,
) {
    val supportsWebView = androidx.compose.ui.platform.LocalContext.current.applicationContext.let { app -> remember { me.zerot2.talaria.ui.transcript.webViewUsable(app) && WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER) } }
    var page by remember(service) { mutableStateOf<TerminalPage?>(null) }
    var socket by remember(service) { mutableStateOf<BinarySocket?>(null) }
    var terminalId by remember(service) { mutableStateOf<String?>(null) }
    var cwd by remember(service) { mutableStateOf("") }
    var error by remember(service) { mutableStateOf<Exception?>(null) }
    var attempt by remember(service) { mutableIntStateOf(0) }
    var pageVersion by remember(service) { mutableIntStateOf(0) }
    var rendererGone by remember(service) { mutableStateOf(false) }
    var connected by remember(service) { mutableStateOf(false) }
    var ended by remember(service) { mutableStateOf(false) }
    var closing by remember(service) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(supportsWebView, page, pageVersion) {
        if (supportsWebView && page == null && error == null) {
            delay(10_000)
            if (page == null && error == null) error = IOException("Terminal display did not start")
        }
    }

    LaunchedEffect(service, page, attempt) {
        val viewer = page ?: return@LaunchedEffect
        error = null
        ended = false
        try {
            viewer.reply.replyToPage("""{"reset":true}""")
            open(terminalId, viewer.cols, viewer.rows).use { stream ->
                socket = stream
                if (end == null) {
                    connected = true
                    viewer.resize(stream)
                }
                for (frame in stream.incoming) {
                    val details = if (end != null) HostTerminal.details(frame) else null
                    if (details != null && !details.closed) {
                        terminalId = details.terminalId
                        cwd = details.cwd
                        connected = true
                        viewer.resize(stream)
                    } else when (frame) {
                        is SocketFrame.Bytes -> viewer.display(frame.value)
                        is SocketFrame.Text -> if (end == null || !HostTerminal.isMetadata(frame.value)) viewer.display(frame.value.encodeUtf8())
                    }
                }
                when (stream.remoteCloseCode) {
                    1000, HostTerminal.SHELL_EXPIRED -> {
                        terminalId = null
                        ended = true
                    }
                    else -> if (!closing) error = IOException("Terminal viewer disconnected")
                }
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            error = e
        } finally {
            socket = null
            connected = false
        }
    }

    fun sendInput(text: String) {
        if (!connected || closing || text.isEmpty() || text.length > 64 * 1024) return
        try { socket?.send(text) } catch (e: IOException) { error = e }
    }

    fun close() {
        if (closing) return
        val id = terminalId
        if (id == null || end == null) {
            onDismiss()
        } else {
            closing = true
            scope.launch {
                try {
                    if (end(id)) onDismiss() else error = IOException("Terminal close could not be confirmed")
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    error = e
                } finally { closing = false }
            }
        }
    }

    BasicAlertDialog(onDismissRequest = ::close, properties = SECURE_DIALOG) {
        val window = LocalView.current
        val viewer = page
        if (surfaces != null && connected && viewer != null) {
            DisposableEffect(surfaces, viewer, window) {
                val release = surfaces.addTerminal(window::hasWindowFocus, viewer::read)
                onDispose(release)
            }
        }
        Surface(Modifier.fillMaxWidth().fillMaxHeight(0.92f), shape = MaterialTheme.shapes.large) {
            Column {
                BackBar(stringResource(title), ::close)
                if (surfaces != null) Text(stringResource(R.string.chat_terminal_agent_access),
                    Modifier.padding(horizontal = Spacing.medium), style = MaterialTheme.typography.bodySmall)
                if (cwd.isNotEmpty()) Text(cwd, Modifier.padding(horizontal = Spacing.medium), style = MaterialTheme.typography.labelMedium)
                if (supportsWebView && !connected && error == null && !ended && !closing) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (!supportsWebView || error != null || ended || closing) {
                    val unavailable = !supportsWebView || (error as? HermesException.Server)?.status == 404
                    Text(stringResource(when {
                        closing -> R.string.host_terminal_closing
                        unavailable -> R.string.host_terminal_unavailable
                        error != null && end == null -> R.string.dashboard_terminal_failed
                        error != null -> R.string.host_terminal_failed
                        else -> R.string.host_terminal_ended
                    }), Modifier.padding(horizontal = Spacing.medium), style = MaterialTheme.typography.bodySmall)
                    if (!closing && !unavailable && !connected) {
                        TextButton(onClick = {
                            if (page == null) {
                                error = null
                                rendererGone = false
                                pageVersion++
                            } else attempt++
                        }) { Text(stringResource(if (ended && end != null) R.string.host_terminal_open else R.string.action_retry)) }
                    }
                    if (!closing && error != null && terminalId != null) {
                        TextButton(onClick = onDismiss) { Text(stringResource(R.string.host_terminal_leave)) }
                    }
                }
                if (supportsWebView && !rendererGone) key(pageVersion) { AndroidView(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    factory = { context ->
                        val loader = WebViewAssetLoader.Builder()
                            .addPathHandler("/assets/terminal/", WebViewAssetLoader.PathHandler { name ->
                                if (name !in setOf("index.html", "terminal.js", "xterm.js", "addon-fit.js", "xterm.css")) null
                                else try {
                                    val mime = when (name.substringAfterLast('.')) { "js" -> "text/javascript"; "css" -> "text/css"; else -> "text/html" }
                                    WebResourceResponse(mime, "utf-8", context.assets.open("terminal/$name"))
                                } catch (_: IOException) { null }
                            }).build()
                        WebView(context).apply {
                            settings.javaScriptEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.domStorageEnabled = false
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                                    rendererGone = true
                                    page = null
                                    error = IOException("Terminal display stopped")
                                    return true
                                }
                                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest) =
                                    loader.shouldInterceptRequest(request.url)
                                        ?: WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(byteArrayOf()))
                            }
                            if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                                WebViewCompat.addWebMessageListener(this, "TalariaTerminal", setOf(TERMINAL_ORIGIN)) { view, message, origin, top, reply ->
                                    if (!top || origin.toString().trimEnd('/') != TERMINAL_ORIGIN || view.url != TERMINAL_PAGE) return@addWebMessageListener
                                    val data = runCatching { HermesJson.decodeFromString<TerminalMessage>(message.data.orEmpty()) }.getOrNull()
                                        ?: return@addWebMessageListener
                                    val current = page ?: if (data.ready) TerminalPage(reply).also { page = it } else return@addWebMessageListener
                                    if (data.received) current.outputWritten?.complete(Unit)
                                    if (data.readId != null) current.received(data.readId, data.result)
                                    if (data.cols in 2..2000 && data.rows in 1..1000) {
                                        current.cols = data.cols
                                        current.rows = data.rows
                                        try { if (connected) socket?.let(current::resize) } catch (e: IOException) { error = e }
                                    }
                                    data.text?.let(::sendInput)
                                }
                            }
                            loadUrl(TERMINAL_PAGE)
                        }
                    },
                    onRelease = { view -> view.destroy() },
                ) }
                Row(Modifier.padding(horizontal = Spacing.small), horizontalArrangement = Arrangement.SpaceEvenly) {
                    TextButton(enabled = connected && !closing, onClick = { sendInput("\u001b") }) { Text("Esc") }
                    TextButton(enabled = connected && !closing, onClick = { sendInput("\t") }) { Text("Tab") }
                    TextButton(enabled = connected && !closing, onClick = { sendInput("\u0003") }) { Text("Ctrl+C") }
                    TextButton(enabled = connected && !closing, onClick = { sendInput("\u001b[A") }) { Text("↑") }
                    TextButton(enabled = connected && !closing, onClick = { sendInput("\u001b[B") }) { Text("↓") }
                    TextButton(enabled = connected && !closing, onClick = { sendInput("\r") }) { Text("↵") }
                }
            }
        }
    }
}
