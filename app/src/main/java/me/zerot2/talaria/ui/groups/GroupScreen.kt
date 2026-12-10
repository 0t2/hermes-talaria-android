package me.zerot2.talaria.ui.groups

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import me.zerot2.talaria.ui.components.ChatScaffold
import androidx.compose.material3.Surface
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import me.zerot2.talaria.R
import me.zerot2.talaria.chat.ApprovalRequest
import me.zerot2.talaria.groups.GroupLink
import me.zerot2.talaria.groups.GroupState
import me.zerot2.talaria.groups.PendingAction
import me.zerot2.talaria.groups.StopState
import me.zerot2.talaria.groups.memberName
import me.zerot2.talaria.notify.ReplyWatchService
import me.zerot2.talaria.ui.components.AppBackButton
import me.zerot2.talaria.ui.components.AppTopBar
import me.zerot2.talaria.ui.components.LocalChatChrome
import me.zerot2.talaria.ui.components.MenuButton
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.ui.theme.Spacing
import me.zerot2.talaria.ui.transcript.ApprovalCard
import me.zerot2.talaria.ui.transcript.ReadAloudControls
import me.zerot2.talaria.ui.transcript.rememberReplyReader
import me.zerot2.talaria.groups.RoomMessage
import me.zerot2.talaria.groups.buildRoomItems
import me.zerot2.talaria.voice.Speech
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A group chat: the user and several bots in one conversation, run by Hermes itself. */
@Composable
internal fun GroupScreen(
    dashboard: String,
    viewModel: GroupViewModel,
    onBack: () -> Unit,
    speech: ((String?) -> Speech)? = null,
    autoRead: Boolean = false,
) {
    val context = LocalContext.current.applicationContext
    LifecycleStartEffect(viewModel) {
        ReplyWatchService.stopWatchingRoom(context, dashboard, viewModel.roomId)
        viewModel.setActive(true)
        onStopOrDispose {
            // Members still at work when the user leaves: followed from outside, to say when they are done.
            if (viewModel.room.driver?.busy == true) ReplyWatchService.watchRoom(context, dashboard, viewModel.roomId, viewModel.title)
            viewModel.setActive(false)
        }
    }
    var details by rememberSaveable { mutableStateOf(false) }
    var confirmDisband by rememberSaveable { mutableStateOf(false) }
    var renaming by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf(false) }
    var seating by rememberSaveable { mutableStateOf(false) }
    val state = viewModel.room
    val titles = viewModel.bots.mapValues { it.value.title }

    val reader = rememberReplyReader(viewModel)
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(viewModel, reader, speech, autoRead, lifecycle) {
        if (!autoRead || speech == null) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var epoch: Long? = null
            var seen = 0L
            snapshotFlow { viewModel.room }.collect { frame ->
                if (frame.link != GroupLink.Ready) {
                    epoch = null
                    return@collect
                }
                val room = frame.room ?: return@collect
                val old = seen.takeIf { epoch == room.epoch }
                seen = maxOf(old ?: room.latestSeq, frame.events.lastOrNull()?.seq ?: 0L)
                epoch = room.epoch
                if (old == null) return@collect
                val added = frame.events.filter { it.seq > old }
                if (added.isNotEmpty()) {
                    val messages = withContext(Dispatchers.Default) { buildRoomItems(room, added).filterIsInstance<RoomMessage>() }
                    for (message in messages) {
                        if (message.memberId.isNotEmpty() && message.text.isNotBlank()) {
                            reader.read(speech(message.speechProfile(room.members)), message.text, enqueue = true)
                        }
                    }
                }
            }
        }
    }
    GroupContent(
        viewModel = viewModel,
        state = state,
        titles = titles,
        onDetails = { details = true },
        readAloudControls = { ReadAloudControls(reader) },
        onReadAloud = speech?.let { source -> { message -> reader.read(source(message.speechProfile(state.room?.members.orEmpty())), message.text) } },
        onBack = onBack,
    )
    if (details) {
        DetailsSheet(
            state = state,
            titles = titles,
            bots = viewModel.bots,
            onDisband = { confirmDisband = true },
            onRename = { renaming = true },
            onEdit = { editing = true },
            onMembers = {
                viewModel.dismissError()
                seating = true
            },
            onDismiss = { details = false },
        )
    }
    if (renaming) {
        var name by remember { mutableStateOf(state.room?.name.orEmpty()) }
        AlertDialog(
            onDismissRequest = { if (!viewModel.busy) renaming = false },
            title = { Text(stringResource(R.string.group_rename)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    OutlinedTextField(value = name, onValueChange = { name = it.take(200) }, singleLine = true, label = { Text(stringResource(R.string.group_name)) })
                    viewModel.actionError?.let { Text(errorText(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                TextButton(enabled = !viewModel.busy && name.isNotBlank() && name.trim() != state.room?.name, onClick = { viewModel.rename(name) { renaming = false } }) {
                    Text(stringResource(R.string.action_save))
                }
            },
            dismissButton = { TextButton(enabled = !viewModel.busy, onClick = { renaming = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (editing) {
        ContextDialog(viewModel, state, titles, onDismiss = { editing = false })
    }
    if (seating) {
        MembersDialog(viewModel, state, titles, onDismiss = { seating = false })
    }
    if (confirmDisband) {
        AlertDialog(
            onDismissRequest = { if (!viewModel.busy) confirmDisband = false },
            title = { Text(stringResource(R.string.group_disband_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    Text(stringResource(R.string.group_disband_text))
                    viewModel.actionError?.let { Text(errorText(it), color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !viewModel.busy,
                    onClick = {
                        viewModel.disband {
                            confirmDisband = false
                            details = false
                        }
                    },
                ) { Text(stringResource(R.string.group_disband)) }
            },
            dismissButton = {
                TextButton(enabled = !viewModel.busy, onClick = { confirmDisband = false }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GroupContent(
    viewModel: GroupViewModel,
    state: GroupState,
    titles: Map<String, String>,
    onDetails: () -> Unit,
    readAloudControls: @Composable () -> Unit,
    onReadAloud: ((RoomMessage) -> Unit)?,
    onBack: () -> Unit,
) {
    val members = state.room?.members.orEmpty()
    val gone = state.link is GroupLink.Gone || state.link == GroupLink.TooOld
    var searching by rememberSaveable { mutableStateOf(false) }
    ChatScaffold(
        topBar = {
            val chrome = LocalChatChrome.current
            AppTopBar(
                title = chrome?.title ?: { Text(viewModel.title.ifBlank { stringResource(R.string.group_untitled) }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    if (chrome?.home == true) chrome.onMenu?.let { MenuButton(it) } else AppBackButton(onBack)
                },
                actions = {
                    IconButton(onClick = { searching = true }, enabled = viewModel.items.isNotEmpty() && !gone) {
                        Icon(painterResource(R.drawable.ic_search), stringResource(R.string.group_find))
                    }
                    IconButton(onClick = onDetails, enabled = state.room != null) {
                        Icon(painterResource(R.drawable.ic_info), stringResource(R.string.group_details))
                    }
                },
            )
        },
        bottomBar = {
            Column(
                modifier = Modifier
                    .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
                    .padding(horizontal = Spacing.medium, vertical = Spacing.small),
                verticalArrangement = Arrangement.spacedBy(Spacing.small),
            ) {
                LinkLine(state)
                readAloudControls()
                Attention(viewModel, state, titles)
                // In a dialog this is shown there instead.
                viewModel.actionError?.let {
                    Text(errorText(it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
                if (!state.disbanded && !gone) {
                    Composer(viewModel, state, members)
                } else if (state.disbanded) {
                    Text(
                        text = stringResource(R.string.group_disbanded_footer),
                        modifier = Modifier.fillMaxWidth(),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        },
    ) { innerPadding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            if (members.isNotEmpty() && !state.disbanded) StatusStrip(viewModel, state, titles)
            Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                when {
                    gone -> Text(
                        text = (state.link as? GroupLink.Gone)?.let { errorText(it.refusal) } ?: stringResource(R.string.group_too_old),
                        modifier = Modifier.padding(Spacing.roomy),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    state.room == null && state.link !is GroupLink.Offline -> CircularProgressIndicator()
                    viewModel.items.isEmpty() -> Text(
                        text = stringResource(R.string.group_empty),
                        modifier = Modifier.padding(Spacing.roomy),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center,
                    )
                    else -> Messages(viewModel, state, titles, searching, onCloseSearch = { searching = false }, onReadAloud = onReadAloud)
                }
            }
        }
    }
}

private fun RoomMessage.speechProfile(members: List<me.zerot2.talaria.groups.Member>): String? =
    profile.takeIf { it.isNotBlank() && members.any { member -> member.id == memberId && !member.peer } }

/** Says why nothing can be done right now. Nothing while connected and current. */
@Composable
private fun LinkLine(state: GroupState) {
    val text = when (val link = state.link) {
        GroupLink.Connecting -> stringResource(R.string.link_connecting)
        is GroupLink.Offline -> if (link.final) errorText(link.error) else stringResource(R.string.link_retrying, errorText(link.error))
        GroupLink.Ready -> when {
            state.capabilities?.driver == false -> stringResource(R.string.group_worker_down)
            state.stale != null && state.unconfirmed == null -> stringResource(R.string.chats_stale, errorText(state.stale))
            else -> return
        }
        else -> return
    }
    Text(text, Modifier.padding(horizontal = Spacing.extraSmall), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
}

/** One pill per member saying what it is doing, and Stop while there is something to stop. */
@Composable
private fun StatusStrip(viewModel: GroupViewModel, state: GroupState, titles: Map<String, String>) {
    val driver = state.driver
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = Spacing.medium),
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (member in state.room?.members.orEmpty()) {
            val activity = driver?.activity?.firstOrNull { it.memberId == member.id }
            val action = driver?.actions?.firstOrNull { it.memberId == member.id }
            val doing = when {
                action is PendingAction.Approval -> stringResource(R.string.group_pill_approval)
                action is PendingAction.Blocked -> stringResource(R.string.group_pill_stuck)
                activity?.status == "queued" -> stringResource(R.string.group_pill_waiting)
                activity?.status == "stopping" -> stringResource(R.string.group_pill_stopping)
                activity?.status == "running" -> activity.tool.ifBlank { stringResource(R.string.group_pill_writing) }
                else -> null
            }
            AssistChip(
                onClick = { viewModel.mention(member.handle) },
                label = {
                    val name = memberName(member, titles)
                    Text(if (doing == null) name else "$name · $doing", maxLines = 1)
                },
            )
        }
        val stoppable = state.can("groups.stop") && (driver?.busy == true || state.unconfirmed?.sending == true || state.stop != StopState.None)
        if (stoppable) {
            OutlinedButton(onClick = viewModel::stop, enabled = state.stop == StopState.None && state.link == GroupLink.Ready) {
                Icon(painterResource(R.drawable.ic_stop), null, Modifier.size(16.dp))
                Text(
                    text = stringResource(if (state.stop == StopState.None) R.string.action_stop else R.string.group_stop_requested),
                    modifier = Modifier.padding(start = 6.dp),
                )
            }
        }
    }
}

/** What waits for the user: approvals, turns that hold the room up, a message that may not have arrived. */
@Composable
private fun Attention(viewModel: GroupViewModel, state: GroupState, titles: Map<String, String>) {
    val members = state.room?.members.orEmpty().associateBy { it.id }
    fun who(id: String) = members[id]?.let { memberName(it, titles) } ?: id
    val driver = state.driver
    if (state.can("groups.approve")) {
        // One at a time, oldest first: a member is blocked on it.
        (driver?.actions?.firstOrNull { it is PendingAction.Approval } as? PendingAction.Approval)?.let { approval ->
            // What cannot be read cannot be allowed.
            val describable = approval.command.isNotBlank() || approval.description.isNotBlank()
            ApprovalCard(
                request = ApprovalRequest(
                    id = approval.requestId,
                    requestId = approval.requestId,
                    kind = "command",
                    subject = approval.command,
                    description = approval.description,
                    choices = approval.choices.filter { it == "deny" || describable },
                ),
                onAnswer = { viewModel.answer(approval, it) },
                title = stringResource(R.string.group_approval_title, who(approval.memberId)),
            )
        }
    }
    // What to settle, once the user has said yes: true for a retry, false for a discard.
    var settling by remember { mutableStateOf<Pair<PendingAction.Blocked, Boolean>?>(null) }
    driver?.actions?.filterIsInstance<PendingAction.Blocked>()?.forEach { blocked ->
        // The server says which of the two it offers for this turn; a stall in starting up can only be tried again.
        val canRetry = (blocked.kind == "retry" || blocked.preparation) && state.can("groups.retry")
        val canDiscard = blocked.kind == "discard" && !blocked.preparation && state.can("groups.discard")
        NoteCard(
            when {
                blocked.preparation -> stringResource(R.string.group_blocked_preparing, driver.lastError.take(300).ifBlank { "…" })
                canRetry || canDiscard -> stringResource(R.string.group_blocked_turn_here, who(blocked.memberId))
                else -> stringResource(R.string.group_blocked_turn, who(blocked.memberId))
            },
        ) {
            val ready = state.link == GroupLink.Ready && !viewModel.busy
            if (canRetry) TextButton(onClick = { settling = blocked to true }, enabled = ready) { Text(stringResource(R.string.action_retry)) }
            if (canDiscard) TextButton(onClick = { settling = blocked to false }, enabled = ready) { Text(stringResource(R.string.group_discard_turn)) }
        }
    }
    settling?.let { (blocked, again) ->
        AlertDialog(
            onDismissRequest = { settling = null },
            text = { Text(stringResource(if (again) R.string.group_ask_retry else R.string.group_ask_discard, who(blocked.memberId).ifBlank { stringResource(R.string.group_the_members) })) },
            confirmButton = {
                TextButton(
                    onClick = {
                        settling = null
                        if (again) viewModel.retry(blocked) else viewModel.discard(blocked)
                    },
                ) { Text(stringResource(if (again) R.string.action_retry else R.string.group_discard_turn)) }
            },
            dismissButton = { TextButton(onClick = { settling = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    if (driver?.blocked == true && driver.actions.isEmpty()) NoteCard(stringResource(R.string.group_blocked_settling))
    if (state.journalBroken) {
        NoteCard(stringResource(R.string.group_journal_broken)) {
            TextButton(onClick = viewModel::discardBrokenJournal) { Text(stringResource(R.string.group_discard)) }
        }
    }
    state.unconfirmed?.let { sent ->
        NoteCard(
            text = if (sent.sending) stringResource(R.string.group_sending) else stringResource(R.string.group_unconfirmed),
            quote = sent.text,
        ) {
            if (!sent.sending) {
                TextButton(onClick = viewModel::retrySend, enabled = state.link == GroupLink.Ready && !viewModel.busy) {
                    Text(stringResource(R.string.action_retry))
                }
                TextButton(onClick = viewModel::discardSend, enabled = !viewModel.busy) { Text(stringResource(R.string.group_discard)) }
            }
        }
    }
}

@Composable
private fun NoteCard(text: String, quote: String? = null, actions: @Composable () -> Unit = {}) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        shape = MaterialTheme.shapes.large,
    ) {
        Column(Modifier.padding(horizontal = Spacing.large, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
            Text(text, style = MaterialTheme.typography.bodyMedium)
            quote?.let { Text(it, style = MaterialTheme.typography.bodySmall, maxLines = 3, overflow = TextOverflow.Ellipsis) }
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) { actions() }
        }
    }
}
