package me.zerot2.talaria.ui.transcript

import me.zerot2.talaria.ui.theme.Spacing
import me.zerot2.talaria.ui.theme.AppStyle
import android.annotation.SuppressLint
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.core.graphics.createBitmap
import androidx.core.graphics.get
import androidx.core.net.toUri
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.Image
import android.util.LruCache
import android.graphics.Canvas
import android.graphics.Bitmap
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color as AndroidColor
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.coroutines.resume
import me.zerot2.talaria.chat.string
import me.zerot2.talaria.net.HermesJson
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewCompat
import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebMessageCompat
import androidx.webkit.WebViewFeature
import java.io.ByteArrayInputStream
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import me.zerot2.talaria.R
import me.zerot2.talaria.TalariaApplication
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.SessionState
import me.zerot2.talaria.chat.ASSET_HOST
import me.zerot2.talaria.chat.GatewayPreview
import me.zerot2.talaria.chat.isDevicePreview
import me.zerot2.talaria.chat.Navigation
import me.zerot2.talaria.chat.PageTheme
import me.zerot2.talaria.chat.PREVIEW_PROMPT_LIMIT
import me.zerot2.talaria.chat.agentPage
import me.zerot2.talaria.chat.externalHosts
import me.zerot2.talaria.chat.PageAssets
import me.zerot2.talaria.chat.mathPage
import me.zerot2.talaria.ui.navigation.LocalWindowDashboard
import me.zerot2.talaria.chat.mermaidPage
import me.zerot2.talaria.chat.navigationFor
import me.zerot2.talaria.ui.LocalMediaLoader
import me.zerot2.talaria.ui.MediaLoader
import me.zerot2.talaria.ui.replyToPage
import me.zerot2.talaria.chat.MAX_PAGE_BYTES
import androidx.browser.customtabs.CustomTabsIntent
import android.widget.Toast

/**
 * A page to show in a WebView that is shut in: no access to files or to the app, no storage,
 * no navigation, and no network beyond what [own] and [allowedHosts] say.
 *
 * @param own a page of the app's own making (a diagram, a formula): it may load the app's
 *   assets and nothing else. Otherwise the page is something the agent wrote, and may load
 *   nothing at all unless the user allowed [allowedHosts] for it.
 */
class WebContent(val html: String, val own: Boolean, val allowedHosts: Set<String> = emptySet())

internal val LocalPreviewPrompt = staticCompositionLocalOf<(suspend (String) -> Boolean)?> { null }

private const val PREVIEW_BRIDGE = "TalariaPreview"

/** What a page reports about itself when the app asks. None of it is trusted beyond being a number and two flags. */
private class Measured(val height: Float, val done: Boolean, val error: String)

/**
 * The WebView every web block in a chat is drawn with. The rules, which hold for all of them:
 * The app learns the page's height by asking and treats the answer as an untrusted number.
 * Only a full-screen file preview may propose a prompt. A page cannot read files or content, keep storage, open
 * windows or navigate; a link the user taps opens in the browser.
 *
 * @param interactive whether the page takes touches. In a chat it does not: the chat scrolls over it.
 */
/** False while the system WebView is missing, turned off or being updated: making one would crash. */
internal fun webViewUsable(context: android.content.Context): Boolean =
    try {
        android.webkit.WebSettings.getDefaultUserAgent(context)
        true
    } catch (_: Exception) {
        false
    }

