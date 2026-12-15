package me.zerot2.talaria.ui

import me.zerot2.talaria.ui.theme.Spacing
import me.zerot2.talaria.auth.HermesException
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import me.zerot2.talaria.ui.components.AppListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import me.zerot2.talaria.ui.components.AppBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import me.zerot2.talaria.ui.files.LocalFiles
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import me.zerot2.talaria.R
import me.zerot2.talaria.chat.ModelCapability
import me.zerot2.talaria.chat.ModelOptions
import me.zerot2.talaria.chat.REPLY_SPEEDS
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow

/** What a model picker shows. */
data class ModelPickerState(
    /** Null while the list is being read. */
    val options: ModelOptions? = null,
    val error: Throwable? = null,
    /** The pick in effect, as provider id and model id. */
    val provider: String = "",
    val model: String = "",
    /** A pick is being applied. */
    val busy: Boolean = false,
    /** The server wants consent before applying this pick. */
    val confirm: PendingModelPick? = null,
    /** The profile's default thinking level, when this picker can change it. */
    val reasoning: String? = null,
    /** The profile's default reply speed, one of [REPLY_SPEEDS], when this picker can change it. */
    val speed: String? = null,
)

class PendingModelPick(val provider: String, val model: String, val message: String)

/** Thinking levels the server understands, weakest first. `none` turns thinking off. */
val REASONING_LEVELS = listOf("none", "minimal", "low", "medium", "high", "xhigh", "max", "ultra")

internal fun reasoningChoices(capability: ModelCapability?, current: String): List<String> {
    val offered = capability?.reasoningEfforts.orEmpty().ifEmpty { REASONING_LEVELS }
    val choices = offered.filter { it != "none" || capability?.canDisableReasoning != false }
    return if (current.isNotEmpty() && current !in choices) choices + current else choices
}

@Composable
fun reasoningLabel(level: String): String = stringResource(
    when (level) {
        "none" -> R.string.reasoning_none
        "minimal" -> R.string.reasoning_minimal
        "low" -> R.string.reasoning_low
        "medium" -> R.string.reasoning_medium
        "high" -> R.string.reasoning_high
        "xhigh" -> R.string.reasoning_xhigh
        "max" -> R.string.reasoning_max
        "ultra" -> R.string.reasoning_ultra
        else -> R.string.reasoning_default
    },
)

@Composable
fun speedLabel(speed: String): String = stringResource(
    when (speed) {
        "" -> R.string.reasoning_default
        "fast" -> R.string.speed_fast
        "ultrafast" -> R.string.speed_ultrafast
        "auto" -> R.string.speed_auto
        "cold" -> R.string.speed_cold
        else -> R.string.speed_normal
    },
)

