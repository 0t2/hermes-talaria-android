package me.zerot2.talaria.chat

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal data class PromptTimelineEntry(
    @SerialName("row_id") val row: Long,
    val preview: String = "",
    val timestamp: Double = 0.0,
)

@Serializable
internal data class PromptTimelinePage(
    val entries: List<PromptTimelineEntry> = emptyList(),
    val pagination: PromptTimelinePagination,
)

@Serializable
internal data class PromptTimelinePagination(
    @SerialName("has_more") val hasMore: Boolean = false,
    @SerialName("next_cursor") val cursor: Long? = null,
)
