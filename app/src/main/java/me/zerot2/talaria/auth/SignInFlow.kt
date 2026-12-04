package me.zerot2.talaria.auth

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import me.zerot2.talaria.net.AddressException
import me.zerot2.talaria.net.ServerAddress
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** The outcome of a successful sign-in. */
class SignedIn(
    /** The address the dashboard answers on; differs from the typed one if it redirected to its public address. */
    val server: ServerAddress,
    val tokens: TokenSet,
    val identity: Identity,
)

/**
 * Password sign-in through the dashboard's native token flow, without a browser:
 * authorize → password-login → token (docs/api/01-auth-connection.md, "Recommended Android sign-in flow").
 *
 * A started sign-in is kept across wrong-password attempts, because the server allows only a few
 * pending ones per client address and a wrong password does not consume it.
 */
class SignInFlow(
    private val api: AuthApi,
    /**
     * Whether to go on, unasked, at the public address a dashboard points to. False when extra
     * headers are sent: they were typed for the address typed, and the user must add the other knowingly.
     */
    private val followPublicAddress: Boolean = true,
    private val nowSeconds: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    private class Pending(
        val server: ServerAddress,
        val provider: String,
        val cookie: String,
        val verifier: String,
        val state: String,
        val startedAt: Long,
    )

    private val mutex = Mutex()
    private var pending: Pending? = null

    /** @throws HermesException */
    suspend fun signIn(server: ServerAddress, username: String, password: String): SignedIn = mutex.withLock {
        try {
            attempt(server, username, password)
        } catch (moved: HermesException.MovedHost) {
            val public = publicAddress(server, moved)
            if (!followPublicAddress) throw HermesException.WantsAddress(public.value)
            attempt(public, username, password)
        }
    }

    /**
     * Starts a sign-in the user completes in a browser, for a dashboard that signs in through
     * an identity provider. Show [BrowserSignIn.url], then call [finishInBrowser].
     *
     * @throws HermesException `NoBrowserProvider` when the dashboard only takes a password
     */
    suspend fun beginInBrowser(server: ServerAddress): BrowserSignIn {
        if (!api.health(server).authRequired) throw HermesException.NoSignIn()
        val provider = api.providers(server).firstOrNull { !it.supportsPassword }?.name
            ?: throw HermesException.NoBrowserProvider()
        return BrowserSignIn.open(server, provider)
    }

    /**
     * Waits for the browser to come back and turns its code into a session.
     *
     * @throws HermesException
     * @throws BrowserSignInRefused
     * @throws BrowserSignInTimedOut
     */
    suspend fun finishInBrowser(started: BrowserSignIn): SignedIn {
        val code = started.awaitCode()
        val tokens = api.redeemCode(started.server, code, started.verifier)
        val identity = api.me(started.server, tokens.accessToken)
        return SignedIn(started.server, tokens, identity)
    }

    private suspend fun attempt(server: ServerAddress, username: String, password: String): SignedIn {
        if (!api.health(server).authRequired) throw HermesException.NoSignIn()
        val provider = api.providers(server).firstOrNull { it.supportsPassword }?.name
            ?: throw HermesException.NoPasswordProvider()

        var started = reusablePending(server, provider) ?: begin(server, provider)
        val code = try {
            api.passwordLogin(server, started.cookie, provider, username, password, started.state)
        } catch (_: PendingSignInExpired) {
            started = begin(server, provider)
            try {
                api.passwordLogin(server, started.cookie, provider, username, password, started.state)
            } catch (_: PendingSignInExpired) {
                throw HermesException.Server(400, "The dashboard keeps rejecting the sign-in it just started")
            }
        }
        pending = null // consumed by the successful login

        val tokens = api.redeemCode(server, code, started.verifier)
        val identity = api.me(server, tokens.accessToken)
        return SignedIn(server, tokens, identity)
    }

    private suspend fun begin(server: ServerAddress, provider: String): Pending {
        pending = null
        val verifier = Pkce.newVerifier()
        val state = Pkce.newState()
        val cookie = api.beginNativeSignIn(server, provider, Pkce.challenge(verifier), state)
        return Pending(server, provider, cookie, verifier, state, nowSeconds()).also { pending = it }
    }

    private fun reusablePending(server: ServerAddress, provider: String): Pending? =
        pending?.takeIf {
            it.server == server && it.provider == provider && nowSeconds() - it.startedAt < PENDING_LIFETIME_SECONDS
        }

    /** The address a dashboard with a configured public URL redirected to. */
    private fun publicAddress(typed: ServerAddress, moved: HermesException.MovedHost): ServerAddress {
        val refused = HermesException.Server(302, "The dashboard redirected to an address the app cannot use")
        val location = moved.location.toHttpUrlOrNull() ?: throw refused
        if (!location.encodedPath.endsWith(AUTHORIZE_ROUTE)) throw refused
        if (typed.isHttps && !location.isHttps) throw refused // never downgrade
        val base = location.newBuilder()
            .encodedPath(location.encodedPath.removeSuffix(AUTHORIZE_ROUTE).ifEmpty { "/" })
            .query(null)
            .build()
        val target = try {
            ServerAddress.parse(base.toString())
        } catch (_: AddressException) {
            throw refused
        }
        if (target == typed) throw refused // a redirect loop
        return target
    }

    private companion object {
        /** The server keeps a pending sign-in for 600 s; stop reusing ours a minute earlier. */
        const val PENDING_LIFETIME_SECONDS = 540L
        const val AUTHORIZE_ROUTE = "/auth/native/authorize"
    }
}
