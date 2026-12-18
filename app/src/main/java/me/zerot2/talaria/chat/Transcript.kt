package me.zerot2.talaria.chat

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** One thing drawn in a chat's transcript. [key] is stable and unique within a transcript. */
sealed interface TranscriptItem {
    val key: String
}

data class UserItem(
    override val key: String,
    val text: String,
    /** File names of images and files attached to the message. */
    val attachments: List<String>,
    /** Server paths of the attached images, for showing them. Their names are also in [attachments]. */
    val images: List<String> = emptyList(),
    /** What became of a message that was sent while a reply was running. */
    val tag: UserTag = UserTag.None,
    val reactions: List<Reaction> = emptyList(),
    /** Server reference for each attachment, null for a name-only placeholder. */
    val attachmentPaths: List<String?> = emptyList(),
    /** When it was stored, in Unix seconds; 0 for a message seen live only, which no stored row has timed yet. */
    val time: Double = 0.0,
) : TranscriptItem

/** An emoji somebody put on a message. */
data class Reaction(
    val emoji: String,
    /** `user`, or `agent` for one the agent itself gave (only from a desktop client's chats). */
    val author: String = "user",
)

/** The reactions kept with a stored message. */
internal fun MessageRow.reactions(): List<Reaction> = parseReactions(displayMetadata?.get("reactions"))

/** A message's reactions as the server lists them: `[{emoji, author, ...}]`. Anything else is no reactions. */
internal fun parseReactions(list: JsonElement?): List<Reaction> = (list as? JsonArray).orEmpty().mapNotNull { element ->
    val fields = element as? JsonObject ?: return@mapNotNull null
    val emoji = (fields["emoji"] as? JsonPrimitive)?.content?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
    Reaction(emoji, (fields["author"] as? JsonPrimitive)?.content ?: "user")
}

/**
 * The list after the user picks [emoji] on a message that has [current]: the user has one
 * reaction a message, and picking the one already there takes it off. Others' reactions stay.
 */
fun picked(current: List<Reaction>, emoji: String): List<Reaction> {
    val others = current.filter { it.author != "user" }
    return if (current.any { it.author == "user" && it.emoji == emoji }) others else others + Reaction(emoji)
}

/**
 * What a branch made at the stored message [upTo] starts with: every message up to and including
 * it that has text of its own, oldest first, as role and text.
 */
internal fun branchSeeds(rows: List<MessageRow>, upTo: Long): List<Pair<String, String>> =
    rows.filter { it.id <= upTo }.sortedBy { it.id }.mapNotNull { it.asSeed() }

/** Every picture a chat holds so far, in the order it shows them: what the picture viewer pages through. */
fun pictures(items: List<TranscriptItem>): List<String> = items.flatMap { item ->
    when (item) {
        is UserItem -> item.images
        is AssistantItem -> buildList {
            fun inlinePictures(text: String) {
                if (!text.contains("::preview")) return
                for (segment in replySegments(text)) when (segment) {
                    is ReplySegment.Attachment -> if (isImagePath(segment.path)) add(segment.path)
                    is ReplySegment.Fold -> inlinePictures(segment.body)
                    else -> Unit
                }
            }
            inlinePictures(item.text)
            addAll(item.media.filter(::isImagePath))
        }
        else -> emptyList()
    }
}.distinct()

/** The id of the stored row an item was built from, or null for an item seen live only. */
fun storedRowId(key: String): Long? = STORED_KEY.matchEntire(key)?.groupValues?.get(1)?.toLongOrNull()

private val STORED_KEY = Regex("m(\\d+)")

/**
 * A stored message as the seed of a branched chat: its role and the text the user saw, or null
 * for rows a branch does not carry (tool rows, hidden ones, notices, rows without text).
 */
internal fun MessageRow.asSeed(): Pair<String, String>? {
    if (role != "user" && role != "assistant") return null
    if (displayKind == "hidden" || displayKind in NOTICE_KINDS) return null
    val text = (displayContent ?: content.asText()).trim()
    return if (text.isEmpty()) null else role to text
}

