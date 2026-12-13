package me.zerot2.talaria.ui.providers

import me.zerot2.talaria.ui.theme.Spacing
import me.zerot2.talaria.ui.theme.AppStyle
import me.zerot2.talaria.ui.SECURE_DIALOG
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.ui.semantics.Role
import me.zerot2.talaria.providers.SharedKey
import android.text.format.Formatter
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import me.zerot2.talaria.ui.components.AppListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import me.zerot2.talaria.R
import me.zerot2.talaria.chat.AuxiliaryTask
import me.zerot2.talaria.chat.ModelProvider
import me.zerot2.talaria.chat.quotaOf
import me.zerot2.talaria.providers.AccountProvider
import me.zerot2.talaria.providers.Checked
import me.zerot2.talaria.providers.CustomEndpoint
import me.zerot2.talaria.providers.KeyProvider
import me.zerot2.talaria.providers.ProviderDisconnect
import me.zerot2.talaria.ui.ModelSheet
import me.zerot2.talaria.ui.SecureWindow
import me.zerot2.talaria.ui.components.BackBar
import me.zerot2.talaria.ui.components.LoadingList
import me.zerot2.talaria.ui.transcript.MessageMarkdown
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Composable
private fun SectionTitle(text: String) {
    Text(text, Modifier.padding(start = Spacing.large, top = Spacing.large, end = Spacing.large, bottom = Spacing.extraSmall), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}

/** A line about how much of a provider's allowance is used, when the server says. */
@Composable
private fun quotaLine(provider: ModelProvider): String? {
    val quota = quotaOf(provider) ?: return null
    return listOfNotNull(
        stringResource(R.string.providers_limited).takeIf { quota.limited },
        quota.windows.map { (label, used) -> stringResource(R.string.providers_used, label, used) }.joinToString(" · ").ifBlank { null },
    ).joinToString(" · ").ifBlank { null }
}

/** What a try of a key or an endpoint said, in the app's words where the server gave none. */
@Composable
private fun CheckedLine(checked: Checked?, checking: Boolean) {
    when {
        checking -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.medium)) {
            CircularProgressIndicator(Modifier.padding(Spacing.extraSmall))
            Text(stringResource(R.string.providers_checking))
        }
        checked == null -> Unit
        checked.ok && checked.reachable -> Text(stringResource(R.string.providers_check_ok), color = MaterialTheme.colorScheme.primary)
        // Could not be tried at all: that says nothing against it.
        checked.ok || (!checked.reachable && checked.message.isBlank()) -> Text(stringResource(R.string.providers_check_unknown), color = MaterialTheme.colorScheme.onSurfaceVariant)
        else -> Text(stringResource(R.string.providers_check_bad), color = MaterialTheme.colorScheme.error)
    }
}

