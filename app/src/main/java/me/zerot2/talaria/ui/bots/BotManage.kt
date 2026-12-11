package me.zerot2.talaria.ui.bots

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.selectable
import androidx.compose.ui.draw.clip
import me.zerot2.talaria.R
import me.zerot2.talaria.bots.BOT_COLORS
import me.zerot2.talaria.bots.isAutomaticColor
import me.zerot2.talaria.bots.botIdFrom
import me.zerot2.talaria.bots.isValidBotId
import me.zerot2.talaria.ui.ModelSheet
import me.zerot2.talaria.ui.components.AppListItem
import me.zerot2.talaria.ui.components.BackBar
import me.zerot2.talaria.ui.components.ModelRows
import me.zerot2.talaria.ui.components.SettingsRow
import me.zerot2.talaria.ui.components.SettingsCard
import me.zerot2.talaria.ui.components.SettingsGroup
import me.zerot2.talaria.ui.components.SettingsSwitchRow
import me.zerot2.talaria.ui.components.BotAvatar
import me.zerot2.talaria.ui.components.botColor
import me.zerot2.talaria.ui.components.chosenColor
import me.zerot2.talaria.ui.theme.AppStyle
import me.zerot2.talaria.ui.management.ProfileImagePicker
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.chat.ConfigIssue
import me.zerot2.talaria.ui.more.severityColor
import me.zerot2.talaria.ui.theme.Spacing

/**
 * What Hermes found wrong in the bot's config file when it started, as it reports it (Hermes
 * 1.0.0). Nothing at all when there is nothing, or when the server does not say.
 */
@Composable
private fun ConfigIssues(issues: List<ConfigIssue>) {
    if (issues.isEmpty()) return
    SettingsGroup(stringResource(R.string.bot_config_issues), caption = stringResource(R.string.bot_config_issues_about)) {
        for (issue in issues) {
            val color = severityColor(issue.severity)
            AppListItem(
                leadingContent = {
                    Icon(
                        painterResource(R.drawable.ic_error_outline),
                        contentDescription = stringResource(if (issue.isError) R.string.bot_config_error else R.string.bot_config_warning),
                        tint = color,
                    )
                },
                headlineContent = { Text(issue.message, color = if (issue.isError) color else androidx.compose.ui.graphics.Color.Unspecified) },
                supportingContent = issue.hint.takeIf { it.isNotBlank() }?.let { { Text(it) } },
            )
        }
    }
}

