package me.zerot2.talaria

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import me.zerot2.talaria.auth.AuthApi
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.MemoryStore
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.auth.SessionState
import me.zerot2.talaria.auth.SignInFlow
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.GatewayProbe
import me.zerot2.talaria.net.ServerAddress
import me.zerot2.talaria.net.newHttpClient
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Sign-in through an identity provider, against a dashboard set up for it with the stand-in
 * provider of scripts/mock-oidc.py (docs/dev-environment.md, "Browser sign-in"). Skipped unless
 * TALARIA_LIVE_OIDC_URL names that dashboard:
 *
 *     TALARIA_LIVE_OIDC_URL=http://127.0.0.1:9120 ./gradlew :app:testDebugUnitTest --tests '*LiveBrowserSignInTest' --rerun
 *
 * The browser is played by an HTTP client with a cookie jar that follows redirects and presses
 * the provider's one button.
 */
class LiveBrowserSignInTest {
    private val url = System.getenv("TALARIA_LIVE_OIDC_URL").orEmpty()

    /** Keeps cookies per host, as a browser does: the dashboard ties the two halves of the sign-in together with one. */
    private class Jar : CookieJar {
        private val cookies = HashMap<String, MutableMap<String, Cookie>>()
        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            cookies.forEach { this.cookies.getOrPut(url.host) { HashMap() }[it.name] = it }
        }
        override fun loadForRequest(url: HttpUrl): List<Cookie> = cookies[url.host]?.values?.toList().orEmpty()
    }

    private fun browser() = OkHttpClient.Builder().cookieJar(Jar()).followRedirects(true).build()

    /** Opens [page] and follows the link with the given id on the page it lands on. */
    private fun OkHttpClient.openAndPress(page: String, linkId: String): String {
        val landed = newCall(Request.Builder().url(page).build()).execute()
        val html = landed.body.string()
        assertEquals("the provider's sign-in page: $html", 200, landed.code)
        val href = Regex("""<a id=$linkId href="([^"]+)"""").find(html)!!.groupValues[1].replace("&amp;", "&")
        val target = landed.request.url.resolve(href)!!
        return newCall(Request.Builder().url(target).build()).execute().use { it.body.string() }
    }

    @Test
    fun signInThroughAnIdentityProvider() = runBlocking {
        assumeTrue("TALARIA_LIVE_OIDC_URL is not set", url.isNotEmpty())
        val http = newHttpClient()
        val api = AuthApi(http)
        val server = ServerAddress.parse(url)
        val store = MemoryStore()
        var now = System.currentTimeMillis() / 1000
        val session = Session(api, store, SignInFlow(api), Dispatchers.Unconfined) { now }
        session.restore()

        // This dashboard takes no password.
        try {
            session.signIn(server, "someone", "something")
            fail("A password sign-in should not be possible")
        } catch (_: HermesException.NoPasswordProvider) {
        }

        // The user signs in.
        var shown = ""
        session.signInWithBrowser(server) { page ->
            shown = page
            launch(Dispatchers.IO) {
                val lastPage = browser().openAndPress(page, "approve")
                println("The browser ends on: ${lastPage.replace(Regex("<[^>]+>"), " ").trim()}")
            }
        }
        val signedIn = session.state.value as SessionState.SignedIn
        println("Signed in as '${signedIn.username}' (${signedIn.displayName}) at ${signedIn.server.value}; page was $shown")
        assertEquals("tester@example.test", signedIn.username)
        assertEquals("Test User", signedIn.displayName)

        // The session works like any other: REST, the chat socket, renewal, sign-out.
        val chats = ChatApi(DashboardApi(http, session))
        println("Chats: ${chats.sessions(0).total}")
        assertFalse(session.withTicket { address, ticket -> GatewayProbe(http).check(address, ticket) }.sessionAuthority)
        // Past its expiry time the session renews itself, which the dashboard does at the provider.
        val first = store.saved.tokens!!
        println("Tokens from provider '${first.provider}', valid for ${first.expiresAt - now}s")
        now = first.expiresAt + 1
        assertEquals("Test User", session.authorized { address, token -> api.me(address, token).displayName })
        val second = store.saved.tokens!!
        println("After renewal: access token changed=${second.accessToken != first.accessToken}, refresh token changed=${second.refreshToken != first.refreshToken}, expiry moved by ${second.expiresAt - first.expiresAt}s")
        assertTrue("the tokens were renewed", second.refreshToken != first.refreshToken || second.accessToken != first.accessToken)
        assertTrue("the server was told", session.signOut())
        assertTrue(session.state.value is SessionState.SignedOut)
    }
}
