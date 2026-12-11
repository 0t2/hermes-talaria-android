package me.zerot2.talaria.ui.bots

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.IconButton
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material3.ListItemDefaults
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import me.zerot2.talaria.chat.ChatActivity
import me.zerot2.talaria.ui.chats.SearchBar
import me.zerot2.talaria.ui.navigation.LocalTabReselect
import me.zerot2.talaria.ui.theme.look
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.HorizontalDivider
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlinx.coroutines.sync.withPermit
import me.zerot2.talaria.R
import me.zerot2.talaria.bots.Bot
import me.zerot2.talaria.bots.BotChat
import me.zerot2.talaria.groups.Room
import me.zerot2.talaria.groups.memberName
import me.zerot2.talaria.integration.ChatShortcuts
import me.zerot2.talaria.ui.chats.relativeTime
import me.zerot2.talaria.ui.components.AppListItem
import me.zerot2.talaria.ui.components.EmptyState
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import me.zerot2.talaria.ui.components.BotAvatar
import me.zerot2.talaria.ui.theme.LocalAppearance
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import me.zerot2.talaria.ui.theme.ClassicFinish
import me.zerot2.talaria.ui.theme.AppAppearance
import me.zerot2.talaria.ui.components.PlaceholderLine
import me.zerot2.talaria.ui.components.SkeletonRows
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.ui.theme.Spacing
import me.zerot2.talaria.ui.theme.TalariaTheme

/**
 * The bots of this Hermes: every profile is one. Tapping a bot opens the one chat that is its own.
 * Laid out as the chat list is: no title bar, search on the first heading, pinned bots first, a
 * dot on a bot that said something new, and a button in the corner for a new bot.
 *
 * @param onOpen told the bot and the stored id of its chat
 */