/**
 * Makes a bot, or manages one: its name, who it is told to be, its model, and the pages about
 * what it can do. A bot is a Hermes profile, and deleting one deletes that profile on the host.
 *
 * @param onProfilePage opens one of the profile pages (capabilities, providers, helper models, about) for this bot
 * @param onGone the bot was made or deleted
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BotManageScreen(viewModel: BotManageViewModel, onProfilePage: (BotPage) -> Unit, onGone: () -> Unit, onBack: () -> Unit) {
    LaunchedEffect(viewModel.finished) { if (viewModel.finished) onGone() }
    val profile = viewModel.profile
    var renaming by rememberSaveable { mutableStateOf(false) }
    var editingSoul by rememberSaveable { mutableStateOf(false) }
    var editingDescription by rememberSaveable { mutableStateOf(false) }
    var pickingColor by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refreshDefaultModel()
        viewModel.refreshConfigIssues()
    }
    Scaffold(topBar = { BackBar(stringResource(if (profile == null) R.string.bot_new else R.string.bot_details), onBack) }) { innerPadding ->
        Column(Modifier.padding(innerPadding).verticalScroll(rememberScrollState())) {
            if (profile == null) {
                NewBotForm(viewModel)
                return@Column
            }
            BotProfileHeader(viewModel, profile, onRename = { renaming = true })
            ConfigIssues(viewModel.configIssues)
            val model = viewModel.defaultModel
            val soul = viewModel.soul
            // The same groups, in the same order, as the Settings tab shows for the profile in use.
            SettingsGroup(stringResource(R.string.profile_title)) {
                SettingsRow(
                    title = stringResource(R.string.bot_personality),
                    summary = when {
                        soul == null -> stringResource(if (viewModel.busy) R.string.bot_setting_loading else R.string.bot_soul_read_failed)
                        else -> soul.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: stringResource(R.string.bot_personality_empty)
                    },
                    summaryMaxLines = 2,
                    enabled = !viewModel.busy,
                    onClick = { viewModel.editSoul { editingSoul = true } },
                )
                // The description Talaria web also edits, and the colour and hiding Hermes Desktop offers.
                // They need the roster read first.
                val details = viewModel.details
                val unread = when (details) {
                    null -> stringResource(R.string.bot_setting_loading)
                    false -> stringResource(R.string.bot_details_read_failed)
                    true -> null
                }
                val detailsAction: (() -> Unit) -> () -> Unit = { action -> { if (details == false) viewModel.readDetails() else action() } }
                SettingsRow(
                    title = stringResource(R.string.bot_description),
                    summary = unread ?: viewModel.description.ifBlank { stringResource(R.string.bot_description_empty) },
                    summaryMaxLines = 3,
                    enabled = !viewModel.busy && details != null,
                    onClick = detailsAction { editingDescription = true },
                )
                SettingsRow(
                    title = stringResource(R.string.bot_color),
                    summary = unread ?: stringResource(if (isAutomaticColor(viewModel.color)) R.string.bot_color_auto else R.string.bot_color_custom),
                    enabled = !viewModel.busy && details != null,
                    trailing = { ColorDot(botColor(profile, viewModel.color), 24.dp) },
                    onClick = detailsAction { pickingColor = true },
                )
                SettingsSwitchRow(
                    title = stringResource(R.string.bot_hide_title),
                    summary = unread ?: stringResource(R.string.bot_hide_about),
                    checked = viewModel.hidden,
                    // After a failed read a tap reads again, as on the rows above; never a write of an unread state.
                    enabled = !viewModel.busy && details != null,
                    onCheckedChange = { hide -> if (details == false) viewModel.readDetails() else viewModel.hide(hide) },
                )
                SettingsRow(stringResource(R.string.about_profile_title), summary = stringResource(R.string.about_profile_row)) { onProfilePage(BotPage.About) }
            }
            SettingsGroup(stringResource(R.string.settings_models)) {
                ModelRows(
                    defaultModel = when {
                        model == null -> stringResource(R.string.bot_setting_loading)
                        model.isFailure -> stringResource(R.string.bot_model_read_failed)
                        else -> model.getOrThrow().ifBlank { stringResource(R.string.providers_not_set) }
                    },
                    helperModels = stringResource(R.string.aux_about_row),
                    onDefaultModel = { viewModel.openModelPicker() },
                    onProviders = { onProfilePage(BotPage.Providers) },
                    onHelperModels = { onProfilePage(BotPage.HelperModels) },
                )
            }
            SettingsGroup(stringResource(R.string.settings_tools)) {
                SettingsRow(stringResource(R.string.caps_title), summary = stringResource(R.string.caps_about)) { onProfilePage(BotPage.Capabilities) }
                SettingsRow(stringResource(R.string.native_display), summary = stringResource(R.string.manage_about_display)) { onProfilePage(BotPage.Display) }
            }
            // The default profile is Hermes itself, and cannot be deleted.
            if (profile != "default") {
                SettingsCard(Modifier.padding(top = Spacing.extraLarge)) {
                    AppListItem(
                        modifier = Modifier.clickable(enabled = !viewModel.busy) { deleting = true },
                        headlineContent = { Text(stringResource(R.string.bot_delete), color = MaterialTheme.colorScheme.error) },
                    )
                }
            }
            Spacer(Modifier.height(Spacing.extraLarge))
            if (viewModel.busy) CircularProgressIndicator(Modifier.padding(Spacing.large))
        }
    }
    if (renaming) {
        var name by rememberSaveable { mutableStateOf(viewModel.title) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text(stringResource(R.string.bot_edit_name)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                    OutlinedTextField(name, { name = it.take(60) }, singleLine = true)
                    Text(stringResource(R.string.bot_rename_about), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        renaming = false
                        viewModel.rename(name)
                    },
                    enabled = name.isNotBlank(),
                ) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (editingSoul) {
        var text by rememberSaveable { mutableStateOf(viewModel.soul.orEmpty()) }
        AlertDialog(
            onDismissRequest = { editingSoul = false },
            title = { Text(stringResource(R.string.about_soul)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                    // A slip here changes how the bot behaves in every chat: said before it is saved.
                    Text(stringResource(R.string.bot_soul_about), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 360.dp), minLines = 6)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        editingSoul = false
                        viewModel.saveSoul(text)
                    },
                    enabled = text != viewModel.soul,
                ) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = { TextButton(onClick = { editingSoul = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (editingDescription) {
        var text by rememberSaveable { mutableStateOf(viewModel.description) }
        AlertDialog(
            onDismissRequest = { editingDescription = false },
            title = { Text(stringResource(R.string.bot_description)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                    Text(stringResource(R.string.bot_description_about), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().heightIn(max = 240.dp), minLines = 2)
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        editingDescription = false
                        viewModel.saveDescription(text)
                    },
                    enabled = text.trim() != viewModel.description.trim(),
                ) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = { TextButton(onClick = { editingDescription = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (pickingColor && profile != null) {
        AlertDialog(
            onDismissRequest = { pickingColor = false },
            title = { Text(stringResource(R.string.bot_color)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                    Text(stringResource(R.string.bot_color_about), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    val current = chosenColor(viewModel.color)
                    // Any stored colour, one this app cannot draw too, is not Automatic: choosing Automatic clears it (`color: null`).
                    val automatic = isAutomaticColor(viewModel.color)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                        // The colour made from the bot's name comes first: choosing it takes the chosen one away.
                        val initial = viewModel.title.ifBlank { profile }.trim().take(1).uppercase()
                        ColorSwatch(botColor(profile, ""), selected = automatic, label = stringResource(R.string.bot_color_auto), initial = initial) {
                            pickingColor = false
                            if (!automatic) viewModel.chooseColor(null)
                        }
                        BOT_COLORS.forEachIndexed { index, hex ->
                            val swatch = chosenColor(hex)!!
                            ColorSwatch(swatch, selected = !automatic && current == swatch, label = stringResource(R.string.bot_color_option, index + 1)) {
                                pickingColor = false
                                if (current != swatch) viewModel.chooseColor(hex)
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { pickingColor = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (deleting && profile != null) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text(stringResource(R.string.bot_delete_title, viewModel.title)) },
            text = { Text(stringResource(R.string.bot_delete_body, profile)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleting = false
                        viewModel.delete()
                    },
                ) { Text(stringResource(R.string.bot_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    viewModel.picker?.let { picker ->
        ModelSheet(
            title = stringResource(R.string.model_title_default),
            state = picker,
            onApply = viewModel::pickModel,
            onCancelConfirm = viewModel::cancelModelConfirm,
            onRetry = { viewModel.openModelPicker(refresh = true) },
            onDismiss = viewModel::closeModelPicker,
            onReasoning = viewModel::pickReasoning,
            onSpeed = viewModel::pickSpeed,
            onAddKey = {
                viewModel.closeModelPicker()
                onProfilePage(BotPage.Providers)
            },
        )
    }
    viewModel.error?.let { error ->
        AlertDialog(
            onDismissRequest = viewModel::dismissError,
            text = { Text(errorText(error)) },
            confirmButton = { TextButton(onClick = viewModel::dismissError) { Text(stringResource(R.string.action_ok)) } },
        )
    }
}

@Composable
private fun BotProfileHeader(viewModel: BotManageViewModel, profile: String, onRename: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val name = viewModel.title.ifBlank { profile }
    val changePicture = stringResource(R.string.bot_change_avatar)
    ProfileImagePicker(set = viewModel::setAvatar, trigger = { choose ->
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.extraLarge, vertical = Spacing.medium),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.large),
        ) {
            Box(
                Modifier.size(80.dp).clickable(enabled = !viewModel.busy, role = Role.Button, onClick = choose)
                    .semantics { contentDescription = changePicture },
            ) {
                BotAvatar(profile, viewModel.color, name, 80.dp, image = viewModel.avatar, textStyle = MaterialTheme.typography.headlineMedium)
                Surface(
                    modifier = Modifier.align(Alignment.BottomEnd).size(28.dp),
                    shape = CircleShape,
                    color = colors.primary,
                    contentColor = colors.onPrimary,
                    border = BorderStroke(2.dp, colors.surface),
                ) {
                    Icon(painterResource(R.drawable.ic_camera), null, Modifier.padding(6.dp))
                }
            }
            Column(Modifier.weight(1f)) {
                val editName = stringResource(R.string.bot_edit_name)
                Row(
                    Modifier.clickable(enabled = !viewModel.busy, role = Role.Button, onClickLabel = editName, onClick = onRename)
                        .heightIn(min = 48.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                ) {
                    Text(name, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    EditIcon(!viewModel.busy)
                }
                Text(stringResource(R.string.bot_profile_id_value, profile), style = MaterialTheme.typography.bodySmall,
                    color = colors.onSurfaceVariant)
                FlowRow {
                    TextButton(onClick = choose, enabled = !viewModel.busy) { Text(changePicture) }
                    if (viewModel.avatar != null) TextButton(onClick = { viewModel.setAvatar(null) }, enabled = !viewModel.busy) {
                        Text(stringResource(R.string.bot_remove_avatar))
                    }
                }
            }
        }
    })
}

/** A filled circle of a bot's colour. */
@Composable
private fun ColorDot(color: androidx.compose.ui.graphics.Color, size: androidx.compose.ui.unit.Dp) {
    Box(Modifier.size(size).background(color, CircleShape))
}

