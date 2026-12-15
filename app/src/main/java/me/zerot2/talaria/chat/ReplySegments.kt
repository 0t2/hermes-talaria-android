package me.zerot2.talaria.chat

/** One part of a reply, in the order the parts were written. */
sealed interface ReplySegment {
    /** Ordinary Markdown, code fences included. */
    data class Markdown(val text: String) : ReplySegment

    /** `::preview{file="…"}` naming an HTML file the agent wrote on its host. */
    data class Preview(val file: String) : ReplySegment

    /** The same directive naming a file that is not a web page: shown as any attached file. */
    data class Attachment(val path: String) : ReplySegment

    /** A web page written straight into the reply. Nothing told the model it would run: shown folded. */
    data class Page(val html: String) : ReplySegment

    /** `<details>`: a part to fold away, under its `<summary>`. [body] is Markdown. */
    data class Fold(val summary: String, val body: String) : ReplySegment

    /** A formula on lines of its own: `$$ … $$` or `\[ … \]`. [source] is LaTeX without the marks. */
    data class Math(val source: String) : ReplySegment
}

/**
 * Cuts a reply into the parts that are not Markdown and the Markdown between them. Everything
 * inside a code fence, a quote or a table row stays Markdown, as does anything left unfinished:
 * a `$$` with no partner, a `<details>` that never closes.
 *
 * @param streaming the reply is still being written. A formula that is the last thing in it
 *   stays text until more follows or the reply ends: drawing half of one only produces errors.
 */
