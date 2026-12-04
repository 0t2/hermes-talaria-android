package me.zerot2.talaria.ui.management

import android.content.ActivityNotFoundException
import android.content.Intent
import androidx.core.net.toUri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.delay
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.serialization.json.*
import me.zerot2.talaria.R
import me.zerot2.talaria.management.*
import me.zerot2.talaria.ui.SECURE_DIALOG
import me.zerot2.talaria.ui.SecureWindow
import me.zerot2.talaria.ui.components.AppListItem
import me.zerot2.talaria.ui.components.BackBar
import me.zerot2.talaria.ui.components.SettingsRow
import me.zerot2.talaria.ui.components.SettingsGroup
import me.zerot2.talaria.management.ManagementGroup
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.ui.theme.Spacing

@Composable
internal fun ManagementIndex(open: (ManagementArea) -> Unit, onBack: () -> Unit) {
    Scaffold(topBar = { BackBar(stringResource(R.string.native_admin), onBack) }) { padding ->
        LazyColumn(Modifier.padding(padding)) {
            items(ManagementGroup.entries.toList(), key = { it.name }) { group ->
                SettingsGroup(stringResource(group.label)) {
                    for (area in ManagementArea.entries.filter { it.group == group }) {
                        SettingsRow(stringResource(area.label), summary = stringResource(area.about)) { open(area) }
                    }
                }
            }
            item { Spacer(Modifier.height(Spacing.extraLarge)) }
        }
    }
}