/**
 * Another agent the main one handed part of the work to. Seen live only: the stored transcript
 * keeps the tool call that started it and its result, not its progress.
 */
data class AgentItem(
    override val key: String,
    val goal: String,
    /** `queued`, `running`, `completed`, `failed`, `error`, `timeout` or `interrupted`. */
    val status: String,
    val model: String = "",
    /** The tool it is in now, or was in last. */
    val lastTool: String = "",
    val toolCount: Int = 0,
    /** What it reported back, once done. */
    val summary: String = "",
    val durationSeconds: Double? = null,
    /** 0 for an agent the main one started, 1 for one that agent started, and so on. */
    val depth: Int = 0,
    val subagentId: String? = null,
    val details: Map<String, String> = emptyMap(),
) : TranscriptItem {
    val finished: Boolean get() = status !in setOf("queued", "running")
}

/** How a message sent during a running reply was taken. */
enum class UserTag {
    /** An ordinary message. */
    None,

    /** Held by the server; it is answered when the running reply has ended. */
    Queued,

    /** Handed to the agent while it works, without stopping it. */
    Steered,

    /** The agent dropped what it was writing and follows this instead. */
    Redirected,

    /** It was waiting its turn when the user stopped the reply, which discards what waits. */
    Dropped,
}

data class AssistantItem(
    override val key: String,
    val text: String,
    /** The model's thinking, or empty. */
    val reasoning: String,
    /** The turn ended in an error or was refused. */
    val failed: Boolean,
    /** Server paths of files the agent attached to its reply (`MEDIA:` lines), in order. */
    val media: List<String> = emptyList(),
    val reactions: List<Reaction> = emptyList(),
    /** When it was stored, in Unix seconds; 0 for a reply seen live only, which no stored row has timed yet. */
    val time: Double = 0.0,
    /** A committed final row named by this turn's receipt. */
    val storedRow: Long? = null,
    /** Committed rows within this turn that may contain a distinct interim segment. */
    val turnRows: Set<Long> = emptySet(),
    /** Some deltas were unavailable on attach. Cleared by authoritative interim or final text. */
    val incomplete: Boolean = false,
) : TranscriptItem

data class ToolItem(
    override val key: String,
    val name: String,
    /** A readable label when the server supplies one (connector tools), else empty. */
    val label: String,
    /** One line saying what the call did, e.g. the command that ran. */
    val summary: String,
    val arguments: String,
    /** Null while no result is stored for the call. */
    val result: String?,
    /** The call is in progress in a live turn. */
    val running: Boolean = false,
    val risk: ToolOutputRisk? = null,
    val details: Map<String, String> = emptyMap(),
) : TranscriptItem {
    internal val receipt = receipt()
    internal val clarification = if (name == "clarify" && !running && result != null) parseClarification(result) else null
    internal val inline get() = receipt != null || clarification != null
}

/** A system event in the timeline (model switched, background task finished, ...), not a message. */
data class NoticeItem(
    override val key: String,
    /** The server's `display_kind`. */
    val kind: String,
    /** Extra text to show, or empty. */
    val detail: String,
    val details: EventDetails? = null,
    /** When it was stored, in Unix seconds; 0 when not known. Kept for a scheduled report, which reads as a message. */
    val time: Double = 0.0,
    /** For a failed turn (`turn_failure`): why, as the server classified it, to say what to do in the app's words. */
    val failure: TurnFailure? = null,
) : TranscriptItem

internal val BACKGROUND_NOTICES = setOf("async_delegation_complete", "process_complete", "internal_notification")
private val NOTICE_KINDS = BACKGROUND_NOTICES + setOf("model_switch", "personality_switch", "auto_continue")
private val FAILED_KINDS = setOf("failed_turn", "content_refused")
private val FAILED_FINISH_REASONS = setOf("error", "agent_error", "content_filter")

internal const val MAX_TOOL_TEXT = 8_000