fun replySegments(text: String, streaming: Boolean = false): List<ReplySegment> {
    val lines = ArrayDeque(text.split('\n'))
    val segments = ArrayList<ReplySegment>()
    val prose = StringBuilder()
    var fence: String? = null

    fun flush() {
        val markdown = prose.toString().trim('\n').trimEnd()
        if (markdown.isNotBlank()) segments += ReplySegment.Markdown(markdown)
        prose.clear()
    }
    fun emit(segment: ReplySegment) {
        flush()
        // Pages that follow one another, such as a block of markup and the script for it, are one page.
        val last = segments.lastOrNull()
        if (segment is ReplySegment.Page && last is ReplySegment.Page) {
            segments[segments.lastIndex] = ReplySegment.Page(last.html + "\n" + segment.html)
        } else {
            segments += segment
        }
    }
    /** Takes lines up to and including the first for which [ends] holds; null, taking nothing, when none does. */
    fun takeThrough(ends: (String) -> Boolean): List<String>? {
        val at = lines.indexOfFirst(ends)
        if (at < 0) return null
        return List(at + 1) { lines.removeFirst() }
    }

    while (lines.isNotEmpty()) {
        val line = lines.removeFirst()
        val trimmed = line.trim()
        val open = fence
        if (open != null) {
            prose.append(line).append('\n')
            if (trimmed.startsWith(open) && trimmed.all { it == open[0] }) fence = null
            continue
        }
        FENCE.find(line)?.let {
            fence = it.groupValues[1]
            prose.append(line).append('\n')
            continue
        }
        if (trimmed.startsWith(">") || trimmed.startsWith("|")) {
            prose.append(line).append('\n')
            continue
        }

        // A formula: the marks on lines of their own, or all of it on one line.
        val closing = when (trimmed) {
            "$$" -> "$$"
            "\\[" -> "\\]"
            else -> null
        }
        if (closing != null) {
            val formula = takeThrough { it.trim() == closing }
            if (formula != null) {
                emit(ReplySegment.Math(formula.dropLast(1).joinToString("\n").trim()))
                continue
            }
        } else {
            val inner = when {
                trimmed.length > 4 && trimmed.startsWith("$$") && trimmed.endsWith("$$") -> trimmed.substring(2, trimmed.length - 2)
                trimmed.length > 4 && trimmed.startsWith("\\[") && trimmed.endsWith("\\]") -> trimmed.substring(2, trimmed.length - 2)
                else -> null
            }
            if (inner != null && inner.isNotBlank() && "$$" !in inner) {
                emit(ReplySegment.Math(inner.trim()))
                continue
            }
        }

        if (DETAILS_OPEN.containsMatchIn(trimmed) && trimmed.startsWith("<")) {
            var depth = 0
            lines.addFirst(line)
            val block = takeThrough { candidate ->
                depth += DETAILS_OPEN.findAll(candidate).count() - DETAILS_CLOSE.findAll(candidate).count()
                depth <= 0
            }
            if (block != null) {
                val whole = block.joinToString("\n")
                val end = whole.lastIndexOf("</details>", ignoreCase = true)
                val inside = whole.substring(whole.indexOf('>') + 1, end)
                val summary = SUMMARY.find(inside)
                emit(
                    ReplySegment.Fold(
                        summary = summary?.groupValues?.get(1)?.replace(TAG, "")?.trim().orEmpty(),
                        body = (if (summary == null) inside else inside.removeRange(summary.range)).trim('\n').trimEnd(),
                    ),
                )
                // What follows the closing tag on its line is ordinary text again.
                whole.substring(end + "</details>".length).takeIf { it.isNotBlank() }?.let { lines.addFirst(it.trimStart()) }
                continue
            }
            lines.removeFirst()
        }

        val directive = PREVIEW.findAll(line).firstOrNull { match -> line.substring(0, match.range.first).count { it == '`' } % 2 == 0 }
        val file = directive?.let { FILE.find(it.groupValues[1]) }?.let { it.groupValues[1].ifEmpty { it.groupValues[2] } }?.trim()
        if (directive != null && !file.isNullOrEmpty()) {
            prose.append(line, 0, directive.range.first).append('\n')
            emit(if (isWebPage(file)) ReplySegment.Preview(file) else ReplySegment.Attachment(file))
            line.substring(directive.range.last + 1).takeIf { it.isNotBlank() }?.let { lines.addFirst(it.trimStart()) }
            continue
        }

        val tag = PAGE_START.find(trimmed)?.groupValues?.get(1)?.lowercase()
            // A script on its own is only a page when it follows one.
            ?: SCRIPT_START.find(trimmed)?.takeIf { prose.isBlank() && segments.lastOrNull() is ReplySegment.Page }?.let { "script" }
        if (tag != null) {
            lines.addFirst(line)
            val block = if (tag == "!doctype" || tag == "html") {
                takeThrough { it.contains("</html>", ignoreCase = true) }
            } else {
                val opens = Regex("<$tag(?=[\\s>/])", RegexOption.IGNORE_CASE)
                val closes = Regex("</$tag\\s*>", RegexOption.IGNORE_CASE)
                var depth = 0
                takeThrough { candidate ->
                    depth += opens.findAll(candidate).count() - closes.findAll(candidate).count()
                    depth <= 0
                }
            }
            if (block != null) {
                emit(ReplySegment.Page(block.joinToString("\n")))
                continue
            }
            lines.removeFirst()
        }

        prose.append(line).append('\n')
    }
    flush()

    val last = segments.lastOrNull()
    if (streaming && last is ReplySegment.Math) {
        segments[segments.lastIndex] = ReplySegment.Markdown("$$\n${last.source}\n$$")
    }
    return segments
}

internal const val MAX_PAGE_BYTES = 4 * 1024 * 1024
internal val HTML_TYPES = setOf("html", "htm", "xhtml")

/** Whether a file a reply points at is a page to draw rather than a file to offer. */
fun isWebPage(path: String): Boolean = path.substringAfterLast('.', "").lowercase() in HTML_TYPES

/**
 * Rewrites the few HTML tags models put into a line of prose as the Markdown that means the
 * same, since the Markdown renderer shows no HTML: `<mark>`, `<kbd>`, bold, italics, strike
 * through, `<br>`, and `<sub>` / `<sup>` where the characters exist. Code is left alone, and so
 * is every other tag.
 */
