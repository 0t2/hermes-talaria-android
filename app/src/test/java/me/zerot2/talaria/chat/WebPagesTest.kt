package me.zerot2.talaria.chat

import java.net.InetAddress
import me.zerot2.talaria.ui.transcript.diagramSources
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WebPagesTest {
    private val theme = PageTheme(dark = true, foreground = "#eeeeee", mutedForeground = "#aaaaaa", accent = "#88aaff", border = "#444444", card = "#222222")

    @Test fun diagramsKeepTheAgentPolicyAndBoundUntrustedSourceText() {
        val page = agentPage("<pre class='mermaid'>flowchart TD\nA --> B</pre>", theme)
        assertTrue("script-src 'unsafe-inline';" in page && "connect-src 'none'" in page)
        assertFalse(ASSET_HOST in page || "TalariaPreview" in page)
        assertEquals(listOf("A --> B"), diagramSources("""["A --> B", "", "${"x".repeat(20001)}"]"""))
        assertEquals(12, diagramSources(List(14) { "\"graph TD\"" }.joinToString(",", "[", "]")).size)
        assertTrue(diagramSources("null").isEmpty())
        assertTrue(diagramSources("""{"invalid":0}""").isEmpty())
    }

    @Test
    fun anAgentsPageGetsThePolicyTheThemeAndARefusingHermesBeforeItsOwnContent() {
        val page = agentPage("<!DOCTYPE html>\n<html><head><style>body{color:red}</style></head><body><script>go()</script></body></html>", theme)
        assertTrue("the page's own doctype still comes first", page.startsWith("<!DOCTYPE html><meta charset"))
        val policy = page.indexOf("Content-Security-Policy")
        val themed = page.indexOf("--foreground:#eeeeee")
        val hermes = page.indexOf("window.hermes=")
        val own = page.indexOf("<html>")
        assertTrue(listOf(policy, themed, hermes, own).toString(), policy in 1 until themed && themed < hermes && hermes < own)
        assertTrue("connect-src 'none'" in page && "form-action 'none'" in page && "frame-src 'none'" in page && "default-src 'none'" in page)
        assertTrue("it refuses, in the words a page is told to expect", "error:'undelivered'" in page && "maxLength:500" in page)
        assertTrue("color-scheme:dark" in page)
        assertFalse("https://" in page.substring(0, own))
    }

    @Test
    fun aPageWithoutADoctypeGetsOne() {
        assertTrue(agentPage("<div>x</div>", theme).startsWith("<!doctype html><meta charset"))
        // A doctype that is not at the start is not the page's doctype.
        assertTrue(agentPage("<p>about <!doctype html></p>", theme).startsWith("<!doctype html><meta charset"))
    }

    @Test fun onlyAnInteractiveFilePreviewGetsThePromptChannel() {
        val source = "<button data-hermes-send=hello>Send</button>"
        assertFalse("TalariaPreview" in agentPage(source, theme))
        val page = agentPage(source, theme, previewPrompts = true)
        assertTrue("bridge.postMessage(text)" in page)
        assertTrue("connect-src 'none'" in page && "form-action 'none'" in page)
    }

    @Test
    fun allowedHostsAreNamedInThePolicyAndNowhereElse() {
        val page = agentPage("<script src=\"https://cdn.example.org/chart.js\"></script>", theme, setOf("cdn.example.org"))
        assertTrue("script-src 'unsafe-inline' https://cdn.example.org;" in page)
        assertTrue("still no way to send anything", "connect-src 'none'" in page)
    }

    @Test
    fun whatAPageLoadsByItselfIsFoundAndLinksToClickAreNot() {
        val html = """
            <link rel="stylesheet" href="https://fonts.example.com/css?x=1">
            <script src='https://cdn.jsdelivr.net/npm/chart.js'></script>
            <img src=https://images.example.net/a.png>
            <style>@import "https://styles.example.org/a.css"; body{background:url( 'https://bg.example.io/x.png')}</style>
            <a href="https://clicked.example.com/">a link</a>
            <script src="https://10.0.0.5/x.js"></script><script src="https://localhost/x.js"></script>
            <script src="https://box.tail1234.ts.net/x.js"></script><script src="http://plain.example.com/x.js"></script>
        """
        assertEquals(setOf("bg.example.io", "cdn.jsdelivr.net", "fonts.example.com", "images.example.net", "styles.example.org"), externalHosts(html))
    }

    @Test
    fun onlyATappedWebLinkLeadsAnywhere() {
        assertEquals(Navigation.OpenInBrowser, navigationFor("https://example.com/a", tappedByUser = true))
        assertEquals(Navigation.OpenInBrowser, navigationFor("HTTP://example.com", tappedByUser = true))
        assertEquals("a page that sends itself somewhere", Navigation.Drop, navigationFor("https://example.com/a", tappedByUser = false))
        for (url in listOf("intent://scan/#Intent;scheme=zxing;end", "file:///data/data/x", "content://settings/system", "javascript:alert(1)", "data:text/html,x", "tel:123", "")) {
            assertEquals(url, Navigation.Drop, navigationFor(url, tappedByUser = true))
        }
    }

    @Test
    fun anAllowedPageMayOnlyGetFromThePublicHostsItWasAllowed() {
        val allowed = setOf("cdn.example.org")
        assertTrue(mayLoad("https://cdn.example.org/chart.js", "GET", allowed, "hermes.tail1234.ts.net"))
        assertFalse("another host", mayLoad("https://evil.example.org/x", "GET", allowed, null))
        assertFalse("not over plain http", mayLoad("http://cdn.example.org/chart.js", "GET", allowed, null))
        assertFalse("nothing is sent", mayLoad("https://cdn.example.org/collect", "POST", allowed, null))
        assertFalse("no credentials in the address", mayLoad("https://user:pw@cdn.example.org/x", "GET", allowed, null))
        assertFalse("never the dashboard", mayLoad("https://hermes.example.org/api/status", "GET", setOf("hermes.example.org"), "Hermes.Example.org"))
        assertFalse(mayLoad("https://hermes.example.org./asset", "GET", setOf("hermes.example.org."), "Hermes.Example.org"))
        assertFalse("never a bare address", mayLoad("https://192.168.1.10/x", "GET", setOf("192.168.1.10"), null))
        assertFalse("never a tailnet name", mayLoad("https://box.tail1234.ts.net/x", "GET", setOf("box.tail1234.ts.net"), null))
        assertFalse(mayLoad("not a url at all", "GET", allowed, null))
    }

    @Test
    fun aRedirectedPageAssetStillNeedsAnApprovedHost() {
        val reads = mutableListOf<String>()
        val http = PageAssets.client.newBuilder().addInterceptor { chain ->
            val request = chain.request()
            reads += request.url.host
            val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1).message("fixture")
            if (request.url.host == "assets.example.org") {
                response.code(302).header("Location", "https://static.example.org/font").body("".toResponseBody()).build()
            } else {
                response.code(200).body("font".toResponseBody()).build()
            }
        }.build()
        assertFalse(http.followRedirects)
        val start = "https://assets.example.org/font"
        val approved = setOf("assets.example.org", "static.example.org")
        assertNull(PageAssets.fetch(start, setOf("assets.example.org"), null, http))
        assertEquals(listOf("assets.example.org"), reads)
        reads.clear()
        assertNull(PageAssets.fetch(start, approved, "static.example.org", http))
        assertEquals(listOf("assets.example.org"), reads)
        assertEquals("font", PageAssets.fetch(start, approved, null, http)?.bytes?.decodeToString())
    }

    @Test
    fun privateAddressesAreNotPublicWhateverNameLedToThem() {
        fun address(text: String) = InetAddress.getByName(text)
        for (private in listOf("127.0.0.1", "10.1.2.3", "172.16.0.9", "192.168.1.1", "169.254.169.254", "100.64.0.1", "100.101.102.103", "0.0.0.0", "224.0.0.1", "240.0.0.1", "::1", "fe80::1", "fd7a:115c:a1e0::1", "fc00::1")) {
            assertFalse(private, isPublicAddress(address(private)))
        }
        for (public in listOf("93.184.216.34", "1.1.1.1", "100.63.255.255", "100.128.0.1", "2606:4700:4700::1111")) {
            assertTrue(public, isPublicAddress(address(public)))
        }
    }

    @Test
    fun whatComesFromAReplyGoesIntoAnOwnPageAsDataThatCannotEndItsBlock() {
        val source = "graph TD\n  A[\"</script><script>alert(1)</script>\"] --> B "
        val page = mermaidPage(source, theme)
        val data = page.substringAfter("id=\"source\">").substringBefore("</script>")
        assertFalse("<" in data || ">" in data || " " in data)
        assertEquals("and it reads back as what it was", source, kotlinx.serialization.json.Json.decodeFromString<String>(data))
        assertTrue("only the app's own files run", "script-src https://$ASSET_HOST;" in page && "'unsafe-inline'; font-src" in page)
        assertNull(Regex("<script(?![^>]*(src=\"https://$ASSET_HOST/|type=\"application/json\"))").find(page))
        assertTrue("katex.min.css" in mathPage("x^2", theme) && "math-page.js" in mathPage("x^2", theme))
    }
}