/**
 * A bottom sheet for picking a model, grouped by provider, optionally with the thinking level and reply speed.
 *
 * @param reasoning the thinking level in effect, or null to leave the control out
 * @param speed the reply speed in effect, or null to leave the control out
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ModelSheet(
    title: String,
    state: ModelPickerState,
    onApply: (provider: String, model: String, confirmed: Boolean, onApplied: () -> Unit) -> Unit,
    onCancelConfirm: () -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit,
    reasoning: String? = state.reasoning,
    onReasoning: (String) -> Unit = {},
    speed: String? = state.speed,
    onSpeed: (String) -> Unit = {},
    /** Opens the providers of the profile this sheet is for, to add the key a pick was refused for. Null where there is nowhere to go. */
    onAddKey: (() -> Unit)? = null,
) {
    val context = LocalContext.current.applicationContext
    val scope = LocalFiles.current?.scope?.takeIf(String::isNotEmpty)
    val store = remember(context, scope) { ModelChoiceStore(context, scope) }
    var query by rememberSaveable { mutableStateOf("") }
    var showHidden by rememberSaveable { mutableStateOf(false) }
    fun apply(provider: String, model: String, confirmed: Boolean = false) {
        onApply(provider, model, confirmed) { store.selected(ModelChoice(provider, model)) }
    }
    AppBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Text(title, modifier = Modifier.padding(horizontal = Spacing.extraLarge, vertical = Spacing.small), style = MaterialTheme.typography.titleLarge)
        val options = state.options
        when {
            options == null && state.error != null -> Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(Spacing.extraLarge),
                verticalArrangement = Arrangement.spacedBy(Spacing.medium),
            ) {
                Text(errorText(state.error), color = MaterialTheme.colorScheme.error)
                Button(onClick = onRetry) { Text(stringResource(R.string.action_retry)) }
            }
            options == null -> Box(Modifier.fillMaxWidth().padding(Spacing.roomy), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            else -> {
                val current = ModelChoice(options.pickerProvider(state.provider, state.model), state.model)
                val providerNames = options.providers.associate { it.slug to it.name.ifBlank { it.slug } }
                val capability = options.providers.firstOrNull { it.slug == current.provider }?.capabilities?.get(current.model)
                val listState = rememberLazyListState()
                val currentGroup = "provider:${current.provider}"
                val currentKey = "$currentGroup:${current.model}"
                var positionedModel by rememberSaveable { mutableStateOf<String?>(null) }
                var expanded by rememberSaveable(currentGroup) { mutableStateOf(listOf(currentGroup)) }
                val providers = options.providers.associate { provider ->
                    provider.slug to provider.models.map { ModelChoice(provider.slug, it) }
                }.toMutableMap()
                if (current.model.isNotBlank() && current !in providers[current.provider].orEmpty()) {
                    providers[current.provider] = listOf(current) + providers[current.provider].orEmpty()
                }
                val search = query.trim()
                val visible = providers.mapValues { (provider, models) ->
                    models.filter { model ->
                        (model == current || showHidden || model !in store.choices.hidden) &&
                            (model.model.contains(search, ignoreCase = true) || provider.contains(search, ignoreCase = true) ||
                                providerNames[provider].orEmpty().contains(search, ignoreCase = true))
                    }
                }
                val groups = buildList {
                    if (search.isEmpty() && !showHidden) {
                        val favorites = store.choices.favorites.filter { it in visible[it.provider].orEmpty() }
                        val recent = store.choices.recent.filter { it !in favorites && it in visible[it.provider].orEmpty() }
                        if (favorites.isNotEmpty()) add(ModelGroup("favorites", stringResource(R.string.model_favorites), favorites, showProvider = true))
                        if (recent.isNotEmpty()) add(ModelGroup("recent", stringResource(R.string.model_recents), recent, showProvider = true))
                    }
                    for ((provider, models) in visible) {
                        if (models.isEmpty()) continue
                        val label = providerNames[provider] ?: provider.ifBlank { stringResource(R.string.model_action) }
                        add(ModelGroup("provider:$provider", label, models))
                    }
                }
                fun isExpanded(group: ModelGroup) = search.isNotEmpty() || showHidden || group.key in expanded
                fun groupStart(index: Int) = groups.take(index).sumOf { 1 + if (isExpanded(it)) it.models.size else 0 }
                LaunchedEffect(search, showHidden) {
                    if (search.isNotEmpty() || showHidden) listState.scrollToItem(0)
                }
                LaunchedEffect(listState, current, groups) {
                    if (positionedModel != currentKey && current.model.isNotBlank() && search.isEmpty() && !showHidden) {
                        val groupIndex = groups.indexOfFirst { it.key == currentGroup }
                        val group = groups.getOrNull(groupIndex)
                        val modelIndex = group?.models?.indexOf(current) ?: -1
                        if (group != null && modelIndex >= 0 && isExpanded(group)) {
                            listState.scrollToItem(groupStart(groupIndex) + 1 + modelIndex)
                            positionedModel = currentKey
                        }
                    }
                }
                val showReasoning = reasoning != null && capability?.reasoning != false
                // A speed set earlier stays visible on a model without the tier, so it can be put back.
                val showSpeed = speed != null && (capability?.fast == true || speed != "normal")
                if (showReasoning || showSpeed) {
                    FlowRow(Modifier.padding(horizontal = Spacing.medium)) {
                        if (showReasoning) {
                            val level = reasoning.orEmpty()
                            ReasoningPicker(level, state.busy, reasoningChoices(capability, level), onReasoning)
                        }
                        if (showSpeed) {
                            SpeedPicker(speed.orEmpty(), state.busy, capability?.ultrafast == true, onSpeed)
                        }
                    }
                }
                state.error?.let { error ->
                    Text(
                        text = errorText(error),
                        modifier = Modifier.padding(horizontal = Spacing.extraLarge, vertical = Spacing.small),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                OutlinedTextField(
                    query, { query = it }, singleLine = true,
                    label = { Text(stringResource(R.string.model_picker_search)) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.extraLarge),
                )
                if (store.choices.hidden.isNotEmpty() || showHidden) {
                    FilterChip(showHidden, { showHidden = !showHidden }, label = { Text(stringResource(R.string.model_show_hidden)) },
                        modifier = Modifier.padding(horizontal = Spacing.extraLarge))
                }
                LazyColumn(Modifier.weight(1f, fill = false), state = listState) {
                    for ((index, group) in groups.withIndex()) {
                        val open = isExpanded(group)
                        item(key = group.key) {
                            ModelGroupHeader(group.label, open, canToggle = search.isEmpty() && !showHidden) {
                                expanded = if (open) expanded - group.key else expanded + group.key
                                if (!open) listState.requestScrollToItem(groupStart(index))
                            }
                        }
                        if (open) {
                            items(group.models.distinctBy { it.provider to it.model }, key = { "${group.key}:${it.provider}:${it.model}" }) { choice ->
                                val subtitle = if (group.showProvider) providerNames[choice.provider].orEmpty() else ""
                                ModelChoiceRow(choice, selected = choice == current, busy = state.busy, store = store, subtitle = subtitle) { apply(choice.provider, choice.model) }
                            }
                        }
                    }
                    if (groups.isEmpty()) {
                        item(key = "empty") {
                            val message = if (providers.values.all { it.isEmpty() }) R.string.model_none else R.string.model_no_matches
                            Text(stringResource(message), modifier = Modifier.padding(Spacing.extraLarge))
                        }
                    }
                    val lacksKey = (state.error as? HermesException.Server)?.status == 400 || options.providers.all { it.models.isEmpty() }
                    if (onAddKey != null && lacksKey) {
                        item(key = "add-key") {
                            TextButton(onClick = onAddKey, modifier = Modifier.padding(horizontal = Spacing.medium)) {
                                Text(stringResource(R.string.providers_add_key))
                            }
                        }
                    }
                }
            }
        }
    }
    state.confirm?.let { pick ->
        AlertDialog(
            onDismissRequest = onCancelConfirm,
            title = { Text(pick.model) },
            text = { Text(pick.message.ifBlank { stringResource(R.string.model_confirm_default) }) },
            confirmButton = { TextButton(onClick = { apply(pick.provider, pick.model, confirmed = true) }) { Text(stringResource(R.string.model_confirm_use)) } },
            dismissButton = { TextButton(onClick = onCancelConfirm) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

private data class ModelGroup(val key: String, val label: String, val models: List<ModelChoice>, val showProvider: Boolean = false)

@Composable
private fun ModelGroupHeader(label: String, expanded: Boolean, canToggle: Boolean, onToggle: () -> Unit) {
    val action = stringResource(if (expanded) R.string.action_collapse else R.string.action_expand)
    Row(
        Modifier.fillMaxWidth()
            .then(if (canToggle) Modifier.clickable(onClickLabel = action, role = Role.Button, onClick = onToggle) else Modifier)
            .heightIn(min = 48.dp).padding(horizontal = Spacing.extraLarge),
        horizontalArrangement = Arrangement.spacedBy(Spacing.small), verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        if (canToggle) {
            Icon(painterResource(R.drawable.ic_expand), null, Modifier.rotate(if (expanded) 180f else 0f))
        }
    }
}

@Composable
private fun ReasoningPicker(level: String, busy: Boolean, choices: List<String>, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(enabled = !busy, onClick = { open = true }) {
            Text("${stringResource(R.string.reasoning_title)} · ${reasoningLabel(level)}")
            Icon(painterResource(R.drawable.ic_expand), null)
        }
        DropdownMenu(open, { open = false }) {
            for (choice in choices) {
                DropdownMenuItem(
                    text = { Text(reasoningLabel(choice)) },
                    leadingIcon = { RadioButton(selected = choice == level, onClick = null) },
                    onClick = {
                        open = false
                        if (choice != level) onPick(choice)
                    },
                )
            }
        }
    }
}

@Composable
private fun SpeedPicker(speed: String, busy: Boolean, offersUltrafast: Boolean, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(enabled = !busy, onClick = { open = true }) {
            Text("${stringResource(R.string.speed_title)} · ${speedLabel(speed)}")
            Icon(painterResource(R.drawable.ic_expand), null)
        }
        DropdownMenu(open, { open = false }) {
            for (choice in REPLY_SPEEDS) {
                if (choice == "ultrafast" && !offersUltrafast && speed != choice) continue
                DropdownMenuItem(
                    text = { Text(speedLabel(choice)) },
                    leadingIcon = { RadioButton(selected = choice == speed, onClick = null) },
                    onClick = {
                        open = false
                        if (choice != speed) onPick(choice)
                    },
                )
            }
        }
    }
}

@Composable
private fun ModelChoiceRow(
    choice: ModelChoice,
    selected: Boolean,
    busy: Boolean,
    store: ModelChoiceStore,
    subtitle: String = "",
    onPick: () -> Unit,
) {
    val hidden = choice in store.choices.hidden
    val starred = choice in store.choices.favorites
    val starAction = stringResource(if (starred) R.string.model_unfavorite else R.string.model_favorite)
    var menu by remember { mutableStateOf(false) }
    AppListItem(
        modifier = Modifier
            .then(if (!busy && !selected && !hidden) Modifier.clickable(onClick = onPick) else Modifier)
            .padding(horizontal = Spacing.small),
        headlineContent = { Text(choice.model) },
        supportingContent = subtitle.takeIf(String::isNotBlank)?.let { { Text(it) } },
        leadingContent = { RadioButton(selected = selected, onClick = null) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconToggleButton(
                    checked = starred,
                    onCheckedChange = { favorite ->
                        store.change {
                            val favorites = if (favorite) it.favorites + choice else it.favorites - choice
                            it.copy(favorites = favorites.distinct())
                        }
                    },
                    modifier = Modifier.semantics { contentDescription = starAction },
                ) {
                    Icon(
                        painterResource(if (starred) R.drawable.ic_star_filled else R.drawable.ic_star_outline),
                        contentDescription = null,
                        tint = if (starred) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Box {
                    IconButton(onClick = { menu = true }) {
                        Icon(painterResource(R.drawable.ic_more), stringResource(R.string.action_more))
                    }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(
                            text = { Text(stringResource(if (hidden) R.string.model_show else R.string.model_hide)) },
                            onClick = {
                                menu = false
                                store.change { it.copy(hidden = if (hidden) it.hidden - choice else it.hidden + choice) }
                            },
                        )
                    }
                }
            }
        },
    )
}
