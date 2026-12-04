package me.zerot2.talaria.ui

import androidx.webkit.JavaScriptReplyProxy
import androidx.webkit.WebViewFeature

internal fun JavaScriptReplyProxy.replyToPage(message: String) {
    if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) postMessage(message)
}
