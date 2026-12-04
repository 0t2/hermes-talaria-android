package me.zerot2.talaria.ui.dashboards

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.auth.Dashboards
import me.zerot2.talaria.auth.DashboardsState
import me.zerot2.talaria.auth.Saved
import me.zerot2.talaria.auth.SessionState
import me.zerot2.talaria.ui.components.AppListItem
import me.zerot2.talaria.ui.theme.Spacing

/**
 * The dashboards saved on this phone, to show another in place of the one in use. Renaming,
 * headers and removal stay on the full list, which [onManage] opens.
 *
 * @param onSwitch a dashboard other than the one in use was picked; nothing has been asked of [dashboards] yet
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DashboardSwitcher(
    dashboards: Dashboards,
    onSwitch: (id: String) -> Unit,
    onAdd: () -> Unit,
    onManage: () -> Unit,
    onDismiss: () -> Unit,
) {
    val state by dashboards.state.collectAsStateWithLifecycle()
    val ready = state as? DashboardsState.Ready ?: return
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = Spacing.large)) {
            Text(
                stringResource(R.string.dashboards_switch_title),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.padding(horizontal = Spacing.extraLarge).padding(bottom = Spacing.small),
            )
            for (dashboard in ready.list) {
                val record = ready.records[dashboard.id] ?: continue
                val inUse = dashboard.id == ready.activeId
                SwitcherRow(dashboard, record, inUse) { if (inUse) onDismiss() else onSwitch(dashboard.id) }
            }
            HorizontalDivider(Modifier.padding(vertical = Spacing.small, horizontal = Spacing.large))
            ActionRow(R.drawable.ic_add, R.string.dashboards_add, onAdd)
            ActionRow(R.drawable.ic_settings, R.string.dashboards_manage, onManage)
        }
    }
}

@Composable
private fun SwitcherRow(dashboard: Dashboard, record: Saved, inUse: Boolean, onClick: () -> Unit) {
    val session by dashboard.session.state.collectAsStateWithLifecycle()
    val signedIn = session is SessionState.SignedIn
    AppListItem(
        modifier = Modifier.clickable(onClick = onClick),
        leadingContent = {
            Box(
                Modifier.size(40.dp).background(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.shapes.small),
                contentAlignment = Alignment.Center,
            ) {
                // A dashboard named after its address (127.0.0.1) has no letter worth showing.
                val initial = record.name.trim().firstOrNull()?.takeIf { it.isLetter() }
                if (initial != null) {
                    Text(initial.uppercase(), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onPrimaryContainer)
                } else {
                    Icon(painterResource(R.drawable.ic_server), null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
        },
        headlineContent = { Text(record.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = {
            Column {
                Text(listOf(record.address, record.username).filter { it.isNotBlank() }.joinToString(" · "), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    stringResource(if (signedIn) R.string.dashboards_signed_in else R.string.dashboards_needs_sign_in),
                    color = if (signedIn) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.tertiary,
                )
            }
        },
        trailingContent = if (inUse) {
            { Icon(painterResource(R.drawable.ic_check), stringResource(R.string.dashboards_in_use), tint = MaterialTheme.colorScheme.primary) }
        } else {
            null
        },
    )
}

@Composable
private fun ActionRow(icon: Int, label: Int, onClick: () -> Unit) {
    AppListItem(
        modifier = Modifier.clickable(onClick = onClick),
        leadingContent = {
            Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
                Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.primary)
            }
        },
        headlineContent = { Text(stringResource(label)) },
    )
}
