package me.zerot2.talaria.ui.capabilities

import me.zerot2.talaria.ui.theme.Spacing
import me.zerot2.talaria.ui.theme.AppStyle
import me.zerot2.talaria.ui.SECURE_DIALOG
import me.zerot2.talaria.ui.SECURE_SHEET
import androidx.compose.material3.ListItemDefaults
import androidx.compose.ui.graphics.Color
import me.zerot2.talaria.capabilities.Toolset
import me.zerot2.talaria.capabilities.ToolsetConfig
import me.zerot2.talaria.capabilities.ToolsetProvider
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.foundation.lazy.LazyColumn
import me.zerot2.talaria.capabilities.CatalogPlugin
import me.zerot2.talaria.capabilities.searchPlugins
import me.zerot2.talaria.capabilities.ConnectorsView
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import me.zerot2.talaria.ui.components.AppListItem
import androidx.compose.material3.MaterialTheme
import me.zerot2.talaria.ui.components.AppBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import me.zerot2.talaria.R
import me.zerot2.talaria.capabilities.HubSkill
import me.zerot2.talaria.capabilities.McpCatalogEntry
import me.zerot2.talaria.capabilities.McpServer
import me.zerot2.talaria.capabilities.Plugin
import me.zerot2.talaria.capabilities.PluginSettings
import me.zerot2.talaria.ui.SecureWindow
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.ui.components.BackBar
import me.zerot2.talaria.ui.components.LoadingList
import me.zerot2.talaria.ui.components.SettingsSwitchRow
import me.zerot2.talaria.ui.transcript.MessageMarkdown

/**
 * A switch for each tool a test listed: on for the tools the agent gets. Each change is saved at
 * once as the server's tool filter. A tool that a name pattern in the filter decides cannot be
 * switched alone, and says so.
 */
