package me.zerot2.talaria.auth

import java.nio.ByteBuffer
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * What a "connect" link or QR code says: a dashboard to sign in to.
 *
 *     talaria://connect?url=<dashboard address>&username=<name>&password=<password>
 *
 * A link is untrusted: any app or web page can open one, and any QR code can hold one. Reading
 * it sends nothing anywhere and saves nothing; it only fills in a sheet the user has to confirm.
 * It carries no name for the dashboard, no extra headers and no token: those are not read.
 *
 * @param url the dashboard address as written; still to be checked like a typed one
 * @param password used exactly as given
 */
/** What [ConnectLink.findIn] made of a piece of text. */
sealed interface FoundLink {
    class One(val link: ConnectLink) : FoundLink
    /** More than one address, and no telling which is meant. */
    data object Several : FoundLink
    data object None : FoundLink
}

class ConnectLink(val url: String, val username: String? = null, val password: String? = null) {
    /** This link as it is taken when it came from outside the app: a password is not accepted that way. */
    fun withoutPassword() = ConnectLink(url, username, null)

    // A password must never reach a log through string formatting, nor the address a place it was not meant for.
    override fun toString(): String = "ConnectLink(username=${username != null}, password=${password != null})"

    companion object {
        private const val SCHEME = "talaria"
        private const val MAX_LENGTH = 2048

        /**
         * Reads a connect link. Null for anything else, and for a link that is too long, has a
         * path, a fragment or a parameter given twice: a link that could be read two ways is not read.
         */
        fun parse(text: String): ConnectLink? {
            val link = text.trim()
            if (link.length > MAX_LENGTH) return null
            if (!link.startsWith("$SCHEME://connect", ignoreCase = true)) return null
            val rest = link.substring("$SCHEME://connect".length).removePrefix("/")
            if (!rest.startsWith("?") || '#' in rest) return null
            val fields = HashMap<String, String>()
            for (pair in rest.substring(1).split('&')) {
                if (pair.isEmpty()) continue
                val name = decode(pair.substringBefore('=')) ?: return null
                val value = decode(pair.substringAfter('=', "")) ?: return null
                // Unknown parameters are ignored, but none may be given twice: not "the first wins".
                if (fields.put(name, value) != null) return null
            }
            val url = fields["url"]?.trim()?.takeIf { it.isNotEmpty() } ?: return null
            return ConnectLink(url, fields["username"]?.trim()?.takeIf { it.isNotEmpty() }, fields["password"]?.takeIf { it.isNotEmpty() })
        }

        /**
         * Reads what a scanned code or the clipboard holds: a connect link, or a plain dashboard
         * address. Null for anything else.
         */
        fun read(text: String): ConnectLink? {
            parse(text)?.let { return it }
            val plain = text.trim()
            val looksLikeAddress = plain.length <= MAX_LENGTH && plain.none { it.isWhitespace() } &&
                (plain.startsWith("http://", ignoreCase = true) || plain.startsWith("https://", ignoreCase = true))
            return if (looksLikeAddress) ConnectLink(dashboardOf(plain)) else null
        }

        /**
         * Finds what to connect to in text copied from elsewhere, such as a sentence from a chat
         * that names the dashboard's address. A connect link anywhere in it wins; otherwise one
         * web address. Two or more different addresses are not guessed between.
         */
        fun findIn(text: String): FoundLink {
            read(text)?.let { return FoundLink.One(it) }
            if (text.length > MAX_TEXT_LENGTH) return FoundLink.None
            LINK_IN_TEXT.findAll(text).firstNotNullOfOrNull { parse(trimTrailing(it.value)) }?.let { return FoundLink.One(it) }
            val addresses = ADDRESS_IN_TEXT.findAll(text).map { trimTrailing(it.value) }
                .filter { it.length <= MAX_LENGTH && it.substringAfter("://").isNotEmpty() }
                .map(::dashboardOf)
                .distinctBy { it.trimEnd('/').lowercase() }.toList()
            return when (addresses.size) {
                0 -> FoundLink.None
                1 -> FoundLink.One(ConnectLink(addresses.single()))
                else -> FoundLink.Several
            }
        }

        /**
         * The dashboard an address copied from the browser belongs to: without the query or
         * fragment a page carries, and without the sign-in page itself, which is where a browser
         * that is not signed in ends up ("…/login?next=%2F"). A path prefix the dashboard is served
         * under stays. Anything that is not a plain web address is left as it is, to be refused
         * like a typed one.
         */
        private fun dashboardOf(address: String): String {
            val url = address.toHttpUrlOrNull() ?: return address
            if (url.username.isNotEmpty() || url.password.isNotEmpty()) return address
            var path = url.encodedPath.trimEnd('/')
            for (page in SIGN_IN_PAGES) {
                if (path.endsWith(page, ignoreCase = true)) {
                    path = path.dropLast(page.length)
                    break
                }
            }
            if (url.query == null && url.fragment == null && path == url.encodedPath.trimEnd('/')) return address
            val dashboard = url.newBuilder().query(null).fragment(null).encodedPath(path.ifEmpty { "/" }).build().toString()
            return if (path.isEmpty()) dashboard.removeSuffix("/") else dashboard
        }

        /** The dashboard's own sign-in pages, longest first (docs/api/01-auth-connection.md). */
        private val SIGN_IN_PAGES = listOf("/auth/login", "/login")

        /** Sentence punctuation that may close a sentence right after an address, and is not part of it. */
        private fun trimTrailing(token: String) = token.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '}', '>', '*', '_')

        // An address ends at a space, a quote, markdown's backtick, or the full-width punctuation of CJK text.
        private const val STOP = "\\s<>\"'`\u3000-\u303F\uFF01-\uFF0F\uFF1A-\uFF20\uFF3B-\uFF40\uFF5B-\uFF65"
        private val LINK_IN_TEXT = Regex("$SCHEME://connect[^$STOP]*", RegexOption.IGNORE_CASE)
        private val ADDRESS_IN_TEXT = Regex("https?://[^$STOP]+", RegexOption.IGNORE_CASE)

        /** Longer than any message worth searching for an address. */
        private const val MAX_TEXT_LENGTH = 20_000

        /**
         * Percent-decoding and nothing more: a `+` stays a plus sign, which a password may well
         * contain. Null for an escape that is not one, or bytes that are not UTF-8.
         */
        private fun decode(text: String): String? {
            if ('%' !in text) return text
            val bytes = ByteBuffer.allocate(text.length * 4)
            var at = 0
            while (at < text.length) {
                val char = text[at]
                if (char == '%') {
                    val byte = text.substring(at + 1, minOf(at + 3, text.length)).takeIf { it.length == 2 }?.toIntOrNull(16) ?: return null
                    bytes.put(byte.toByte())
                    at += 3
                } else {
                    bytes.put(char.toString().toByteArray())
                    at++
                }
            }
            bytes.flip()
            return try {
                Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(bytes).toString()
            } catch (_: CharacterCodingException) {
                null
            }
        }
    }
}