@Composable
internal fun ManagementScreen(
    area: ManagementArea, service: Management, folder: String? = null, extras: @Composable (JsonElement?, (JsonElement) -> Unit) -> Unit, onBack: () -> Unit, openChat: (String, String, String?) -> Unit,
) = key(area, service) {
    var editing by remember { mutableStateOf<Operation?>(null) }
    var last by remember { mutableStateOf<Operation?>(null) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<JsonElement?>(null) }
    var failure by remember { mutableStateOf<Exception?>(null) }
    var defaults by remember { mutableStateOf(if (folder != null) mapOf("path" to folder) else emptyMap()) }
    var roomSnapshot by remember { mutableStateOf<JsonObject?>(null) }
    var drafts by remember { mutableStateOf<me.zerot2.talaria.management.PetDrafts?>(null) }
    var stopPet by remember { mutableStateOf<(suspend (String) -> Unit)?>(null) }
    var stopping by remember { mutableStateOf(false) }
    var stopError by remember { mutableStateOf<Exception?>(null) }
    val operations = if (area == ManagementArea.Rooms) advertisedRoomOperations(roomSnapshot) else area.operations
    val scope = rememberCoroutineScope()
    fun run(operation: Operation, values: Map<String, String>, openRoomList: Boolean = false) {
        if (!busy) {
            busy = true
            last = operation
            drafts = null
            stopPet = null
            stopping = false
            stopError = null
            result = null
            failure = null
            scope.launch {
                try {
                    if (operation == roomDiscovery) roomSnapshot = null
                    val data = service.execute(operation, values) { frame, stop ->
                        stopPet = stop
                        drafts = me.zerot2.talaria.management.PetDrafts.receive(drafts, frame)
                    }
                    if (operation == roomDiscovery) roomSnapshot = data as? JsonObject
                    val initialList = if (openRoomList) advertisedRoomOperations(roomSnapshot).find { it.route == "groups.list" } else null
                    if (initialList == null) result = data else {
                        last = initialList
                        result = service.execute(initialList, emptyMap())
                    }
                }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { failure = e }
                finally { busy = false }
            }
        }
    }
    LaunchedEffect(Unit) {
        val first = if (area == ManagementArea.Rooms) roomDiscovery else area.operations.first()
        if (area == ManagementArea.Git || first.fields.any { it.required && it.initial.isBlank() }) editing = first else run(first, emptyMap(), openRoomList = area == ManagementArea.Rooms)
    }
    if (last?.protectWindow == true) SecureWindow()
    val changed = managementEvents(area)
    var invalidated by remember { mutableStateOf(false) }
    var update by remember { mutableStateOf<JsonObject?>(null) }
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(service, changed, owner) {
        if (changed.isNotEmpty()) owner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            service.eventUpdates(changed).retryWhen { cause, attempt ->
                if (cause is CancellationException) throw cause
                delay((attempt + 1).coerceAtMost(5) * 2000)
                true
            }.collect { frame ->
                val details = managementUpdate(service.profile, result as? JsonObject, frame) ?: return@collect
                invalidated = true
                update = details.takeIf { it.isNotEmpty() }
            }
        }
    }
    val profile = service.profile ?: stringResource(R.string.native_profile_current)
    Scaffold(topBar = { BackBar(stringResource(area.label), onBack) }) { padding ->
        LazyColumn(Modifier.padding(padding), contentPadding = PaddingValues(Spacing.large),
            verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
            item { OperationMenu(operations, last?.label ?: area.label, enabled = !busy) { editing = it } }
            item { Text(if (last?.hostWide == true) stringResource(R.string.native_host_scope) else
                stringResource(R.string.native_profile_scope, profile), style = MaterialTheme.typography.labelMedium) }
            if (invalidated) item {
                update?.let { ResultNode("", it, depth = 0, openChat = null) }
                TextButton(enabled = !busy, onClick = {
                    invalidated = false
                    val read = if (area == ManagementArea.Pets) area.operations.single { it.route == "pet.generate.status" }
                        else area.operations.first()
                    if (read.fields.any { it.required && it.initial.isBlank() }) editing = read else run(read, emptyMap())
                }) { Text(stringResource(R.string.parity_updated)) }
            }
            item { extras(result) { result = it } }
            if (busy) {
                item { CircularProgressIndicator() }
                drafts?.let { job ->
                    item { Text(stringResource(R.string.pet_draft_progress, job.token, job.images.size, job.count)) }
                    item {
                        TextButton(enabled = !stopping, onClick = {
                            val stop = stopPet ?: return@TextButton
                            stopping = true
                            stopError = null
                            scope.launch {
                                try { stop(job.token) }
                                catch (e: CancellationException) { throw e }
                                catch (e: Exception) {
                                    if (drafts?.token == job.token) {
                                        stopping = false
                                        stopError = e
                                    }
                                }
                            }
                        }) { Text(stringResource(if (stopping) R.string.group_stop_requested else R.string.action_stop)) }
                        stopError?.let { Text(errorText(it), color = MaterialTheme.colorScheme.error) }
                    }
                    for ((index, uri) in job.images.toSortedMap()) item(key = "draft:$index") {
                        Text(stringResource(R.string.pet_candidate, index + 1))
                        GeneratedImagePreview(uri, R.string.parity_preview_companion)
                    }
                }
            }
            failure?.let { e -> item {
                Text(if (last?.protectWindow == true) stringResource(R.string.native_sensitive_error) else errorText(e),
                    color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { editing = last }) { Text(stringResource(R.string.action_retry)) }
            } }
            result?.let { data -> item {
                key(data, last) {
                    if (last?.route == "/api/git/status" && data == JsonNull) Text(stringResource(R.string.git_no_repository))
                    else if (data == JsonNull || data == JsonObject(emptyMap())) Text(stringResource(R.string.native_completed))
                    else ResultNode("", data, depth = 0, openChat = if (area in setOf(ManagementArea.Projects, ManagementArea.Library) || last?.route == "onboarding.start") openChat else null)
                }
            } }
        }
    }
    editing?.let { op ->
        if (op.route == "display.install") DisplayInstallDialog(service, { editing = null }) {
            last = op
            result = it
            failure = null
            editing = null
        } else OperationDialog(op, profile, result.takeUnless { last?.protectWindow == true && !op.protectWindow }, defaults = defaults, onDismiss = { editing = null }) { values ->
            if (area == ManagementArea.Git) values["path"]?.let { defaults = mapOf("path" to it) }
            if (area == ManagementArea.Models && "repo" in values) defaults = mapOf("repo" to values.getValue("repo"))
            editing = null
            run(op, values)
        }
    }
}