/** One colour to choose for a bot: a tap target with a tick on the chosen one, and the bot's [initial] on the automatic one. */
@Composable
private fun ColorSwatch(color: androidx.compose.ui.graphics.Color, selected: Boolean, label: String, initial: String? = null, onClick: () -> Unit) {
    val ink = AppStyle.avatarText(color)
    Box(
        Modifier.size(48.dp).clip(CircleShape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(40.dp).background(color, CircleShape)
                .then(if (selected) Modifier.border(3.dp, MaterialTheme.colorScheme.onSurface, CircleShape) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            when {
                selected -> Icon(painterResource(R.drawable.ic_check), null, Modifier.size(20.dp), tint = ink)
                initial != null -> Text(initial, style = MaterialTheme.typography.labelLarge, color = ink)
            }
        }
    }
}

@Composable
private fun EditIcon(enabled: Boolean = true) {
    Icon(painterResource(R.drawable.ic_edit), null, Modifier.size(18.dp),
        tint = MaterialTheme.colorScheme.primary.copy(alpha = if (enabled) 1f else 0.38f))
}

/** The pages about a profile that a bot's page leads to. */
enum class BotPage { Display, Capabilities, Providers, HelperModels, About }

/** A new bot: what it is called, and who it is told to be. Its profile id is made from its name and shown before it is made. */
@Composable
private fun NewBotForm(viewModel: BotManageViewModel) {
    var name by rememberSaveable { mutableStateOf("") }
    var id by rememberSaveable { mutableStateOf("") }
    var idTyped by rememberSaveable { mutableStateOf(false) }
    var soul by rememberSaveable { mutableStateOf("") }
    Column(Modifier.padding(Spacing.large), verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
        Text(stringResource(R.string.bot_new_about), color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(
            value = name,
            onValueChange = {
                name = it.take(60)
                if (!idTyped) id = botIdFrom(it)
            },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text(stringResource(R.string.dashboards_name)) },
        )
        OutlinedTextField(
            value = id,
            onValueChange = {
                id = it.lowercase().take(64)
                idTyped = true
            },
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            isError = id.isNotEmpty() && !isValidBotId(id),
            label = { Text(stringResource(R.string.bot_id)) },
            supportingText = { Text(stringResource(R.string.bot_id_help)) },
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
        )
        OutlinedTextField(
            value = soul,
            onValueChange = { soul = it },
            modifier = Modifier.fillMaxWidth().heightIn(min = 140.dp),
            minLines = 5,
            label = { Text(stringResource(R.string.about_soul)) },
            supportingText = { Text(stringResource(R.string.bot_new_soul_help)) },
        )
        Button(onClick = { viewModel.create(id, name, soul) }, enabled = isValidBotId(id) && !viewModel.busy, modifier = Modifier.fillMaxWidth()) {
            if (viewModel.busy) CircularProgressIndicator(Modifier.padding(2.dp), strokeWidth = 2.dp) else Text(stringResource(R.string.bot_create))
        }
    }
}
