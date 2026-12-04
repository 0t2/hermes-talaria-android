package me.zerot2.talaria.ui.transcript

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.webkit.*
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import kotlinx.coroutines.*
import me.zerot2.talaria.R
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.voice.LiveVoiceApi
import me.zerot2.talaria.voice.LiveVoiceStatus
import me.zerot2.talaria.voice.VoiceList
import me.zerot2.talaria.voice.CallOutputMemory
import org.json.JSONObject
import java.io.ByteArrayInputStream

@Composable
internal fun LiveVoicePanel(api: LiveVoiceApi, ask: suspend (String) -> String, back: () -> Unit) = key(api) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    var status by remember { mutableStateOf<LiveVoiceStatus?>(null) }
    var voices by remember { mutableStateOf<VoiceList?>(null) }
    var peer by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Exception?>(null) }
    var notice by remember { mutableIntStateOf(0) }
    fun read(loadVoices: Boolean) {
        busy = true
        error = null
        scope.launch {
            try { if (loadVoices) voices = api.voices() else status = api.status() }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e }
            finally { busy = false }
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) peer = true else notice = R.string.voice_permission
    }
    LifecycleResumeEffect(api) { onPauseOrDispose { peer = false } }
    LaunchedEffect(api) { read(false) }
    if (peer) {
        VoicePeer(api::connect, ask) { message, failure -> peer = false; notice = message; error = failure }
        TextButton(onClick = { peer = false }) { Text(stringResource(R.string.voice_hangup)) }
    } else {
        status?.let { data ->
            Text(stringResource(R.string.voice_mode, data.mode))
            if (!data.available) Text(data.reason ?: stringResource(R.string.voice_unavailable))
            Button(onClick = {
                notice = 0
                error = null
                if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) peer = true
                else permission.launch(Manifest.permission.RECORD_AUDIO)
            }, enabled = data.available && !busy) { Text(stringResource(R.string.voice_start_live)) }
        }
        TextButton(onClick = { read(false) }, enabled = !busy) { Text(stringResource(R.string.voice_check_live)) }
        TextButton(onClick = { read(true) }, enabled = !busy) { Text(stringResource(R.string.voice_list_eleven)) }
        voices?.let { list ->
            if (!list.available || list.voices.isEmpty()) Text(stringResource(R.string.voice_no_voices))
            for (voice in list.voices) Text(voice.label)
        }
        if (busy) LinearProgressIndicator()
        if (notice != 0) Text(stringResource(notice))
        error?.let { Text(errorText(it), color = MaterialTheme.colorScheme.error) }
        TextButton(onClick = back) { Text(stringResource(R.string.action_back)) }
    }
}

