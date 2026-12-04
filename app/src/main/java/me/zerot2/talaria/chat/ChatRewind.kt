package me.zerot2.talaria.chat

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import me.zerot2.talaria.auth.HermesException

internal class HistoryChanged : Exception()

internal data class RewindAttachment(val path: String?, val name: String, val image: Boolean)
internal data class RewindInput(val text: String, val attachments: List<RewindAttachment>)
internal data class RewindTurn(val id: Long, val preview: String, val input: RewindInput?)
internal data class RewindSnapshot(
    val runtime: String,
    val revision: Long?,
    val generation: Long?,
    val turns: List<RewindTurn>,
    val latestReply: Long?,
    private val lastRow: Long?,
) {
    companion object {
        fun from(value: JsonObject): RewindSnapshot {
            val messages = (value["messages"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
                .filter { it.bool("archived") != true }
            val turns = messages.mapNotNull { row ->
                if (row.string("role") != "user" || row.bool("_compressed_summary") == true ||
                    row.string("display_kind") !in setOf(null, "", "steer")) return@mapNotNull null
                val meta = when (val raw = row["display_metadata"]) {
                    is JsonObject -> raw
                    is JsonPrimitive -> runCatching { Json.parseToJsonElement(raw.content) as? JsonObject }.getOrNull()
                    else -> null
                }
                if (meta?.get("completion_note") is JsonArray || !meta?.string("completion_admission").isNullOrEmpty()) return@mapNotNull null
                val id = row.rowId() ?: return@mapNotNull null
                val content = row["content"] ?: row["text"]
                val input = rewindInput(content)
                RewindTurn(id, (input?.text ?: content.asText()).take(160), input)
            }
            val latestReply = messages.asReversed().takeWhile { it.string("role") != "user" }
                .firstOrNull { row ->
                    row.string("role") == "assistant" && row.string("display_kind") != "hidden" &&
                        (row.string("display_content") ?: (row["content"] ?: row["text"]).asText()).isNotBlank()
                }?.rowId()
            return RewindSnapshot(
                runtime = value.string("session_id") ?: throw HermesException.NotHermes(),
                revision = (value["revision"] as? JsonPrimitive)?.longOrNull,
                generation = (value["execution_generation"] as? JsonPrimitive)?.longOrNull,
                turns = turns,
                latestReply = latestReply,
                lastRow = messages.lastOrNull()?.rowId(),
            )
        }
    }
}

private fun JsonObject.rowId(): Long? = (get("row_id") as? JsonPrimitive)?.longOrNull

/** Only replay text and explicit attachment references, without guessing what an unknown part held. */
internal fun rewindInput(content: JsonElement?): RewindInput? {
    val parts = when (content) {
        is JsonArray -> content
        is JsonPrimitive -> listOf(content)
        else -> return null
    }
    var embedded = 0
    val text = buildString {
        for (part in parts) {
            if (storedImageUrl(part) != null) {
                embedded++
                continue
            }
            if (embedded > 0) return null
            val words = when {
                part is JsonPrimitive && part.isString -> part.content
                part is JsonObject && part.keys == setOf("type", "text") &&
                    part.string("type") in setOf("text", "input_text", "output_text") ->
                    (part["text"] as? JsonPrimitive)?.takeIf { it.isString }?.content
                else -> null
            } ?: return null
            append(words)
        }
    }
    val parsed = splitAttachments(text)
    val paths = parsed.paths.filterNotNull()
    if (paths.size != paths.distinct().size ||
        text.lineSequence().any { it.trimStart().startsWith("data:") }) return null
    val attachments = parsed.paths.zip(parsed.names) { path, name ->
        if (path == null && name != "image") return null
        RewindAttachment(path, name, path == null || path in parsed.nativeImages)
    }
    val photos = attachments.count { it.image }
    if (embedded > 0 && photos > embedded) return null
    val withoutPath = List(maxOf(0, embedded - photos)) { RewindAttachment(null, "image", image = true) }
    if (attachments.isEmpty() && withoutPath.isEmpty()) return text.takeIf { it.isNotBlank() }?.let { RewindInput(it, emptyList()) }
    return RewindInput(parsed.text, attachments + withoutPath)
}

private fun storedImageUrl(part: JsonElement): String? {
    val image = part as? JsonObject ?: return null
    if (image.string("type") != "image_url") return null
    val url = (image["image_url"] as? JsonObject)?.string("url") ?: return null
    return url.takeIf { it.startsWith("data:image/jpeg;base64,") || it.startsWith("data:image/png;base64,") }
}

/** Identifies the ordered stored bytes only when the whole selected row matches the rewind target. */
internal fun originalImageUrls(row: MessageRow, input: RewindInput): List<String>? {
    val parts = row.content as? JsonArray ?: return null
    val imageParts = parts.filter { (it as? JsonObject)?.string("type") == "image_url" }
    if (imageParts.isEmpty()) return null
    val urls = imageParts.mapNotNull(::storedImageUrl)
    if (row.role != "user" || urls.size != imageParts.size || urls.size != input.attachments.count { it.image }) {
        throw HistoryChanged()
    }
    val confirmed = rewindInput(parts) ?: throw HistoryChanged()
    if (confirmed.text.trim() != input.text.trim() || confirmed.attachments != input.attachments) throw HistoryChanged()
    return urls
}