/**
 * One profile's model providers: which work now, and how each is connected. A stored key is
 * never shown, in whole or in part: a provider's key is "Set" or "Not set".
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ProvidersScreen(viewModel: ProvidersViewModel, dashboard: me.zerot2.talaria.auth.Dashboard, onBack: () -> Unit) {
    var keyOf by remember { mutableStateOf<KeyProvider?>(null) }
    var endpoint by remember { mutableStateOf(false) }
    var endpointOf by remember { mutableStateOf<CustomEndpoint?>(null) }
    var removing by remember { mutableStateOf<CustomEndpoint?>(null) }
    var account by remember { mutableStateOf<AccountProvider?>(null) }
    var disconnect by remember { mutableStateOf<Pair<AccountProvider, ProviderDisconnect>?>(null) }
    var unsharing by remember { mutableStateOf<SharedKey?>(null) }
    Scaffold(topBar = { BackBar(listOfNotNull(stringResource(R.string.providers_title), viewModel.profile).joinToString(" · "), onBack) }) { innerPadding ->
        LoadingList(viewModel, viewModel.keys.isEmpty() && viewModel.accounts.isEmpty(), stringResource(R.string.caps_empty), viewModel::refresh, Modifier.padding(innerPadding)) {
            viewModel.profile?.takeIf { it.isNotBlank() }?.let { profile ->
                item(key = "website-logins") { WebsiteLogins(dashboard, profile) }
            }
            if (viewModel.connected.isNotEmpty()) item { SectionTitle(stringResource(R.string.providers_working)) }
            items(viewModel.connected, key = { "c" + it.slug }) { provider ->
                AppListItem(
                    headlineContent = { Text(provider.name.ifBlank { provider.slug }) },
                    supportingContent = { Text(listOfNotNull(pluralStringResource(R.plurals.providers_models, provider.models.size, provider.models.size), quotaLine(provider)).joinToString("\n")) },
                )
            }
            item { SectionTitle(stringResource(R.string.providers_keys)) }
            items(viewModel.keys, key = { "k" + it.variable }) { row ->
                AppListItem(
                    modifier = Modifier.clickable {
                        viewModel.clearChecked()
                        keyOf = row
                    },
                    headlineContent = {
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.medium), itemVerticalAlignment = Alignment.CenterVertically) {
                            Text(row.label)
                            Text(
                                stringResource(if (row.isSet) R.string.providers_set else R.string.providers_not_set),
                                style = MaterialTheme.typography.labelMedium,
                                color = if (row.isSet) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    supportingContent = {
                        SelectionContainer {
                            Text(row.variable, Modifier.horizontalScroll(rememberScrollState()), softWrap = false)
                        }
                    },
                )
            }
            if (viewModel.shared.isNotEmpty()) {
                item { SectionTitle(stringResource(R.string.providers_shared)) }
                item { Text(stringResource(R.string.providers_shared_about), Modifier.padding(horizontal = Spacing.large), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                items(viewModel.shared, key = { "s" + it.provider + it.index }) { row ->
                    AppListItem(
                        modifier = Modifier.clickable { unsharing = row },
                        headlineContent = { Text(viewModel.keys.firstOrNull { it.slug == row.provider }?.label ?: row.provider) },
                        supportingContent = { Text(row.label) },
                    )
                }
            }
            item { SectionTitle(stringResource(R.string.providers_accounts)) }
            items(viewModel.accounts, key = { "a" + it.id }) { row ->
                AppListItem(
                    modifier = Modifier.clickable { account = row },
                    headlineContent = { Text(row.name.ifBlank { row.id }) },
                    supportingContent = { Text(if (row.status.loggedIn) stringResource(R.string.providers_signed_in, row.status.sourceLabel.orEmpty()) else stringResource(R.string.providers_not_signed_in)) },
                )
            }
            item { SectionTitle(stringResource(R.string.providers_endpoints)) }
            items(viewModel.endpoints, key = { "e" + it.id }) { row ->
                AppListItem(
                    modifier = Modifier.clickable { endpointOf = row },
                    headlineContent = { Text(row.name.ifBlank { row.id }) },
                    supportingContent = { Text(listOf(row.baseUrl, row.model).filter { it.isNotBlank() }.joinToString(" · ")) },
                    trailingContent = { if (row.current) Text(stringResource(R.string.dashboards_in_use)) },
                )
            }
            item {
                TextButton(
                    onClick = {
                        viewModel.clearChecked()
                        endpoint = true
                    },
                    modifier = Modifier.padding(horizontal = Spacing.small),
                ) { Text(stringResource(R.string.providers_endpoint_add)) }
            }
        }
    }

    keyOf?.let { row -> KeyDialog(row, viewModel, dashboard, onDismiss = { keyOf = null }) }
    if (endpoint) EndpointDialog(viewModel, onDismiss = { endpoint = false })
    if (viewModel.removedKey) {
        AlertDialog(
            onDismissRequest = viewModel::clearChecked,
            text = { Text(stringResource(R.string.providers_key_removed)) },
            confirmButton = { TextButton(onClick = viewModel::clearChecked) { Text(stringResource(R.string.action_ok)) } },
        )
    }
    unsharing?.let { row ->
        AlertDialog(
            onDismissRequest = { unsharing = null },
            title = { Text(stringResource(R.string.providers_shared_remove_title)) },
            text = { Text(stringResource(R.string.providers_shared_remove_body, row.provider)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        unsharing = null
                        viewModel.removeShared(row)
                    },
                ) { Text(stringResource(R.string.dashboards_remove), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { unsharing = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    endpointOf?.let { row ->
        AlertDialog(
            onDismissRequest = { endpointOf = null },
            title = { Text(row.name.ifBlank { row.id }) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                    SelectionContainer { Text(listOf(row.baseUrl, row.model).filter { it.isNotBlank() }.joinToString(" · ")) }
                    if (row.current) {
                        Text(stringResource(R.string.dashboards_in_use), color = MaterialTheme.colorScheme.primary)
                    } else if (row.model.isNotBlank()) {
                        Text(stringResource(R.string.providers_endpoint_use_help, row.model), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = {
                        endpointOf = null
                        removing = row
                    }) { Text(stringResource(R.string.dashboards_remove), color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                // The server refuses an endpoint with no model: there is nothing to offer then.
                if (!row.current && row.model.isNotBlank()) TextButton(onClick = {
                    endpointOf = null
                    viewModel.activateEndpoint(row)
                }) { Text(stringResource(R.string.providers_endpoint_use)) }
            },
            dismissButton = { TextButton(onClick = { endpointOf = null }) { Text(stringResource(R.string.action_close)) } },
        )
    }
    viewModel.activated?.let { row ->
        AlertDialog(
            onDismissRequest = viewModel::dismissActivated,
            text = { Text(stringResource(R.string.providers_endpoint_used, row.model.ifBlank { row.name.ifBlank { row.id } })) },
            confirmButton = { TextButton(onClick = viewModel::dismissActivated) { Text(stringResource(R.string.action_ok)) } },
        )
    }
    removing?.let { row ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(stringResource(R.string.dashboards_remove_title, row.name.ifBlank { row.id })) },
            text = { Text(stringResource(R.string.providers_endpoint_remove_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        removing = null
                        viewModel.removeEndpoint(row)
                    },
                ) { Text(stringResource(R.string.dashboards_remove), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    account?.let { row ->
        AlertDialog(
            onDismissRequest = { account = null },
            title = { Text(row.name.ifBlank { row.id }) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                    if (row.flow == "external") {
                        // This one can only be signed in to on the host itself.
                        Text(stringResource(R.string.providers_account_external))
                        SelectionContainer { Text(row.cliCommand, fontFamily = AppStyle.codeFont) }
                    } else {
                        Text(stringResource(if (row.status.loggedIn) R.string.providers_account_signed_in else R.string.providers_account_about))
                    }
                    if (row.status.loggedIn && row.disconnectable && row.splitSignOut) {
                        TextButton(onClick = {
                            account = null
                            disconnect = row to ProviderDisconnect.SignOut
                        }) { Text(stringResource(R.string.providers_account_sign_out)) }
                    }
                }
            },
            confirmButton = {
                when {
                    row.status.loggedIn && row.disconnectable -> TextButton(
                        onClick = {
                            account = null
                            if (row.splitSignOut) disconnect = row to ProviderDisconnect.Revoke else viewModel.disconnect(row)
                        },
                    ) { Text(stringResource(if (row.splitSignOut) R.string.providers_account_revoke else R.string.providers_disconnect), color = MaterialTheme.colorScheme.error) }
                    row.flow != "external" && !row.status.loggedIn -> TextButton(
                        onClick = {
                            account = null
                            viewModel.signIn(row)
                        },
                    ) { Text(stringResource(R.string.action_sign_in)) }
                }
            },
            dismissButton = { TextButton(onClick = { account = null }) { Text(stringResource(R.string.action_close)) } },
        )
    }
    disconnect?.let { (row, mode) ->
        var subject by remember(row.id, mode) { mutableStateOf("") }
        val revoke = mode == ProviderDisconnect.Revoke
        val action = stringResource(if (revoke) R.string.providers_account_revoke else R.string.providers_account_sign_out)
        AlertDialog(
            onDismissRequest = { disconnect = null },
            title = { Text(action) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                    Text(stringResource(if (revoke) R.string.providers_account_revoke_confirm else R.string.providers_account_sign_out_confirm, row.name.ifBlank { row.id }))
                    OutlinedTextField(subject, { subject = it }, label = { Text(stringResource(R.string.providers_account_subject)) }, singleLine = true)
                }
            },
            confirmButton = { TextButton(onClick = {
                disconnect = null
                viewModel.disconnect(row, mode, subject.trim().ifBlank { null })
            }) { Text(action, color = MaterialTheme.colorScheme.error) } },
            dismissButton = { TextButton(onClick = { disconnect = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    viewModel.incompleteDisconnect?.let { receipt ->
        AlertDialog(
            onDismissRequest = viewModel::dismissIncompleteDisconnect,
            title = { Text(stringResource(R.string.providers_account_revoke_incomplete)) },
            text = {
                Column {
                    Text(stringResource(R.string.providers_account_revoke_incomplete_body))
                    ProviderBrowserButton(receipt.connectionsUrl.orEmpty())
                }
            },
            confirmButton = { TextButton(onClick = viewModel::dismissIncompleteDisconnect) { Text(stringResource(R.string.action_ok)) } },
        )
    }
    viewModel.signIn?.let { open -> AccountSignInDialog(open, viewModel::submitSignIn, viewModel::closeSignIn) }
}

@Composable
private fun AccountSignInDialog(open: AccountSignIn, submit: (String) -> Unit, onDismiss: () -> Unit) {
    val code = open.code
    var callback by remember(code) { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = {},
        properties = if (code?.browserPkce == true) SECURE_DIALOG else androidx.compose.ui.window.DialogProperties(),
        title = { Text(open.provider.name.ifBlank { open.provider.id }) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                when {
                    open.error != null -> Text(me.zerot2.talaria.ui.errorText(open.error), color = MaterialTheme.colorScheme.error)
                    code == null -> CircularProgressIndicator()
                    open.status == "approved" -> Text(stringResource(R.string.caps_sign_in_done))
                    open.status != "pending" -> Text(stringResource(R.string.providers_account_ended, open.status), color = MaterialTheme.colorScheme.error)
                    else -> {
                        if (code.browserPkce) {
                            Text(stringResource(R.string.providers_account_browser))
                        } else {
                            Text(stringResource(R.string.providers_account_code))
                            SelectionContainer { Text(code.userCode, style = MaterialTheme.typography.headlineMedium, fontFamily = AppStyle.codeFont) }
                        }
                        ProviderBrowserButton(code.browserUrl)
                        if (code.browserPkce) {
                            OutlinedTextField(
                                callback, { callback = it },
                                label = { Text(stringResource(R.string.providers_account_callback)) },
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
                                enabled = !open.submitting,
                            )
                            TextButton(onClick = { submit(callback); callback = "" }, enabled = callback.isNotBlank() && !open.submitting) {
                                Text(stringResource(R.string.providers_account_submit))
                            }
                            if (open.submitFailed) Text(stringResource(R.string.providers_account_submit_failed), color = MaterialTheme.colorScheme.error)
                        }
                        Text(stringResource(R.string.caps_sign_in_waiting), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(if (open.status == "pending" && open.error == null) R.string.action_cancel else R.string.action_ok)) } },
    )
}

@Composable
private fun ProviderBrowserButton(address: String) {
    val url = remember(address) {
        address.toHttpUrlOrNull()?.takeIf { it.isHttps && it.username.isEmpty() && it.password.isEmpty() }
    } ?: return
    val context = LocalContext.current
    var openFailed by remember(address) { mutableStateOf(false) }
    TextButton(onClick = {
        try {
            CustomTabsIntent.Builder().build().launchUrl(context, url.toString().toUri())
        } catch (_: android.content.ActivityNotFoundException) {
            openFailed = true
        }
    }) { Text(stringResource(R.string.providers_account_open)) }
    if (openFailed) Text(stringResource(R.string.providers_account_browser_unavailable), color = MaterialTheme.colorScheme.error)
}

/**
 * Types a provider's API key for this profile. The key lives in this one field: not in the
 * screen's saved state, not in the view model, and the window cannot be captured while it is open.
 */
