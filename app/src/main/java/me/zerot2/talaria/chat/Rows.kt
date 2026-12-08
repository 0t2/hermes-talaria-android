package me.zerot2.talaria.chat

import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull

// Wire shapes of the sessions routes, as documented in docs/api/03-sessions-files.md.
// Only the fields the app reads are declared; everything else is ignored.

/** One chat in `GET /api/sessions`. Times are Unix seconds. */
@Serializable
data class SessionRow(
    val id: String,
    /** Where the chat came from: `tui`, `desktop`, `cli`, or a messaging platform such as `telegram`. */
    val source: String = "",
    val title: String? = null,
    /** Start of the first user message; the fallback title. */
    val preview: String = "",
    @SerialName("last_active") val lastActive: Double? = null,
    @SerialName("started_at") val startedAt: Double = 0.0,
    @SerialName("message_count") val messageCount: Int = 0,
    @Serializable(FlagSerializer::class) val unread: Boolean = false,
    @Serializable(FlagSerializer::class) val pinned: Boolean = false,
    @Serializable(FlagSerializer::class) val archived: Boolean = false,
    // The durable record of what the chat used; only the single-chat route fills these in.
    @SerialName("input_tokens") val inputTokens: Long? = null,
    @SerialName("output_tokens") val outputTokens: Long? = null,
    @SerialName("reasoning_tokens") val reasoningTokens: Long? = null,
    @SerialName("cache_read_tokens") val cacheReadTokens: Long? = null,
    @SerialName("api_call_count") val apiCalls: Long? = null,
    @SerialName("estimated_cost_usd") val estimatedCostUsd: Double? = null,
    @SerialName("actual_cost_usd") val actualCostUsd: Double? = null,
    /** How sure the cost is, in the server's word; empty when it says nothing. */
    @SerialName("cost_status") val costStatus: String? = null,
    @SerialName("last_read_at") val lastReadAt: Double? = null,
    @SerialName("stored_session_id") val storedSessionId: String? = null,
)

/** `GET /api/sessions`. */
@Serializable
class SessionPage(
    val sessions: List<SessionRow> = emptyList(),
    /** Rows matching the filters; there is no "has more" flag. */
    val total: Int = 0,
    /** Names a profile whose store is damaged. Non-empty means "unavailable", not "no chats". */
    val storage: JsonObject = JsonObject(emptyMap()),
)

/** One chat found by `GET /api/sessions/search`. */
@Serializable
data class SearchHit(
    /** The chat to open. */
    @SerialName("session_id") val sessionId: String,
    val title: String? = null,
    /** The matching text, else the chat's preview. */
    val snippet: String = "",
    @SerialName("last_active") val lastActive: Double? = null,
    @SerialName("session_started") val started: Double = 0.0,
)

/** Use the exact term Hermes marked when a full-text query was split into individual words. */
internal fun searchJumpText(snippet: String, query: String): String {
    if (snippet.replace(">>>", "").replace("<<<", "").contains(query, ignoreCase = true)) return query
    return Regex(">>>(.+?)<<<").findAll(snippet)
        .map { it.groupValues[1].trim() }
        .maxByOrNull(String::length)?.takeIf(String::isNotBlank) ?: query
}

@Serializable
class SearchResults(val results: List<SearchHit> = emptyList())

/** `GET /api/sessions/{id}/mutation-snapshot`: what a write to the chat must be based on. */
@Serializable
class MutationSnapshot(
    @SerialName("runtime_revision") val revision: Int = 0,
    @SerialName("runtime_generation") val generation: Int? = null,
)

/** One stored message of `GET /api/sessions/{id}/messages`. */
@Serializable
class MessageRow(
    /** Durable row id: the key for ordering and for dropping duplicates between pages. */
    val id: Long,
    /** What clients keep about a message besides its text, such as reactions. */
    @SerialName("display_metadata") val displayMetadata: JsonObject? = null,
    val role: String = "",
    /** A string for most rows; an array of parts or an object on some. */
    val content: JsonElement? = null,
    val timestamp: Double = 0.0,
    @SerialName("tool_calls") val toolCalls: List<ToolCallRow>? = null,
    @SerialName("tool_call_id") val toolCallId: String? = null,
    @SerialName("tool_name") val toolName: String? = null,
    val reasoning: String? = null,
    @SerialName("reasoning_content") val reasoningContent: String? = null,
    @SerialName("finish_reason") val finishReason: String? = null,
    @SerialName("display_kind") val displayKind: String? = null,
    /** When present, shown instead of [content]. */
    @SerialName("display_content") val displayContent: String? = null,
    @SerialName("display_reasoning") val displayReasoning: String? = null,
    @SerialName("display_commentary") val displayCommentary: List<String>? = null,
    /** `{call_id: [{text, ...}]}`: readable labels for connector tools. */
    @SerialName("tool_call_labels") val toolCallLabels: JsonObject? = null,
)

@Serializable
class ToolCallRow(
    val id: String = "",
    val function: ToolFunction = ToolFunction(),
)

@Serializable
class ToolFunction(
    val name: String = "",
    /** JSON text. */
    val arguments: JsonElement? = null,
)

/**
 * Whether these rows stop inside a turn. Hermes stores a turn's rows while it runs (the user's
 * message, then each step with its tool calls and their results), and a turn that ended has a
 * reply without tool calls last. A turn that was stopped half-way can look the same for good.
 */
fun stopsInsideATurn(rows: Collection<MessageRow>): Boolean {
    val last = rows.maxByOrNull { it.id } ?: return false
    return when (last.role) {
        // Stored as the user's, and nothing answers them.
        "user" -> last.displayKind != "model_switch" && last.displayKind != "personality_switch"
        "tool" -> true
        "assistant" -> !last.toolCalls.isNullOrEmpty()
        else -> false
    }
}

/** `GET /api/sessions/{id}/messages`. Rows are oldest first, whatever the paging order. */
@Serializable
class MessagePage(
    /** The resolved id, which may differ from the one asked for. Use it for the next page. */
    @SerialName("session_id") val sessionId: String = "",
    val messages: List<MessageRow> = emptyList(),
)

/** Reads a flag the server sends as `true`/`false` on some routes and `1`/`0` on others. */
object FlagSerializer : KSerializer<Boolean> {
    override val descriptor: SerialDescriptor = Boolean.serializer().descriptor

    override fun deserialize(decoder: Decoder): Boolean {
        val element = (decoder as? JsonDecoder)?.decodeJsonElement() ?: return decoder.decodeBoolean()
        val primitive = element as? JsonPrimitive ?: return false
        return primitive.booleanOrNull ?: ((primitive.intOrNull ?: 0) != 0)
    }

    override fun serialize(encoder: Encoder, value: Boolean) = encoder.encodeBoolean(value)
}
