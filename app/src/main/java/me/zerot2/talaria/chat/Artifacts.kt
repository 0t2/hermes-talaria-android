package me.zerot2.talaria.chat

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** How a chat came by a file or a link. */
enum class ArtifactSource {
    /** A file the agent sent with a `MEDIA:` line. */
    Sent,

    /** A page the agent drew in the reply with `::preview`. */
    Page,

    /** A file one of the agent's tools wrote. */
    Written,

    /** A file the user sent. */
    Attached,

    /** A web address in a reply. */
    Link,
}

/**
 * Something a chat produced or was given that the user may want to open again.
 *
 * @param target the path on the Hermes host, or for a [ArtifactSource.Link] the web address
 * @param rowId the stored message that mentions it last: where "show in chat" goes
 */
data class Artifact(val target: String, val source: ArtifactSource, val rowId: Long) {
    val isLink: Boolean get() = source == ArtifactSource.Link
    val name: String get() = if (isLink) target.removePrefix("https://").removePrefix("http://").trimEnd('/') else target.trimEnd('/').substringAfterLast('/')
    val isPicture: Boolean get() = !isLink && isImagePath(target)
}

/** Pages arrive newest first and may overlap. Keep the links and row ids, never the message bodies. */
internal class ArtifactPages {
    private val seen = HashSet<Long>()
    private val newest = LinkedHashMap<String, Artifact>()
    val offset get() = seen.size

    fun add(page: List<MessageRow>) {
        for (item in artifactsOf(page.filter { seen.add(it.id) })) {
            newest.putIfAbsent(item.target, item)
        }
    }

    fun items() = newest.values.toList()
}

/**
 * What a chat's stored messages hold besides talk: files sent, written and attached, pages
 * drawn, and links. Each is listed once, at its newest mention, newest first. Hidden messages
 * are not looked at.
 */
fun artifactsOf(rows: List<MessageRow>): List<Artifact> {
    val found = LinkedHashMap<String, Artifact>()
    fun note(target: String, source: ArtifactSource, row: MessageRow) {
        val cleaned = target.trim()
        if (cleaned.isEmpty()) return
        // Put again at the end: the newest mention is the one that counts.
        found.remove(cleaned)
        found[cleaned] = Artifact(cleaned, source, row.id)
    }
    for (row in rows.sortedBy { it.id }) {
        if (row.displayKind == "hidden") continue
        val text = row.displayContent ?: row.content.asText()
        when (row.role) {
            "user" -> {
                val body = text.substringBefore("\n--- Attached Context ---\n")
                for (line in body.lineSequence()) {
                    val match = ATTACHMENT_LINE.matchEntire(line.trim()) ?: continue
                    val (_, reference, oldImage, _) = match.destructured
                    note(reference.ifEmpty { oldImage }.trim('`', '"', '\''), ArtifactSource.Attached, row)
                }
            }
            "assistant" -> {
                for (call in row.toolCalls.orEmpty()) {
                    if (call.function.name !in WRITING_TOOLS) continue
                    val arguments = call.function.arguments.asArguments() as? JsonObject ?: continue
                    val path = (arguments["path"] ?: arguments["file_path"]) as? JsonPrimitive ?: continue
                    if (path.isString) note(path.content, ArtifactSource.Written, row)
                }
                val (body, media) = splitMedia(text)
                media.forEach { note(it, ArtifactSource.Sent, row) }
                for (segment in replySegments(body)) {
                    when (segment) {
                        is ReplySegment.Preview -> note(segment.file, ArtifactSource.Page, row)
                        is ReplySegment.Attachment -> note(segment.path, ArtifactSource.Sent, row)
                        is ReplySegment.Markdown -> WEB_LINK.findAll(segment.text).forEach { note(it.value.trimEnd('.', ',', ';', ':', ')', ']', '>', '"', '\'', '*', '`'), ArtifactSource.Link, row) }
                        else -> Unit
                    }
                }
            }
        }
    }
    return found.values.reversed()
}

private val WRITING_TOOLS = setOf("write_file", "patch")
private val WEB_LINK = Regex("""https?://[^\s<>()\[\]`"']+""")