@Composable
private fun SandboxedWeb(
    content: WebContent,
    interactive: Boolean,
    modifier: Modifier = Modifier,
    onMeasured: (Measured) -> Unit = {},
    onGone: () -> Unit = {},
    onPrompt: ((String, JavaScriptReplyProxy) -> Unit)? = null,
    /** Given for a page that stands still once drawn: called with a picture of it, which can then take its place. */
    onPicture: ((Bitmap) -> Unit)? = null,
    onView: ((WebView?) -> Unit)? = null,
) {
    val application = LocalContext.current.applicationContext
    if (!remember { webViewUsable(application) }) {
        Text(
            stringResource(R.string.web_unavailable),
            modifier.padding(Spacing.medium),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    val measured by rememberUpdatedState(onMeasured)
    var web by remember { mutableStateOf<WebView?>(null) }
    var load by remember(content) { mutableIntStateOf(0) }
    var diagrams by remember(content, load) { mutableStateOf(emptyList<String>()) }
    val page = web
    // Check readiness in composition. An effect launched for load 0 can otherwise see load 1,
    // claim the diagram nodes, and get cancelled before it draws them.
    if (page != null && !content.own && load > 0) {
        LaunchedEffect(page, content, load) { diagrams = page.drawHtmlDiagrams() }
    }
    Column(modifier) {
        if (interactive && page != null && diagrams.isNotEmpty()) {
            key(content, load) { HtmlDiagramControls(page, diagrams) }
        }
        SandboxedView(
            modifier = Modifier.fillMaxWidth().weight(1f), content = content, interactive = interactive,
            onPrompt = onPrompt, onView = { web = it; onView?.invoke(it) }, onGone = onGone,
            onLoaded = { load++ },
        )
    }
    LaunchedEffect(page, content) {
        val view = page
        if (view == null) return@LaunchedEffect
        // Asked a few times: pictures arrive, a diagram takes a moment to draw.
        for (wait in listOf(120L, 250L, 500L, 800L, 1_200L, 2_000L, 3_000L, 4_000L, 8_000L)) {
            delay(wait)
            var answer: Measured? = null
            var answered = false
            view.evaluateJavascript(MEASURE) { reply ->
                answer = parseMeasured(reply)
                answered = true
            }
            var waited = 0
            while (!answered && waited++ < 40) delay(25)
            val result = answer ?: continue
            measured(result)
            if (content.own && result.done) {
                if (onPicture != null && result.error.isEmpty() && result.height > 0f) {
                    // Once the card has taken the page's height. A picture with nothing on it is not used.
                    delay(350)
                    if (view.width > 0 && view.height > 0) {
                        val picture = createBitmap(view.width, view.height)
                        view.draw(Canvas(picture))
                        if (hasInk(picture)) onPicture(picture)
                    }
                }
                break
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun SandboxedView(
    modifier: Modifier, content: WebContent, interactive: Boolean,
    onPrompt: ((String, JavaScriptReplyProxy) -> Unit)?, onView: (WebView?) -> Unit,
    onGone: () -> Unit, onLoaded: () -> Unit,
) {
    val application = LocalContext.current.applicationContext
    val dashboard = LocalWindowDashboard.current ?: (application as? TalariaApplication)?.container?.active
    val prompt by rememberUpdatedState(onPrompt)
    val mounted by rememberUpdatedState(onView)
    val gone by rememberUpdatedState(onGone)
    val loaded by rememberUpdatedState(onLoaded)
    AndroidView(
        modifier = modifier,
        factory = { context ->
            WebView(context).apply {
                if (onPrompt != null && WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
                    WebViewCompat.addWebMessageListener(this, PREVIEW_BRIDGE, setOf("*")) { _, message, _, isMainFrame, reply ->
                        val text = if (isMainFrame && message.type == WebMessageCompat.TYPE_STRING) message.data?.trim().orEmpty() else ""
                        if (text.isNotEmpty() && text.length <= PREVIEW_PROMPT_LIMIT) prompt?.invoke(text, reply)
                        else reply.replyToPage("""{"ok":false,"error":"invalid"}""")
                    }
                }
                setBackgroundColor(AndroidColor.TRANSPARENT)
                isVerticalScrollBarEnabled = interactive
                isHorizontalScrollBarEnabled = interactive
                overScrollMode = WebView.OVER_SCROLL_NEVER
                settings.apply {
                    javaScriptEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                    domStorageEnabled = false
                    @Suppress("DEPRECATION")
                    databaseEnabled = false
                    @Suppress("DEPRECATION")
                    saveFormData = false
                    setGeolocationEnabled(false)
                    setSupportMultipleWindows(false)
                    javaScriptCanOpenWindowsAutomatically = false
                    mediaPlaybackRequiresUserGesture = true
                    cacheMode = WebSettings.LOAD_NO_CACHE
                    mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                    setSupportZoom(interactive)
                    builtInZoomControls = interactive
                    displayZoomControls = false
                    // The page is given the theme's colours; the WebView must not darken it a second time.
                    if (WebViewFeature.isFeatureSupported(WebViewFeature.ALGORITHMIC_DARKENING)) {
                        WebSettingsCompat.setAlgorithmicDarkeningAllowed(this, false)
                    }
                }
            }
        },
        update = { view ->
            // Loaded once for each page: recomposition must not start it again.
            if (view.tag !== content) {
                view.tag = content
                view.settings.blockNetworkLoads = !content.own && content.allowedHosts.isEmpty()
                val signedIn = dashboard?.session?.state?.value as? SessionState.SignedIn
                view.webViewClient = SandboxClient(content, signedIn?.server?.host, onLoaded = { loaded() }) {
                    mounted(null)
                    gone()
                }
                // A page of the agent's has no address at all, and so no origin, cookies or storage of its own.
                view.loadDataWithBaseURL(if (content.own) "https://$ASSET_HOST/" else null, content.html, "text/html", "utf-8", null)
                mounted(view)
            }
        },
        onRelease = { view ->
            mounted(null)
            view.stopLoading()
            view.destroy()
        },
    )
}

/** Whether anything was drawn: a WebView asked for its picture too early hands back an empty one. */
private fun hasInk(picture: Bitmap): Boolean {
    val stepX = maxOf(1, picture.width / 40)
    val stepY = maxOf(1, picture.height / 40)
    for (y in 0 until picture.height step stepY) {
        for (x in 0 until picture.width step stepX) {
            if (picture[x, y] ushr 24 != 0) return true
        }
    }
    return false
}

/** The app's own question to a page; the page cannot change what is asked, only what is answered. */
private const val MEASURE =
    "(function(){try{var b=document.body;var h=b?Math.max(b.getBoundingClientRect().height,b.scrollHeight):0;" +
        "return JSON.stringify({h:h,done:window.__done===true,error:String(window.__error||'').slice(0,300)})}catch(e){return '{}'}})()"

private fun parseMeasured(reply: String?): Measured? = try {
    // The WebView hands back JSON text holding the string the expression returned.
    val fields = Json.decodeFromString<JsonObject>(Json.decodeFromString<String>(reply.orEmpty()))
    val height = (fields["h"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
    Measured(
        height = if (height.isFinite()) height.toFloat().coerceIn(0f, 20_000f) else 0f,
        done = (fields["done"] as? JsonPrimitive)?.booleanOrNull == true,
        error = (fields["error"] as? JsonPrimitive)?.content.orEmpty(),
    )
} catch (_: Exception) {
    null
}

internal class SandboxClient(
    private val content: WebContent,
    private val dashboardHost: String?,
    private val onLoaded: () -> Unit = {},
    private val onGone: () -> Unit,
) : WebViewClient() {
    override fun onPageFinished(view: WebView, url: String?) {
        if (!content.own && view.tag === content) onLoaded()
    }

    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
        val address = request.url.toString()
        val displayed = view.url
        val current = displayed?.substringBefore('#')
        if (!content.own && request.isForMainFrame && address != displayed && address.substringBefore('#') == current &&
            (current == "about:blank" || current.startsWith("data:"))) return false
        if (navigationFor(address, request.hasGesture()) == Navigation.OpenInBrowser) {
            try {
                view.context.startActivity(Intent(Intent.ACTION_VIEW, request.url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: ActivityNotFoundException) {
                // No browser: the link leads nowhere.
            }
        }
        return true
    }

    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
        val url = request.url
        return when {
            url.scheme == "data" || url.scheme == "blob" || url.scheme == "about" -> null
            content.own -> if (url.host == ASSET_HOST && request.method == "GET") asset(view, url.path.orEmpty()) else refused()
            request.method == "GET" -> fetch(url.toString())
            else -> refused()
        }
    }

    override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
        // A page that crashed its renderer must not take the app with it.
        onGone()
        return true
    }

    private fun asset(view: WebView, path: String): WebResourceResponse {
        val name = path.removePrefix("/")
        if (!ASSET_NAME.matches(name)) return refused()
        val type = when (name.substringAfterLast('.')) {
            "js" -> "text/javascript"
            "css" -> "text/css"
            "woff2" -> "font/woff2"
            else -> return refused()
        }
        return try {
            WebResourceResponse(type, if (type.startsWith("text/")) "utf-8" else null, view.context.assets.open("web/$name"))
        } catch (_: IOException) {
            refused()
        }
    }

    /** Something a page was allowed to load, fetched by the app so that it can see where the name leads. */
    private fun fetch(url: String): WebResourceResponse = try {
        PageAssets.fetch(url, content.allowedHosts, dashboardHost)?.let { asset ->
            WebResourceResponse(
                asset.type.substringBefore(';').trim().ifEmpty { "application/octet-stream" },
                asset.type.substringAfter("charset=", "").trim().ifEmpty { null },
                200,
                "OK",
                mapOf("Access-Control-Allow-Origin" to "*"),
                ByteArrayInputStream(asset.bytes),
            )
        } ?: refused()
    } catch (_: IOException) {
        refused()
    }

    private fun refused() = WebResourceResponse("text/plain", "utf-8", 403, "Refused", emptyMap(), ByteArrayInputStream(ByteArray(0)))

    private companion object {
        val ASSET_NAME = Regex("(fonts/)?[A-Za-z0-9_.-]+")
    }
}

/** The app's colours as a page gets them. */
@Composable
private fun pageTheme(): PageTheme {
    val colors = MaterialTheme.colorScheme
    fun css(color: Color) = "#%06x".format(color.toArgb() and 0xFFFFFF)
    return PageTheme(
        dark = colors.surface.luminance() < 0.5f,
        foreground = css(colors.onSurface),
        mutedForeground = css(colors.onSurfaceVariant),
        accent = css(colors.primary),
        border = css(colors.outlineVariant),
        card = css(colors.surfaceContainerHigh),
    )
}

/** How many WebViews the chat on screen holds. Each costs memory that a long chat of diagrams would run out of. */
private val alive = AtomicInteger()
private const val MAX_ALIVE = 6

/**
 * Pictures of diagrams and formulas that were drawn. A diagram needs a WebView and megabytes
 * of script to draw, and nothing at all to be looked at afterwards.
 */
private data class PictureKey(val html: String, val width: Int)
private val pictures = object : LruCache<PictureKey, Bitmap>(32 * 1024 * 1024) {
    override fun sizeOf(key: PictureKey, value: Bitmap) = value.byteCount + key.html.length * 2
}

/** Heights pages were measured at, so that a card takes its room at once when it comes back on screen. */
private val heights = object : LinkedHashMap<Int, Float>(64, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, Float>?) = size > 200
}

private enum class Drawing { Working, Shown, Failed }

/**
 * A page drawn inside a reply, as tall as its content up to [cap]. It takes no touches there;
 * a tap opens it full screen, where it scrolls and zooms.
 *
 * @param onFailed the page could not be drawn: the caller shows something else in its place
 */
@Composable
internal fun WebCard(content: WebContent, cap: Dp, onOpen: () -> Unit, onFailed: () -> Unit) {
    // The page's text holds the theme; the width decides how it was laid out.
    val pictureKey = PictureKey(content.html, LocalWindowInfo.current.containerSize.width)
    var picture by remember(pictureKey) { mutableStateOf(if (content.own) pictures.get(pictureKey) else null) }
    val still = picture
    if (still != null) {
        Image(
            bitmap = remember(still) { still.asImageBitmap() },
            contentDescription = null,
            modifier = Modifier
                .fillMaxWidth()
                .height(with(LocalDensity.current) { still.height.toDp() })
                .clickable(onClick = onOpen),
            contentScale = ContentScale.FillWidth,
        )
        return
    }
    LiveWebCard(
        content = content,
        cap = cap,
        onOpen = onOpen,
        onFailed = onFailed,
        onPicture = if (content.own) {
            { drawn ->
                pictures.put(pictureKey, drawn)
                picture = drawn
            }
        } else {
            null
        },
    )
}

@Composable
private fun LiveWebCard(content: WebContent, cap: Dp, onOpen: () -> Unit, onFailed: () -> Unit, onPicture: ((Bitmap) -> Unit)?) {
    val key = content.html.hashCode()
    var height by remember(key) { mutableStateOf(heights[key]) }
    var state by remember(key) { mutableStateOf(if (heights[key] != null) Drawing.Shown else Drawing.Working) }
    // Past the limit a card is a button: the page is drawn when it is opened.
    val drawn = remember(key) { alive.incrementAndGet() <= MAX_ALIVE }
    DisposableEffect(key) { onDispose { alive.decrementAndGet() } }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height((height ?: 120f).dp.coerceIn(40.dp, cap))
            .clickable(onClick = onOpen),
        contentAlignment = Alignment.Center,
    ) {
        if (!drawn) {
            Text(stringResource(R.string.web_tap_to_draw), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            return@Box
        }
        SandboxedWeb(
            content = content,
            interactive = false,
            modifier = Modifier.fillMaxSize(),
            onMeasured = { measured ->
                when {
                    content.own && measured.error.isNotEmpty() -> {
                        state = Drawing.Failed
                        onFailed()
                    }
                    measured.height > 0f && (!content.own || measured.done) -> {
                        height = measured.height
                        heights[key] = measured.height
                        state = Drawing.Shown
                    }
                }
            },
            onGone = {
                state = Drawing.Failed
                onFailed()
            },
            onPicture = onPicture,
        )
        // Over the page: the chat keeps its scrolling, and a tap opens the page.
        Box(Modifier.fillMaxSize().clickable(onClick = onOpen))
        if (state == Drawing.Working) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
    }
}

/** A page on the whole screen, where it can be scrolled, zoomed and used. */
@Composable
private fun WebPageDialog(title: String, content: WebContent, source: String?, onDismiss: () -> Unit) {
    WebPageDialog(title, content, source, sendPrompt = null, onDismiss = onDismiss)
}

private data class PreviewPrompt(val text: String, val reply: JavaScriptReplyProxy)

@Composable
internal fun GatewayPreviewLink(preview: GatewayPreview, onDismiss: () -> Unit, onFile: (String) -> Unit) {
    val context = LocalContext.current
    val site = remember(preview) { preview.website }
    val file = remember(preview) { preview.file }
    if (site == null && file == null) return
    val local = remember(site) { site?.isDevicePreview() == true }
    var asking by remember(preview) { mutableStateOf(false) }
    fun openWebsite() {
        if (site == null) return
        runCatching {
            CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(context, site.toString().toUri())
        }.onFailure {
            Toast.makeText(context, R.string.providers_account_browser_unavailable, Toast.LENGTH_SHORT).show()
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        TextButton(
            modifier = Modifier.weight(1f, fill = false),
            onClick = {
                when {
                    local -> asking = true
                    site != null -> openWebsite()
                    file != null -> onFile(file)
                }
            },
        ) {
            val title = preview.label.takeIf(String::isNotBlank)
            val host = site?.toString()?.substringAfter("://")?.substringBefore('/')
            val name = when {
                local -> title ?: host
                site != null -> listOfNotNull(host, title).distinct().joinToString(" · ")
                else -> title ?: file?.substringAfterLast('/')
            }
            Icon(painterResource(R.drawable.ic_visibility_outline), null, Modifier.size(18.dp))
            Text(stringResource(R.string.files_preview) + " · " + name,
                Modifier.weight(1f, fill = false).padding(start = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (local) {
                Text(stringResource(R.string.preview_local), Modifier.padding(start = 8.dp),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        IconButton(onClick = onDismiss) {
            Icon(painterResource(R.drawable.ic_close), stringResource(R.string.preview_dismiss),
                Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (asking && site != null) {
        key(preview) {
            LocalPreviewDialog(site.toString(), onCancel = { asking = false }) {
                asking = false
                openWebsite()
            }
        }
    }
}

@Composable
private fun LocalPreviewDialog(url: String, onCancel: () -> Unit, onOpen: () -> Unit) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.preview_local)) },
        text = {
            Column(Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) {
                Text(stringResource(R.string.preview_local_hint))
                Text(url, Modifier.padding(top = 12.dp), style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = {
                    clipboard.setText(AnnotatedString(url))
                    copied = true
                }) { Text(stringResource(if (copied) R.string.code_copied else R.string.preview_copy)) }
            }
        },
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) } },
        confirmButton = { TextButton(onClick = onOpen) { Text(stringResource(R.string.preview_open_here)) } },
    )
}

@Composable
internal fun GatewayHtmlPreview(path: String, title: String, send: suspend (String) -> Boolean, dismiss: () -> Unit) {
    val loader = LocalMediaLoader.current
    val session = LocalReportSession.current
    val page by produceState<String?>(null, path, loader, session) {
        value = try {
            val file = loader?.file(path, session)
            file?.bytes?.takeIf { it.size <= MAX_PAGE_BYTES }?.toString(Charsets.UTF_8)
                ?.takeIf { '�' !in it }.orEmpty()
        } catch (_: HermesException) {
            ""
        }
    }
    val html = page
    when {
        html == null -> AlertDialog(onDismissRequest = dismiss, title = { Text(title) },
            text = { CircularProgressIndicator() },
            confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.action_close)) } })
        html.isEmpty() -> AlertDialog(onDismissRequest = dismiss, title = { Text(title) },
            text = { Text(stringResource(R.string.web_page_failed)) },
            confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.action_close)) } })
        else -> {
            val theme = pageTheme()
            val content = remember(html, theme) { WebContent(agentPage(html, theme, emptySet(), previewPrompts = true), own = false) }
            WebPageDialog(title, content, null, send, dismiss, agentPath = path)
        }
    }
}

