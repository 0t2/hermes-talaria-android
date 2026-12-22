package me.zerot2.talaria.chat

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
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
                    for (action in call.function.previewActions()) {
                        action.offer()?.file?.let { note(it, ArtifactSource.Page, row) }
                    }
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

/** Restoring either type of preview only offers a button. */
@Serializable
internal data class PreviewBookmark(
    val path: String, val closed: Boolean = false, val label: String = "", val rowId: Long? = null,
) {
    // A later tool call can offer the same file or port again.
    fun hides(page: PreviewBookmark): Boolean =
        closed && (if (rowId != null) rowId == page.rowId else path == page.path)

    fun offer(): GatewayPreview? = if (closed) null else
        GatewayPreview(path, label, replayed = true).takeIf { it.file?.let(::isWebPage) == true || it.website != null }
}

internal fun GatewayPreview.bookmark(closed: Boolean = false): PreviewBookmark? {
    val path = file?.takeIf { it.length <= 4096 && isWebPage(it) } ?: website?.toString() ?: return null
    return PreviewBookmark(path, closed, if (closed) "" else label.take(160))
}

private val PREVIEW_TOOLS = setOf("desktop_preview", "open_preview", "close_preview")

/** Hermes can wrap several calls in one tool_call. Only inspect its direct children. */
private fun ToolFunction.previewActions(): List<PreviewBookmark> {
    if (name != "tool_call" && name !in PREVIEW_TOOLS) return emptyList()
    val args = arguments.asArguments() as? JsonObject ?: return emptyList()
    val calls = args["calls"] as? JsonArray
    if (calls != null && (name == "tool_call" || name == "desktop_preview")) {
        return calls.mapNotNull { item ->
            val call = item as? JsonObject ?: return@mapNotNull null
            val tool = call.string("name")?.takeIf { it in PREVIEW_TOOLS } ?: return@mapNotNull null
            val input = call["arguments"].asArguments() as? JsonObject ?: return@mapNotNull null
            previewAction(tool, input)
        }
    }
    return listOfNotNull(previewAction(name, args))
}

private fun previewAction(name: String, args: JsonObject): PreviewBookmark? {
    val action = when (name) {
        "open_preview" -> "open"
        "close_preview" -> "close"
        "desktop_preview" -> args.string("action")
        else -> return null
    }
    if (action != "open" && action != "close") return null
    val target = args.string("url").orEmpty().trim().trim('`')
    if (target.isEmpty() && action == "close") return PreviewBookmark("", true)
    return GatewayPreview(target, args.string("label").orEmpty()).bookmark(action == "close")
}

/** Rebuild on the history worker. Preserve a matching close even when the live event is gone. */
internal fun storedPreview(rows: Collection<MessageRow>): PreviewBookmark? {
    var latest: PreviewBookmark? = null
    for (row in rows.sortedBy { it.id }) {
        if (row.role != "assistant" || row.displayKind == "hidden") continue
        for (call in row.toolCalls.orEmpty()) {
            val fn = call.function
            for (action in fn.previewActions()) {
                if (!action.closed || action.path.isEmpty() || latest == null || action.path == latest.path) {
                    latest = action.copy(rowId = row.id)
                }
            }
            if (fn.name in WRITING_TOOLS) {
                val args = fn.arguments.asArguments() as? JsonObject ?: continue
                val path = args.string("path") ?: args.string("file_path") ?: continue
                GatewayPreview(path, "").file?.takeIf { it.length <= 4096 && isWebPage(it) }?.let { latest = PreviewBookmark(it, rowId = row.id) }
            }
        }
        val body = row.displayContent ?: row.content.asText()
        if ("::preview" in body) replySegments(body).filterIsInstance<ReplySegment.Preview>().lastOrNull()?.let {
            GatewayPreview(it.file, "").file?.let { path -> latest = PreviewBookmark(path, rowId = row.id) }
        }
    }
    return latest
}
