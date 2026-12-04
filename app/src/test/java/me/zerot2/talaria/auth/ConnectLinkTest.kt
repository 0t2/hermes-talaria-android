package me.zerot2.talaria.auth

import me.zerot2.talaria.net.AddressException
import me.zerot2.talaria.net.AddressProblem
import me.zerot2.talaria.net.ServerAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConnectLinkTest {
    @Test
    fun aLinkNamesTheDashboardAndMayNameTheUser() {
        val link = ConnectLink.parse("talaria://connect?url=https%3A%2F%2Fhermes.example%3A8443%2Fhermes&username=%20jesse%20")!!
        assertEquals("https://hermes.example:8443/hermes", link.url)
        assertEquals("jesse", link.username)
        assertNull(link.password)
        assertEquals("https://hermes.example:8443/hermes", ServerAddress.parse(link.url).value)
        // The address alone is enough, with or without a slash before the question mark, in any case.
        assertEquals("http://100.64.0.1:9119", ConnectLink.parse("TALARIA://Connect/?url=http://100.64.0.1:9119")!!.url)
    }

    @Test
    fun aPasswordIsTakenExactlyAsWritten() {
        // A plus sign is a plus sign, not a space; an escaped one too; spaces at the ends are part of it.
        assertEquals("a+b c+%", ConnectLink.parse("talaria://connect?url=https://h.example&password=a+b%20c%2B%25")!!.password)
        assertEquals(" p ", ConnectLink.parse("talaria://connect?url=https://h.example&password=%20p%20")!!.password)
        assertEquals("密碼", ConnectLink.parse("talaria://connect?url=https://h.example&password=%E5%AF%86%E7%A2%BC")!!.password)
    }

    @Test
    fun aLinkFromOutsideLosesItsPassword() {
        val link = ConnectLink.parse("talaria://connect?url=https://h.example&username=u&password=hunter2")!!
        assertEquals("hunter2", link.password)
        val taken = link.withoutPassword()
        assertNull(taken.password)
        assertEquals("u", taken.username)
        assertEquals(link.url, taken.url)
    }

    @Test
    fun whatCouldBeReadTwoWaysIsNotReadAtAll() {
        val refused = listOf(
            "talaria://connect?url=https://a.example&url=https://b.example",
            "talaria://connect?url=https://a.example&password=x&password=y",
            "talaria://connect?url=https://a.example#password=x",
            "talaria://connect/more?url=https://a.example",
            "talaria://connect",
            "talaria://connect?username=u",
            "talaria://connect?url=",
            "talaria://connect?url=https://a.example&password=%zz",
            "talaria://connect?url=https://a.example&password=%E5%AF",
            "talaria://connect?url=https://a.example&password=%2",
            "talaria://new?text=hello",
            "talaria://connectx?url=https://a.example",
            "https://a.example/connect?url=https://b.example",
            "talaria://connect?url=https://a.example&x=" + "y".repeat(2048),
        )
        for (text in refused) assertNull(text, ConnectLink.parse(text))
    }

    @Test
    fun unknownParametersChangeNothing() {
        val link = ConnectLink.parse("talaria://connect?name=Bank&url=https://h.example&token=abc&header=X-A:1&send=1")!!
        assertEquals("https://h.example", link.url)
        assertNull(link.username)
        assertNull(link.password)
    }

    @Test
    fun theAddressIsHeldToTheRulesOfATypedOne() {
        fun problem(link: String) = try {
            ServerAddress.parse(ConnectLink.parse(link)!!.url)
            null
        } catch (e: AddressException) {
            e.problem
        }
        assertNull(problem("talaria://connect?url=http://192.168.1.20:9119"))
        assertNull(problem("talaria://connect?url=hermes.example"))
        // Plain http to a public host, an address with a user in it, one with a query: refused as when typed.
        assertEquals(AddressProblem.NEEDS_HTTPS, problem("talaria://connect?url=http://hermes.example"))
        assertEquals(AddressProblem.INVALID, problem("talaria://connect?url=https://user:pw@hermes.example"))
        assertEquals(AddressProblem.INVALID, problem("talaria://connect?url=https://hermes.example/?next=evil"))
        assertEquals(AddressProblem.INVALID, problem("talaria://connect?url=javascript:alert(1)"))
    }

    @Test
    fun aScannedCodeMayHoldALinkOrJustAnAddress() {
        assertEquals("hunter2", ConnectLink.read("talaria://connect?url=https://h.example&password=hunter2")!!.password)
        assertEquals("https://h.example:8443", ConnectLink.read(" https://h.example:8443 \n")!!.url)
        assertNotNull(ConnectLink.read("http://100.64.0.1:9119"))
        for (other in listOf("", "hello", "WIFI:S:home;T:WPA;P:secret;;", "https://a.example and more", "mailto:a@b.example", "talaria://connect?nothing")) assertNull(other, ConnectLink.read(other))
    }

    @Test
    fun pastedTextIsSearchedForTheLinkOrAddressItMentions() {
        fun found(text: String) = (ConnectLink.findIn(text) as? FoundLink.One)?.link
        // As copied from a chat reply, with and without markdown's backticks.
        val sentence = "Tailscale Serve 位址是 https://mac-studio.example.ts.net:8445 ，狀態為 tailnet-only。HTTPS 憑證有效，本機連線會被導向登入頁。"
        assertEquals("https://mac-studio.example.ts.net:8445", found(sentence)!!.url)
        assertEquals("https://h.example:8445", found("位址是 `https://h.example:8445`，狀態正常")!!.url)
        assertEquals("https://h.example:8445", found("網址：https://h.example:8445。")!!.url)
        assertEquals("https://h.example/hermes", found("Open https://h.example/hermes.")!!.url)
        assertEquals("http://100.64.0.1:9119", found("(see http://100.64.0.1:9119)")!!.url)
        // A connect link in a sentence keeps what it says, password included: the caller decides what to drop.
        val link = found("Here: talaria://connect?url=https://h.example&username=jesse&password=hunter2 — tap it")!!
        assertEquals("https://h.example", link.url)
        assertEquals("jesse", link.username)
        assertEquals("hunter2", link.password)
        // A connect link wins over the addresses around it.
        assertEquals("jesse", found("https://docs.example talaria://connect?url=https://h.example&username=jesse")!!.username)
        // The same address twice is one address; two different ones are not guessed between.
        assertEquals("https://h.example", found("https://h.example or https://h.example/")!!.url)
        assertEquals(FoundLink.Several, ConnectLink.findIn("dashboard https://a.example, docs https://b.example"))
        for (other in listOf("", "hello", "mailto:a@b.example", "https:// nothing", "talaria://connect?nothing")) {
            assertEquals(other, FoundLink.None, ConnectLink.findIn(other))
        }
    }

    @Test
    fun aDashboardPageCopiedFromTheBrowserGivesTheDashboard() {
        fun pasted(text: String) = (ConnectLink.findIn(text) as FoundLink.One).link.url
        // A browser that is not signed in sits on the sign-in page.
        assertEquals("https://mac-studio.example.ts.net:8445", pasted("https://mac-studio.example.ts.net:8445/login?next=%2F"))
        assertEquals("https://h.example", pasted("https://h.example/auth/login"))
        assertEquals("https://h.example", pasted("https://h.example/?tab=chat#top"))
        // Served under a path prefix: the prefix stays.
        assertEquals("https://h.example/hermes", pasted("https://h.example/hermes/login?next=%2Fhermes%2F"))
        // The sign-in page and the dashboard are one address, not two.
        assertEquals("https://h.example", pasted("Open https://h.example, or https://h.example/login?next=%2F"))
        // Scanned, the same.
        assertEquals("https://h.example:8445", ConnectLink.read("https://h.example:8445/login?next=%2F")!!.url)
        // Credentials in an address are not quietly dropped: the address is refused as typed would be.
        assertEquals("https://u:p@h.example/login", ConnectLink.read("https://u:p@h.example/login")!!.url)
        ServerAddress.parse(pasted("https://mac-studio.example.ts.net:8445/login?next=%2F"))
    }

    @Test
    fun aLinkNeverShowsWhatItCarriesAsText() {
        val text = ConnectLink.parse("talaria://connect?url=https://secret-host.example&username=jesse&password=hunter2").toString()
        assertFalse(text, "hunter2" in text || "jesse" in text || "secret-host" in text)
        assertTrue("password=true" in text)
    }
}
