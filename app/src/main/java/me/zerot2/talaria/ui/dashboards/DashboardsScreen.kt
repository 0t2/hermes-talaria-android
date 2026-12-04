package me.zerot2.talaria.ui.dashboards

import me.zerot2.talaria.ui.components.SettingsCard
import me.zerot2.talaria.ui.theme.AppStyle
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Alignment
import me.zerot2.talaria.ui.theme.Spacing
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import me.zerot2.talaria.ui.components.AppListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import me.zerot2.talaria.ui.components.AppBackButton
import me.zerot2.talaria.ui.components.AppTopBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import me.zerot2.talaria.Preferences
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.auth.Dashboards
import me.zerot2.talaria.auth.DashboardsState
import me.zerot2.talaria.auth.Saved
import me.zerot2.talaria.net.ServerAddress
import me.zerot2.talaria.auth.SessionState

/**
 * The dashboards saved on this phone. A tap shows that dashboard; one that needs signing in
 * opens its sign-in form. Only one is on screen at a time.
 *
 * @param appScope for what must finish although this screen goes away: signing out, removing
 * @param onPicked a row was tapped; [Dashboards.activate] has been asked for it
 * @param onBack null when there is nothing to go back to: the app started here
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardsScreen(
    dashboards: Dashboards,
    preferences: Preferences,
    appScope: CoroutineScope,
    onPicked: (id: String) -> Unit,
    onAdd: () -> Unit,
    onBack: (() -> Unit)?,
) {
    val state by dashboards.state.collectAsStateWithLifecycle()
    val ready = state as? DashboardsState.Ready ?: return
    val notices = remember { SnackbarHostState() }
    val notRevoked = stringResource(R.string.dashboards_not_revoked)
    var renaming by remember { mutableStateOf<Saved?>(null) }
    var removing by remember { mutableStateOf<Saved?>(null) }
    var headersOf by remember { mutableStateOf<String?>(null) }

    /** Signs out or removes, and says so when the server could not be told. */
    fun leave(id: String, remove: Boolean) {
        appScope.launch {
            val revoked = if (remove) dashboards.remove(id) else dashboards.signOut(id)
            if (!revoked) notices.showSnackbar(notRevoked)
        }
    }

    Scaffold(
        topBar = {
            AppTopBar(
                title = { Text(stringResource(R.string.dashboards_title)) },
                navigationIcon = {
                    if (onBack != null) {
                        AppBackButton(onBack)
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(notices) },
    ) { innerPadding ->
        Column(Modifier.fillMaxSize().padding(innerPadding).verticalScroll(rememberScrollState())) {
            SettingsCard(Modifier.padding(top = Spacing.small)) {
            for (dashboard in ready.list) {
                val record = ready.records[dashboard.id] ?: continue
                DashboardRow(
                    dashboard = dashboard,
                    record = record,
                    inUse = dashboard.id == ready.activeId,
                    onClick = {
                        appScope.launch { dashboards.activate(dashboard.id) }
                        onPicked(dashboard.id)
                    },
                    onRename = { renaming = record },
                    onHeaders = { headersOf = dashboard.id },
                    onNotify = { appScope.launch { dashboards.setNotify(dashboard.id, !record.notify) } },
                    onSignOut = { leave(dashboard.id, remove = false) },
                    onRemove = { removing = record },
                )
            }
            AppListItem(
                modifier = Modifier.clickable(onClick = onAdd),
                leadingContent = { Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) { Icon(painterResource(R.drawable.ic_add), null, tint = MaterialTheme.colorScheme.primary) } },
                headlineContent = { Text(stringResource(R.string.dashboards_add)) },
            )
            }
            if (ready.list.size > 1) SettingsCard(Modifier.padding(top = Spacing.large)) {
                AppListItem(
                    modifier = Modifier.toggleable(value = preferences.askAtLaunch, role = Role.Switch, onValueChange = preferences::askWhichAtLaunch),
                    headlineContent = { Text(stringResource(R.string.dashboards_ask_at_launch)) },
                    supportingContent = { Text(stringResource(R.string.dashboards_ask_at_launch_help)) },
                    trailingContent = { Switch(checked = preferences.askAtLaunch, onCheckedChange = null) },
                )
            }
        }
    }

    headersOf?.let { id ->
        // Read when the sheet opens, and nowhere else: the values are not for showing.
        val record = remember(id) { dashboards.record(id) }
        HeadersSheet(
            initial = record?.headers.orEmpty(),
            address = ServerAddress.parseOrNull(record?.address.orEmpty()),
            onSave = { headers ->
                headersOf = null
                appScope.launch { dashboards.setHeaders(id, headers) }
            },
            onDismiss = { headersOf = null },
        )
    }

    renaming?.let { record ->
        var name by rememberSaveable(record.id) { mutableStateOf(record.name) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text(stringResource(R.string.dashboards_rename)) },
            text = { OutlinedTextField(value = name, onValueChange = { name = it.take(40) }, singleLine = true, label = { Text(stringResource(R.string.dashboards_name)) }) },
            confirmButton = {
                TextButton(
                    onClick = {
                        renaming = null
                        appScope.launch { dashboards.rename(record.id, name) }
                    },
                ) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    removing?.let { record ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text(stringResource(R.string.dashboards_remove_title, record.name)) },
            text = { Text(stringResource(R.string.dashboards_remove_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        removing = null
                        leave(record.id, remove = true)
                    },
                ) { Text(stringResource(R.string.dashboards_remove), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { removing = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
private fun DashboardRow(
    dashboard: Dashboard,
    record: Saved,
    inUse: Boolean,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onHeaders: () -> Unit,
    onNotify: () -> Unit,
    onSignOut: () -> Unit,
    onRemove: () -> Unit,
) {
    val session by dashboard.session.state.collectAsStateWithLifecycle()
    val signedIn = session is SessionState.SignedIn
    var menu by remember { mutableStateOf(false) }
    AppListItem(
        modifier = Modifier.clickable(onClick = onClick),
        leadingContent = {
            Box(
                Modifier.size(40.dp).background(if (inUse) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.primaryContainer, MaterialTheme.shapes.small),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    painterResource(R.drawable.ic_server), null, Modifier.size(22.dp),
                    tint = if (inUse) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
        },
        overlineContent = if (inUse) {
            { Text(stringResource(R.string.dashboards_in_use)) }
        } else {
            null
        },
        headlineContent = { Text(record.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Column {
                Text(listOf(record.address, record.username).filter { it.isNotBlank() }.joinToString(" · "), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    text = stringResource(if (signedIn) R.string.dashboards_signed_in else R.string.dashboards_needs_sign_in) +
                        if (record.notify) "" else " · " + stringResource(R.string.dashboards_muted),
                    color = if (signedIn) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.tertiary,
                )
            }
        },
        trailingContent = {
            Box {
                IconButton(onClick = { menu = true }) { Icon(painterResource(R.drawable.ic_more), stringResource(R.string.action_more)) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    @Composable
                    fun item(label: Int, run: () -> Unit) = DropdownMenuItem(
                        text = { Text(stringResource(label)) },
                        onClick = {
                            menu = false
                            run()
                        },
                    )
                    item(R.string.dashboards_rename, onRename)
                    item(R.string.headers_title, onHeaders)
                    item(if (record.notify) R.string.dashboards_mute else R.string.dashboards_unmute, onNotify)
                    if (signedIn) item(R.string.action_sign_out, onSignOut)
                    item(R.string.dashboards_remove, onRemove)
                }
            }
        },
    )
}