@Composable
private fun KeyDialog(row: KeyProvider, viewModel: ProvidersViewModel, dashboard: me.zerot2.talaria.auth.Dashboard, onDismiss: () -> Unit) {
    var key by remember { mutableStateOf("") }
    var confirmRemove by remember { mutableStateOf(false) }
    // For this profile only, or kept in the default profile for every profile that has none of its own.
    var forAll by remember { mutableStateOf(false) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { key = "" }
    val sharedLabel = stringResource(R.string.providers_shared_label)
    SecureWindow()
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = SECURE_DIALOG,
        title = { Text(row.label) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                Text(row.variable)
                Text(stringResource(if (row.isSet) R.string.providers_key_replace else R.string.providers_key_about, viewModel.profile.orEmpty()))
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it.trim() },
                    label = { Text(row.variable) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
                )
                Row(
                    modifier = Modifier.fillMaxWidth().toggleable(value = forAll, role = Role.Checkbox, onValueChange = { forAll = it }),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = forAll, onCheckedChange = null)
                    Text(stringResource(R.string.providers_shared_choice), Modifier.padding(start = Spacing.small))
                }
                if (forAll) Text(stringResource(R.string.providers_shared_about), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!forAll) PrivateFill(dashboard) { key = it.trim() }
                CheckedLine(viewModel.checked, viewModel.checking)
                Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    TextButton(onClick = { viewModel.checkKey(row.variable, key) }, enabled = key.isNotEmpty() && !viewModel.checking) { Text(stringResource(R.string.providers_check)) }
                    if (row.isSet) TextButton(onClick = { confirmRemove = true }) { Text(stringResource(R.string.providers_key_remove), color = MaterialTheme.colorScheme.error) }
                }
            }
        },
        confirmButton = {
            CredentialSubmit(stringResource(R.string.action_save), key.isNotEmpty() && !viewModel.checking) {
                if (forAll) viewModel.shareKey(row.slug, key, sharedLabel) else viewModel.saveKey(row.variable, key)
                key = ""
                onDismiss()
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
    if (confirmRemove) {
        AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text(stringResource(R.string.providers_key_remove)) },
            text = { Text(stringResource(R.string.providers_key_remove_body, row.label, viewModel.profile.orEmpty())) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmRemove = false
                        viewModel.removeKey(row.variable)
                        onDismiss()
                    },
                ) { Text(stringResource(R.string.dashboards_remove), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

/** Adds an OpenAI-compatible endpoint of the user's own. The server tries it before it is saved. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EndpointDialog(viewModel: ProvidersViewModel, onDismiss: () -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var url by rememberSaveable { mutableStateOf("") }
    var model by rememberSaveable { mutableStateOf("") }
    var key by remember { mutableStateOf("") }
    val plain = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii)
    SecureWindow()
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = SECURE_DIALOG,
        title = { Text(stringResource(R.string.providers_endpoint_add)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.dashboards_name)) }, singleLine = true)
                OutlinedTextField(url, { url = it.trim() }, label = { Text(stringResource(R.string.providers_endpoint_url)) }, supportingText = { Text(stringResource(R.string.providers_endpoint_url_help)) }, singleLine = true, keyboardOptions = plain)
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it.trim() },
                    label = { Text(stringResource(R.string.providers_endpoint_key)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
                )
                OutlinedTextField(model, { model = it.trim() }, label = { Text(stringResource(R.string.providers_endpoint_model)) }, singleLine = true, keyboardOptions = plain)
                // What the endpoint itself says it serves.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    for (offered in viewModel.checked?.models.orEmpty().take(24)) FilterChip(selected = model == offered, onClick = { model = offered }, label = { Text(offered) })
                }
                CheckedLine(viewModel.checked, viewModel.checking)
                TextButton(onClick = { viewModel.checkEndpoint(name, url, model, key) }, enabled = url.isNotEmpty() && !viewModel.checking) { Text(stringResource(R.string.providers_check)) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    viewModel.addEndpoint(name, url, model, key)
                    key = ""
                    onDismiss()
                },
                enabled = name.isNotBlank() && url.isNotEmpty() && model.isNotEmpty(),
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** What a helper-model slot is called. The built-in ones are named here; a plugin's names itself. */
@Composable
private fun slotName(task: AuxiliaryTask): String = task.label?.takeIf { it.isNotBlank() } ?: when (task.task) {
    "vision" -> stringResource(R.string.aux_vision)
    "compression" -> stringResource(R.string.aux_compression)
    "approval" -> stringResource(R.string.aux_approval)
    "mcp" -> stringResource(R.string.aux_mcp)
    "title_generation" -> stringResource(R.string.aux_titles)
    "review" -> stringResource(R.string.aux_review)
    "voice_chat" -> stringResource(R.string.aux_voice)
    "triage_specifier" -> stringResource(R.string.aux_triage)
    "kanban_decomposer" -> stringResource(R.string.aux_kanban)
    "profile_describer" -> stringResource(R.string.aux_describer)
    "curator" -> stringResource(R.string.aux_curator)
    else -> task.task
}

/** The side models Hermes uses beside the main one: each automatic, or pinned to a model of the user's choice. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HelperModelsScreen(viewModel: HelperModelsViewModel, profile: String?, onBack: () -> Unit) {
    var confirmReset by remember { mutableStateOf(false) }
    Scaffold(
        topBar = {
            BackBar(listOfNotNull(stringResource(R.string.aux_title), profile).joinToString(" · "), onBack) {
                TextButton(onClick = { confirmReset = true }) { Text(stringResource(R.string.aux_reset_all)) }
            }
        },
    ) { innerPadding ->
        LoadingList(viewModel, viewModel.tasks.isEmpty(), stringResource(R.string.caps_empty), viewModel::refresh, Modifier.padding(innerPadding)) {
            item { Text(stringResource(R.string.aux_about), Modifier.padding(Spacing.large), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            items(viewModel.tasks, key = AuxiliaryTask::task) { task ->
                AppListItem(
                    modifier = Modifier.clickable { viewModel.open(task) },
                    headlineContent = { Text(slotName(task)) },
                    supportingContent = { Text(if (task.automatic) stringResource(R.string.aux_automatic) else "${task.provider} · ${task.model}") },
                    trailingContent = { if (!task.automatic) TextButton(onClick = { viewModel.automatic(task) }) { Text(stringResource(R.string.aux_automatic)) } },
                )
            }
        }
    }
    viewModel.picking?.let { (task, state) ->
        ModelSheet(
            title = slotName(task),
            state = state,
            onApply = viewModel::pick,
            onCancelConfirm = viewModel::cancelConfirm,
            onRetry = { viewModel.open(task) },
            onDismiss = viewModel::close,
        )
    }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text(stringResource(R.string.aux_reset_all)) },
            text = { Text(stringResource(R.string.aux_reset_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmReset = false
                        viewModel.resetAll()
                    },
                ) { Text(stringResource(R.string.aux_reset_all)) }
            },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

/** About a profile, read-only. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProfileInfoScreen(viewModel: ProfileInfoViewModel, profile: String?, onBack: () -> Unit) {
    val context = LocalContext.current
    Scaffold(topBar = { BackBar(listOfNotNull(stringResource(R.string.about_profile_title), profile).joinToString(" · "), onBack) }) { innerPadding ->
        LoadingList(viewModel, viewModel.model == null && viewModel.memory == null, stringResource(R.string.caps_empty), viewModel::refresh, Modifier.padding(innerPadding)) {
            viewModel.model?.let { info ->
                item {
                    Card(Modifier.fillMaxWidth().padding(Spacing.large)) {
                        Column(Modifier.padding(Spacing.large), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(stringResource(R.string.about_model), style = MaterialTheme.typography.titleMedium)
                            val unknown = stringResource(R.string.about_unknown)
                            Text(listOf(info.provider, info.model).filter { it.isNotBlank() }.joinToString(" · ").ifBlank { unknown })
                            // A zero is "the server does not know", not a model with no room.
                            Text(stringResource(R.string.about_context, if (info.contextLength > 0) "%,d".format(info.contextLength) else unknown))
                            val can = listOfNotNull(
                                stringResource(R.string.about_can_tools).takeIf { info.capabilities.tools == true },
                                stringResource(R.string.about_can_vision).takeIf { info.capabilities.vision == true },
                                stringResource(R.string.about_can_reasoning).takeIf { info.capabilities.reasoning == true },
                            )
                            if (can.isNotEmpty()) Text(can.joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            viewModel.memory?.let { memory ->
                item {
                    Card(Modifier.fillMaxWidth().padding(horizontal = Spacing.large)) {
                        Column(Modifier.padding(Spacing.large), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(stringResource(R.string.about_memory), style = MaterialTheme.typography.titleMedium)
                            Text(stringResource(R.string.about_memory_backend, memory.active.ifBlank { stringResource(R.string.about_memory_builtin) }))
                            Text(stringResource(R.string.about_memory_files, Formatter.formatShortFileSize(context, memory.files.memory), Formatter.formatShortFileSize(context, memory.files.user)), color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Text(stringResource(R.string.about_memory_where), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
            item {
                Card(Modifier.fillMaxWidth().padding(Spacing.large)) {
                    Column(Modifier.padding(Spacing.large), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.about_soul), style = MaterialTheme.typography.titleMedium)
                        val soul = viewModel.soul
                        if (soul == null || !soul.exists || soul.content.isBlank()) Text(stringResource(R.string.about_no_soul), color = MaterialTheme.colorScheme.onSurfaceVariant) else MessageMarkdown(soul.content)
                    }
                }
            }
        }
    }
}