// Multiple questions and their offered choices can exceed the ordinary tool preview.
internal fun toolResultLimit(name: String?) = if (name == "clarify") 64_000 else MAX_TOOL_TEXT

internal data class ClarificationAnswer(val question: String, val answers: List<String>, val skipped: Boolean)

/** Each recorded response carries its own question. Leave incomplete or unknown results in tool details. */
private fun parseClarification(text: String): List<ClarificationAnswer>? {
    val rows = (parseJson(text) as? JsonObject)?.get("responses") as? JsonArray ?: return null
    if (rows.isEmpty()) return null
    return rows.map { element ->
        val row = element as? JsonObject ?: return null
        val question = row.string("question")?.takeIf { it.isNotBlank() } ?: return null
        val value = row["user_response"]
        val status = row.string("status")
        val answers = when (status) {
            "answered" -> {
                val values = value as? JsonArray ?: listOf(value)
                if (values.isEmpty()) return null
                values.map {
                    (it as? JsonPrimitive)?.takeIf { it.isString && it.content.isNotBlank() }?.content ?: return null
                }
            }
            "skipped", "unanswered" -> {
                if (value != null && value !is JsonNull) return null
                emptyList()
            }
            else -> return null
        }
        ClarificationAnswer(question, answers, status == "skipped")
    }
}
private const val MAX_SUMMARY = 160

/**
 * Turns stored message rows into what the transcript shows, following the rendering rules of
 * docs/api/03-sessions-files.md ("Stored message row"): hidden rows are dropped, `display_content`
 * wins over `content`, and each tool result joins the call it answers.
 *
 * @param rows any order; they are sorted by row id
 */
fun buildTranscript(rows: Collection<MessageRow>): List<TranscriptItem> {
    val items = ArrayList<TranscriptItem>(rows.size)
    val keys = HashSet<String>()
    val toolIndex = HashMap<String, Int>()

    fun uniqueKey(wanted: String, rowId: Long): String =
        if (keys.add(wanted)) wanted else "$wanted@$rowId".also(keys::add)

    for (row in rows.sortedBy { it.id }) {
        val kind = row.displayKind
        if (kind == "hidden") continue
        val background = kind in BACKGROUND_NOTICES && row.role == "user"
        if (background && row.displayMetadata?.string("notification_category") == "diagnostic") continue
        // A Bot Chat notification often has only content. Keep the public projection
        // authoritative, including an explicitly empty projection.
        val display = row.displayContent ?: if (background) row.displayMetadata?.string("display_text") else null
        val text = (display ?: row.content.asText()).trim()

        if (row.role in setOf("user", "system") && ScheduledReport.parse(text) != null) {
            items += NoticeItem(uniqueKey("m${row.id}", row.id), "cron_report", text, time = row.timestamp)
            continue
        }
        if (kind == "plugin_card") {
            val metadata = row.displayMetadata
            val card = pluginNotice(metadata?.get("plugin_card") as? JsonObject ?: JsonObject(emptyMap()),
                metadata?.string("display_text") ?: row.displayContent.orEmpty(), "m${row.id}")
            if (keys.add(card.key)) items += card
            continue
        }
        when (row.role) {
            "user" ->
                if (kind in NOTICE_KINDS) {
                    val detail = if (background) text else row.displayContent.orEmpty().trim()
                    items += NoticeItem(uniqueKey("m${row.id}", row.id), kind!!, detail, time = if (background) row.timestamp else 0.0)
                } else {
                    val (body, attachments, images, paths) = splitAttachments(text)
                    if (body.isNotEmpty() || attachments.isNotEmpty()) {
                        val tag = if (kind == "steer") UserTag.Steered else UserTag.None
                        items += UserItem(uniqueKey("m${row.id}", row.id), body, attachments, images, tag, row.reactions(), paths, row.timestamp)
                    }
                }

            "assistant" -> {
                row.displayCommentary.orEmpty().forEachIndexed { i, commentary ->
                    if (commentary.isNotBlank()) {
                        items += AssistantItem(uniqueKey("m${row.id}c$i", row.id), commentary.trim(), "", failed = false)
                    }
                }
                val reasoning = (row.displayReasoning ?: row.reasoning ?: row.reasoningContent).orEmpty().trim()
                val failed = kind in FAILED_KINDS || row.finishReason in FAILED_FINISH_REASONS
                val (body, media) = splitMedia(text)
                if (body.isNotEmpty() || reasoning.isNotEmpty() || failed || media.isNotEmpty()) {
                    items += AssistantItem(uniqueKey("m${row.id}", row.id), body, reasoning, failed, media, row.reactions(), row.timestamp)
                }
                row.toolCalls.orEmpty().forEachIndexed { i, call ->
                    val key = uniqueKey(if (call.id.isNotEmpty()) "t${call.id}" else "m${row.id}t$i", row.id)
                    val arguments = call.function.arguments.asArguments()
                    if (call.id.isNotEmpty()) toolIndex[call.id] = items.size
                    items += ToolItem(
                        key = key,
                        name = call.function.name,
                        label = row.toolCallLabels.labelFor(call.id),
                        summary = summarize(arguments),
                        arguments = arguments?.let(::pretty).orEmpty().clip(MAX_TOOL_TEXT),
                        result = null,
                    )
                }
            }

            "tool" -> {
                val index = row.toolCallId?.let(toolIndex::get)
                val name = index?.let { (items[it] as ToolItem).name } ?: row.toolName
                val result = prettyIfJson(row.content.asText()).clip(toolResultLimit(name))
                if (index != null) {
                    items[index] = (items[index] as ToolItem).copy(result = result)
                } else {
                    // The call itself is on a page that has not been loaded, or was never stored.
                    items += ToolItem(uniqueKey("m${row.id}", row.id), row.toolName.orEmpty(), "", "", "", result)
                }
            }
            // `system` rows are model-facing only.
        }
    }
    return items
}