private const val ORIGIN = "https://appassets.androidplatform.net"
private class VoiceBridge(val receive: (String, String) -> Unit) {
    @JavascriptInterface fun event(kind: String, data: String) {
        if (data.length <= 128 * 1024) receive(kind, data)
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun VoicePeer(connect: suspend (String) -> String, ask: suspend (String) -> String, autoSend: Boolean = false, output: CallOutputMemory? = null, end: (Int, Exception?) -> Unit) {
    val scope = rememberCoroutineScope()
    var web by remember { mutableStateOf<WebView?>(null) }
    var muted by remember { mutableStateOf(false) }
    CallAudioControls(muted, output) { muted = it }
    LaunchedEffect(web, muted) {
        web?.evaluateJavascript("typeof setCallMuted === 'function' && setCallMuted($muted)", null)
    }
    var connected by remember { mutableStateOf(false) }
    var negotiating by remember { mutableStateOf(false) }
    var delegation by remember { mutableStateOf<Pair<String, String>?>(null) }
    var sending by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<Exception?>(null) }
    val finish by rememberUpdatedState(end)
    LaunchedEffect(connected) {
        if (!connected) { delay(60_000); finish(R.string.voice_live_failed, null) }
    }
    val context = LocalContext.current
    if (!remember { webViewUsable(context.applicationContext) }) {
        LaunchedEffect(Unit) { finish(R.string.voice_live_failed, null) }
        return
    }
    AndroidView(modifier = Modifier.size(1.dp), factory = { context ->
        WebView(context).apply {
            val page = this
            web = page
            settings.javaScriptEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mediaPlaybackRequiresUserGesture = false
            webViewClient = object : WebViewClient() {
                override fun onRenderProcessGone(view: WebView, detail: RenderProcessGoneDetail): Boolean {
                    web = null
                    finish(R.string.voice_live_failed, null)
                    return true
                }
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) = true
                override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse {
                    val asset = when (request.url.toString()) {
                        "$ORIGIN/live.html" -> "text/html" to "voice/live.html"
                        "$ORIGIN/live.js" -> "application/javascript" to "voice/live.js"
                        else -> return WebResourceResponse("text/plain", "utf-8", 403, "Forbidden", emptyMap(), ByteArrayInputStream(byteArrayOf()))
                    }
                    return WebResourceResponse(asset.first, "utf-8", context.assets.open(asset.second))
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onPermissionRequest(request: PermissionRequest) {
                    if (request.origin.toString().trimEnd('/') == ORIGIN &&
                        PermissionRequest.RESOURCE_AUDIO_CAPTURE in request.resources &&
                        ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
                        request.grant(arrayOf(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
                    else request.deny()
                }
            }
            addJavascriptInterface(VoiceBridge { kind, data ->
                scope.launch {
                    if (web !== page) return@launch
                    when (kind) {
                        "microphone" -> page.evaluateJavascript("setCallMuted($muted)", null)
                        "offer" -> if (!negotiating && !connected) {
                            negotiating = true
                            try {
                                val sdp = connect(data)
                                page.evaluateJavascript("acceptAnswer(" + JSONObject.quote(sdp) + ")", null)
                            } catch (e: CancellationException) { throw e }
                            catch (e: Exception) { finish(R.string.voice_live_failed, e) }
                        }
                        "connected" -> connected = true
                        "request" -> {
                            val request = JSONObject(data)
                            val id = request.getString("id")
                            val words = request.getString("text")
                            if (autoSend && words.isNotBlank()) {
                                // On the Voice tab the user started the call to give orders: what the
                                // call hands over is sent as it is. Elsewhere it waits to be looked at.
                                sending = true
                                problem = null
                                try {
                                    val reply = ask(words)
                                    if (web === page) page.evaluateJavascript("commentary(" + JSONObject.quote(id) + "," + JSONObject.quote(reply) + ")", null)
                                } catch (e: CancellationException) { throw e }
                                catch (e: Exception) { problem = e }
                                finally { sending = false }
                            } else {
                                delegation = id to words
                            }
                        }
                        "ended" -> finish(R.string.voice_ended, null)
                        "failed" -> finish(R.string.voice_live_failed, null)
                    }
                }
            }, "TalariaVoice")
            loadUrl("$ORIGIN/live.html")
        }
    }, onRelease = { page ->
        if (web === page) {
            web = null
            page.removeJavascriptInterface("TalariaVoice")
            page.evaluateJavascript("typeof closePeer === 'function' && closePeer()", null)
        }
        page.destroy()
    }, update = {})
    Text(stringResource(if (connected) R.string.voice_live_connected else R.string.voice_live_connecting))
    delegation?.let { (id, words) ->
        var request by remember(id) { mutableStateOf(words) }
        OutlinedTextField(request, { request = it }, enabled = !sending, label = { Text(stringResource(R.string.voice_request)) })
        Button(enabled = !sending && request.isNotBlank(), onClick = {
            sending = true
            problem = null
            // Consume the request before sending. A network failure must not resubmit a turn.
            delegation = null
            scope.launch {
                try {
                    val reply = ask(request)
                    web?.evaluateJavascript("commentary(" + JSONObject.quote(id) + "," + JSONObject.quote(reply) + ")", null)
                } catch (e: CancellationException) { throw e }
                catch (e: Exception) { problem = e }
                finally { sending = false }
            }
        }) { Text(stringResource(R.string.voice_ask_chat)) }
    }
    if (sending) Text(stringResource(R.string.voice_wait_chat))
    problem?.let { Text(errorText(it), color = MaterialTheme.colorScheme.error) }
}