@Composable
fun BotsScreen(
    viewModel: BotsViewModel,
    onOpen: (Bot, sessionId: String) -> Unit,
    onOpenRoom: (Room) -> Unit,
    onNewRoom: () -> Unit,
    /** Opens the page where a bot is managed; null for a new bot. */
    onManage: (Bot?) -> Unit = {},
    /** The rooms open beside the list, marked in it. */
    selectedRooms: Set<String> = emptySet(),
    /** The profiles of the bots whose chats are open beside the list, marked in it. */
    selectedBots: Set<String> = emptySet(),
    /** Opens a bot's chat beside the one open; null where there is no room for a second. */
    onOpenBeside: ((Bot, sessionId: String) -> Unit)? = null,
    /** Opens a room beside the chat open; null where there is no room for a second. */
    onOpenRoomBeside: ((Room) -> Unit)? = null,
) {
    LifecycleStartEffect(viewModel) {
        viewModel.setActive(true)
        onStopOrDispose { viewModel.setActive(false) }
    }
    BotsContent(
        state = viewModel.state,
        avatars = viewModel.avatars,
        onOpen = { bot -> viewModel.open(bot) { id -> onOpen(bot, id) } },
        onOpenRoom = onOpenRoom,
        onNewRoom = onNewRoom,
        onDismissError = viewModel::dismissOpenError,
        onManage = onManage,
        onPin = viewModel::setPinned,
        onDismissPinError = viewModel::dismissPinError,
        onHide = viewModel::setHidden,
        onDismissHideError = viewModel::dismissHideError,
        onDisband = viewModel::disband,
        onDismissDisbandError = viewModel::dismissDisbandError,
        listState = viewModel.listState,
        previewOf = viewModel::previewOf,
        previewPending = viewModel::previewPending,
        loadPreview = viewModel::loadPreview,
        selectedRooms = selectedRooms,
        selectedBots = selectedBots,
        onOpenBeside = onOpenBeside?.let { beside -> { bot -> viewModel.open(bot) { id -> beside(bot, id) } } },
        onOpenRoomBeside = onOpenRoomBeside,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BotsContent(
    state: BotsState,
    avatars: Map<String, ImageBitmap>,
    onOpen: (Bot) -> Unit,
    onOpenRoom: (Room) -> Unit,
    onNewRoom: () -> Unit,
    onDismissError: () -> Unit,
    onManage: (Bot?) -> Unit = {},
    onPin: (Bot, Boolean) -> Unit = { _, _ -> },
    onDismissPinError: () -> Unit = {},
    onHide: (Bot, Boolean) -> Unit = { _, _ -> },
    onDismissHideError: () -> Unit = {},
    onDisband: (Room, () -> Unit) -> Unit = { _, _ -> },
    onDismissDisbandError: () -> Unit = {},
    /** Where the list is scrolled to; it outlives the tab. */
    listState: LazyListState = rememberLazyListState(),
    previewOf: (Bot) -> me.zerot2.talaria.chat.VisibleChatPreview? = { null },
    previewPending: (Bot) -> Boolean = { false },
    loadPreview: suspend (Bot) -> Unit = {},
    selectedRooms: Set<String> = emptySet(),
    selectedBots: Set<String> = emptySet(),
    onOpenBeside: ((Bot) -> Unit)? = null,
    onOpenRoomBeside: ((Room) -> Unit)? = null,
) {
    val previewLimit = remember { kotlinx.coroutines.sync.Semaphore(3) }
    val appearance = LocalAppearance.current
    var query by rememberSaveable { mutableStateOf<String?>(null) }
    val searching = query != null
    BackHandler(enabled = searching) { query = null }
    // The id of the room whose disbanding is being confirmed.
    var disbandRoom by rememberSaveable { mutableStateOf<String?>(null) }
    // The Hidden section at the end of the list is open. Not kept on the server: closed on each visit, as on Hermes Desktop.
    var hiddenOpen by rememberSaveable { mutableStateOf(false) }
    // Tapping the Bots tab again goes back to the top, where search is.
    val taps = LocalTabReselect.current?.count ?: 0
    LaunchedEffect(taps) { if (taps > 0) listState.animateScrollToItem(0) }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
        // No title bar: the tab below already says where this is, as on the chat list.
        topBar = { if (searching) SearchBar(query.orEmpty(), { query = it }, stringResource(R.string.bots_search_hint)) },
        floatingActionButton = {
            // New bots are added from Settings, so a long list of bots cannot push this out of reach.
            if (!searching && state.loaded && state.groups.supported && state.groups.canCreate) {
                FloatingActionButton(
                    onClick = onNewRoom,
                    shape = appearance.look?.field ?: CircleShape,
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) {
                    Icon(painterResource(R.drawable.ic_group_new), stringResource(R.string.group_new))
                }
            }
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentAlignment = Alignment.Center,
        ) {
            when {
                !state.loaded -> SkeletonRows(Modifier.fillMaxSize(), leading = 44.dp)
                // Every bot hidden still shows the list, so that the Hidden section can bring one back.
                state.bots.isEmpty() && state.hiddenBots.isEmpty() -> EmptyState(
                    text = state.error?.let { errorText(it) } ?: stringResource(R.string.bots_empty),
                    icon = R.drawable.ic_bot.takeIf { state.error == null },
                )
                else -> {
                // A hairline between bots where the appearance has one between chats, and a bot that comes or goes is seen to.
                val dividers = appearance.hasRowDividers
                val now = remember(state.bots) { System.currentTimeMillis() / 1000.0 }
                val sections = remember(state.bots, query, now) { botSections(state.bots, now, query) }
                val (hasHidden, hiddenRows) = remember(state.hiddenBots, hiddenOpen, query) { hiddenSection(state.hiddenBots, hiddenOpen, query) }
                val groups = state.groups
                val rooms = if (!groups.supported) emptyList() else if (searching) {
                    val wanted = query.orEmpty().trim()
                    groups.rooms.filter { wanted.isEmpty() || it.name.contains(wanted, ignoreCase = true) }
                } else groups.rooms
                val search: (@Composable () -> Unit)? = if (searching) null else {
                    {
                        IconButton(onClick = { query = "" }) {
                            Icon(painterResource(R.drawable.ic_search), stringResource(R.string.action_search))
                        }
                    }
                }
                // A section that appears above the top (the group chats once read, a bot just pinned) is
                // shown rather than left just out of sight, as the chat list does.
                // Group chats get a heading of their own only once there are some.
                val showGroups = groups.supported && rooms.isNotEmpty()
                val top = if (showGroups) "groups" else sections.firstOrNull()?.first?.name
                LaunchedEffect(top) { if (listState.firstVisibleItemIndex <= 2) listState.scrollToItem(0) }
                // The search button sits on whichever heading comes first.
                var firstHeading = true
                fun takeSearch(): (@Composable () -> Unit)? = search?.takeIf { firstHeading }.also { firstHeading = false }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    // Room below the last bot for the button in the corner.
                    contentPadding = PaddingValues(bottom = 96.dp),
                ) {
                    state.error?.let { error ->
                        item(key = "error") {
                            Text(
                                text = stringResource(R.string.chats_stale, errorText(error)),
                                modifier = Modifier.padding(horizontal = Spacing.large, vertical = Spacing.small),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                    if (showGroups) {
                        val action = takeSearch()
                        item(key = "groups-header") { SectionHeader(stringResource(R.string.groups_title), action) }
                        if (groups.capabilities?.driver == false) {
                            item(key = "groups-worker") {
                                Text(
                                    text = stringResource(R.string.group_worker_down),
                                    modifier = Modifier.padding(horizontal = Spacing.large, vertical = Spacing.extraSmall),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        items(rooms, key = { "room:" + it.id }) { room ->
                            val titles = remember(state.bots, state.hiddenBots) { (state.bots + state.hiddenBots).associate { it.profile to it.title } }
                            var menu by remember { mutableStateOf(false) }
                            val canDisband = groups.capabilities?.methods?.contains("groups.disband") == true
                            // The menu opens over the row it belongs to.
                            Box {
                                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                                    if (onOpenRoomBeside != null) DropdownMenuItem(
                                        text = { Text(stringResource(R.string.chat_open_beside)) },
                                        onClick = {
                                            menu = false
                                            onOpenRoomBeside(room)
                                        },
                                    )
                                    if (canDisband) DropdownMenuItem(
                                        text = { Text(stringResource(R.string.group_disband), color = MaterialTheme.colorScheme.error) },
                                        onClick = {
                                            menu = false
                                            disbandRoom = room.id
                                        },
                                    )
                                }
                                val open = room.id in selectedRooms
                                val hasMenu = canDisband || onOpenRoomBeside != null
                                AppListItem(
                                    // A long press offers to open the room beside the chat open, and to disband it when the server can.
                                    modifier = Modifier.combinedClickable(
                                        onClick = { onOpenRoom(room) },
                                        onLongClick = if (hasMenu) ({ menu = true }) else null,
                                        onLongClickLabel = if (hasMenu) stringResource(R.string.action_more) else null,
                                    ).openRow(open),
                                    colors = openRowColors(open),
                                    leadingContent = {
                                        Box(Modifier.size(44.dp).background(MaterialTheme.colorScheme.tertiaryContainer, CircleShape), contentAlignment = Alignment.Center) {
                                            Icon(painterResource(R.drawable.ic_group), null, Modifier.size(22.dp), tint = MaterialTheme.colorScheme.onTertiaryContainer)
                                        }
                                    },
                                    headlineContent = {
                                        Text(room.name.ifBlank { stringResource(R.string.group_untitled) }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    },
                                    supportingContent = {
                                        // What was last said and by whom, as on a bot's row; before anything was said, who is in it.
                                        val preview = state.roomPreviews[room.id]
                                        val line = when {
                                            preview == null -> null
                                            preview.mine -> stringResource(R.string.chat_preview_you, preview.text)
                                            preview.author.isBlank() -> preview.text
                                            else -> stringResource(R.string.group_preview_author, preview.author, preview.text)
                                        }
                                        if (line != null) {
                                            Text(line, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        } else {
                                            Text(room.members.joinToString(", ") { memberName(it, titles) }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    },
                                    trailingContent = { if (room.updatedAt > 0) Text(relativeTime(room.updatedAt)) },
                                )
                            }
                        }
                    }
                    if (sections.isEmpty() && !hasHidden && searching) {
                        item(key = "no-match") {
                            Text(
                                text = stringResource(R.string.bots_search_empty),
                                modifier = Modifier.fillMaxWidth().padding(Spacing.large),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                    for ((section, bots) in sections) {
                        val action = takeSearch()
                        item(key = "header:" + section.name) { SectionHeader(stringResource(section.title()), action) }
                        items(bots, key = { it.profile }) { bot ->
                            Column(Modifier.animateItem()) {
                                val latest = previewOf(bot)
                                LaunchedEffect(bot.chat) {
                                    if (bot.chat != null) previewLimit.withPermit { loadPreview(bot) }
                                }
                                val preview = latest?.let { if (it.mine) stringResource(R.string.chat_preview_you, it.text) else it.text }
                                BotRow(
                                    bot, avatars[bot.profile], opening = state.opening == bot.profile, preview = preview, previewLoading = previewPending(bot),
                                    unread = bot.unread(state.seen, lastWasMine = latest?.mine == true),
                                    activity = state.activity[bot.profile],
                                    onClick = { onOpen(bot) }, onManage = { onManage(bot) }, onPin = { onPin(bot, !bot.pinned) },
                                    onHide = { onHide(bot, true) },
                                    onOpenBeside = onOpenBeside?.let { beside -> { beside(bot) } },
                                    open = bot.profile in selectedBots,
                                )
                                if (dividers) HorizontalDivider(Modifier.padding(start = 76.dp, end = 16.dp), thickness = .5.dp)
                            }
                        }
                    }
                    // The bots hidden from the list, here or on another client: closed until tapped, open while a search finds some.
                    if (hasHidden) {
                        // When every bot is hidden, this is the first heading, and the search button sits on it.
                        val action = takeSearch()
                        item(key = "header:hidden") {
                            HiddenHeader(state.hiddenBots.size, open = hiddenOpen || !query.isNullOrBlank(),
                                enabled = query.isNullOrBlank(), action = action) { hiddenOpen = !hiddenOpen }
                        }
                        items(hiddenRows, key = { "hidden:" + it.profile }) { bot ->
                            Column(Modifier.animateItem()) {
                                BotRow(
                                    bot, avatars[bot.profile], opening = state.opening == bot.profile,
                                    activity = state.activity[bot.profile],
                                    onClick = { onOpen(bot) }, onManage = { onManage(bot) }, onPin = { onPin(bot, !bot.pinned) },
                                    onHide = { onHide(bot, false) },
                                    onOpenBeside = onOpenBeside?.let { beside -> { beside(bot) } },
                                    open = bot.profile in selectedBots,
                                )
                                if (dividers) HorizontalDivider(Modifier.padding(start = 76.dp, end = 16.dp), thickness = .5.dp)
                            }
                        }
                    }
                }
                }
            }
        }
    }
    state.openError?.let { error ->
        AlertDialog(
            onDismissRequest = onDismissError,
            confirmButton = { TextButton(onClick = onDismissError) { Text(stringResource(R.string.action_ok)) } },
            title = { Text(stringResource(R.string.bots_open_failed)) },
            text = { Text(errorText(error)) },
        )
    }
    state.groups.rooms.firstOrNull { it.id == disbandRoom }?.let { room ->
        val busy = state.disbanding == room.id
        AlertDialog(
            onDismissRequest = { if (!busy) { disbandRoom = null; onDismissDisbandError() } },
            title = { Text(stringResource(R.string.group_disband_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    Text(room.name.ifBlank { stringResource(R.string.group_untitled) }, style = MaterialTheme.typography.titleSmall)
                    Text(stringResource(R.string.group_disband_text))
                    state.disbandError?.let { Text(errorText(it), color = MaterialTheme.colorScheme.error) }
                }
            },
            confirmButton = {
                TextButton(enabled = !busy, onClick = { onDisband(room) { disbandRoom = null } }) {
                    Text(stringResource(R.string.group_disband), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { disbandRoom = null; onDismissDisbandError() }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
    state.pinError?.let { error ->
        AlertDialog(
            onDismissRequest = onDismissPinError,
            confirmButton = { TextButton(onClick = onDismissPinError) { Text(stringResource(R.string.action_ok)) } },
            title = { Text(stringResource(R.string.bots_pin_failed)) },
            text = { Text(errorText(error)) },
        )
    }
    state.hideError?.let { error ->
        AlertDialog(
            onDismissRequest = onDismissHideError,
            confirmButton = { TextButton(onClick = onDismissHideError) { Text(stringResource(R.string.action_ok)) } },
            title = { Text(stringResource(R.string.bots_hide_failed)) },
            text = { Text(errorText(error)) },
        )
    }
}

/** The heading of the Hidden section: how many bots are hidden, and a tap to show or fold them. */
@Composable
private fun HiddenHeader(count: Int, open: Boolean, enabled: Boolean, action: (@Composable () -> Unit)?, onToggle: () -> Unit) {
    val state = stringResource(if (open) R.string.bots_hidden_shown else R.string.bots_hidden_folded)
    Row(
        Modifier.fillMaxWidth().padding(end = if (action != null) Spacing.extraSmall else Spacing.large),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(
            Modifier.weight(1f)
                .clickable(enabled = enabled, role = Role.Button, onClick = onToggle)
                .semantics { stateDescription = state }
                .padding(start = Spacing.large, end = Spacing.small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = stringResource(R.string.bots_section_hidden, count),
                modifier = Modifier.weight(1f).padding(top = Spacing.large, bottom = Spacing.small),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            if (enabled) Icon(painterResource(R.drawable.ic_expand), null, Modifier.size(20.dp).rotate(if (open) 180f else 0f),
                tint = MaterialTheme.colorScheme.primary)
        }
        action?.invoke()
    }
}

private fun BotSection.title(): Int = when (this) {
    BotSection.Pinned -> R.string.chat_pinned
    BotSection.Recent -> R.string.bots_section_recent
    BotSection.Others -> R.string.bots_section_others
}

private fun ChatActivity.label(): Int = when (this) {
    ChatActivity.Running -> R.string.status_running
    ChatActivity.NeedsApproval -> R.string.chat_activity_approval
    ChatActivity.Waiting -> R.string.chat_activity_waiting
}

@Composable
private fun SectionHeader(text: String, action: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = Spacing.large, end = if (action != null) Spacing.extraSmall else Spacing.large),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            modifier = Modifier.weight(1f).padding(top = Spacing.large, bottom = Spacing.extraSmall),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        action?.invoke()
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BotRow(
    bot: Bot,
    avatar: ImageBitmap?,
    opening: Boolean,
    preview: String? = null,
    previewLoading: Boolean = false,
    unread: Boolean = false,
    activity: ChatActivity? = null,
    onClick: () -> Unit,
    onManage: () -> Unit = {},
    onPin: () -> Unit = {},
    /** Hides the bot from the list, or for a hidden bot shows it there again. */
    onHide: () -> Unit = {},
    /** Opens the bot's chat beside the one open; null where there is no room for a second. */
    onOpenBeside: (() -> Unit)? = null,
    open: Boolean = false,
) {
    val context = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
        if (onOpenBeside != null) DropdownMenuItem(
            text = { Text(stringResource(R.string.chat_open_beside)) },
            onClick = {
                menu = false
                onOpenBeside()
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(if (bot.pinned) R.string.chat_unpin else R.string.chat_pin)) },
            onClick = {
                menu = false
                onPin()
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(if (bot.hidden) R.string.bots_unhide else R.string.bots_hide)) },
            onClick = {
                menu = false
                onHide()
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.bot_manage)) },
            onClick = {
                menu = false
                onManage()
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.shortcut_add_bot)) },
            onClick = {
                menu = false
                ChatShortcuts.pinBot(context, bot.profile, bot.title)
            },
        )
    }
    val chat = bot.chat?.takeIf { it.messageCount > 0 }
    val dot = MaterialTheme.colorScheme.primary
    val ring = MaterialTheme.colorScheme.background
    AppListItem(
        // A long press offers to pin or hide the bot, manage it, or give it a place on the home screen.
        // A hidden bot's row is dimmed, as on Hermes Desktop.
        modifier = Modifier.combinedClickable(
            enabled = !opening, onClick = onClick, onLongClick = { menu = true },
            onLongClickLabel = stringResource(R.string.action_more),
        ).openRow(open).then(if (bot.hidden) Modifier.alpha(.6f) else Modifier),
        colors = openRowColors(open),
        leadingContent = {
            Box {
                BotAvatar(bot.profile, bot.color, bot.title, 44.dp, image = avatar, textStyle = MaterialTheme.typography.titleMedium)
                if (unread) {
                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .size(12.dp)
                            .background(ring, CircleShape)
                            .padding(2.dp)
                            .background(dot, CircleShape),
                    )
                }
            }
        },
        headlineContent = {
            Text(bot.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (unread) FontWeight.Bold else null)
        },
        supportingContent = {
            // What it is doing, then what was last said, else what the bot is for, else an invitation.
            val line = preview ?: chat?.preview?.ifBlank { null } ?: bot.description.ifBlank { stringResource(R.string.bots_no_chat) }
            val status = activity?.let { stringResource(it.label()) }
            if (previewLoading && status == null) PlaceholderLine(.75f) else Text(
                listOfNotNull(status, line.replace('\n', ' ')).joinToString(" · "),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = if (activity == ChatActivity.NeedsApproval) MaterialTheme.colorScheme.error else Color.Unspecified,
            )
        },
        trailingContent = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                when {
                    opening -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                    chat != null -> Text(
                        relativeTime(chat.lastActive),
                        color = if (unread) dot else Color.Unspecified,
                        fontWeight = if (unread) FontWeight.SemiBold else null,
                    )
                }
                if (activity == ChatActivity.Running && !opening) {
                    CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 1.5.dp)
                }
                if (bot.pinned) {
                    Icon(
                        painter = painterResource(R.drawable.ic_pin),
                        contentDescription = stringResource(R.string.chat_pinned),
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.secondary,
                    )
                }
            }
        },
    )
}

@Preview(showBackground = true)
@Composable
private fun BotsPreview() {
    TalariaTheme {
        BotsContent(
            state = BotsState(
                bots = listOf(
                    Bot("default", "Hermes", "Your main agent", chat = BotChat("a", "The backup finished without errors.", System.currentTimeMillis() / 1000.0 - 600, 12)),
                    Bot("alice", "Alice", "Research and reading", color = "#3366cc", chat = BotChat("b", "", 0.0, 0)),
                    Bot("bob", "Bob"),
                ),
                loaded = true,
                opening = "alice",
            ),
            avatars = emptyMap(),
            onOpen = {},
            onOpenRoom = {},
            onNewRoom = {},
            onDismissError = {},
        )
    }
}

/** Marks the row of what is open beside the list; Classic draws it as a rounded card, as the chat list does. */
@Composable
private fun Modifier.openRow(open: Boolean): Modifier = if (!open) this else {
    semantics { selected = true }.then(
        if (LocalAppearance.current == AppAppearance.Classic) Modifier.padding(horizontal = Spacing.small).clip(RoundedCornerShape(16.dp)) else Modifier,
    )
}

/** The grey the chat list marks its open chat with. */
@Composable
private fun openRowColors(open: Boolean) = ListItemDefaults.colors(
    containerColor = when {
        !open -> Color.Transparent
        LocalAppearance.current == AppAppearance.Classic -> ClassicFinish.controlFill
        LocalAppearance.current.look != null -> MaterialTheme.colorScheme.surfaceContainerHighest
        else -> MaterialTheme.colorScheme.secondaryContainer
    },
)