fun inlineTagsAsMarkdown(markdown: String): String {
    if ('<' !in markdown) return markdown
    var fence: String? = null
    return markdown.split('\n').joinToString("\n") { line ->
        val trimmed = line.trim()
        val open = fence
        when {
            open != null -> {
                if (trimmed.startsWith(open) && trimmed.all { it == open[0] }) fence = null
                line
            }
            FENCE.containsMatchIn(line) -> {
                fence = FENCE.find(line)!!.groupValues[1]
                line
            }
            '<' !in line -> line
            // Outside code spans only: the pieces between backticks at even positions.
            else -> line.split('`').mapIndexed { index, piece -> if (index % 2 == 0) rewriteTags(piece, table = trimmed.startsWith("|")) else piece }.joinToString("`")
        }
    }
}

private fun rewriteTags(text: String, table: Boolean): String {
    var result = text
    for ((tag, mark) in WRAPPED) {
        result = tag.replace(result) { "$mark${it.groupValues[2].trim()}$mark" }
    }
    result = KBD.replace(result) { "`${it.groupValues[1]}`" }
    result = UNDERLINE.replace(result) { it.groupValues[1] }
    result = SUB.replace(result) { match -> raised(match.groupValues[1], SUBSCRIPT) ?: match.value }
    result = SUP.replace(result) { match -> raised(match.groupValues[1], SUPERSCRIPT) ?: "^${match.groupValues[1]}" }
    // A line break ends a table row, so inside one it can only be a space.
    return BREAK.replace(result, if (table) " " else "  \n")
}

private fun raised(text: String, letters: Map<Char, Char>): String? =
    if (text.isNotEmpty() && text.all { it in letters }) text.map { letters.getValue(it) }.joinToString("") else null

private val FENCE = Regex("^ {0,3}(`{3,}|~{3,})")
private val DETAILS_OPEN = Regex("<details(?=[\\s>])", RegexOption.IGNORE_CASE)
private val DETAILS_CLOSE = Regex("</details\\s*>", RegexOption.IGNORE_CASE)
private val SUMMARY = Regex("<summary[^>]*>(.*?)</summary>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
private val TAG = Regex("<[^>]+>")

// Where a word can start, so that `std::preview` is not one; the body holds no braces.
private val PREVIEW = Regex("(?<![\\w:])::preview\\{([^{}]{0,2048})\\}")
private val FILE = Regex("(?:^|\\s)file\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)')")
private val PAGE_START = Regex("^<(!doctype|html|div|table|svg|style|section|article|main|canvas)(?=[\\s>])", RegexOption.IGNORE_CASE)
private val SCRIPT_START = Regex("^<script(?=[\\s>])", RegexOption.IGNORE_CASE)

// Compiled once: this runs over a reply at every piece of it that streams in.
private val WRAPPED = listOf("mark" to "==", "b|strong" to "**", "i|em" to "*", "s|del|strike" to "~~")
    .map { (tags, mark) -> Regex("<($tags)>(.+?)</\\1>", RegexOption.IGNORE_CASE) to mark }
private val KBD = Regex("<kbd>([^`<]+?)</kbd>", RegexOption.IGNORE_CASE)
private val UNDERLINE = Regex("<u>(.+?)</u>", RegexOption.IGNORE_CASE)
private val SUB = Regex("<sub>(.+?)</sub>", RegexOption.IGNORE_CASE)
private val SUP = Regex("<sup>(.+?)</sup>", RegexOption.IGNORE_CASE)
private val BREAK = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)
private val SUBSCRIPT = "0123456789+-=()aeoxhklmnpst".zip("₀₁₂₃₄₅₆₇₈₉₊₋₌₍₎ₐₑₒₓₕₖₗₘₙₚₛₜ").toMap()
private val SUPERSCRIPT = "0123456789+-=()ni".zip("⁰¹²³⁴⁵⁶⁷⁸⁹⁺⁻⁼⁽⁾ⁿⁱ").toMap()
