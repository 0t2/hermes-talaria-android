package me.zerot2.talaria.chat

import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit
import okhttp3.Dns
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

internal class PageAsset(val type: String, val bytes: ByteArray)

/** Separate from the authenticated clients. Validate the destination of every GET, including redirects. */
internal object PageAssets {
    private const val MAX_BYTES = 8L * 1024 * 1024
    private const val MAX_REDIRECTS = 5
    val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            // Resolve the actual peer here, including when Android has a system HTTP proxy.
            .proxy(Proxy.NO_PROXY)
            .dns { host -> Dns.SYSTEM.lookup(host).filter(::isPublicAddress).ifEmpty { throw UnknownHostException(host) } }
            .followRedirects(false)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    fun fetch(url: String, allowedHosts: Set<String>, dashboardHost: String?, http: OkHttpClient = client): PageAsset? {
        var next = url
        repeat(MAX_REDIRECTS + 1) {
            if (!mayLoad(next, "GET", allowedHosts, dashboardHost)) return null
            val request = Request.Builder().url(next.toHttpUrlOrNull() ?: return null).build()
            http.newCall(request).execute().use { response ->
                if (!response.isRedirect) {
                    if (!response.isSuccessful || response.body.contentLength() > MAX_BYTES) return null
                    val source = response.body.source()
                    if (source.request(MAX_BYTES + 1)) return null
                    return PageAsset(response.header("Content-Type").orEmpty(), source.readByteArray())
                }
                val location = response.header("Location") ?: return null
                next = request.url.resolve(location)?.toString() ?: return null
            }
        }
        return null
    }
}
