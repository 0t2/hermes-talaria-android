package me.zerot2.talaria.net

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** Why a typed dashboard address was refused. */
enum class AddressProblem { EMPTY, INVALID, NEEDS_HTTPS }

class AddressException(val problem: AddressProblem) : Exception("Dashboard address refused: $problem")

/**
 * The address of a Hermes dashboard: scheme, host, port and an optional path prefix
 * (a dashboard behind a reverse proxy may live under e.g. `/hermes`).
 *
 * Plain `http://` is accepted only for hosts that are local by nature: this device,
 * a private LAN, or a Tailscale network. Anything else must use `https://`.
 */
class ServerAddress private constructor(private val base: HttpUrl) {

    /** Canonical text form without a trailing slash, e.g. `http://10.0.2.2:9119`. */
    val value: String = base.toString().trimEnd('/')

    val isHttps: Boolean get() = base.isHttps

    /** The host name or address alone, without scheme and port. */
    val host: String get() = base.host

    val port: Int get() = base.port

    /** Credentials belong to the combination of scheme, host and effective port. */
    internal fun sameOrigin(url: HttpUrl): Boolean =
        base.scheme == url.scheme && host == url.host && port == url.port

    internal fun sameOrigin(other: ServerAddress): Boolean = sameOrigin(other.base)

    /** See [isOnLocalNetwork]. */
    val onLocalNetwork: Boolean get() = isOnLocalNetwork(base.host)

    /** Builder for a route on this dashboard. [route] starts with `/`, e.g. `/api/health`, and may carry a query. */
    fun url(route: String): HttpUrl.Builder = (value + route).toHttpUrl().newBuilder()

    override fun equals(other: Any?): Boolean = other is ServerAddress && other.value == value
    override fun hashCode(): Int = value.hashCode()
    override fun toString(): String = value

    companion object {
        internal fun parseOrNull(input: String): ServerAddress? = try {
            parse(input)
        } catch (_: AddressException) {
            null
        }

        /**
         * Parses what the user typed. A missing scheme becomes `http://` for local hosts
         * and `https://` for everything else; full-width characters are read as ASCII.
         *
         * @throws AddressException when the text is not a usable dashboard address.
         */
        fun parse(input: String): ServerAddress {
            val text = toHalfWidth(input).trim()
            if (text.isEmpty()) throw AddressException(AddressProblem.EMPTY)

            val hasScheme = "://" in text
            val candidate = if (hasScheme) text else "http://$text"
            val scheme = candidate.substringBefore("://").lowercase()
            if (scheme != "http" && scheme != "https") throw AddressException(AddressProblem.INVALID)

            var url = candidate.toHttpUrlOrNull() ?: throw AddressException(AddressProblem.INVALID)
            if (url.username.isNotEmpty() || url.password.isNotEmpty() ||
                url.query != null || url.fragment != null
            ) {
                throw AddressException(AddressProblem.INVALID)
            }

            val local = isLocalHost(url.host)
            if (!hasScheme && !local) url = url.newBuilder().scheme("https").build()
            if (!url.isHttps && !local) throw AddressException(AddressProblem.NEEDS_HTTPS)

            val path = url.encodedPath.trimEnd('/')
            return ServerAddress(url.newBuilder().encodedPath(path.ifEmpty { "/" }).build())
        }

        /**
         * Chinese and Japanese keyboards type full-width punctuation and letters ("http：//…", "。").
         * An address has no use for them, so they are read as their ASCII counterparts.
         */
        private fun toHalfWidth(text: String): String = buildString(text.length) {
            for (c in text) {
                append(
                    when (c) {
                        in '\uFF01'..'\uFF5E' -> c - 0xFEE0
                        '\u3002' -> '.'
                        '\u3000' -> ' '
                        else -> c
                    },
                )
            }
        }

        /** True for hosts that may be reached over plain HTTP. [host] is lower case, IPv6 without brackets. */
        internal fun isLocalHost(host: String): Boolean {
            if (host == "localhost" || host.endsWith(".localhost")) return true
            if (':' in host) return isLocalIpv6(host)
            ipv4Octets(host)?.let { (a, b) ->
                return a == 127 || a == 10 ||
                    (a == 172 && b in 16..31) ||
                    (a == 192 && b == 168) ||
                    (a == 169 && b == 254) ||
                    (a == 100 && b in 64..127) // CGNAT, used by Tailscale
            }
            if (host.endsWith(".ts.net") || host.endsWith(".local")) return true
            // A single-label name such as a Tailscale MagicDNS short name ("mymac").
            return SINGLE_LABEL.matches(host)
        }

        /**
         * True for a host that is plainly on the network the phone is attached to (Wi-Fi or
         * Ethernet): the kind of address Android 17 lets an app reach only with the "nearby
         * devices on the local network" permission.
         *
         * This device itself is not, and neither is a tailnet: that traffic goes through a VPN,
         * which the permission does not cover. A bare name ("nas") may be either; it is not
         * counted, and a refusal shows as an unreachable server.
         */
        internal fun isOnLocalNetwork(host: String): Boolean {
            if (host.endsWith(".local")) return true
            if (':' in host) {
                val groups = host.split(':')
                val first = groups.first().toIntOrNull(16) ?: return false
                val tailscale = host.startsWith("fd7a:115c:a1e0:")
                return (first and 0xfe00 == 0xfc00 && !tailscale) || first and 0xffc0 == 0xfe80
            }
            val (a, b) = ipv4Octets(host) ?: return false
            return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 169 && b == 254)
        }

        private val SINGLE_LABEL = Regex("[a-z][a-z0-9-]*")

        private fun isLocalIpv6(host: String): Boolean {
            if (host == "::1") return true
            val first = host.substringBefore(':').toIntOrNull(16) ?: return false
            return first and 0xfe00 == 0xfc00 || // unique local, includes Tailscale's fd7a:115c:a1e0::/48
                first and 0xffc0 == 0xfe80 // link-local
        }

        /**
         * Strict dotted-quad parse. A leading zero is refused: some resolvers read `010.0.0.1`
         * as octal (8.0.0.1, a public host) while it looks like private 10.0.0.1.
         */
        private fun ipv4Octets(host: String): List<Int>? {
            val parts = host.split('.')
            if (parts.size != 4) return null
            return parts.map { part ->
                if (part.isEmpty() || part.length > 3 || !part.all { it in '0'..'9' }) return null
                if (part.length > 1 && part[0] == '0') return null
                part.toInt().also { if (it > 255) return null }
            }
        }
    }
}
