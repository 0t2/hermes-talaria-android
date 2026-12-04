package me.zerot2.talaria.ui

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.edit
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

@Serializable
internal data class ModelChoice(val provider: String, val model: String)

@Serializable
internal data class ModelChoices(
    val favorites: List<ModelChoice> = emptyList(),
    val recent: List<ModelChoice> = emptyList(),
    val hidden: Set<ModelChoice> = emptySet(),
)

internal class ModelChoiceStore(context: Context, private val scope: String?) {
    private val storage = context.getSharedPreferences("model-choices", Context.MODE_PRIVATE)
    var choices by mutableStateOf(read())
        private set

    private fun read(): ModelChoices {
        val stored = scope?.let { storage.getString(it, null) } ?: return ModelChoices()
        return try {
            Json.decodeFromString(stored)
        } catch (_: SerializationException) {
            ModelChoices()
        }
    }

    fun change(update: (ModelChoices) -> ModelChoices) {
        choices = update(if (scope == null) choices else read())
        scope?.let { storage.edit { putString(it, Json.encodeToString(choices)) } }
    }

    fun selected(choice: ModelChoice) = change { state ->
        state.copy(recent = (listOf(choice) + state.recent.filterNot { it == choice }).take(12))
    }
}
