package me.zerot2.talaria.auth

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/** PKCE (RFC 7636) values for the dashboard's native sign-in flow. */
object Pkce {
    private val random = SecureRandom()
    private val encoder = Base64.getUrlEncoder().withoutPadding()

    /** A new 43-character code verifier. */
    fun newVerifier(): String = randomToken(32)

    /** A new `state` value, echoed back by the server with the authorization code. */
    fun newState(): String = randomToken(16)

    /** The S256 challenge for [verifier]. */
    fun challenge(verifier: String): String =
        encoder.encodeToString(
            MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII)),
        )

    private fun randomToken(bytes: Int): String =
        encoder.encodeToString(ByteArray(bytes).also(random::nextBytes))
}