@Composable
internal fun OperationMenu(operations: List<Operation>, label: Int, enabled: Boolean, onChoose: (Operation) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { expanded = true }, enabled = enabled) {
            Text(stringResource(label))
            Text(" ▾")
        }
        DropdownMenu(expanded, { expanded = false }) {
            var filter by remember { mutableStateOf("") }
            if (operations.size > 12) OutlinedTextField(filter, { filter = it }, singleLine = true,
                label = { Text(stringResource(R.string.parity_search)) })
            operations.filter { stringResource(it.label).contains(filter, ignoreCase = true) }.forEach { operation ->
                DropdownMenuItem(text = { Text(stringResource(operation.label)) }, onClick = {
                    expanded = false
                    onChoose(operation)
                })
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun OperationDialog(
    operation: Operation, profile: String, previous: JsonElement?, defaults: Map<String, String>, onDismiss: () -> Unit, submit: (Map<String, String>) -> Unit,
) {
    val values = remember(operation) { mutableStateMapOf<String, String>().apply {
        operation.fields.forEach { put(it.key, defaults[it.key] ?: it.initial) }
    } }
    val secure = operation.protectWindow
    AlertDialog(onDismissRequest = onDismiss, properties = if (secure) SECURE_DIALOG else DialogProperties(),
        title = { Text(stringResource(operation.label)) },
        text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
            Text(if (operation.hostWide) stringResource(R.string.native_host_scope) else stringResource(R.string.native_profile_scope, profile))
            if (operation.label == R.string.git_commit) Text(stringResource(R.string.git_commit_scope))
            operation.fields.forEach { field ->
                val value = values[field.key].orEmpty()
                val label = stringResource(field.label)
                val invalid = remember(field, value) { value.isNotBlank() && runCatching { field.value(value) }.isFailure }
                val choices = remember(field, previous) {
                    field.options.ifEmpty {
                        when {
                            field.sensitive -> emptyList()
                            field.label == R.string.git_repository_path -> emptyList()
                            field.label == R.string.git_file_path -> suggestedValues(previous, "path")
                            field.label == R.string.model_paths -> modelFileGroups(previous)
                            else -> suggestedValues(previous, field.key)
                        }
                    }
                }
                when {
                    operation.route == "profiles.set_asset" && field.key == "data" ->
                        ProfileImagePicker(value.isNotEmpty()) { values[field.key] = it }
                    field.type == Input.Boolean && !field.required -> Column {
                        Text(label)
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                            listOf("" to R.string.parity_default, "true" to R.string.parity_yes, "false" to R.string.parity_no).forEach { (choice, title) ->
                                FilterChip(selected = choice == value, onClick = { values[field.key] = choice },
                                    label = { Text(stringResource(title)) })
                            }
                        }
                    }
                    field.type == Input.Boolean -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(value == "true", { values[field.key] = it.toString() })
                        Text(label)
                    }
                    else -> {
                        if (field.options.isEmpty()) OutlinedTextField(value, { values[field.key] = it },
                            label = { Text(label) }, modifier = Modifier.fillMaxWidth(), isError = invalid,
                            keyboardOptions = when {
                                field.sensitive -> KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false)
                                field.type == Input.Integer -> KeyboardOptions(keyboardType = KeyboardType.Number)
                                else -> KeyboardOptions.Default
                            },
                            visualTransformation = if (field.sensitive) PasswordVisualTransformation() else VisualTransformation.None,
                            supportingText = if (invalid) ({ Text(stringResource(R.string.native_field_invalid)) }) else when (field.type) {
                                Input.Object, Input.SecretObject -> ({ Text(stringResource(R.string.parity_json_object)) })
                                Input.Array -> ({ Text(stringResource(R.string.parity_json_array)) })
                                Input.Integers, Input.Lines -> ({ Text(stringResource(R.string.native_form_lines)) })
                                Input.Properties, Input.SecretProperties -> ({ Text(stringResource(R.string.native_form_properties)) })
                                Input.Records -> ({ Text(stringResource(R.string.native_form_records)) })
                                else -> null
                            })
                        if (choices.isNotEmpty()) {
                            var open by remember { mutableStateOf(false) }
                            Box {
                                OutlinedButton(onClick = { open = true }) { Text(if (value.isBlank()) label else "$label · $value") }
                                DropdownMenu(open, { open = false }) { choices.forEach { option ->
                                    DropdownMenuItem(text = { Text(option) }, onClick = { values[field.key] = option; open = false })
                                } }
                            }
                        }
                    }
                }
            }
        } },
        confirmButton = { Button(enabled = runCatching { operation.prepare(values, null) }.isSuccess,
            onClick = { submit(values.toMap()) }) { Text(stringResource(operation.label)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } })
}

