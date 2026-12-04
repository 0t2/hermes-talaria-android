package me.zerot2.talaria.ui.more

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.launch
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.ops.Blueprint
import me.zerot2.talaria.ops.Blueprints
import me.zerot2.talaria.ui.components.AppListItem
import me.zerot2.talaria.ui.components.BackBar
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.ui.theme.Spacing

@Composable
internal fun BlueprintScreen(api: Blueprints, onBack: () -> Unit) {
    var catalog by remember(api) { mutableStateOf<List<Blueprint>?>(null) }
    var failure by remember(api) { mutableStateOf<HermesException?>(null) }
    var selected by remember(api) { mutableStateOf<Blueprint?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var sending by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(api, attempt) {
        failure = null
        try { catalog = api.list() } catch (e: HermesException) { failure = e }
    }
    Scaffold(topBar = { BackBar(selected?.title ?: stringResource(R.string.cron_templates), onBack) }) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(Spacing.large),
            verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
            failure?.let {
                Text(errorText(it), color = MaterialTheme.colorScheme.error)
                if (selected == null) TextButton(onClick = { attempt++ }) { Text(stringResource(R.string.action_retry)) }
            }
            val template = selected
            if (template == null) {
                if (catalog == null && failure == null) CircularProgressIndicator()
                if (catalog?.isEmpty() == true) Text(stringResource(R.string.cron_templates_empty))
                catalog.orEmpty().forEach { entry ->
                    AppListItem(headlineContent = { Text(entry.title) }, supportingContent = { Text(entry.description) },
                        modifier = Modifier.clickable { selected = entry })
                }
            } else key(template.key) {
                val values = remember { mutableStateMapOf<String, String>().apply {
                    template.fields.forEach { put(it.name, it.initial) }
                } }
                Text(template.description)
                template.fields.forEach { field ->
                    val value = values[field.name].orEmpty()
                    if (field.options.isEmpty() || !field.strict) {
                        OutlinedTextField(value, { values[field.name] = it }, label = { Text(field.label) },
                            supportingText = { Text(field.help) }, modifier = Modifier.fillMaxWidth())
                    } else Text(field.label)
                    if (field.options.isNotEmpty()) {
                        var open by remember { mutableStateOf(false) }
                        Box {
                            OutlinedButton(onClick = { open = true }) { Text(value.ifBlank { field.label }) }
                            DropdownMenu(open, { open = false }) {
                                field.options.forEach { option -> DropdownMenuItem(text = { Text(option) }, onClick = {
                                    values[field.name] = option
                                    open = false
                                }) }
                            }
                        }
                    }
                }
                Button(enabled = !sending && template.fields.all { it.optional || !values[it.name].isNullOrBlank() },
                    onClick = {
                        sending = true
                        failure = null
                        scope.launch {
                            try { api.create(template, values.toMap()); onBack() }
                            catch (e: HermesException) { failure = e }
                            finally { sending = false }
                        }
                    }) { Text(stringResource(R.string.cron_new)) }
            }
        }
    }
}
