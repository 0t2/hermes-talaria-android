package me.zerot2.talaria.auth

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Bearer tokens from `/auth/native/token` and `/auth/native/refresh`. */
@Serializable
data class TokenSet(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String = "",
    /** Unix seconds at which the access token stops working. */
    @SerialName("expires_at") val expiresAt: Long = 0,
    val provider: String = "",
    @SerialName("user_id") val userId: String = "",
) {
    // Tokens must never reach a log through string formatting.
    override fun toString(): String = "TokenSet(provider=$provider, userId=$userId, expiresAt=$expiresAt)"
}

/** `GET /api/health`. */
@Serializable
data class Health(
    val ok: Boolean = false,
    val version: String = "",
    @SerialName("auth_required") val authRequired: Boolean = false,
)

/** One entry of `GET /api/auth/providers`. */
@Serializable
data class AuthProvider(
    val name: String,
    @SerialName("display_name") val displayName: String = "",
    @SerialName("supports_password") val supportsPassword: Boolean = false,
)

/** `GET /api/auth/me`. */
@Serializable
data class Identity(
    @SerialName("user_id") val userId: String = "",
    @SerialName("display_name") val displayName: String = "",
    val email: String = "",
    val provider: String = "",
)

/**
 * A header sent with every request to one dashboard, for a reverse proxy in front of it that
 * wants a credential of its own. The value is a secret of the same rank as a token.
 */
@Serializable
data class ExtraHeader(val name: String, val value: String) {
    // The value must never reach a log through string formatting.
    override fun toString(): String = "ExtraHeader($name)"
}

/** Everything the app keeps about one dashboard between launches. Stored encrypted; see [DashboardStore]. */
@Serializable
data class Saved(
    /** Dashboard address last signed in to; pre-fills the form after sign-out. */
    val address: String = "",
    val username: String = "",
    val displayName: String = "",
    /** Null when signed out. */
    val tokens: TokenSet? = null,
    /** The Hermes profile the user picked on this dashboard; empty = whichever the dashboard runs as. */
    val profile: String = "",
    /** What tells this dashboard from the others on this phone. Never the address: that can change, and one host can have two users. */
    val id: String = "",
    /** What the user calls it; the address's host until they say otherwise. */
    val name: String = "",
    val headers: List<ExtraHeader> = emptyList(),
    /** Whether replies on this dashboard are announced while the app is closed. */
    val notify: Boolean = true,
    val environmentEditor: Boolean = false,
) {
    override fun toString(): String = "Saved(id=$id, name=$name, address=$address, username=$username, profile=$profile, signedIn=${tokens != null}, headers=${headers.map { it.name }})"
}

/** The file the app keeps: every dashboard, and which one it shows. */
@Serializable
data class SavedDashboards(
    val version: Int = 2,
    /** The dashboard on screen; null when there is none, or the user is to be asked. */
    val activeId: String? = null,
    val dashboards: List<Saved> = emptyList(),
)

internal class TaskPlacementFailed(val taskId: String?, cause: Throwable? = null) :
    HermesException("Task created but placement failed", cause)

/** What can go wrong talking to a dashboard. The UI turns each into a message. */
sealed class HermesException(message: String, cause: Throwable? = null) : Exception(message, cause) {
    /** No answer: offline, wrong address, timeout, TLS failure. */
    class Unreachable(cause: Throwable) : HermesException("Dashboard unreachable: ${cause.message}", cause)

    /** Something answered, but not like a Hermes dashboard. */
    class NotHermes : HermesException("The server did not answer like a Hermes dashboard")

    /** The dashboard runs without sign-in (bound to loopback), which the app cannot use. */
    class NoSignIn : HermesException("The dashboard has no sign-in enabled")

    /** The dashboard has no username-and-password provider. */
    class NoPasswordProvider : HermesException("The dashboard offers no password sign-in")

    /** The dashboard signs in with a username and password only: there is nothing to do in a browser. */
    class NoBrowserProvider : HermesException("The dashboard offers no sign-in through a browser")

    class InvalidCredentials : HermesException("Wrong username or password")

    /** Too many sign-in attempts from this address (10 per minute). */
    class RateLimited : HermesException("Too many sign-in attempts")

    /**
     * The tokens are no longer accepted; a new sign-in is needed.
     *
     * @param unsaid the 401 had no body, so nothing in it says that Hermes sent it: reason enough
     *   to renew the session, and none to end one that Hermes has just renewed
     */
    class SessionExpired(val unsaid: Boolean = false) : HermesException("The session expired")

    /** The dashboard's sign-in backend is down. Not a sign-out: keep the tokens and retry later. */
    class ProviderUnavailable(val detail: String?) : HermesException("Sign-in provider unavailable: $detail")

    /** The dashboard wants to be reached at another address ([location] is the redirect target). */
    class MovedHost(val location: String) : HermesException("The dashboard redirected to its public address")

    /** The dashboard wants to be reached at [address], and the app did not go there by itself: see [SignInFlow]. */
    class WantsAddress(val address: String) : HermesException("The dashboard wants to be reached at another address")

    /**
     * Something in front of the dashboard refused the request: a reverse proxy that wants a
     * credential of its own. Not a sign-out: the Hermes session is untouched.
     */
    class RefusedByProxy(val status: Int) : HermesException("HTTP $status from something in front of the dashboard")

    /** Any other unexpected answer. */
    class Server(val status: Int, val detail: String?) : HermesException("HTTP $status: $detail")
}
