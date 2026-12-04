package me.zerot2.talaria.auth

import kotlinx.coroutines.runBlocking
import me.zerot2.talaria.net.newHttpClient
import mockwebserver3.MockResponse
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class SignInFlowTest {
    private val dashboard = FakeDashboard()
    private val flow = SignInFlow(AuthApi(newHttpClient()))

    @After
    fun tearDown() = dashboard.close()

    private inline fun <reified E : HermesException> failsWith(block: () -> Unit): E {
        try {
            block()
        } catch (e: HermesException) {
            if (e is E) return e
            throw AssertionError("Expected ${E::class.simpleName} but got $e", e)
        }
        fail("Expected ${E::class.simpleName}")
        throw AssertionError()
    }

    @Test
    fun signsInWithTheNativeTokenFlow() = runBlocking {
        val result = flow.signIn(dashboard.address, "dev", "correct horse")

        assertEquals("access-1", result.tokens.accessToken)
        assertEquals("refresh-1", result.tokens.refreshToken)
        assertEquals("basic", result.tokens.provider)
        assertEquals("dev", result.identity.displayName)
        assertEquals(dashboard.address, result.server)
        assertEquals(
            listOf(
                "/api/health", "/api/auth/providers", "/auth/native/authorize",
                "/auth/password-login", "/auth/native/token", "/api/auth/me",
            ),
            dashboard.seen.map { it.path },
        )
        // The PKCE cookie goes to the login call only; the bearer goes to the identity call only.
        dashboard.seen.forEach {
            assertEquals(it.path, it.path == "/auth/password-login", it.cookie != null)
            assertEquals(it.path, it.path == "/api/auth/me", it.authorization != null)
        }
        assertEquals("Bearer access-1", dashboard.seen.last().authorization)
    }

    @Test
    fun nativeWebappReturnsItsGatewayScopedCookieToThePasswordEndpoint() = runBlocking {
        dashboard.pkceCookieName = "__Host-hermes_session_pkce_0a47563c440bcd33"
        flow.signIn(dashboard.address, "dev", "correct horse")
        assertEquals("${dashboard.pkceCookieName}=pending-1", dashboard.seen.single { it.path == "/auth/password-login" }.cookie)
    }

    @Test
    fun aWrongPasswordKeepsTheStartedSignInForTheNextAttempt() = runBlocking {
        failsWith<HermesException.InvalidCredentials> { flow.signIn(dashboard.address, "dev", "wrong") }
        flow.signIn(dashboard.address, "dev", "correct horse")

        assertEquals(1, dashboard.count("/auth/native/authorize"))
        assertEquals(2, dashboard.count("/auth/password-login"))
    }

    @Test
    fun aSignInTheServerForgotIsStartedAgain() = runBlocking {
        dashboard.expiredLogins = 1
        flow.signIn(dashboard.address, "dev", "correct horse")

        assertEquals(2, dashboard.count("/auth/native/authorize"))
    }

    @Test
    fun anOldStartedSignInIsNotReused() = runBlocking {
        var now = 1_000L
        val timed = SignInFlow(AuthApi(newHttpClient())) { now }
        failsWith<HermesException.InvalidCredentials> { timed.signIn(dashboard.address, "dev", "wrong") }
        now += 600
        timed.signIn(dashboard.address, "dev", "correct horse")

        assertEquals(2, dashboard.count("/auth/native/authorize"))
    }

    @Test
    fun followsTheRedirectToTheDashboardsPublicAddress() = runBlocking {
        FakeDashboard().use { public ->
            dashboard.publicUrl = public.address.value
            val result = flow.signIn(dashboard.address, "dev", "correct horse")

            assertEquals(public.address, result.server)
            assertEquals(1, public.count("/auth/native/token"))
            assertEquals(0, dashboard.count("/auth/password-login"))
        }
    }

    @Test
    fun aDashboardWithoutSignInIsRefused() = runBlocking {
        dashboard.authRequired = false
        failsWith<HermesException.NoSignIn> { flow.signIn(dashboard.address, "dev", "correct horse") }
        assertEquals(listOf("/api/health"), dashboard.seen.map { it.path })
    }

    @Test
    fun anotherKindOfServerIsNotHermes() = runBlocking {
        dashboard.healthOverride = MockResponse.Builder().code(200).body("<html>router admin</html>").build()
        failsWith<HermesException.NotHermes> { flow.signIn(dashboard.address, "dev", "correct horse") }
        Unit
    }

    @Test
    fun aRefusedHostHeaderShowsTheServersReason() = runBlocking {
        dashboard.healthOverride = FakeDashboard.json(400, """{"detail":"Invalid Host header."}""")
        val error = failsWith<HermesException.Server> { flow.signIn(dashboard.address, "dev", "correct horse") }
        assertEquals(400, error.status)
        assertEquals("Invalid Host header.", error.detail)
    }

    @Test
    fun tooManyAttemptsIsReportedAsSuch() = runBlocking {
        dashboard.loginStatusOverride = 429
        failsWith<HermesException.RateLimited> { flow.signIn(dashboard.address, "dev", "correct horse") }
        Unit
    }

    @Test
    fun aServerThatIsDownIsUnreachable() = runBlocking {
        val address = dashboard.address
        dashboard.close()
        val error = failsWith<HermesException.Unreachable> { flow.signIn(address, "dev", "correct horse") }
        assertTrue(error.cause != null)
        assertNull(dashboard.seen.firstOrNull())
    }
}
