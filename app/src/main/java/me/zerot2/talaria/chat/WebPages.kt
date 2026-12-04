package me.zerot2.talaria.chat

import java.net.InetAddress
import java.net.URI

/**
 * The made-up host the app's own pages load their scripts, styles and fonts from. Nothing
 * listens there: requests to it are answered from the app's assets.
 */
const val ASSET_HOST = "assets.talaria.invalid"

/** The colours a page is drawn with, as CSS colour values. */
data class PageTheme(
    val dark: Boolean,
    val foreground: String,
    val mutedForeground: String,
    val accent: String,
    val border: String,
    val card: String,
)

/** The page that draws one Mermaid diagram from [source]. It can load nothing but the app's own assets. */
fun mermaidPage(source: String, theme: PageTheme): String = ownPage(
    theme = theme,
    data = source,
    styles = "#out{display:flex;justify-content:center}#out svg{max-width:100%;height:auto}",
    links = "",
    scripts = listOf("mermaid.min.js", "mermaid-page.js"),
)

/** The page that sets one formula from LaTeX [source]. */
fun mathPage(source: String, theme: PageTheme): String = ownPage(
    theme = theme,
    data = source,
    styles = "#out{overflow-x:auto;overflow-y:hidden;padding:2px 0;font-size:1.1em}.katex-display{margin:0}",
    links = """<link rel="stylesheet" href="https://$ASSET_HOST/katex.min.css">""",
    scripts = listOf("katex.min.js", "math-page.js"),
)

/**
 * A page of the app's own making. What comes from the reply goes in as data, in a block the
 * browser does not run; the scripts that read it are files of the app.
 */
private fun ownPage(theme: PageTheme, data: String, styles: String, links: String, scripts: List<String>): String = buildString {
    val assets = "https://$ASSET_HOST"
    append("<!doctype html><html><head><meta charset=\"utf-8\">")
    append("<meta http-equiv=\"Content-Security-Policy\" content=\"default-src 'none'; script-src $assets; style-src $assets 'unsafe-inline'; font-src $assets data:; img-src data:\">")
    append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">")
    append("<style>").append(themeCss(theme)).append("html,body{font-size:15px}").append(styles).append("</style>")
    append(links)
    append("</head><body><div id=\"out\"></div>")
    append("<script type=\"application/json\" id=\"source\">").append(jsonForHtml(data)).append("</script>")
    append("<script type=\"application/json\" id=\"theme\">").append(themeJson(theme)).append("</script>")
    for (script in scripts) append("<script src=\"$assets/$script\"></script>")
    append("</body></html>")
}

/**
 * A page the agent wrote, made ready to be shown. Before anything of the page's own come: a
 * policy that forbids every way of reaching the network (scripts and styles from the hosts in
 * [allowedHosts] excepted, when the user allowed them for this page), the theme the model was
 * told it would get, and `window.hermes`.
 *
 * The full-screen file viewer can offer a prompt for the user to confirm in Android UI.
 * Inline and stand-alone pages have no prompt channel.
 */
fun agentPage(html: String, theme: PageTheme, allowedHosts: Set<String> = emptySet(), previewPrompts: Boolean = false): String {
    val hosts = allowedHosts.joinToString("") { " https://$it" }
    val policy = "default-src 'none'; script-src 'unsafe-inline'$hosts; style-src 'unsafe-inline'$hosts; img-src data: blob:$hosts; " +
        "font-src data:$hosts; media-src data: blob:; connect-src 'none'; form-action 'none'; frame-src 'none'; worker-src 'none'; " +
        "object-src 'none'; base-uri 'none'"
    val head = "<meta charset=\"utf-8\"><meta http-equiv=\"Content-Security-Policy\" content=\"$policy\">" +
        "<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">" +
        "<style>${themeCss(theme)}</style>" +
        if (previewPrompts) PREVIEW_PROMPT_SCRIPT else
            "<script>window.hermes={maxLength:500,send:function(){return Promise.resolve({ok:false,error:'undelivered'})}};</script>"
    // After the page's own doctype, so that it still counts; a page without one gets one.
    val doctype = DOCTYPE.find(html)
    return if (doctype != null && html.substring(0, doctype.range.first).isBlank()) {
        html.substring(0, doctype.range.last + 1) + head + html.substring(doctype.range.last + 1)
    } else {
        "<!doctype html>$head$html"
    }
}

internal const val PREVIEW_PROMPT_LIMIT = 500

private const val PREVIEW_PROMPT_SCRIPT = """<script>(function(){
    var bridge=window.TalariaPreview, pending;
    function fail(error){return Promise.resolve({ok:false,error:error});}
    function send(text){
        if(typeof text!=='string'||!text.trim())return fail('invalid');
        if(text.length>500)return fail('too-long');
        if(!bridge)return fail('undelivered');
        if(pending)return fail('rate-limited');
        return new Promise(function(resolve){pending=resolve;bridge.postMessage(text);});
    }
    if(bridge)bridge.onmessage=function(event){
        if(!pending)return;
        var resolve=pending;pending=null;
        try{resolve(JSON.parse(event.data));}catch(_){resolve({ok:false,error:'undelivered'});}
    };
    window.hermes={send:send,maxLength:500};
    document.addEventListener('click',function(event){
        var el=event.target.closest&&event.target.closest('[data-hermes-send]');
        if(el)send(el.getAttribute('data-hermes-send'));
    },true);
})();</script>"""

