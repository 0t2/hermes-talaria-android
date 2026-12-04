package me.zerot2.talaria.chat

internal data class ReportPart(val text: String, val path: String? = null, val image: Boolean = false)

private val listMarker = Regex("""^(?:[-+*]|\d{1,9}[.)])\s+""")

/** Only a complete reference outside a literal block represents a delivered file. */
internal fun reportParts(report: String): List<ReportPart> = buildList {
    var fence = ""
    var math = ""
    val prose = mutableListOf<String>()
    fun flush() {
        if (prose.isNotEmpty()) add(ReportPart(prose.joinToString("\n")))
        prose.clear()
    }
    for (line in report.split('\n')) {
        val trimmed = line.trim()
        val marker = trimmed.takeWhile { it == trimmed.first() && it in "`~" }
        val literal = when {
            fence.isNotEmpty() -> { if (marker == trimmed && marker.startsWith(fence)) fence = ""; true }
            math.isNotEmpty() -> { if (trimmed == math) math = ""; true }
            marker.length >= 3 -> { fence = marker; true }
            trimmed == "$$" || trimmed == "\\[" -> { math = if (trimmed == "$$") "$$" else "\\]"; true }
            else -> false
        }
        val ref = trimmed.replaceFirst(listMarker, "")
        val prefix = if (literal) null else listOf("@image:", "@file:", "MEDIA:").firstOrNull(ref::startsWith)
        val raw = prefix?.let { ref.removePrefix(it).trim() }.orEmpty()
        val quote = raw.firstOrNull()?.takeIf { it in "\"'`" }
        val path = when {
            quote != null && raw.length >= 2 && raw.last() == quote -> raw.drop(1).dropLast(1).takeUnless { quote in it }
            quote != null || raw.any(Char::isWhitespace) -> null
            else -> raw
        }?.takeIf { it.isNotEmpty() && it.none(Char::isISOControl) && "`" !in it &&
            "@image:" !in it && "@file:" !in it && "://" !in it }
        if (path == null) prose += line else {
            flush()
            add(ReportPart(line, path, prefix == "@image:" || isImagePath(path)))
        }
    }
    flush()
}

internal fun reportPreview(report: String) = reportParts(report).joinToString("\n") { it.path?.substringAfterLast('/') ?: it.text }
