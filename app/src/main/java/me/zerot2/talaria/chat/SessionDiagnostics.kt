package me.zerot2.talaria.chat

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
internal data class ContextBreakdown(
    val categories: List<Category>,
    @SerialName("context_files") val files: List<Source> = emptyList(),
) {
    @Serializable data class Category(val label: String, val tokens: Long)
    @Serializable data class Source(val path: String, val label: String, @SerialName("est_tokens") val tokens: Long, val status: String)
}

@Serializable
internal data class ProcessList(val processes: List<BackgroundProcess>)

@Serializable
internal data class BackgroundProcess(
    @SerialName("session_id") val id: String,
    val command: String = "",
    val status: String = "running",
    val cwd: String? = null,
    @SerialName("output_tail") val tail: String? = null,
)
