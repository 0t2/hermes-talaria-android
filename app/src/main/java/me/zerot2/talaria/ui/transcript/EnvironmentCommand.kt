package me.zerot2.talaria.ui.transcript

private val variableName = Regex("[A-Za-z_][A-Za-z_0-9]*")

/** Null for ordinary messages. Reserve malformed assignments too, without echoing their values. */
internal fun environmentCommand(text: String): String? {
    val line = text.trim()
    if (!line.startsWith("/env", ignoreCase = true)) return null
    if (line.length > 4 && !line[4].isWhitespace() && line[4] != '=') return null
    val name = line.drop(4).trim()
    return if (variableName.matches(name)) name.uppercase() else ""
}