/** Message content as text: a plain string, or the text parts of a multimodal array. */
internal fun JsonElement?.asText(): String = when (this) {
    null, JsonNull -> ""
    is JsonPrimitive -> content
    is JsonArray -> mapNotNull { part ->
        val fields = part as? JsonObject ?: return@mapNotNull (part as? JsonPrimitive)?.content
        when (val type = (fields["type"] as? JsonPrimitive)?.content) {
            "text", "input_text", "output_text" -> (fields["text"] as? JsonPrimitive)?.content
            "image_url", "input_image", "image" -> "[image]"
            null -> null
            else -> "[$type]"
        }
    }.joinToString("\n")
    is JsonObject -> (this["text"] as? JsonPrimitive)?.content ?: toString()
}

private const val ATTACHED_CONTEXT = "\n--- Attached Context ---\n"

/** A reference the server expands into attached context: `@file:`, `@folder:`, `@url:`, `@git:`, `@diff`, `@staged`. */
private val REFERENCE = Regex("""@(?:(?:file|folder|url|git):|diff\b|staged\b)""")

internal val ATTACHMENT_LINE = Regex("""^(?:@(image|file):(.+)|\[Image attached at: (.+)]|\[(image|screenshot|audio)])$""")

internal data class ParsedAttachments(
    val text: String,
    val names: List<String>,
    val images: List<String>,
    val paths: List<String?>,
    val nativeImages: Set<String>,
)

/**
 * Separates a user message from the attachment markers the server stores as lines of text:
 * `@image:<path>` and `@file:<ref>` lines, and bare stand-ins such as `[screenshot]` for content
 * the text cannot carry.
 *
 */
