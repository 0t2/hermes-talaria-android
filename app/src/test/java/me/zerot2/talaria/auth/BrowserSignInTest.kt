package me.zerot2.talaria.auth

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.zerot2.talaria.net.ServerAddress
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class BrowserSignInTest {
    private val server = ServerAddress.parse("https://hermes.example")
    private val browser = OkHttpClient()

    private fun get(url: String): Pair<Int, String> =
        browser.newCall(Request.Builder().url(url).build()).execute().use { it.code to it.body.string() }

    @Test
    fun thePageAddressCarriesThePkceChallengeAndALoopbackRedirect() {
        BrowserSignIn.open(server, "self-hosted").use { signIn ->
            val url = signIn.url.toHttpUrl()
            assertEquals("https://hermes.example/auth/native/authorize", url.newBuilder().query(null).build().toString())
            assertEquals(Pkce.challenge(signIn.verifier), url.queryParameter("code_challenge"))
            assertEquals("S256", url.queryParameter("code_challenge_method"))
            assertEquals("self-hosted", url.queryParameter("provider"))
            assertEquals(signIn.redirectUri, url.queryParameter("redirect_uri"))
            assertTrue(signIn.redirectUri, Regex("""http://127\.0\.0\.1:\d+/callback""").matches(signIn.redirectUri))
        }
    }

    @Test
    fun theCodeIsTakenOnlyFromTheRedirectThatCarriesThisSignInsState() = runBlocking {
        BrowserSignIn.open(server, "p").use { signIn ->
            val state = signIn.url.toHttpUrl().queryParameter("state")!!
            val code = async(Dispatchers.IO) { signIn.awaitCode() }
            // Whatever else knocks on the port is turned away and does not end the wait.
            assertEquals(404, get(signIn.redirectUri.replace("/callback", "/favicon.ico")).first)
            assertEquals(404, get("${signIn.redirectUri}?note=${"x".repeat(8192)}").first)
            assertEquals(400, get("${signIn.redirectUri}?code=stolen&state=guessed").first)
            assertEquals(400, get("${signIn.redirectUri}?state=$state").first)
            val (status, page) = get("${signIn.redirectUri}?code=the-code&state=$state")
            assertEquals(200, status)
            assertTrue(page, "return to Talaria" in page)
            assertEquals("the-code", withTimeout(5_000) { code.await() })
        }
    }

    @Test
    fun aRefusalReportedOnTheRedirectEndsTheWait() = runBlocking {
        BrowserSignIn.open(server, "p").use { signIn ->
            val state = signIn.url.toHttpUrl().queryParameter("state")!!
            launch(Dispatchers.IO) { get("${signIn.redirectUri}?error=access_denied&state=$state") }
            try {
                signIn.awaitCode()
                fail("A refusal should not yield a code")
            } catch (e: BrowserSignInRefused) {
                assertEquals("access_denied", e.reason)
            }
        }
    }

    @Test
    fun waitingCanBeGivenUpAndRunsOut() = runBlocking {
        BrowserSignIn.open(server, "p").use { signIn ->
            val waiting = launch(Dispatchers.IO) { signIn.awaitCode() }
            delay(200)
            withTimeout(3_000) { waiting.cancelAndJoin() }
            try {
                signIn.awaitCode(timeoutMillis = 300)
                fail("The wait should have run out")
            } catch (_: BrowserSignInTimedOut) {
            }
        }
    }
}