/** Each option represents one complete quantization, including all shards in server order. */
internal fun modelFileGroups(data: JsonElement?): List<String> {
    val groups = (data as? JsonObject)?.get("files") as? JsonArray ?: return emptyList()
    return groups.mapNotNull { group ->
        val paths = (group as? JsonObject)?.get("paths") as? JsonArray ?: return@mapNotNull null
        val names = paths.map { (it as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null }
        names.takeIf { it.isNotEmpty() && it.all(String::isNotBlank) }?.joinToString("\n")
    }
}

/** Offer identifiers from the previous server response without keeping inputs from a form. */
internal fun suggestedValues(data: JsonElement?, field: String): List<String> {
    if (field == "expected_revision") {
        val layers = (data as? JsonObject)?.get("layers") as? JsonArray ?: return emptyList()
        val member = layers.filterIsInstance<JsonObject>().firstOrNull { (it["kind"] as? JsonPrimitive)?.content == "member" }
        return listOfNotNull((member?.get("revision") as? JsonPrimitive)?.contentOrNull)
    }
    val keys = when (field) {
        "session_key" -> setOf("session_id", "resolved_id")
        "task_id", "model_id", "project_id", "job_id", "pairing_id", "connection_id", "op_id" -> setOf(field, "id")
        "board" -> setOf("slug", "board")
        else -> setOf(field)
    }
    val found = linkedSetOf<String>()
    var visited = 0
    fun visit(node: JsonElement?, depth: Int) {
        if (depth > 8 || found.size >= 40 || ++visited > 1000) return
        when (node) {
            is JsonObject -> node.forEach { (k, v) ->
                if (k in setOf("secret", "password", "token", "env", "values")) return@forEach
                if (field == "session_key" && k == "id" && ("started_at" in node || "message_count" in node) && v is JsonPrimitive) found.add(v.content)
                else if (k in keys && v is JsonPrimitive && v.isString && v.content.length in 1..200) found.add(v.content)
                else if (v is JsonObject || v is JsonArray) visit(v, depth + 1)
            }
            is JsonArray -> node.take(150).forEach { visit(it, depth + 1) }
            else -> Unit
        }
    }
    visit(data, 0)
    return found.toList()
}

@Composable
internal fun ResultNode(label: String, node: JsonElement, depth: Int, openChat: ((String, String, String?) -> Unit)?) {
    val context = LocalContext.current
    if (node is JsonPrimitive) {
        if (node == JsonNull) return
        val value = node.content
        Column(Modifier.padding(vertical = 2.dp)) {
            if (label.isNotEmpty()) Text(label, style = MaterialTheme.typography.labelMedium)
            if (label == "qr_payload" && value.length in 1..2048) PairingQr(value)
            else if (label == "zipBase64") SaveCompanionArchive(value)
            else if (label in setOf("image_data", "dataUri") && value.startsWith("data:image/"))
                GeneratedImagePreview(value, if (label == "dataUri") R.string.parity_preview_companion else R.string.parity_generate_an_image)
            else SelectionContainer { Text(value, style = MaterialTheme.typography.bodyMedium) }
            if ((label.endsWith("url") || label in setOf("deep_link", "link")) && value.startsWith("https://") && value.none(Char::isWhitespace)) {
                TextButton(onClick = {
                    try { context.startActivity(Intent(Intent.ACTION_VIEW, value.toUri())) } catch (_: ActivityNotFoundException) {}
                }) { Text(stringResource(R.string.native_open_url)) }
            }
        }
        return
    }
    var expanded by remember { mutableStateOf(depth < 2) }
    var limit by remember { mutableIntStateOf(24) }
    val fields = when (node) {
        is JsonObject -> node.entries.take(limit).map { it.key to it.value }
        is JsonArray -> node.take(limit).mapIndexed { i, value ->
            val title = (value as? JsonObject)?.let { obj ->
                listOf("title", "label", "name", "id", "slug").firstNotNullOfOrNull { (obj[it] as? JsonPrimitive)?.contentOrNull }
            }
            (title ?: (i + 1).toString()) to value
        }
        else -> emptyList()
    }
    val total = when (node) { is JsonObject -> node.size; is JsonArray -> node.size; else -> 0 }
    Column(Modifier.padding(start = if (depth == 0) 0.dp else 8.dp)) {
        if (depth != 0) TextButton(onClick = { expanded = !expanded }) {
            Text("${if (expanded) "▾" else "▸"} $label ($total)")
        }
        if (expanded) {
            if (node is JsonObject && "spritesheetBase64" in node) CompanionAnimation(node)
            if (openChat != null && node is JsonObject &&
                (("title" in node && ("message_count" in node || "started_at" in node)) || ("stored_session_id" in node && "run_id" in node))) {
                val id = (node["stored_session_id"] as? JsonPrimitive)?.contentOrNull ?: (node["resolved_id"] as? JsonPrimitive)?.contentOrNull ?: (node["id"] as? JsonPrimitive)?.contentOrNull
                if (!id.isNullOrBlank()) TextButton(onClick = {
                    openChat(id, (node["title"] as? JsonPrimitive)?.contentOrNull.orEmpty(), (node["profile"] as? JsonPrimitive)?.contentOrNull)
                }) { Text(stringResource(R.string.native_open_chat)) }
            }
            fields.forEach { (name, value) -> if (name != "spritesheetBase64") ResultNode(name, value, depth + 1, openChat) }
            if (total > limit) TextButton(onClick = { limit += 48 }) { Text("… (+${total - limit})") }
        }
    }
}