internal fun splitAttachments(text: String): ParsedAttachments {
    // The server appends the content of referenced files to the stored message, for the model.
    val expansion = text.indexOf(ATTACHED_CONTEXT)
    @Suppress("NAME_SHADOWING")
    val text = if (expansion >= 0 && REFERENCE.containsMatchIn(text.substring(0, expansion))) text.substring(0, expansion) else text
    val names = ArrayList<String>()
    val paths = ArrayList<String?>()
    val images = ArrayList<String>()
    val nativeImages = mutableSetOf<String>()
    val standIns = ArrayList<String>()
    val body = text.lineSequence().filter { line ->
        val match = ATTACHMENT_LINE.matchEntire(line.trim()) ?: return@filter true
        val (kind, reference, oldImage, standIn) = match.destructured
        val path = reference.ifEmpty { oldImage }.trim('`', '"', '\'')
        if (path.isEmpty()) {
            standIns += standIn
        } else {
            names += path.substringAfterLast('/')
            paths += path
            if (kind != "file") nativeImages += path
            if (kind != "file" || isImagePath(path)) images += path
        }
        false
    }.joinToString("\n").trim()
    // A stand-in for a picture says nothing new when the picture itself is named.
    names += standIns.filter { it == "audio" || images.isEmpty() }.map { if (it == "screenshot") "image" else it }
    return ParsedAttachments(body, names, images, paths + List(names.size - paths.size) { null }, nativeImages)
}

// As the server reads it: an absolute path or one under the home folder, maybe quoted, maybe set in bold.
private val MEDIA_LINE = Regex("""^\**MEDIA:\s*["'`]?((?:/|~/).+?)["'`]?\**$""")

/** Separates a reply from the `MEDIA:/absolute/path` lines with which the agent attaches files. */
internal fun splitMedia(text: String): Pair<String, List<String>> {
    if ("MEDIA:" !in text) return text to emptyList()
    val media = ArrayList<String>()
    val body = text.lineSequence().filter { line ->
        val path = MEDIA_LINE.matchEntire(line.trim())?.groupValues?.get(1)?.trim() ?: return@filter true
        media += path
        false
    }.joinToString("\n").trim()
    return body to media
}

/** True when [path] names a picture the app can show. */
fun isImagePath(path: String): Boolean =
    path.substringAfterLast('.', "").lowercase() in setOf("png", "jpg", "jpeg", "gif", "webp", "bmp")

/** Tool arguments arrive as JSON text; some providers send the object itself. */
internal fun JsonElement?.asArguments(): JsonElement? = when (this) {
    null, JsonNull -> null
    is JsonPrimitive -> if (isString) parseJson(content) ?: this else this
    else -> this
}

private val SUMMARY_KEYS = listOf("command", "query", "url", "path", "file_path", "pattern", "prompt", "code", "name")

/** The most telling argument of a call, on one line. */
internal fun summarize(arguments: JsonElement?): String {
    val text = when (arguments) {
        null -> ""
        is JsonObject -> {
            val strings = arguments.filterValues { it is JsonPrimitive && it.isString }.mapValues { (it.value as JsonPrimitive).content }
            SUMMARY_KEYS.firstNotNullOfOrNull { strings[it] } ?: strings.values.firstOrNull() ?: arguments.toString().takeIf { arguments.isNotEmpty() }.orEmpty()
        }
        is JsonPrimitive -> arguments.content
        else -> arguments.toString()
    }
    return text.replace(Regex("\\s+"), " ").trim().clip(MAX_SUMMARY)
}

internal fun JsonObject?.labelFor(callId: String): String {
    val first = (this?.get(callId) as? JsonArray)?.firstOrNull() as? JsonObject ?: return ""
    return (first["text"] as? JsonPrimitive)?.content.orEmpty()
}

private val prettyJson = Json { prettyPrint = true }

internal fun pretty(element: JsonElement): String =
    if (element is JsonPrimitive) element.content else prettyJson.encodeToString(JsonElement.serializer(), element)

internal fun prettyIfJson(text: String): String {
    val trimmed = text.trim()
    if (!trimmed.startsWith("{") && !trimmed.startsWith("[")) return trimmed
    return parseJson(trimmed)?.let(::pretty) ?: trimmed
}

internal fun parseJson(text: String): JsonElement? =
    try {
        Json.parseToJsonElement(text)
    } catch (_: SerializationException) {
        null
    }

internal fun String.clip(max: Int): String = if (length <= max) this else take(max) + "…"
