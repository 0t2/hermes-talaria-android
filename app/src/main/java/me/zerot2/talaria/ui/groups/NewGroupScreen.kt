package me.zerot2.talaria.ui.groups

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import me.zerot2.talaria.R
import me.zerot2.talaria.groups.GroupRooms
import me.zerot2.talaria.groups.Room
import me.zerot2.talaria.groups.SeatProblem
import me.zerot2.talaria.ui.components.AppListItem
import me.zerot2.talaria.ui.components.AppBackButton
import me.zerot2.talaria.ui.components.AppTopBar
import me.zerot2.talaria.ui.components.BotAvatar
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.ui.theme.Spacing

/** Picks two to six of this Hermes's bots and puts them in a new group chat. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
/** @param onBack null where there is nowhere to go back to, as in the pane beside the bots */
fun NewGroupScreen(viewModel: NewGroupViewModel, onCreated: (Room) -> Unit, onBack: (() -> Unit)?) {
    val candidates = viewModel.candidates
    Scaffold(
        topBar = {
            AppTopBar(
                title = { Text(stringResource(R.string.group_new)) },
                navigationIcon = {
                    onBack?.let { AppBackButton(it) }
                },
            )
        },
        bottomBar = {
            // Above the gesture bar, wherever the screen is shown.
            Column(Modifier.navigationBarsPadding().padding(horizontal = Spacing.large, vertical = Spacing.medium)) {
                viewModel.error?.takeIf { candidates != null }?.let {
                    Text(errorText(it), Modifier.padding(bottom = Spacing.small), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                Button(onClick = { viewModel.create(onCreated) }, enabled = viewModel.canCreate, modifier = Modifier.fillMaxWidth()) {
                    if (viewModel.busy) {
                        CircularProgressIndicator(Modifier.padding(2.dp), strokeWidth = 2.dp)
                    } else {
                        Text(stringResource(R.string.group_create))
                    }
                }
            }
        },
    ) { innerPadding ->
        Box(
            Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.Center,
        ) {
            when {
                candidates == null && viewModel.error == null -> CircularProgressIndicator()
                candidates == null -> Column(Modifier.padding(Spacing.roomy), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(errorText(viewModel.error!!), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                    Button(onClick = viewModel::load, modifier = Modifier.padding(top = Spacing.large)) { Text(stringResource(R.string.action_retry)) }
                }
                else -> LazyColumn(Modifier.fillMaxSize()) {
                    item(key = "name") {
                        OutlinedTextField(
                            value = viewModel.name,
                            onValueChange = viewModel::rename,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = Spacing.large, vertical = Spacing.small),
                            label = { Text(stringResource(R.string.group_name)) },
                            singleLine = true,
                        )
                        Text(
                            text = stringResource(R.string.group_pick_hint, GroupRooms.MIN_MEMBERS.toString(), GroupRooms.MAX_MEMBERS.toString()),
                            modifier = Modifier.padding(horizontal = Spacing.large, vertical = Spacing.extraSmall),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    items(candidates, key = { it.profile }) { bot ->
                        val problem = viewModel.problem(bot)
                        val checked = bot in viewModel.picked
                        AppListItem(
                            modifier = Modifier.toggleable(
                                value = checked,
                                enabled = problem == null || checked,
                                role = Role.Checkbox,
                                onValueChange = { viewModel.toggle(bot) },
                            ),
                            leadingContent = { BotAvatar(bot.profile, bot.color, bot.title, 36.dp) },
                            headlineContent = { Text(bot.title) },
                            supportingContent = {
                                when (problem) {
                                    SeatProblem.ReservedName -> Text(stringResource(R.string.group_seat_reserved), color = MaterialTheme.colorScheme.error)
                                    SeatProblem.SameName -> Text(stringResource(R.string.group_seat_same_name), color = MaterialTheme.colorScheme.error)
                                    null -> if (bot.description.isNotBlank()) Text(bot.description, maxLines = 1)
                                }
                            },
                            trailingContent = { Checkbox(checked = checked, onCheckedChange = null) },
                        )
                    }
                }
            }
        }
    }
}
