package me.zerot2.talaria.auth

import java.io.IOException
import java.security.GeneralSecurityException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import me.zerot2.talaria.chat.GatewayNotices
import me.zerot2.talaria.chat.ReplyPrefixes
import me.zerot2.talaria.cache.PictureCache
import me.zerot2.talaria.net.AddressException
import me.zerot2.talaria.net.ServerAddress

sealed interface SessionState {
    /** The saved session has not been read yet. */
    data object Loading : SessionState

    /** [address] and [username] pre-fill the form; [expired] is true when the server ended the session. */
    data class SignedOut(val address: String, val username: String, val expired: Boolean) : SessionState

    /** [profile] is the Hermes profile requests are made for; empty = whichever the dashboard runs as. */
    data class SignedIn(
        val server: ServerAddress,
        val username: String,
        val displayName: String,
        val profile: String = "",
        val environmentEditor: Boolean = false,
    ) : SessionState
}

/**
 * The signed-in session: owns the tokens, keeps them fresh and saves them.
 * Every authenticated request goes through [authorized].
 */
class Session(
    private val api: AuthApi,
    private val store: SavedStore,
    private val signInFlow: SignInFlow,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val nowSeconds: () -> Long = { System.currentTimeMillis() / 1000 },
) {
    internal var disconnects = me.zerot2.talaria.gateway.DisconnectHistory()
        private set
    internal var replyPrefixes = ReplyPrefixes()
        private set
    internal var gatewayNotices = GatewayNotices()
        private set
    @Volatile internal var pictures = PictureCache()
        private set

    private var network: kotlinx.coroutines.flow.Flow<Unit> = kotlinx.coroutines.flow.emptyFlow()
    private val gatewayBack = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(
        extraBufferCapacity = 1, onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST,
    )

    /**
     * When a connection waiting to reconnect should try at once instead of at the end of its
     * back-off: Android found a network (set by the application), or [gatewayRestarted] said so.
     */
    internal var networkAvailable: kotlinx.coroutines.flow.Flow<Unit>
        get() = kotlinx.coroutines.flow.merge(network, gatewayBack)
        set(value) {
            network = value
        }

    /** The gateway is back after a restart asked for from this app: every waiting connection tries again now. */
    internal fun gatewayRestarted() {
        gatewayBack.tryEmit(Unit)
    }

    private val _state = MutableStateFlow<SessionState>(SessionState.Loading)
    val state: StateFlow<SessionState> = _state.asStateFlow()

    /** Guards [saved] and makes token renewal single-flight. */
    private val mutex = Mutex()

    /**
     * What is saved and the address it belongs to, as one value. A request reads it once, so a
     * token can never be paired with an address it was not issued by.
     */
    private class Held(val saved: Saved, val server: ServerAddress?)

    @Volatile
    private var held = Held(Saved(), null)

    private val saved: Saved get() = held.saved
    internal val credentialRequests = me.zerot2.talaria.notify.CredentialRequests()
    private val server: ServerAddress? get() = held.server

    /** Reads the saved session. Call once at start. */
    suspend fun restore() = mutex.withLock {
        val loaded = withContext(io) { store.read() }
        val address = try {
            if (loaded.tokens != null) ServerAddress.parse(loaded.address) else null
        } catch (_: AddressException) {
            null
        }
        held = Held(if (address == null) loaded.copy(tokens = null, environmentEditor = false) else loaded, address)
        _state.value = if (address != null) signedIn(address) else signedOut(expired = false)
    }

    /** @throws HermesException */
    suspend fun signIn(address: ServerAddress, username: String, password: String) {
        val name = username.trim()
        val result = signInFlow.signIn(address, name, password)
        mutex.withLock {
            persist(
                saved.copy(
                    // A profile choice belongs to one dashboard; it does not carry over to another.
                    profile = if (saved.address == result.server.value) saved.profile else "",
                    address = result.server.value,
                    username = name,
                    displayName = result.identity.displayName.ifEmpty { result.identity.userId },
                    tokens = result.tokens,
                    environmentEditor = false,
                ),
                result.server,
            )
            _state.value = signedIn(result.server)
        }
    }

    /**
     * Signs in through the dashboard's identity provider, which the user does in a browser.
     * Returns when that is done; cancelling gives up waiting.
     *
     * @param show shows the sign-in page at the given address to the user
     * @throws HermesException
     * @throws BrowserSignInRefused
     * @throws BrowserSignInTimedOut
     */
    suspend fun signInWithBrowser(address: ServerAddress, show: (String) -> Unit) {
        val result = signInFlow.beginInBrowser(address).use { started ->
            show(started.url)
            signInFlow.finishInBrowser(started)
        }
        mutex.withLock {
            persist(
                saved.copy(
                    profile = if (saved.address == result.server.value) saved.profile else "",
                    address = result.server.value,
                    username = result.identity.email.ifEmpty { result.identity.userId },
                    displayName = result.identity.displayName.ifEmpty { result.identity.email.ifEmpty { result.identity.userId } },
                    tokens = result.tokens,
                    environmentEditor = false,
                ),
                result.server,
            )
            _state.value = signedIn(result.server)
        }
    }

    /** The Hermes profile requests are made for, or null for whichever the dashboard runs as. */
    val profile: String? get() = saved.profile.ifEmpty { null }

    /** Identifies whose data is on screen: dashboard, user and profile. Empty when signed out. */
    val dataScope: String
        get() = if (saved.tokens == null) "" else "${saved.address}\n${saved.username}\n${saved.profile}"

    /**
     * Identifies whose data is on screen without the profile: dashboard and user. For what belongs
     * to the Hermes gateway as a whole, such as group chats. Empty when signed out.
     */
    val accountScope: String
        get() = if (saved.tokens == null) "" else "${saved.address}\n${saved.username}"

    /** [dataScope] for a chat that belongs to [profile] rather than to the profile in use: a bot's own chat. */
    fun dataScope(profile: String): String =
        if (saved.tokens == null) "" else "${saved.address}\n${saved.username}\n$profile"

    /** Saves only the user's opt-in. A changed login or profile cannot use a stale confirmation. */
    internal suspend fun setEnvironmentEditor(owner: SessionState.SignedIn, enabled: Boolean) = mutex.withLock {
        val address = server ?: return@withLock
        if (address != owner.server || saved.username != owner.username || saved.profile != owner.profile ||
            (enabled && !address.isHttps)) return@withLock
        withContext(NonCancellable) {
            persist(saved.copy(environmentEditor = enabled), address)
            _state.value = signedIn(address)
        }
    }

    internal fun allowsEnvironmentEditor(owner: SessionState.SignedIn): Boolean {
        val current = held
        return current.server == owner.server && owner.server.isHttps && current.saved.tokens != null &&
            current.saved.username == owner.username && current.saved.profile == owner.profile && current.saved.environmentEditor
    }

    /** Chooses the Hermes profile every later request is made for. */
    suspend fun setProfile(name: String) = mutex.withLock {
        val address = server ?: return@withLock
        persist(saved.copy(profile = name), address)
        _state.value = signedIn(address)
    }

    /**
     * Forgets the tokens, then asks the server to revoke them (best effort: it may be unreachable).
     *
     * @return false when the server could not be told: the login then stays valid there until it runs out
     */
    suspend fun signOut(): Boolean {
        val (address, tokens) = mutex.withLock {
            val pair = server to saved.tokens
            persist(saved.copy(tokens = null, environmentEditor = false), null)
            _state.value = signedOut(expired = false)
            pair
        }
        if (address == null || tokens == null) return true
        return try {
            withTimeout(REVOKE_TIMEOUT_MILLIS) { api.logout(address, tokens) }
            true
        } catch (_: HermesException) {
            false
        } catch (_: TimeoutCancellationException) {
            false
        } catch (_: IllegalArgumentException) {
            // A token the HTTP client refuses to put in a header; nothing to revoke with.
            false
        }
    }

    /** Stop using a superseded client without revoking the login its replacement may share. */
    internal suspend fun retire() = mutex.withLock {
        pictures.close()
        held = Held(saved.copy(tokens = null, environmentEditor = false), null)
        _state.value = signedOut(expired = false)
    }

    /**
     * Runs an authenticated request, handing [call] the dashboard address and a valid access token.
     * [call] must throw [HermesException.SessionExpired] on a 401.
     *
     * The token is renewed first when it is about to expire, and once more if the server rejects
     * it, after which [call] runs again. Replaying is safe for any request: a 401 comes from the
     * dashboard's auth gate, before the route does any work.
     *
     * @throws HermesException.SessionExpired after the session ended; [state] is then [SessionState.SignedOut].
     * @throws HermesException.RefusedByProxy when the renewed token is answered with a 401 that has no body: the session is kept.
     */
    suspend fun <T> authorized(call: suspend (ServerAddress, String) -> T): T {
        val now = held
        val address = now.server ?: throw HermesException.SessionExpired()
        val tokens = now.saved.tokens ?: throw HermesException.SessionExpired()
        val expiring = tokens.expiresAt > 0 && nowSeconds() >= tokens.expiresAt - RENEW_BEFORE_SECONDS
        val token = if (expiring && tokens.refreshToken.isNotEmpty()) renew(tokens.accessToken) else tokens.accessToken
        return try {
            call(address, token)
        } catch (_: HermesException.SessionExpired) {
            val renewed = renew(token)
            try {
                call(address, renewed)
            } catch (again: HermesException.SessionExpired) {
                // Hermes has just handed out or confirmed this token, and nothing in the answer says
                // that Hermes sent it: something in front of the dashboard refuses, and the session stays.
                if (again.unsaid) throw HermesException.RefusedByProxy(UNAUTHORIZED)
                expire(renewed)
                throw again
            }
        }
    }

    /** A ticket for one WebSocket connection. Mint a new one for every connect and reconnect. */
    suspend fun wsTicket(): String = authorized { address, token -> api.wsTicket(address, token) }

    /** Mints a ticket and hands it to [connect] together with the dashboard address. */
    suspend fun <T> withTicket(connect: suspend (ServerAddress, String) -> T): T =
        authorized { address, token -> connect(address, api.wsTicket(address, token)) }

    internal suspend fun <T> withHostTerminalTicket(connect: suspend (ServerAddress, String) -> T): T =
        authorized { address, token -> connect(address, api.hostTerminalTicket(address, token)) }

    /**
     * Trades the refresh token for new tokens, unless another caller already replaced [staleAccessToken].
     * A network failure or provider outage leaves the saved tokens untouched.
     */
    private suspend fun renew(staleAccessToken: String): String = mutex.withLock {
        val address = server ?: throw HermesException.SessionExpired()
        val current = saved.tokens ?: throw HermesException.SessionExpired()
        if (current.accessToken != staleAccessToken) return@withLock current.accessToken
        if (current.refreshToken.isEmpty()) {
            expireLocked()
            throw HermesException.SessionExpired()
        }
        val renewed = try {
            api.refresh(address, current.refreshToken, current.provider)
        } catch (e: HermesException.SessionExpired) {
            expireLocked()
            throw e
        }
        persist(saved.copy(tokens = renewed.copy(provider = renewed.provider.ifEmpty { current.provider })), address)
        renewed.accessToken
    }

    private suspend fun expire(rejectedAccessToken: String) = mutex.withLock {
        if (saved.tokens?.accessToken == rejectedAccessToken) expireLocked()
    }

    private suspend fun expireLocked() {
        persist(saved.copy(tokens = null, environmentEditor = false), null)
        _state.value = signedOut(expired = true)
    }

    private suspend fun persist(next: Saved, address: ServerAddress?) {
        var previousPictures: PictureCache? = null
        if (next.tokens == null || saved.address != next.address || saved.username != next.username) {
            disconnects = me.zerot2.talaria.gateway.DisconnectHistory()
            replyPrefixes.clear()
            replyPrefixes = ReplyPrefixes()
            gatewayNotices.clear()
            gatewayNotices = GatewayNotices()
            previousPictures = pictures
            pictures = PictureCache()
        }
        held = Held(next, address)
        try {
            withContext(io) { store.write(next) }
        } catch (_: IOException) {
            // Storage failed: the session still works until the app is closed.
        } catch (_: GeneralSecurityException) {
        } finally {
            // A picture request can itself discover an expired login. Save that change before
            // cancelling the old sign-in's reads, including the one that brought us here.
            previousPictures?.close()
        }
    }

    private fun signedIn(address: ServerAddress) =
        SessionState.SignedIn(address, saved.username, saved.displayName.ifEmpty { saved.username }, saved.profile, saved.environmentEditor)

    private fun signedOut(expired: Boolean) = SessionState.SignedOut(saved.address, saved.username, expired)

    private companion object {
        const val RENEW_BEFORE_SECONDS = 60L
        const val REVOKE_TIMEOUT_MILLIS = 5_000L
        const val UNAUTHORIZED = 401
    }
}