/** The public hosts a page names for scripts, styles, fonts or pictures: what "allow" would let it load. */
fun externalHosts(html: String): Set<String> =
    EXTERNAL.findAll(html).map { it.groupValues[1].lowercase() }.filter { isPublicHostName(it) }.toSortedSet()

/** What becomes of a page's attempt to go somewhere else. A page never navigates. */
enum class Navigation { OpenInBrowser, Drop }

/** Only a link the user tapped, to an ordinary web address, leads anywhere: to the browser. */
fun navigationFor(url: String, tappedByUser: Boolean): Navigation {
    val scheme = url.substringBefore(':', "").lowercase()
    return if (tappedByUser && (scheme == "http" || scheme == "https") && url.length <= 4096) Navigation.OpenInBrowser else Navigation.Drop
}

/**
 * Whether a page that was allowed to load from [allowedHosts] may make this request: a plain
 * `GET` over `https` to one of those hosts, and never to the dashboard itself.
 */
fun mayLoad(url: String, method: String, allowedHosts: Set<String>, dashboardHost: String?): Boolean {
    val address = try {
        URI(url)
    } catch (_: Exception) {
        return false
    }
    val host = address.host?.lowercase() ?: return false
    return method.equals("GET", ignoreCase = true) && address.scheme.equals("https", ignoreCase = true) &&
        address.userInfo == null && host in allowedHosts && !host.trimEnd('.').equals(dashboardHost?.trimEnd('.'), ignoreCase = true) && isPublicHostName(host)
}

/** A host name that can only mean a machine on the public internet: no bare address, no local name. */
fun isPublicHostName(host: String): Boolean {
    val name = host.lowercase().trimEnd('.')
    if (name.isEmpty() || '.' !in name || ':' in name || name.all { it.isDigit() || it == '.' }) return false
    return LOCAL_SUFFIXES.none { name == it || name.endsWith(".$it") }
}

/**
 * Whether an address a host name resolved to is on the public internet. A phone on a tailnet
 * can reach the dashboard and other private machines; a page must not be able to, whatever
 * name it uses for them.
 */
fun isPublicAddress(address: InetAddress): Boolean {
    if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress || address.isSiteLocalAddress || address.isMulticastAddress) return false
    val bytes = address.address
    val first = bytes[0].toInt() and 0xFF
    val second = bytes.getOrElse(1) { 0 }.toInt() and 0xFF
    return if (bytes.size == 4) {
        // 0.0.0.0/8, carrier-grade NAT (which is where Tailscale lives), the protocol block, test nets, reserved.
        !(first == 0 || (first == 100 && second in 64..127) || (first == 192 && second == 0) || (first == 198 && second in 18..19) || first >= 240)
    } else {
        // Unique local (fc00::/7), where Tailscale's and most home networks' IPv6 addresses are.
        (first and 0xFE) != 0xFC
    }
}

private fun themeCss(theme: PageTheme): String =
    ":root{color-scheme:${if (theme.dark) "dark" else "light"};--foreground:${theme.foreground};--muted-foreground:${theme.mutedForeground};" +
        "--accent:${theme.accent};--border:${theme.border};--card:${theme.card}}" +
        "html,body{margin:0;padding:0;background:transparent;color:var(--foreground);font-family:sans-serif}"

private fun themeJson(theme: PageTheme): String =
    "{\"dark\":${theme.dark},\"foreground\":${jsonForHtml(theme.foreground)},\"mutedForeground\":${jsonForHtml(theme.mutedForeground)}," +
        "\"accent\":${jsonForHtml(theme.accent)},\"border\":${jsonForHtml(theme.border)},\"card\":${jsonForHtml(theme.card)}}"

/** [text] as a JSON string that is also safe inside a `<script>` block: nothing in it can end the block. */
internal fun jsonForHtml(text: String): String = buildString(text.length + 16) {
    append('"')
    for (char in text) {
        when {
            char == '"' -> append("\\\"")
            char == '\\' -> append("\\\\")
            char == '\n' -> append("\\n")
            char == '\r' -> append("\\r")
            char == '\t' -> append("\\t")
            char == '<' || char == '>' || char == '&' || char == ' ' || char == ' ' || char < ' ' ->
                append("\\u").append(char.code.toString(16).padStart(4, '0'))
            else -> append(char)
        }
    }
    append('"')
}

private val DOCTYPE = Regex("<!doctype[^>]*>", RegexOption.IGNORE_CASE)
// What a page loads by itself: `src`, a stylesheet link, `url(…)` and `@import`. A link to click is not a load.
private val EXTERNAL = Regex(
    """(?:\bsrc\s*=\s*["']?|<link\b[^>]*?\bhref\s*=\s*["']?|url\(\s*["']?|@import\s+["'])https://([A-Za-z0-9.-]+)""",
    RegexOption.IGNORE_CASE,
)
private val LOCAL_SUFFIXES = listOf("localhost", "local", "internal", "lan", "home", "home.arpa", "intranet", "corp", "invalid", "test", "example", "ts.net")
