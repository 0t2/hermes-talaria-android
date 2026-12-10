package me.zerot2.talaria.ui.groups

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import me.zerot2.talaria.ui.components.AppBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import me.zerot2.talaria.R
import me.zerot2.talaria.bots.Bot
import me.zerot2.talaria.groups.GroupLink
import me.zerot2.talaria.groups.GroupRooms
import me.zerot2.talaria.groups.GroupState
import me.zerot2.talaria.groups.Member
import me.zerot2.talaria.groups.SeatProblem
import me.zerot2.talaria.groups.joinProblem
import me.zerot2.talaria.groups.memberName
import me.zerot2.talaria.ui.chats.relativeTime
import me.zerot2.talaria.ui.components.AppListItem
import me.zerot2.talaria.ui.components.BotAvatar
import me.zerot2.talaria.ui.components.BotDetailsButton
import me.zerot2.talaria.ui.components.LocalOpenBotDetails
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.ui.theme.AppStyle
import me.zerot2.talaria.ui.theme.Spacing

/** What the room is for, the notes every member reads, and who answers. */
@Composable
internal fun ContextDialog(viewModel: GroupViewModel, state: GroupState, titles: Map<String, String>, onDismiss: () -> Unit) {
    val now = state.context
    var purpose by remember { mutableStateOf(now?.purpose.orEmpty()) }
    var notes by remember { mutableStateOf(now?.notes.orEmpty()) }
    var routing by remember { mutableStateOf(now?.routing.orEmpty().ifEmpty { "everyone" }) }
    var lead by remember { mutableStateOf(now?.leadMemberId.orEmpty()) }
    val members = state.room?.members.orEmpty()
    val modes = state.driver?.routingModes.orEmpty().ifEmpty { listOf("everyone", "lead", "auto") }
    AlertDialog(
        onDismissRequest = { if (!viewModel.busy) onDismiss() },
        title = { Text(stringResource(R.string.group_edit_context)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                OutlinedTextField(value = purpose, onValueChange = { purpose = it }, label = { Text(stringResource(R.string.group_purpose)) }, maxLines = 3)
                OutlinedTextField(value = notes, onValueChange = { notes = it }, label = { Text(stringResource(R.string.group_notes)) }, maxLines = 6)
                Text(stringResource(R.string.group_routing), style = MaterialTheme.typography.labelLarge)
                for (mode in modes) {
                    Row(Modifier.fillMaxWidth().clickable { routing = mode }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = routing == mode, onClick = { routing = mode })
                        Text(
                            when (mode) {
                                "everyone" -> stringResource(R.string.group_routing_everyone)
                                "lead" -> stringResource(R.string.group_routing_one)
                                "auto" -> stringResource(R.string.group_routing_auto)
                                else -> mode
                            },
                        )
                    }
                }
                if (routing == "lead") {
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                        for (member in members) {
                            FilterChip(selected = lead == member.id, onClick = { lead = member.id }, label = { Text(memberName(member, titles)) })
                        }
                    }
                }
                viewModel.actionError?.let { Text(errorText(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !viewModel.busy && (routing != "lead" || lead.isNotEmpty()),
                onClick = { viewModel.saveContext(purpose, notes, routing, lead.takeIf { routing == "lead" }, onDismiss) },
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(enabled = !viewModel.busy, onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/**
 * Who sits in the room: the members to keep, and this Hermes's bots to add, two to six in all.
 * A member from another Hermes, and the one who answers first, cannot be taken out here: the
 * server refuses both.
 */
@Composable
internal fun MembersDialog(viewModel: GroupViewModel, state: GroupState, titles: Map<String, String>, onDismiss: () -> Unit) {
    val room = state.room ?: return
    // Begun again from the room as it is whenever its record changes, as after an edit refused because it had.
    var kept by remember(room.revision, room.members) { mutableStateOf(room.members.map { it.id }.toSet()) }
    var picked by remember(room.revision, room.members) { mutableStateOf(emptyList<Bot>()) }
    val keep = room.members.filter { it.id in kept }
    val joinable = viewModel.joinable(state)
    val lead = state.context?.takeIf { it.routing == "lead" }?.leadMemberId
    val total = keep.size + picked.size
    val changed = keep.size != room.members.size || picked.isNotEmpty()
    val allowed = picked.none { joinProblem(it, keep, picked - it) != null }
    AlertDialog(
        onDismissRequest = { if (!viewModel.busy) onDismiss() },
        title = { Text(stringResource(R.string.group_members)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(R.string.group_pick_hint, GroupRooms.MIN_MEMBERS.toString(), GroupRooms.MAX_MEMBERS.toString()),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                for (member in room.members) {
                    val name = memberName(member, titles)
                    val stays = when {
                        member.peer -> stringResource(R.string.group_member_peer_stays, member.handle)
                        member.id == lead -> stringResource(R.string.group_member_lead_stays)
                        else -> null
                    }
                    val checked = member.id in kept
                    SeatLine(
                        checked = checked,
                        enabled = stays == null && !viewModel.busy,
                        avatar = { BotAvatar(member.profile.ifBlank { name }, viewModel.bots[member.profile]?.color.orEmpty(), name, 32.dp) },
                        name = name,
                        about = stays ?: "@${member.handle}",
                        onToggle = { kept = if (checked) kept - member.id else kept + member.id },
                    )
                }
                if (joinable.isNotEmpty()) {
                    Text(stringResource(R.string.group_members_add), Modifier.padding(top = Spacing.medium), style = MaterialTheme.typography.labelLarge)
                }
                for (bot in joinable) {
                    val checked = bot in picked
                    val problem = joinProblem(bot, keep, picked - bot)
                    SeatLine(
                        checked = checked,
                        enabled = !viewModel.busy && (checked || (problem == null && total < GroupRooms.MAX_MEMBERS)),
                        avatar = { BotAvatar(bot.profile, bot.color, bot.title, 32.dp) },
                        name = bot.title,
                        about = when (problem) {
                            SeatProblem.ReservedName -> stringResource(R.string.group_seat_reserved)
                            SeatProblem.SameName -> stringResource(R.string.group_seat_same_name)
                            null -> "@${bot.profile}"
                        },
                        onToggle = { picked = if (checked) picked - bot else picked + bot },
                    )
                }
                viewModel.actionError?.let { Text(errorText(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !viewModel.busy && changed && allowed && total in GroupRooms.MIN_MEMBERS..GroupRooms.MAX_MEMBERS,
                onClick = { viewModel.saveMembers(keep, picked, onDismiss) },
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(enabled = !viewModel.busy, onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun SeatLine(checked: Boolean, enabled: Boolean, avatar: @Composable () -> Unit, name: String, about: String, onToggle: () -> Unit) {
    AppListItem(
        modifier = Modifier.toggleable(value = checked, enabled = enabled, role = Role.Checkbox, onValueChange = { onToggle() }),
        leadingContent = avatar,
        headlineContent = { Text(name) },
        supportingContent = { Text(about, maxLines = 2) },
        trailingContent = { Checkbox(checked = checked, onCheckedChange = null, enabled = enabled) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DetailsSheet(
    state: GroupState,
    titles: Map<String, String>,
    bots: Map<String, Bot>,
    onDisband: () -> Unit,
    onRename: () -> Unit,
    onEdit: () -> Unit,
    onMembers: () -> Unit,
    onDismiss: () -> Unit,
) {
    val room = state.room ?: return
    val live = !state.disbanded && state.link == GroupLink.Ready
    AppBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .verticalScroll(rememberScrollState())
                .padding(bottom = Spacing.extraLarge),
        ) {
            AppListItem(
                headlineContent = { Text(room.name.ifBlank { stringResource(R.string.group_untitled) }) },
                supportingContent = {
                    Column {
                        if (room.createdAt > 0) Text(stringResource(R.string.group_created, relativeTime(room.createdAt)))
                        Text(room.id, style = MaterialTheme.typography.labelSmall, fontFamily = AppStyle.codeFont)
                    }
                },
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            )
            for (member in room.members) {
                AppListItem(
                    leadingContent = { RoomMemberAvatar(member, member.profile, bots[member.profile]?.color.orEmpty(), memberName(member, titles), 32.dp) },
                    headlineContent = { Text(memberName(member, titles)) },
                    supportingContent = {
                        Text(if (member.peer) stringResource(R.string.group_member_elsewhere, member.handle) else "@${member.handle}")
                    },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
            }
            state.context?.let { context ->
                if (context.purpose.isNotBlank()) Fact(stringResource(R.string.group_purpose), context.purpose)
                if (context.notes.isNotBlank()) Fact(stringResource(R.string.group_notes), context.notes)
                val routing = when (context.routing) {
                    "everyone" -> stringResource(R.string.group_routing_everyone)
                    "lead" -> stringResource(
                        R.string.group_routing_lead,
                        room.members.firstOrNull { it.id == context.leadMemberId }?.let { memberName(it, titles) } ?: context.leadMemberId,
                    )
                    "auto" -> stringResource(R.string.group_routing_auto)
                    else -> null
                }
                routing?.let { Fact(stringResource(R.string.group_routing), it) }
            }
            state.driver?.maxRounds?.takeIf { it > 0 }?.let { Fact(stringResource(R.string.group_rounds), pluralStringResource(R.plurals.group_rounds_value, it, it)) }
            FlowRow(Modifier.padding(horizontal = Spacing.medium), horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                if (live && state.can("groups.rename")) TextButton(onClick = onRename) { Text(stringResource(R.string.group_rename)) }
                if (live && state.can("groups.context")) TextButton(onClick = onEdit) { Text(stringResource(R.string.group_edit_context)) }
                if (state.canEditMembers) TextButton(onClick = onMembers) { Text(stringResource(R.string.group_members)) }
            }
            if (state.can("groups.disband") && !state.disbanded && state.link == GroupLink.Ready) {
                OutlinedButton(onClick = onDisband, modifier = Modifier.padding(horizontal = Spacing.large, vertical = Spacing.medium)) {
                    Text(stringResource(R.string.group_disband))
                }
            }
        }
    }
}

@Composable
private fun Fact(label: String, value: String) {
    AppListItem(
        overlineContent = { Text(label) },
        // Written on another client, possibly by a bot: plain text.
        headlineContent = { Text(value, style = MaterialTheme.typography.bodyMedium) },
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}

/** A room may include bots hosted on another Hermes or messages from a member who has left. */
@Composable
internal fun RoomMemberAvatar(member: Member?, profile: String, color: String, name: String, size: Dp) {
    RoomMemberDetails(member, profile, name) { open ->
        BotDetailsButton(onClick = open, name = name) { BotAvatar(profile.ifBlank { name }, color, name, size) }
    }
}

@Composable
internal fun RoomMemberName(member: Member?, profile: String, name: String, label: String) {
    RoomMemberDetails(member, profile, name) { open ->
        Box(
            Modifier.clickable(role = Role.Button, onClickLabel = stringResource(R.string.bot_details_for, name), onClick = open)
                .sizeIn(minWidth = 48.dp, minHeight = 48.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        }
    }
}

@Composable
private fun RoomMemberDetails(member: Member?, profile: String, name: String, content: @Composable (() -> Unit) -> Unit) {
    val openBot = LocalOpenBotDetails.current
    var showMember by remember(member, profile) { mutableStateOf(false) }
    content {
        if (member != null && !member.peer && member.profile.isNotBlank() && openBot != null) {
            openBot(member.profile, name)
        } else showMember = true
    }
    if (showMember) {
        AlertDialog(
            onDismissRequest = { showMember = false },
            title = { Text(name) },
            text = {
                Column {
                    if (member?.peer == true) Text(stringResource(R.string.group_member_elsewhere, member.handle))
                    else if (member == null) Text(stringResource(R.string.group_former_member))
                    else if (member.handle.isNotBlank()) Text("@${member.handle}")
                    if (profile.isNotBlank() && profile != name) Text(profile)
                }
            },
            confirmButton = { TextButton(onClick = { showMember = false }) { Text(stringResource(R.string.action_close)) } },
        )
    }
}
