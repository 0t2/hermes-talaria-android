package me.zerot2.talaria.ui.transcript

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import kotlinx.serialization.json.*
import me.zerot2.talaria.R
import me.zerot2.talaria.chat.SetupRequest
import me.zerot2.talaria.ui.SECURE_DIALOG

@Composable
internal fun OnboardingCard(request: SetupRequest, send: (JsonObject) -> Unit) = key(request.id) {
    var open by remember { mutableStateOf(false) }
    val question = request.question.ifBlank { stringResource(R.string.parity_onboarding) }
    TextButton(onClick = { open = true }) { Text(question) }
    if (open) {
        var text by remember { mutableStateOf("") }
        var selected by remember { mutableStateOf(emptySet<String>()) }
        val many = request.beat in setOf("connectors", "plugins")
        val options = remember(request) {
            when (request.beat) {
                "theme" -> listOf("system" to "system", "light" to "light", "dark" to "dark")
                "connectors", "plugins" -> {
                    val field = if (request.beat == "connectors") "suggested" else "plugins"
                    (request.card[field] as? JsonArray).orEmpty().filterIsInstance<JsonPrimitive>().map { it.content to it.content }
                }
                else -> (request.card["options"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().mapNotNull {
                    val id = (it["id"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                    id to ((it["label"] as? JsonPrimitive)?.contentOrNull ?: id)
                }
            }
        }
        AlertDialog(onDismissRequest = { open = false }, properties = SECURE_DIALOG, title = { Text(question) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                if (request.beat == "name") OutlinedTextField(text, { text = it }, singleLine = true,
                    label = { Text(stringResource(R.string.parity_f_name)) })
                options.forEach { (id, label) ->
                    FilterChip(selected = id in selected, onClick = {
                        selected = when {
                            !many -> setOf(id)
                            id in selected -> selected - id
                            else -> selected + id
                        }
                    }, label = { Text(label) })
                }
            } }, confirmButton = { TextButton(enabled = text.isNotBlank() || selected.isNotEmpty() || many, onClick = {
                val result = buildJsonObject {
                    when (request.beat) {
                        "name" -> put("name", text.trim())
                        "theme" -> put("mode", selected.single())
                        "connectors" -> put("connected", JsonArray(selected.map(::JsonPrimitive)))
                        "plugins" -> put("installed", JsonArray(selected.map(::JsonPrimitive)))
                        else -> put(request.beat, selected.single())
                    }
                }
                open = false
                send(buildJsonObject { put("answer", result) })
            }) { Text(stringResource(R.string.clarify_submit)) } },
            dismissButton = { TextButton(onClick = { open = false; send(buildJsonObject {}) }) { Text(stringResource(R.string.clarify_skip)) } })
    }
}
