package me.zerot2.talaria.chat

/*
 * A chat's preview arrives as the start of a message on one line: Hermes has already joined its lines,
 * so "## Decisions\n1. **Launch**" comes as "## Decisions 1. **Launch**". The marks are told apart by
 * what stands around them, not by where a line starts. A mark the server cut off at the end ("**R…")
 * goes as well.
 */

private val IMAGE = Regex("""!\[([^\]]*)]\([^)]*\)?""")
private val LINK = Regex("""\[([^\]]+)]\([^)]*\)?""")
private val TASK_BOX = Regex("""\[[ xX]]\s""")
// A table's ruled row: "|---|:---:|".
private val TABLE_RULE = Regex("""\|?(?:\s*:?-{3,}:?\s*\|)+(?:\s*:?-{3,}:?\s*)?""")
private val HEADING = Regex("""(^|\s)#{1,6}(?=\s|$)""")
private val QUOTE = Regex("""^>+(?=\s)""")
private val RULE = Regex("""(^|\s)(?:-{3,}|\*{3,}|_{3,})(?=\s|$)""")
private val BULLET = Regex("""(^|\s)[*+](?=\s)""")
// Asterisks between letters or digits are words, as in 2*3, not emphasis.
private val EMPHASIS = Regex("""(?<![\p{L}\p{N}])\*+|\*+(?![\p{L}\p{N}])|~~|`+|(?<![\p{L}\p{N}])__+|__+(?![\p{L}\p{N}])""")
private val CELLS = Regex("""\s*\|[\s|]*""")
private val SPACES = Regex("""\s+""")

/** [text] with the Markdown marks a reply starts with taken out: headings, emphasis, code, links, lists, quotes and tables. */
fun plainPreview(text: String): String {
    var plain = text
        .replace(IMAGE, "$1")
        .replace(LINK, "$1")
        .replace(TASK_BOX, "")
        .replace(TABLE_RULE, " ")
        .replace(HEADING, "$1")
        .replace(QUOTE, "")
        .replace(RULE, "$1")
        .replace(BULLET, "$1")
        .replace(EMPHASIS, "")
    // A table's cells read as a list: "a | b" becomes "a · b", and the edges of the table go.
    plain = plain.replace(CELLS, " · ").replace(SPACES, " ").trim()
    return plain.removePrefix("·").removeSuffix("·").trim()
}