private suspend fun readPreview(view: WebView, title: String, path: String, params: JsonObject): JsonObject? {
    val start = (params.number("start") ?: 0).coerceAtLeast(0)
    val count = (params.number("count") ?: 24_000).coerceIn(1, 24_000)
    // Evaluate a fixed reader. The request can supply offsets, never code or selectors.
    val result = withTimeoutOrNull(1200) {
        suspendCancellableCoroutine<String?> { answer ->
            view.evaluateJavascript(
                """(() => {
                    const text = (document.body && document.body.innerText) || "";
                    const start = Math.min($start, text.length);
                    const end = Math.min(start + $count, text.length);
                    return {start, end, text: text.slice(start, end), total_chars: text.length};
                })()"""
            ) { if (answer.isActive) answer.resume(it) }
        }
    } ?: return null
    val page = runCatching { HermesJson.decodeFromString<JsonObject>(result) }.getOrNull() ?: return null
    return buildJsonObject {
        put("start", page.number("start") ?: 0)
        put("end", page.number("end") ?: 0)
        put("total_chars", page.number("total_chars") ?: 0)
        put("text", page.string("text").orEmpty().take(count))
        put("kind", "html")
        put("url", "")
        put("path", path)
        put("title", title)
    }
}

private data class PendingPreviewAction(val review: PreviewControlReview, val decision: kotlinx.coroutines.CompletableDeferred<Boolean>)

