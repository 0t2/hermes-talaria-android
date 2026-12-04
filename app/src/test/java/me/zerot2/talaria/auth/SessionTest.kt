package me.zerot2.talaria.auth

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import me.zerot2.talaria.net.newHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SessionTest {
    private val dashboard = FakeDashboard()
    private val api = AuthApi(newHttpClient())
    private val store = MemoryStore()
    private var now = 1_000_000L

    private fun newSession() = Session(api, store, SignInFlow(api), Dispatchers.Unconfined) { now }

    private suspend fun signedIn(): Session =
        newSession().also {
            it.restore()
            it.signIn(dashboard.address, " dev ", "correct horse")
        }

    private suspend fun Session.whoAmI(): String = authorized { server, token -> api.me(server, token).userId }

    @After
    fun tearDown() = dashboard.close()

    @Test
    fun startsSignedOutWithNothingSaved() = runBlocking {
        val session = newSession()
        assertEquals(SessionState.Loading, session.state.value)
        session.restore()
        assertEquals(SessionState.SignedOut("", "", expired = false), session.state.value)
    }

    @Test
    fun signInIsSavedAndRestoredByTheNextLaunch() = runBlocking {
        signedIn()
        assertEquals("access-1", store.saved.tokens?.accessToken)
        assertEquals("dev", store.saved.username)

        val relaunched = newSession()
        relaunched.restore()
        assertEquals(SessionState.SignedIn(dashboard.address, "dev", "dev"), relaunched.state.value)
        assertEquals("dev", relaunched.whoAmI())
        assertEquals(0, dashboard.count("/auth/native/refresh"))
    }

    @Test
    fun aTokenAboutToExpireIsRenewedBeforeTheRequest() = runBlocking {
        dashboard.expiresAt = now + 3600
        val session = signedIn()
        now += 3600 - 30

        assertEquals("dev", session.whoAmI())
        assertEquals(1, dashboard.count("/auth/native/refresh"))
        assertEquals("access-2", store.saved.tokens?.accessToken)
        assertEquals("refresh-2", store.saved.tokens?.refreshToken)
        assertEquals("Bearer access-2", dashboard.seen.last().authorization)
    }

    @Test
    fun aRejectedTokenIsRenewedAndTheRequestReplayed() = runBlocking {
        val session = signedIn()
        dashboard.rejectAccessTokens()

        assertEquals("dev", session.whoAmI())
        assertEquals(1, dashboard.count("/auth/native/refresh"))
        assertEquals("access-2", store.saved.tokens?.accessToken)
    }

    @Test
    fun requestsRejectedTogetherShareOneRenewal() = runBlocking {
        val session = signedIn()
        dashboard.rejectAccessTokens()
        dashboard.refreshDelayMillis = 200

        val names = (1..8).map { async(Dispatchers.IO) { session.whoAmI() } }.awaitAll()

        assertEquals(List(8) { "dev" }, names)
        assertEquals(1, dashboard.count("/auth/native/refresh"))
    }

    @Test
    fun aDeadRefreshTokenEndsTheSessionButKeepsTheFormValues() = runBlocking {
        val session = signedIn()
        dashboard.rejectAccessTokens()
        dashboard.refreshStatus = 401

        try {
            session.whoAmI()
            fail("Expected SessionExpired")
        } catch (_: HermesException.SessionExpired) {
        }
        assertEquals(SessionState.SignedOut(dashboard.address.value, "dev", expired = true), session.state.value)
        assertNull(store.saved.tokens)
    }

    @Test
    fun aSignInOutageDoesNotSignOut() = runBlocking {
        val session = signedIn()
        dashboard.rejectAccessTokens()
        dashboard.refreshStatus = 503

        try {
            session.whoAmI()
            fail("Expected ProviderUnavailable")
        } catch (_: HermesException.ProviderUnavailable) {
        }
        assertTrue(session.state.value is SessionState.SignedIn)
        assertEquals("refresh-1", store.saved.tokens?.refreshToken)
    }

    @Test
    fun signOutForgetsTheTokensAndRevokesThemOnTheServer() = runBlocking {
        val session = signedIn()
        session.signOut()

        assertEquals(SessionState.SignedOut(dashboard.address.value, "dev", expired = false), session.state.value)
        assertNull(store.saved.tokens)
        val logout = dashboard.seen.last()
        assertEquals("/auth/logout", logout.path)
        assertEquals("hermes_session_rt=refresh-1; hermes_session_at=access-1", logout.cookie)
    }

    @Test
    fun aRejectedLogoutIsReportedEvenThoughTheLocalSessionIsCleared() = runBlocking {
        val session = signedIn()
        dashboard.routes["/auth/logout"] = { FakeDashboard.json(403, "{}") }
        assertEquals(false, session.signOut())
        assertNull(store.saved.tokens)
    }

    @Test
    fun signOutAlsoRevokesAnAccessOnlyLogin() = runBlocking {
        signedIn()
        store.saved = store.saved.copy(tokens = store.saved.tokens!!.copy(refreshToken = ""))
        val session = newSession().also { it.restore() }
        assertTrue(session.signOut())
        assertEquals("hermes_session_at=access-1", dashboard.seen.last().cookie)
    }

    @Test
    fun aTicketIsMintedPerRequest() = runBlocking {
        val session = signedIn()
        assertEquals("ticket-1", session.wsTicket())
        assertEquals("ticket-2", session.wsTicket())
    }
}
