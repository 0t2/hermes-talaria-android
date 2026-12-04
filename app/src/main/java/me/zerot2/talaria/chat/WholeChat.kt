package me.zerot2.talaria.chat

/**
 * The messages of [items] that hold [query], by key, oldest first. Letter case is ignored. Only
 * what the two sides said is looked at: not the model's thinking, nor what tools were given or returned.
 */
fun findInChat(items: List<TranscriptItem>, query: String): List<String> {
    val wanted = query.trim()
    if (wanted.isEmpty()) return emptyList()
    return items.mapNotNull { item ->
        val text = when (item) {
            is UserItem -> item.text
            is AssistantItem -> item.text
            else -> return@mapNotNull null
        }
        item.key.takeIf { text.contains(wanted, ignoreCase = true) }
    }
}

/** The words an exported chat is labelled with: the app's, in the user's language. */
class ExportWords(
    val you: String,
    val assistant: String,
    /** For a chat without a title. */
    val untitled: String,
    /** Before a file's name, e.g. "Attachment". */
    val attachment: String,
    /** Before a tool's name, e.g. "Tool". */
    val tool: String,
    /** Said at the top when the chat's beginning is missing. */
    val partial: String,
)

/**
 * The chat as one Markdown document: who said what, in order. Replies are Markdown already and
 * go in as they are. A tool call is one line saying what ran; the model's thinking, what tools
 * returned and notices of the app are left out.
 */
fun chatAsMarkdown(title: String, items: List<TranscriptItem>, words: ExportWords, partial: Boolean = false): String = buildString {
    append("# ").append(title.ifBlank { words.untitled }.replace('\n', ' ')).append("\n")
    if (partial) append("\n_").append(words.partial).append("_\n")
    var toolsOpen = false
    for (item in items) {
        when (item) {
            is UserItem -> {
                toolsOpen = false
                append("\n## ").append(words.you).append("\n\n")
                if (item.text.isNotBlank()) append(item.text.trim()).append("\n")
                if (item.attachments.isNotEmpty()) {
                    if (item.text.isNotBlank()) append("\n")
                    item.attachments.forEach { append("- ").append(words.attachment).append(": ").append(it).append("\n") }
                }
            }
            is AssistantItem -> {
                // A reply that is only thinking, or was cut off before a word, says nothing.
                if (item.text.isBlank() && item.media.isEmpty()) continue
                toolsOpen = false
                append("\n## ").append(words.assistant).append("\n\n")
                if (item.text.isNotBlank()) append(item.text.trim()).append("\n")
                if (item.media.isNotEmpty()) {
                    if (item.text.isNotBlank()) append("\n")
                    item.media.forEach { append("- ").append(words.attachment).append(": ").append(it.substringAfterLast('/')).append("\n") }
                }
            }
            is ToolItem -> {
                // Calls made one after another read as one list.
                if (!toolsOpen) append("\n")
                toolsOpen = true
                append("- ").append(words.tool).append(": `").append(item.label.ifEmpty { item.name }).append("`")
                val summary = item.summary.lineSequence().firstOrNull().orEmpty().trim()
                if (summary.isNotEmpty()) append(" — ").append(if (summary.length > 200) summary.take(200) + "…" else summary)
                append("\n")
            }
            else -> Unit
        }
    }
}

/** A file name for the exported chat [title]: nothing a file system or another app would trip over. */
fun exportFileName(title: String, fallback: String): String {
    val clean = title.map { if (it.isLetterOrDigit() || it in " -_.()" ) it else ' ' }.joinToString("")
        .replace(Regex("\\s+"), " ").trim().trim('.').take(60).trim()
    return clean.ifEmpty { fallback } + ".md"
}