@Composable
private fun McpToolSwitches(viewModel: CapabilitiesViewModel, server: McpServer, tools: List<me.zerot2.talaria.capabilities.McpTool>) {
    val filter = server.toolFilter ?: me.zerot2.talaria.capabilities.McpToolFilter()
    Text(stringResource(R.string.caps_server_tools_about), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Column {
        for (tool in tools.distinctBy { it.name }) {
            val switchable = filter.switchable(tool.name)
            SwitchRow(
                title = tool.name,
                about = tool.description.orEmpty(),
                checked = filter.allows(tool.name),
                onSwitch = if (switchable && !viewModel.toolSaving) { on -> viewModel.setTool(server, tool.name, on) } else null,
            )
        }
    }
    if (tools.any { !filter.switchable(it.name) }) {
        Text(stringResource(R.string.caps_server_tools_pattern), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    viewModel.toolError?.let { Text(errorText(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
}

/** A row with a name, a line about it, and a switch. A tap on the row is [onClick]; the switch is its own. */
@Composable
private fun SwitchRow(title: String, about: String, checked: Boolean, onSwitch: ((Boolean) -> Unit)?, onClick: (() -> Unit)? = null, overline: String? = null) {
    AppListItem(
        modifier = if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier,
        overlineContent = overline?.let { { Text(it) } },
        headlineContent = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = if (about.isNotBlank()) {
            { Text(about, maxLines = 3, overflow = TextOverflow.Ellipsis) }
        } else {
            null
        },
        trailingContent = { Switch(checked = checked, onCheckedChange = onSwitch, enabled = onSwitch != null) },
    )
}

/** The on/off settings an enabled plugin declares, under its row. Each is saved at once. */
@Composable
private fun PluginSwitches(viewModel: CapabilitiesViewModel, plugin: PluginSettings) {
    Column(Modifier.padding(start = Spacing.large)) {
        for (setting in plugin.switches) {
            val saving = viewModel.saving(plugin, setting)
            SettingsSwitchRow(setting.label, setting.description.ifBlank { null }, checked = saving ?: setting.on, enabled = saving == null) { on ->
                viewModel.setPluginSetting(plugin, setting, on)
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, Modifier.padding(start = Spacing.large, top = Spacing.large, end = Spacing.large, bottom = Spacing.extraSmall), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}

/** What happens on the host while the user waits or goes on: the last lines of an install. */
@Composable
internal fun HostJobDialog(jobs: JobFollower) {
    val job = jobs.job ?: return
    AlertDialog(
        onDismissRequest = jobs::dismiss,
        title = { Text(job.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                if (job.running) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                        CircularProgressIndicator(Modifier.padding(Spacing.extraSmall))
                        Text(stringResource(R.string.caps_job_running))
                    }
                } else {
                    Text(stringResource(R.string.caps_job_done))
                }
                if (job.lines.isNotEmpty()) {
                    Text(
                        job.lines.takeLast(12).joinToString("\n"),
                        Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()),
                        style = MaterialTheme.typography.bodySmall,
                        fontFamily = AppStyle.codeFont,
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = jobs::dismiss, enabled = !job.running) { Text(stringResource(R.string.action_ok)) } },
    )
}

/**
 * What a profile can do, under four tabs: skills, toolsets, MCP servers, plugins. Switches take
 * effect in chats started afterwards.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CapabilitiesScreen(viewModel: CapabilitiesViewModel, onHub: () -> Unit, onBack: () -> Unit, startOnTools: Boolean = false) {
    var tab by rememberSaveable { mutableIntStateOf(if (startOnTools) 1 else 0) }
    var server by remember { mutableStateOf<McpServer?>(null) }
    var adding by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<McpServer?>(null) }
    var enabling by remember { mutableStateOf<Plugin?>(null) }
    var installing by remember { mutableStateOf<McpCatalogEntry?>(null) }
    var catalogOpen by remember { mutableStateOf(false) }
    var pluginCatalogOpen by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val setupTitle = stringResource(R.string.caps_toolset_setup)
    val installTitle = stringResource(R.string.caps_installing)

    // The sign-in page goes to the browser once; the screen then waits for the server to say how it ended.
    LaunchedEffect(viewModel.signInUrl) {
        val url = viewModel.signInUrl ?: return@LaunchedEffect
        viewModel.signInShown()
        if (url.startsWith("https://") || url.startsWith("http://")) CustomTabsIntent.Builder().build().launchUrl(context, url.toUri())
    }

    Scaffold(
        topBar = {
            Column {
                BackBar(listOfNotNull(stringResource(R.string.caps_title), viewModel.profile).joinToString(" · "), onBack)
                // Five tabs do not fit a phone's width in every language: the row scrolls rather than cutting a name short.
                PrimaryScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
                    // The Apps tab is there only on a host that offers connectors.
                    for ((index, label) in listOfNotNull(R.string.caps_skills, R.string.caps_tools, R.string.caps_servers, R.string.caps_plugins, R.string.caps_apps.takeIf { viewModel.apps != null }).withIndex()) {
                        Tab(selected = tab == index, onClick = { tab = index }, text = { Text(stringResource(label), maxLines = 1) })
                    }
                }
            }
        },
    ) { innerPadding ->
        val empty = when (tab) {
            0 -> false
            1 -> viewModel.toolsets.isEmpty()
            2 -> false
            3 -> viewModel.plugins.isEmpty()
            else -> false
        }
        LoadingList(viewModel, empty || (viewModel.error != null && viewModel.skills.isEmpty()), stringResource(R.string.caps_empty), viewModel::refresh, Modifier.padding(innerPadding)) {
            when (tab) {
                0 -> skills(viewModel, onHub)
                1 -> items(viewModel.toolsets.distinctBy { it.name }, key = { "t" + it.name }) { set ->
                    SwitchRow(
                        title = set.label.ifBlank { set.name },
                        about = listOfNotNull(stringResource(R.string.caps_needs_setup).takeIf { !set.configured }, set.tools.joinToString(", ").ifBlank { set.description }).joinToString("\n"),
                        checked = set.enabled,
                        onSwitch = { viewModel.setToolset(set, it, setupTitle) },
                        onClick = { viewModel.openSetup(set) },
                    )
                }
                2 -> {
                    item {
                        FlowRow(
                            modifier = Modifier.padding(horizontal = Spacing.large, vertical = Spacing.small),
                            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                        ) {
                            OutlinedButton(onClick = { adding = true }) { Text(stringResource(R.string.caps_server_add)) }
                            OutlinedButton(
                                onClick = {
                                    catalogOpen = true
                                    viewModel.openCatalog()
                                },
                            ) { Text(stringResource(R.string.caps_catalog)) }
                        }
                    }
                    if (viewModel.servers.isEmpty()) item { Text(stringResource(R.string.caps_servers_empty), Modifier.padding(Spacing.large), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    items(viewModel.servers.distinctBy { it.name }, key = { "m" + it.name }) { row ->
                        SwitchRow(
                            title = row.name,
                            about = listOfNotNull(row.transport, row.url ?: row.command, row.auth?.takeIf { it != "none" }).joinToString(" · "),
                            checked = row.enabled,
                            // A server a plugin provides is the plugin's to switch.
                            onSwitch = if (row.fromPlugin) null else { on -> viewModel.setServer(row, on) },
                            onClick = { server = row },
                            overline = stringResource(R.string.caps_from_plugin).takeIf { row.fromPlugin },
                        )
                    }
                }
                4 -> apps(viewModel.apps)
                else -> {
                    item {
                        OutlinedButton(
                            onClick = {
                                pluginCatalogOpen = true
                                viewModel.openPluginCatalog()
                            },
                            modifier = Modifier.padding(horizontal = Spacing.large, vertical = Spacing.small),
                        ) { Text(stringResource(R.string.caps_catalog)) }
                    }
                    if (!viewModel.pluginsWritable) item { Text(stringResource(R.string.caps_plugins_read_only), Modifier.padding(Spacing.large), color = MaterialTheme.colorScheme.onSurfaceVariant) }
                    items(viewModel.plugins.distinctBy { it.name }, key = { "p" + it.name }) { plugin ->
                        val on = plugin.runtimeStatus == "enabled"
                        Column {
                            SwitchRow(
                                title = listOf(plugin.name, plugin.version).filter { it.isNotBlank() }.joinToString(" "),
                                about = listOfNotNull(stringResource(R.string.caps_plugin_restart).takeIf { plugin.name in viewModel.restartNeeded }, plugin.description.ifBlank { null }).joinToString("\n"),
                                checked = on,
                                onSwitch = if (viewModel.pluginsWritable && plugin.runtimeStatus in setOf("enabled", "disabled")) {
                                    { wanted -> if (wanted) enabling = plugin else viewModel.setPlugin(plugin, false) }
                                } else {
                                    null
                                },
                                overline = plugin.source.ifBlank { null },
                            )
                            viewModel.settingsOf(plugin)?.let { settings -> PluginSwitches(viewModel, settings) }
                        }
                    }
                }
            }
        }
    }

    viewModel.reading?.let { (skill, text) ->
        AppBottomSheet(onDismissRequest = viewModel::closeSkill) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.extraLarge).padding(bottom = Spacing.extraLarge)) {
                Text(skill.name, style = MaterialTheme.typography.titleLarge)
                if (text == null) CircularProgressIndicator(Modifier.padding(Spacing.extraLarge)) else MessageMarkdown(text)
            }
        }
    }
    server?.let { open ->
        val row = viewModel.servers.firstOrNull { it.name == open.name } ?: open
        AppBottomSheet(
            onDismissRequest = {
                server = null
                viewModel.closeTest()
            },
        ) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.extraLarge).padding(bottom = Spacing.extraLarge), verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                Text(row.name, style = MaterialTheme.typography.titleLarge)
                Text(listOfNotNull(row.url, row.command?.let { (listOf(it) + row.args).joinToString(" ") }).joinToString("\n"), fontFamily = AppStyle.codeFont, style = MaterialTheme.typography.bodySmall)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    Button(onClick = { viewModel.test(row) }, enabled = viewModel.test?.second != null || viewModel.test == null) { Text(stringResource(R.string.caps_server_test)) }
                    if (row.transport == "http" && row.auth == "oauth") OutlinedButton(onClick = { viewModel.signIn(row) }) { Text(stringResource(R.string.action_sign_in)) }
                    if (!row.fromPlugin) {
                        TextButton(
                            onClick = {
                                server = null
                                removing = row
                            },
                        ) { Text(stringResource(R.string.dashboards_remove), color = MaterialTheme.colorScheme.error) }
                    }
                }
                viewModel.test?.takeIf { it.first == row.name }?.let { (_, result) ->
                    when {
                        result == null -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                            CircularProgressIndicator(Modifier.padding(Spacing.extraSmall))
                            Text(stringResource(R.string.caps_server_testing))
                        }
                        result.ok -> {
                            Text(pluralStringResource(R.plurals.caps_server_works, result.tools.size, result.tools.size), color = MaterialTheme.colorScheme.primary)
                            if (viewModel.toolSwitches == row.name) {
                                McpToolSwitches(viewModel, row, result.tools)
                            } else {
                                for (tool in result.tools) Text("• " + tool.name, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        else -> Text(stringResource(R.string.caps_server_failed, result.error.orEmpty()), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
    viewModel.signIn?.let { flow ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.caps_server_sign_in)) },
            text = {
                Text(
                    when (flow.status) {
                        "approved" -> stringResource(R.string.caps_sign_in_done)
                        "error" -> stringResource(R.string.caps_sign_in_failed, flow.error.orEmpty())
                        else -> stringResource(R.string.caps_sign_in_waiting)
                    },
                )
            },
            confirmButton = {
                TextButton(onClick = viewModel::closeSignIn) { Text(stringResource(if (flow.status in setOf("approved", "error")) R.string.action_ok else R.string.action_cancel)) }
            },
        )
    }
    removing?.let { row ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(stringResource(R.string.dashboards_remove_title, row.name)) },
            text = { Text(stringResource(R.string.caps_server_remove_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        removing = null
                        viewModel.removeServer(row)
                    },
                ) { Text(stringResource(R.string.dashboards_remove), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    enabling?.let { plugin ->
        // Enabling loads the plugin's code into the running server at once.
        AlertDialog(
            onDismissRequest = { enabling = null },
            title = { Text(stringResource(R.string.caps_plugin_enable_title, plugin.name)) },
            text = { Text(stringResource(R.string.caps_plugin_enable_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        enabling = null
                        viewModel.setPlugin(plugin, true)
                    },
                ) { Text(stringResource(R.string.caps_enable)) }
            },
            dismissButton = { TextButton(onClick = { enabling = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (adding) AddServerDialog(onAdd = viewModel::addServer, onDismiss = { adding = false })
    if (catalogOpen) {
        AppBottomSheet(onDismissRequest = { catalogOpen = false }) {
            val entries = viewModel.catalog
            if (entries == null) {
                Box(Modifier.fillMaxWidth().padding(Spacing.roomy), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            } else if (entries.isEmpty()) {
                // Hermes 1.0 took its built-in catalog out; the route still answers, with nothing in it.
                Text(stringResource(R.string.caps_catalog_empty), Modifier.padding(Spacing.large), color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = Spacing.extraLarge)) {
                    for (entry in entries) {
                        AppListItem(
                            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                            modifier = Modifier.clickable(enabled = !entry.installed) {
                                catalogOpen = false
                                installing = entry
                            },
                            headlineContent = { Text(entry.name) },
                            supportingContent = { Text(entry.description, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                            trailingContent = { if (entry.installed) Text(stringResource(R.string.caps_installed)) },
                        )
                    }
                }
            }
        }
    }
    viewModel.setup?.let { (toolset, config) ->
        ToolsetSetupSheet(toolset, config, onChoose = viewModel::chooseProvider, onSave = viewModel::saveSetupKeys, onRun = { viewModel.runSetup(it, setupTitle) }, onDismiss = viewModel::closeSetup)
    }
    if (pluginCatalogOpen) PluginCatalogSheet(viewModel.pluginCatalog, onDismiss = { pluginCatalogOpen = false })
    installing?.let { entry -> InstallEntryDialog(entry, onInstall = { env -> viewModel.install(entry, env, installTitle) }, onDismiss = { installing = null }) }
    HostJobDialog(viewModel.jobs)
}

/**
 * How a toolset is served: the services it can use, which one is in use, and the keys each
 * needs. A key is typed like a password and sent once; whether one is set is all that is shown.
 * Choosing a service decides where the tool's requests go and who pays for them, so it is asked first.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ToolsetSetupSheet(
    toolset: Toolset,
    config: ToolsetConfig?,
    onChoose: (ToolsetProvider) -> Unit,
    onSave: (Map<String, String>) -> Unit,
    onRun: (ToolsetProvider) -> Unit,
    onDismiss: () -> Unit,
) {
    // Held while the sheet is open, and never in what the screen saves.
    var typed by remember(toolset.name) { mutableStateOf(mapOf<String, String>()) }
    var choosing by remember { mutableStateOf<ToolsetProvider?>(null) }
    SecureWindow()
    AppBottomSheet(onDismissRequest = onDismiss, properties = SECURE_SHEET) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.extraLarge).padding(bottom = Spacing.extraLarge), verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
            Text(toolset.label.ifBlank { toolset.name }, style = MaterialTheme.typography.titleLarge)
            Text(toolset.tools.joinToString(", ").ifBlank { toolset.description }, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            when {
                config == null -> CircularProgressIndicator(Modifier.padding(Spacing.large))
                config.providers.isEmpty() -> Text(stringResource(R.string.caps_setup_none), color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> for (provider in config.providers) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(listOf(provider.name, provider.badge).filter { it.isNotBlank() }.joinToString(" · "), style = MaterialTheme.typography.titleSmall)
                        if (provider.tag.isNotBlank()) Text(provider.tag, style = MaterialTheme.typography.bodySmall)
                        Text(
                            text = stringResource(
                                when {
                                    provider.active -> R.string.dashboards_in_use
                                    provider.status == "ready" -> R.string.caps_setup_ready
                                    provider.status == "needs_keys" -> R.string.caps_setup_needs_keys
                                    provider.status == "needs_auth" -> R.string.caps_setup_needs_auth
                                    else -> R.string.caps_needs_setup
                                },
                            ),
                            style = MaterialTheme.typography.labelMedium,
                            color = if (provider.active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        for (need in provider.envVars) {
                            OutlinedTextField(
                                value = typed[need.key].orEmpty(),
                                onValueChange = { typed = typed + (need.key to it.trim()) },
                                modifier = Modifier.fillMaxWidth(),
                                singleLine = true,
                                label = { Text(need.key) },
                                supportingText = { Text(listOf(stringResource(if (need.isSet) R.string.providers_set else R.string.providers_not_set), need.prompt).filter { it.isNotBlank() }.joinToString(" · ")) },
                                visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
                            )
                        }
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                            val mine = provider.envVars.map { it.key }.filter { !typed[it].isNullOrEmpty() }
                            if (provider.envVars.isNotEmpty()) {
                                Button(
                                    onClick = {
                                        onSave(typed.filterKeys { it in mine })
                                        typed = typed - mine.toSet()
                                    },
                                    enabled = mine.isNotEmpty(),
                                ) { Text(stringResource(R.string.action_save)) }
                            }
                            if (provider.postSetup != null) OutlinedButton(onClick = { onRun(provider) }) { Text(stringResource(R.string.caps_setup_run)) }
                            if (!provider.active) TextButton(onClick = { choosing = provider }) { Text(stringResource(R.string.caps_setup_use)) }
                        }
                    }
                }
            }
        }
    }
    choosing?.let { provider ->
        AlertDialog(
            onDismissRequest = { choosing = null },
            title = { Text(stringResource(R.string.caps_setup_use_title, provider.name)) },
            text = { Text(listOf(provider.tag, stringResource(R.string.caps_setup_use_body)).filter { it.isNotBlank() }.joinToString("\n\n")) },
            confirmButton = {
                TextButton(
                    onClick = {
                        choosing = null
                        onChoose(provider)
                    },
                ) { Text(stringResource(R.string.caps_setup_use)) }
            },
            dismissButton = { TextButton(onClick = { choosing = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

/**
 * The plugins the host could install: to look through, not to install. Installing fetches
 * third-party code into the running server, with a consent and a scan to read carefully; that
 * is done on the host.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PluginCatalogSheet(catalog: List<CatalogPlugin>?, onDismiss: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    AppBottomSheet(onDismissRequest = onDismiss) {
        if (catalog == null) {
            Box(Modifier.fillMaxWidth().padding(Spacing.roomy), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@AppBottomSheet
        }
        val shown = remember(catalog, query) { searchPlugins(catalog, query) }
        Column(Modifier.fillMaxWidth().padding(bottom = Spacing.extraLarge)) {
            Text(pluralStringResource(R.plurals.caps_plugin_catalog_about, catalog.size, catalog.size), Modifier.padding(horizontal = Spacing.extraLarge), color = MaterialTheme.colorScheme.onSurfaceVariant)
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(horizontal = Spacing.large, vertical = Spacing.small), singleLine = true, label = { Text(stringResource(R.string.action_search)) })
            LazyColumn {
                items(shown.distinctBy { it.name }, key = { it.name }) { plugin ->
                    AppListItem(
                        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                        overlineContent = { Text(listOf(plugin.tier, plugin.category, plugin.maintainer).filter { it.isNotBlank() }.joinToString(" · ")) },
                        headlineContent = { Text(listOf(plugin.name, plugin.version).filter { it.isNotBlank() }.joinToString(" ")) },
                        supportingContent = { Text(plugin.description, maxLines = 3, overflow = TextOverflow.Ellipsis) },
                        trailingContent = { if (plugin.installed) Text(stringResource(R.string.caps_installed)) },
                    )
                }
            }
        }
    }
}

/** The apps connected through Nous Portal. Read-only: connecting one is done on the desktop. */
private fun LazyListScope.apps(view: ConnectorsView?) {
    if (view == null) return
    item { Text(stringResource(if (view.needsNous) R.string.caps_apps_needs_nous else R.string.caps_apps_about), Modifier.padding(Spacing.large), color = MaterialTheme.colorScheme.onSurfaceVariant) }
    if (view.accounts.isNotEmpty()) item { SectionTitle(stringResource(R.string.caps_apps_connected)) }
    items(view.accounts) { account ->
        AppListItem(
            headlineContent = { Text(view.catalog.firstOrNull { it.slug == account.connector }?.name ?: account.connector) },
            supportingContent = { Text(listOf(account.label, account.status).filter { it.isNotBlank() }.joinToString(" · ")) },
        )
    }
    if (view.catalog.isNotEmpty()) item { SectionTitle(stringResource(R.string.caps_apps_available)) }
    items(view.catalog, key = { "x" + it.slug }) { app ->
        AppListItem(
            overlineContent = app.category.takeIf { it.isNotBlank() }?.let { { Text(it) } },
            headlineContent = { Text(app.name) },
            supportingContent = { Text(app.description, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        )
    }
}

private fun LazyListScope.skills(viewModel: CapabilitiesViewModel, onHub: () -> Unit) {
    item {
        AppListItem(
            modifier = Modifier.clickable(onClick = onHub),
            headlineContent = { Text(stringResource(R.string.hub_title)) },
            supportingContent = { Text(stringResource(R.string.hub_about)) },
        )
    }
    for ((category, group) in viewModel.skills.groupBy { it.category }.toSortedMap()) {
        item(key = "c$category") { SectionTitle(category.ifBlank { stringResource(R.string.caps_uncategorised) }) }
        items(group.distinctBy { it.name }, key = { "s" + it.name }) { skill ->
            SwitchRow(
                title = skill.name,
                about = skill.description,
                checked = skill.enabled,
                onSwitch = { viewModel.setSkill(skill, it) },
                onClick = { viewModel.read(skill) },
                overline = listOfNotNull(skill.provenance.ifBlank { null }, stringResource(R.string.caps_locked).takeIf { skill.locked }).joinToString(" · ").ifBlank { null },
            )
        }
    }
}

/**
 * Adds an MCP server: one reached at an address, or one the host starts with a command. A
 * command is shown whole before it is sent: adding it makes the Hermes host run it.
 */
@Composable
private fun AddServerDialog(onAdd: (name: String, url: String?, command: String?, args: List<String>, auth: String, token: String?) -> Unit, onDismiss: () -> Unit) {
    var byCommand by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var target by rememberSaveable { mutableStateOf("") }
    var auth by rememberSaveable { mutableStateOf("none") }
    // A token is held here only while the form is open, and never in what the screen saves.
    var token by remember { mutableStateOf("") }
    var confirming by remember { mutableStateOf(false) }
    val parts = target.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    val plain = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii)

    fun send() {
        if (byCommand) onAdd(name, null, parts.first(), parts.drop(1), "none", null) else onAdd(name, target, null, emptyList(), auth, token.takeIf { auth == "header" })
        onDismiss()
    }
    if (auth == "header" && !byCommand) SecureWindow()
    AlertDialog(
        onDismissRequest = onDismiss,
        // A token may be typed here.
        properties = SECURE_DIALOG,
        title = { Text(stringResource(R.string.caps_server_add)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    FilterChip(selected = !byCommand, onClick = { byCommand = false }, label = { Text(stringResource(R.string.caps_server_by_url)) })
                    FilterChip(selected = byCommand, onClick = { byCommand = true }, label = { Text(stringResource(R.string.caps_server_by_command)) })
                }
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.dashboards_name)) }, singleLine = true, keyboardOptions = plain)
                OutlinedTextField(
                    value = target,
                    onValueChange = { target = it },
                    label = { Text(stringResource(if (byCommand) R.string.caps_server_command else R.string.caps_server_url)) },
                    supportingText = { Text(stringResource(if (byCommand) R.string.caps_server_command_help else R.string.caps_server_url_help)) },
                    singleLine = !byCommand,
                    keyboardOptions = plain,
                )
                if (!byCommand) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                        for ((kind, label) in listOf("none" to R.string.caps_auth_none, "oauth" to R.string.caps_auth_oauth, "header" to R.string.caps_auth_token)) {
                            FilterChip(selected = auth == kind, onClick = { auth = kind }, label = { Text(stringResource(label)) })
                        }
                    }
                    if (auth == "header") {
                        OutlinedTextField(
                            value = token,
                            onValueChange = { token = it },
                            label = { Text(stringResource(R.string.caps_server_token)) },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (byCommand) confirming = true else send() },
                enabled = name.isNotBlank() && parts.isNotEmpty() && (byCommand || auth != "header" || token.isNotEmpty()),
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
    if (confirming) {
        AlertDialog(
            onDismissRequest = { confirming = false },
            title = { Text(stringResource(R.string.caps_server_command_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                    Text(stringResource(R.string.caps_server_command_body))
                    Text(parts.joinToString(" "), fontFamily = AppStyle.codeFont)
                }
            },
            confirmButton = { TextButton(onClick = ::send) { Text(stringResource(R.string.caps_server_add)) } },
            dismissButton = { TextButton(onClick = { confirming = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

/** Installs a catalog entry, asking for the values it needs. They are sent once; the server keeps them in the profile's `.env`. */
@Composable
private fun InstallEntryDialog(entry: McpCatalogEntry, onInstall: (Map<String, String>) -> Unit, onDismiss: () -> Unit) {
    val values = remember(entry.name) { mutableStateOf(mapOf<String, String>()) }
    if (entry.requiredEnv.isNotEmpty()) SecureWindow()
    AlertDialog(
        onDismissRequest = onDismiss,
        properties = SECURE_DIALOG,
        title = { Text(entry.name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                Text(entry.description)
                Text(listOfNotNull(entry.url, entry.command?.let { (listOf(it) + entry.args).joinToString(" ") }).joinToString("\n"), fontFamily = AppStyle.codeFont, style = MaterialTheme.typography.bodySmall)
                for (need in entry.requiredEnv) {
                    OutlinedTextField(
                        value = values.value[need.name].orEmpty(),
                        onValueChange = { values.value = values.value + (need.name to it) },
                        label = { Text(need.name) },
                        supportingText = need.prompt?.let { { Text(it) } },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onInstall(values.value.filterValues { it.isNotEmpty() })
                    onDismiss()
                },
                enabled = entry.requiredEnv.filter { it.required }.all { !values.value[it.name].isNullOrEmpty() },
            ) { Text(stringResource(R.string.hub_install)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** The skills hub: what can be added to a profile. Every skill is scanned by the host before Install is offered. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SkillHubScreen(viewModel: HubViewModel, onBack: () -> Unit) {
    val installTitle = stringResource(R.string.caps_installing)
    val removeTitle = stringResource(R.string.hub_uninstalling)
    val updateTitle = stringResource(R.string.hub_updating)
    Scaffold(
        topBar = {
            BackBar(stringResource(R.string.hub_title), onBack) { TextButton(onClick = viewModel::checkUpdates) { Text(stringResource(R.string.hub_updates)) } }
        },
    ) { innerPadding ->
        Column(Modifier.padding(innerPadding)) {
            OutlinedTextField(
                value = viewModel.query,
                onValueChange = viewModel::onQuery,
                modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.large, vertical = Spacing.small),
                singleLine = true,
                label = { Text(stringResource(R.string.action_search)) },
            )
            val shown = viewModel.results ?: viewModel.featured
            LoadingList(viewModel, shown.isEmpty() && !viewModel.searching, stringResource(if (viewModel.results == null) R.string.caps_empty else R.string.search_empty), viewModel::refresh) {
                if (viewModel.searching) item { Box(Modifier.fillMaxWidth().padding(Spacing.large), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
                if (viewModel.results != null && viewModel.incomplete) item { Text(stringResource(R.string.hub_incomplete), Modifier.padding(Spacing.large), color = MaterialTheme.colorScheme.tertiary) }
                if (viewModel.results == null) item { SectionTitle(stringResource(R.string.hub_featured)) }
                items(shown, key = { it.identifier.ifEmpty { it.name } }) { skill ->
                    AppListItem(
                        modifier = Modifier.clickable { viewModel.open(skill) },
                        overlineContent = { Text(listOf(skill.source, skill.trustLevel).filter { it.isNotBlank() }.joinToString(" · ")) },
                        headlineContent = { Text(skill.name) },
                        supportingContent = { Text(skill.description, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                        trailingContent = { if (skill.identifier in viewModel.installed) Text(stringResource(R.string.caps_installed)) },
                    )
                }
            }
        }
    }
    if (viewModel.checkingUpdates || viewModel.updates != null) {
        val found = viewModel.updates
        AlertDialog(
            onDismissRequest = viewModel::closeUpdates,
            title = { Text(stringResource(R.string.hub_updates)) },
            text = {
                when {
                    found == null -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                        CircularProgressIndicator(Modifier.padding(Spacing.extraSmall))
                        Text(stringResource(R.string.hub_updates_checking))
                    }
                    found.isEmpty() -> Text(stringResource(R.string.hub_updates_none))
                    else -> Column(Modifier.verticalScroll(rememberScrollState())) { for (update in found) Text("• " + update.name) }
                }
            },
            confirmButton = {
                if (!found.isNullOrEmpty()) TextButton(onClick = { viewModel.updateAll(updateTitle) }) { Text(stringResource(R.string.hub_update_all)) }
            },
            dismissButton = { TextButton(onClick = viewModel::closeUpdates) { Text(stringResource(R.string.action_close)) } },
        )
    }
    viewModel.detail?.let { open -> HubSkillSheet(open, viewModel.installed[open.skill.identifier], onInstall = { viewModel.install(installTitle) }, onUninstall = { viewModel.uninstall(it, removeTitle) }, onDismiss = viewModel::close) }
    HostJobDialog(viewModel.jobs)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HubSkillSheet(open: HubDetail, installedAs: String?, onInstall: () -> Unit, onUninstall: (String) -> Unit, onDismiss: () -> Unit) {
    val skill: HubSkill = open.preview ?: open.skill
    AppBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.extraLarge).padding(bottom = Spacing.extraLarge), verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
            Text(skill.name, style = MaterialTheme.typography.titleLarge)
            Text(listOf(skill.source, skill.trustLevel).filter { it.isNotBlank() }.joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(skill.description)
            val scan = open.scan
            when {
                open.error != null -> Text(errorText(open.error), color = MaterialTheme.colorScheme.error)
                scan == null -> Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                    CircularProgressIndicator(Modifier.padding(Spacing.extraSmall))
                    Text(stringResource(R.string.hub_scanning))
                }
                else -> {
                    Text(stringResource(R.string.hub_scan_verdict, scan.verdict), style = MaterialTheme.typography.titleSmall, color = if (scan.installable) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error)
                    if (scan.summary.isNotBlank()) Text(scan.summary, style = MaterialTheme.typography.bodySmall)
                    for (finding in scan.findings.take(20)) {
                        Text("${finding.severity} · ${finding.file}${finding.line?.let { ":$it" }.orEmpty()}\n${finding.description}", style = MaterialTheme.typography.bodySmall)
                    }
                    if (!scan.installable && installedAs == null) {
                        Text(listOf(scan.policyReason, stringResource(R.string.hub_host_only)).filter { it.isNotBlank() }.joinToString("\n"), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                if (installedAs != null) {
                    OutlinedButton(onClick = { onUninstall(installedAs) }) { Text(stringResource(R.string.hub_uninstall)) }
                } else {
                    // Only what the host's scan allows outright. The host scans again when it installs, and has the last word.
                    Button(onClick = onInstall, enabled = scan?.installable == true) { Text(stringResource(R.string.hub_install)) }
                }
            }
            if (skill.skillMd.isNotBlank()) MessageMarkdown(skill.skillMd)
        }
    }
}