@Composable
internal fun WebPageDialog(title: String, content: WebContent, source: String?, sendPrompt: (suspend (String) -> Boolean)?,
    onDismiss: () -> Unit, agentPath: String? = null,
) {
    val surfaces = LocalChatSurfaces.current
    var web by remember(content) { mutableStateOf<WebView?>(null) }
    val view = web
    var click by remember(content, view) { mutableStateOf<PendingPreviewAction?>(null) }
    if (surfaces != null && view != null && agentPath != null) {
        androidx.compose.runtime.DisposableEffect(surfaces, view, agentPath, title, content) {
            val controls = PreviewControls(view) { view.loadDataWithBaseURL(null, content.html, "text/html", "utf-8", null) }
            val release = surfaces.addPreview(view::hasWindowFocus) { method, params ->
                if (method == "preview.read") readPreview(view, title, agentPath, params)
                else controls.act(params) { review ->
                    if (click != null) false
                    else {
                        val request = PendingPreviewAction(review, kotlinx.coroutines.CompletableDeferred())
                        click = request
                        try { withTimeoutOrNull(7_500) { request.decision.await() } == true }
                        finally { if (click === request) click = null }
                    }
                }
            }
            onDispose {
                click?.decision?.complete(false)
                release()
            }
        }
    }
    var pending by remember(content) { mutableStateOf<PreviewPrompt?>(null) }
    var sending by remember(content) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.systemBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.extraSmall), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onDismiss) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.action_close)) }
                    Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (source != null) CopyButton(source, R.string.web_copy_source)
                }
                click?.let { request ->
                    key(request) {
                        Surface(color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                            Column(Modifier.fillMaxWidth().padding(Spacing.medium)) {
                                val review = request.review
                                val titleId = when (review.action) {
                                    "type" -> if (review.submit) R.string.web_preview_type_submit_review else R.string.web_preview_type_review
                                    "press" -> R.string.web_preview_press_review
                                    else -> R.string.web_preview_click_review
                                }
                                Text(stringResource(titleId, review.label))
                                review.input?.let { input ->
                                    Text(input, Modifier.heightIn(max = 96.dp).verticalScroll(androidx.compose.foundation.rememberScrollState()))
                                }
                                Row {
                                    TextButton(onClick = { request.decision.complete(false) }) {
                                        Text(stringResource(R.string.action_cancel))
                                    }
                                    TextButton(onClick = { request.decision.complete(true) }) {
                                        Text(stringResource(if (review.action == "click") R.string.web_preview_click_confirm else R.string.action_ok))
                                    }
                                }
                            }
                        }
                    }
                }
                SandboxedWeb(content, interactive = true, modifier = Modifier.fillMaxSize().padding(horizontal = Spacing.medium),
                    onView = if (agentPath != null) { next -> web = next } else null,
                    onPrompt = sendPrompt?.let { { text, reply ->
                        if (pending == null && !sending) pending = PreviewPrompt(text, reply)
                        else reply.replyToPage("""{"ok":false,"error":"rate-limited"}""")
                    } })
            }
        }
    }
    if (sendPrompt != null) pending?.let { request ->
        val decline = {
            pending = null
            request.reply.replyToPage("""{"ok":false,"error":"undelivered"}""")
        }
        AlertDialog(
            onDismissRequest = decline,
            title = { Text(stringResource(R.string.web_preview_send_title)) },
            text = { Text(request.text, Modifier.verticalScroll(androidx.compose.foundation.rememberScrollState())) },
            confirmButton = { TextButton(onClick = {
                pending = null
                sending = true
                scope.launch {
                    try {
                        val sent = sendPrompt(request.text)
                        request.reply.replyToPage(if (sent) """{"ok":true}""" else """{"ok":false,"error":"undelivered"}""")
                    } finally { sending = false }
                }
            }) { Text(stringResource(R.string.web_preview_send)) } },
            dismissButton = { TextButton(onClick = decline) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

/** A `mermaid` code block drawn as the diagram it describes; as code when it cannot be drawn. */
@Composable
fun MermaidBlock(source: String) {
    var failed by rememberSaveable(source) { mutableStateOf(false) }
    // A diagram this long is somebody's data dump, not a diagram.
    if (failed || source.length > MAX_DIAGRAM_LENGTH) {
        Column {
            if (failed) {
                Text(
                    text = stringResource(R.string.web_diagram_failed),
                    modifier = Modifier.padding(bottom = Spacing.extraSmall),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            CodeBlock(source, "mermaid")
        }
        return
    }
    val theme = pageTheme()
    val content = remember(source, theme) { WebContent(mermaidPage(source, theme), own = true) }
    var open by remember { mutableStateOf(false) }
    SourceCard(stringResource(R.string.web_diagram), source, R.string.web_copy_source) {
        Box(Modifier.padding(start = Spacing.small, end = Spacing.small, bottom = Spacing.small)) {
            WebCard(content, cap = 520.dp, onOpen = { open = true }, onFailed = { failed = true })
        }
    }
    if (open) WebPageDialog(stringResource(R.string.web_diagram), content, source, onDismiss = { open = false })
}

/** A formula on lines of its own, set by KaTeX; its source when KaTeX cannot read it. */
@Composable
fun MathBlock(source: String) {
    var failed by rememberSaveable(source) { mutableStateOf(false) }
    if (failed) {
        Text("$$\n$source\n$$", style = MaterialTheme.typography.bodyMedium, fontFamily = AppStyle.codeFont)
        return
    }
    val theme = pageTheme()
    val content = remember(source, theme) { WebContent(mathPage(source, theme), own = true) }
    var open by remember { mutableStateOf(false) }
    WebCard(content, cap = 360.dp, onOpen = { open = true }, onFailed = { failed = true })
    if (open) WebPageDialog(stringResource(R.string.web_formula), content, source, onDismiss = { open = false })
}

/** A file opened in the document reader gets no prompt bridge, host resources or remote controls. */
@Composable
internal fun HtmlDocument(html: String, onGone: () -> Unit) {
    val theme = pageTheme()
    val content = remember(html, theme) { WebContent(agentPage(html, theme), own = false) }
    SandboxedWeb(content, interactive = true, modifier = Modifier.fillMaxSize(), onGone = onGone)
}

/**
 * `::preview{file="…"}`: a page the agent wrote to a file on its host, drawn in the reply.
 *
 * @param waiting the reply is still being written, and with it, as likely as not, the file
 */
@Composable
fun PreviewCard(file: String, waiting: Boolean) {
    val loader = LocalMediaLoader.current
    val session = LocalReportSession.current
    key(loader, session, file) {
        PreviewCard(file, waiting, loader, session)
    }
}

@Composable
private fun PreviewCard(file: String, waiting: Boolean, loader: MediaLoader?, session: String?) {
    val name = file.substringAfterLast('/')
    // null = being read, "" = cannot be shown as a page.
    val html by produceState<String?>(initialValue = null, waiting) {
        value = null
        if (waiting) return@produceState
        value = try {
            val read = loader?.file(file, session)
            when {
                read == null || read.bytes.size > MAX_PAGE_BYTES -> ""
                else -> read.bytes.toString(Charsets.UTF_8).takeIf { '�' !in it }.orEmpty()
            }
        } catch (_: HermesException) {
            ""
        }
    }
    val page = html
    if (!waiting && page != null && page.isEmpty()) {
        Text(stringResource(R.string.transcript_attachment, name), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    val theme = pageTheme()
    val wanted = remember(page) { page?.let(::externalHosts).orEmpty() }
    var allowed by remember(page, wanted) { mutableStateOf(false) }
    var failed by remember(page) { mutableStateOf(false) }
    val content = remember(page, theme, allowed) { page?.let { WebContent(agentPage(it, theme, if (allowed) wanted else emptySet()), own = false, if (allowed) wanted else emptySet()) } }
    var open by remember { mutableStateOf(false) }
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceContainerHigh, shape = MaterialTheme.shapes.medium) {
        Column {
            Row(Modifier.fillMaxWidth().padding(start = Spacing.medium, end = Spacing.extraSmall), verticalAlignment = Alignment.CenterVertically) {
                // The name of what was opened: the path comes from the model.
                Text(name, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                TextButton(onClick = { open = true }, enabled = content != null) { Text(stringResource(R.string.web_open), style = MaterialTheme.typography.labelMedium) }
            }
            when {
                waiting -> PageNote(stringResource(R.string.web_preview_waiting))
                content == null -> Box(Modifier.fillMaxWidth().height(96.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                }
                failed -> PageNote(stringResource(R.string.web_page_failed))
                else -> Box(Modifier.padding(start = Spacing.small, end = Spacing.small, bottom = Spacing.small).background(Color.Transparent)) {
                    WebCard(content, cap = 440.dp, onOpen = { open = true }, onFailed = { failed = true })
                }
            }
            if (wanted.isNotEmpty() && !allowed && !waiting) {
                Row(Modifier.fillMaxWidth().padding(start = Spacing.medium, end = Spacing.extraSmall), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.web_page_loads_from, wanted.joinToString(", ")),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    TextButton(onClick = { allowed = true }) { Text(stringResource(R.string.web_allow)) }
                }
            }
        }
    }
    if (open && page != null && content != null) {
        val send = LocalPreviewPrompt.current
        val viewerContent = remember(content, send != null) {
            val hosts = if (allowed) wanted else emptySet()
            WebContent(agentPage(page, theme, hosts, previewPrompts = send != null), own = false, hosts)
        }
        WebPageDialog(name, viewerContent, source = null, sendPrompt = send, onDismiss = { open = false }, agentPath = file)
    }
}

/**
 * A page written straight into a reply. Nothing told the model it would run, so it does not
 * until the user opens it.
 */
@Composable
fun PageCard(html: String) {
    val theme = pageTheme()
    var open by remember { mutableStateOf(false) }
    Surface(
        modifier = Modifier.fillMaxWidth().clickable { open = true },
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = MaterialTheme.shapes.medium,
    ) {
        Row(Modifier.padding(start = Spacing.medium, end = Spacing.extraSmall), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.web_html_page), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
            CopyButton(html, R.string.web_copy_source)
            TextButton(onClick = { open = true }) { Text(stringResource(R.string.web_open), style = MaterialTheme.typography.labelMedium) }
        }
    }
    if (open) {
        val content = remember(html, theme) { WebContent(agentPage(html, theme), own = false) }
        WebPageDialog(stringResource(R.string.web_html_page), content, html, onDismiss = { open = false })
    }
}

@Composable
private fun PageNote(text: String) {
    Text(
        text = text,
        modifier = Modifier.padding(start = Spacing.medium, end = Spacing.medium, bottom = Spacing.medium),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
