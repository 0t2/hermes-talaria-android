package me.zerot2.talaria.integration

/** The most pictures, and the most other files, one share brings into a message. */
const val MAX_SHARED_PICTURES = 4
const val MAX_SHARED_FILES = 4

/** Shared text longer than this becomes a file, so that the message field stays usable. */
const val MAX_SHARED_TEXT = 20_000

/** The words of a share as the message field gets them, or as a file when there are too many. */
sealed interface SharedText {
    data object None : SharedText
    data class Draft(val text: String) : SharedText

    /** Too long to type into: sent as a text file named [name]. */
    data class AsFile(val name: String, val text: String) : SharedText
}

/**
 * What a share's text and subject become. A link usually comes with its page's title as the
 * subject: the title goes above the link, unless the text says it already.
 */
fun sharedText(text: String?, subject: String?): SharedText {
    val body = text.orEmpty().trim()
    val title = subject.orEmpty().trim()
    val words = when {
        body.isEmpty() -> title
        title.isEmpty() || title in body -> body
        else -> "$title\n$body"
    }
    return when {
        words.isEmpty() -> SharedText.None
        words.length > MAX_SHARED_TEXT -> SharedText.AsFile("shared.txt", words)
        else -> SharedText.Draft(words)
    }
}

/**
 * An external share may name files from another provider. Exclude our own providers, which
 * this process could read even when the sender has no grant for the file.
 */
fun isSharedAddressAccepted(scheme: String?, authority: String?, ownAuthorities: Set<String>): Boolean {
    val provider = authority?.substringAfterLast('@')
    return scheme == "content" && !provider.isNullOrBlank() && provider !in ownAuthorities
}

/** A file name as another app gave it, made fit to be sent on: no folders, no control characters, not too long. */
fun sharedFileName(name: String): String =
    name.substringAfterLast('/').substringAfterLast('\\').filterNot { it.isISOControl() }.trim().trimStart('.').takeLast(120).ifEmpty { "file" }
