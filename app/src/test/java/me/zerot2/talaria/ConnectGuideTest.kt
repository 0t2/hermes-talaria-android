package me.zerot2.talaria

import me.zerot2.talaria.auth.ConnectLink
import me.zerot2.talaria.integration.Launch
import me.zerot2.talaria.integration.parseLaunch
import me.zerot2.talaria.auth.Saved
import me.zerot2.talaria.ui.signin.ConnectOffer
import me.zerot2.talaria.ui.signin.LINK_SHAPE
import me.zerot2.talaria.ui.signin.Reach
import me.zerot2.talaria.ui.signin.connectOffer
import me.zerot2.talaria.ui.signin.connectPrompt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ConnectGuideTest {
    /** The prompt's words in one language, read from the resource file as Android would. */
    private fun words(folder: String): (Int) -> String {
        val xml = File("src/main/res/$folder/connect_prompt.xml").readText()
        val strings = Regex("""<string name="([a-z_]+)">(.*?)</string>""").findAll(xml).associate { match ->
            match.groupValues[1] to match.groupValues[2]
                .replace("\\'", "'").replace("\\\"", "\"").replace("&lt;", "<").replace("&amp;", "&")
        }
        val names = R.string::class.java.fields.associate { it.getInt(null) to it.name }
        return { id -> strings[names.getValue(id)] ?: error("$folder has no ${names[id]}") }
    }

    private val english = words("values")
    private fun prompt(running: Boolean, hasLogin: Boolean, reach: Reach) = connectPrompt(english, running, hasLogin, reach)

    private val languages = File("src/main/res").listFiles().orEmpty()
        .filter { File(it, "connect_prompt.xml").isFile }.map { it.name }.sorted()

    @Test
    fun whateverTheAnswersThePromptKeepsSignInOnAndThePortOffTheInternet() {
        for (running in listOf(true, false)) for (hasLogin in listOf(true, false)) for (reach in Reach.entries) {
            val prompt = prompt(running, hasLogin, reach)
            assertTrue(prompt, "Never turn sign-in off" in prompt)
            assertTrue(prompt, "Do not open the dashboard's port to the internet." in prompt)
            assertTrue(prompt, "signing secret" in prompt)
            assertTrue(prompt, "Do not put the password in the link." in prompt)
            assertTrue(prompt, "Ask me before" in prompt)
            // Nothing in it asks for the opposite.
            for (bad in listOf("disable", "without a password", "0.0.0.0", "port forward", "--insecure", "no-auth")) assertFalse("$bad in: $prompt", bad in prompt.lowercase())
            assertEquals(1, Regex("sign-in off").findAll(prompt).count())
        }
    }

    @Test
    fun everyLanguageHasEveryStepTheLinkAndNoOpenAddress() {
        assertEquals(10, languages.size)
        for (folder in languages) for (reach in Reach.entries) for (running in listOf(true, false)) for (hasLogin in listOf(true, false)) {
            val prompt = connectPrompt(words(folder), running, hasLogin, reach)
            // Six numbered steps, the link as it must be typed, and nothing that would open the dashboard to everyone.
            assertEquals(folder, (1..6).map { "$it. " }, Regex("""(?m)^(\d)\. """).findAll(prompt).map { it.value }.toList())
            assertTrue(folder, LINK_SHAPE in prompt)
            // The same link as a code to scan in the app, without the password.
            assertTrue(folder, "QR" in prompt)
            assertTrue(folder, "`hermes dashboard`" in prompt)
            if (reach == Reach.Tailscale) assertTrue(folder, "`tailscale serve`" in prompt)
            for (bad in listOf("0.0.0.0", "--insecure", "no-auth")) assertFalse("$folder: $bad", bad in prompt)
        }
    }

    @Test
    fun theAnswersChangeWhatIsAskedFor() {
        assertTrue("Start the dashboard" in prompt(running = false, hasLogin = true, reach = Reach.Tailscale))
        assertTrue("Check that it is" in prompt(running = true, hasLogin = true, reach = Reach.Tailscale))
        assertTrue("let me choose the password" in prompt(running = true, hasLogin = false, reach = Reach.Tailscale))
        assertTrue("tailnet only" in prompt(true, true, Reach.Tailscale))
        assertTrue("do not forward the port on the router" in prompt(true, true, Reach.SameWifi))
        assertTrue("reverse proxy" in prompt(true, true, Reach.OwnHttps))
    }

    @Test
    fun theLinkThePromptAsksForIsOneTheAppReads() {
        assertTrue(LINK_SHAPE in prompt(true, true, Reach.Tailscale))
        val filled = LINK_SHAPE.replace("ADDRESS", "http%3A%2F%2F100.64.0.7%3A9119").replace("USERNAME", "jesse")
        val link = ConnectLink.parse(filled)!!
        assertEquals("http://100.64.0.7:9119", link.url)
        assertEquals("jesse", link.username)
    }

    @Test
    fun aLinkOpenedFromOutsideOnlyAsksAndCarriesNoPassword() {
        val launch = parseLaunch("android.intent.action.VIEW", "talaria://connect?url=https://h.example&username=u&password=hunter2", emptyMap()) as Launch.Connect
        assertNull(launch.link.password)
        assertTrue(launch.passwordDropped)
        assertEquals("u", launch.link.username)
        val plain = parseLaunch("android.intent.action.VIEW", "talaria://connect?url=https://h.example", emptyMap()) as Launch.Connect
        assertFalse(plain.passwordDropped)
        // A link that could be read two ways opens nothing.
        assertNull(parseLaunch("android.intent.action.VIEW", "talaria://connect?url=a&url=b", emptyMap()))
    }

    @Test
    fun aLinkIsLookedAtWithoutBeingFollowed() {
        val saved = listOf(Saved(id = "one", name = "Home", address = "https://h.example", username = "jesse"))
        // Saved already: it may be switched to, and nothing else.
        assertEquals(ConnectOffer.Known(saved[0]), connectOffer(ConnectLink("https://h.example", "jesse"), saved))
        assertEquals(ConnectOffer.Known(saved[0]), connectOffer(ConnectLink("h.example"), saved))
        // Another user of the same dashboard is another row.
        assertTrue(connectOffer(ConnectLink("https://h.example", "other"), saved) is ConnectOffer.New)
        // An address the app would refuse when typed is refused here too, and offers nothing.
        assertTrue(connectOffer(ConnectLink("http://public.example"), saved) is ConnectOffer.Refused)
        assertTrue(connectOffer(ConnectLink("https://user:pw@h.example"), saved) is ConnectOffer.Refused)
        // This device itself: it only works on the Hermes computer.
        assertTrue((connectOffer(ConnectLink("http://127.0.0.1:9119"), saved) as ConnectOffer.New).loopback)
        assertTrue((connectOffer(ConnectLink("http://localhost:9119"), saved) as ConnectOffer.New).loopback)
        val lan = connectOffer(ConnectLink("http://192.168.1.20:9119"), saved) as ConnectOffer.New
        assertFalse(lan.loopback)
        assertFalse(lan.server.isHttps)
        // A name in another script is shown as the connection will use it.
        assertTrue((connectOffer(ConnectLink("https://hérmes.example"), saved) as ConnectOffer.New).server.host.startsWith("xn--"))
    }
}
