package me.zerot2.talaria.chat

import java.net.URLDecoder
import java.net.URLEncoder

/** The scheme of the links the app makes out of file paths in a reply. Never sent anywhere: a tap on one opens the file. */
const val PATH_SCHEME = "talaria-path:"
internal const val COMMAND_SCHEME = "talaria-command:"

/**
 * Whether a piece of a reply names a file or folder on the Hermes host.
 *
 * In code (between backticks) a path is taken at its word: it has a file type the app knows,
 * or starts at a root (`/`, `~/`, `./`, `../`), or has three parts, or ends in a slash. In
 * running text it must have both a folder and a known file type. Never a path: `owner/repo`,
 * `and/or`, and anything that starts like a web address (`example.com/page`).
 */
fun looksLikePath(text: String, inCode: Boolean): Boolean {
    val path = text.trim()
    if (path.length < 3 || path.length > 400 || path.any { it.isWhitespace() && it != ' ' } || "://" in path.removePrefix("file://")) return false
    if (path.startsWith("file:///")) return true
    val parts = path.trimEnd('/').split('/')
    if (parts.any { it == "" } && !path.startsWith("/") || parts.drop(1).any { it.isEmpty() }) return false
    val rooted = path.startsWith("/") || path.startsWith("~/") || path.startsWith("./") || path.startsWith("../")
    val type = parts.last().substringAfterLast('.', "").lowercase()
    val knownType = type in FILE_TYPES && parts.last().length > type.length + 1
    // A first part that is a host name: the rest is a page there, not a file here.
    val first = parts.first()
    if (!rooted && HOST.matches(first) && first.substringAfterLast('.').lowercase() !in FILE_TYPES) return false
    if (!SAFE.matches(path)) return false
    return if (inCode) {
        knownType || (rooted && parts.size >= 2) || parts.size >= 3 || (path.endsWith("/") && parts.size >= 2)
    } else {
        knownType && (parts.size >= 2 || rooted)
    }
}

/**
 * Makes the file paths in a reply's Markdown into links a tap can follow: paths between
 * backticks, and paths in running text. Code blocks, links that are links already and web
 * addresses are left as they are.
 */
fun linkPaths(markdown: String, catalog: CommandCatalog? = null): String {
    if ('/' !in markdown) return markdown
    var fence: String? = null
    return markdown.split('\n').joinToString("\n") { line ->
        val trimmed = line.trim()
        val open = fence
        when {
            open != null -> {
                if (trimmed.startsWith(open) && trimmed.all { it == open[0] }) fence = null
                line
            }
            FENCE_START.containsMatchIn(line) -> {
                fence = FENCE_START.find(line)!!.groupValues[1]
                line
            }
            '/' !in line || line.startsWith("    ") -> line
            else -> linkLine(line, catalog)
        }
    }
}

private fun linkLine(line: String, catalog: CommandCatalog?): String {
    val out = StringBuilder()
    var at = 0
    // What must not be touched, or is decided as a whole: code, links, web addresses.
    for (span in PROTECTED.findAll(line)) {
        out.append(linkBare(line.substring(at, span.range.first)))
        val code = span.groups[1]?.value
        out.append(when {
            code == null -> span.value
            replyCommand(code, catalog) != null -> "[`$code`]($COMMAND_SCHEME$code)"
            looksLikePath(code, inCode = true) -> "[`$code`](${pathLink(code)})"
            else -> span.value
        })
        at = span.range.last + 1
    }
    return out.append(linkBare(line.substring(at))).toString()
}

private fun linkBare(text: String): String = BARE.replace(text) { match ->
    // A full stop or comma after a path ends the sentence, not the path.
    val path = match.value.trimEnd('.', ',', ';', ':', ')')
    if (looksLikePath(path, inCode = false)) "[$path](${pathLink(path)})" + match.value.substring(path.length) else match.value
}

/** The link the app writes for [path]. */
fun pathLink(path: String): String = PATH_SCHEME + URLEncoder.encode(path, "UTF-8").replace("+", "%20")

/**
 * The file path a tapped link means, or null for a link to the web. Besides the app's own
 * links: `file:` addresses, and link targets that are plain paths.
 */
fun pathOfLink(target: String): String? = when {
    target.startsWith(PATH_SCHEME) -> try {
        URLDecoder.decode(target.removePrefix(PATH_SCHEME), "UTF-8")
    } catch (_: IllegalArgumentException) {
        null
    }
    target.startsWith("file://") -> target
    SCHEME.containsMatchIn(target) || target.startsWith("#") || target.startsWith("//") -> null
    else -> target.takeIf { looksLikePath(it, inCode = true) }
}

private val FENCE_START = Regex("^ {0,3}(`{3,}|~{3,})")
private val PROTECTED = Regex("""`([^`\n]+)`|!?\[[^\]\n]*]\([^)\n]*\)|<[^>\s]+>|\b[a-z][a-z0-9+.-]*://\S+""")
private val BARE = Regex("""(?<![\w/@.~-])(?:~/|\.{1,2}/|/)?(?:[\w.@+-]+/)+[\w.@+-]*[\w](?:[.,;:)]+)?(?![\w/])""")
private val HOST = Regex("""[A-Za-z0-9-]+(\.[A-Za-z0-9-]+)*\.[A-Za-z]{2,}""")
private val SAFE = Regex("""[\w.@+~ /()\[\]-]+|file:///.*""")
private val SCHEME = Regex("^[A-Za-z][A-Za-z0-9+.-]*:")

internal val MARKDOWN_TYPES = setOf("md", "markdown", "mdx", "mdown", "mkd", "mkdn")
private val TEXT_TYPES = MARKDOWN_TYPES + setOf(
    "txt", "log", "csv", "tsv", "json", "jsonl", "yaml", "yml", "toml", "xml", "ini", "cfg", "conf", "env", "lock",
    "py", "ipynb", "js", "mjs", "cjs", "ts", "tsx", "jsx", "kt", "kts", "java", "swift", "go", "rs", "rb", "php", "c", "h", "cc", "cpp", "hpp", "cs",
    "sh", "bash", "zsh", "fish", "ps1", "sql", "r", "lua", "pl", "dart", "scala", "html", "htm", "xhtml", "css", "scss", "vue", "svelte", "gradle",
    "graphql", "patch", "diff", "tex",
)
private val TEXT_NAMES = setOf("readme", "makefile", "dockerfile", "license", "changelog", ".gitignore")

internal fun isTextPath(path: String): Boolean {
    val name = path.substringAfterLast('/').lowercase()
    return name.substringAfterLast('.', "") in TEXT_TYPES || name in TEXT_NAMES
}

/** File types common enough that a name ending in one is a file. */
private val FILE_TYPES = TEXT_TYPES + setOf(
    "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "odt", "rtf", "epub",
    "png", "jpg", "jpeg", "gif", "webp", "bmp", "svg", "ico", "heic", "mp3", "wav", "flac", "ogg", "opus", "m4a", "mp4", "mov", "mkv", "webm", "avi",
    "zip", "tar", "gz", "tgz", "bz2", "xz", "7z", "db", "sqlite", "bin", "apk", "jar", "wasm",
)
