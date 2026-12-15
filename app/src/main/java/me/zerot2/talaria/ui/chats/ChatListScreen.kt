package me.zerot2.talaria.ui.chats

import androidx.compose.foundation.verticalScroll
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FloatingActionButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.Role
import me.zerot2.talaria.ui.components.LocalChatAvatar
import me.zerot2.talaria.ui.navigation.LocalTabReselect
import me.zerot2.talaria.ui.transcript.connectorTitle
import androidx.compose.ui.semantics.heading
import me.zerot2.talaria.ui.components.LocalChatProfile
import androidx.compose.foundation.shape.RoundedCornerShape
import me.zerot2.talaria.ui.theme.Spacing
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.HorizontalDivider
import me.zerot2.talaria.ui.theme.look
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import me.zerot2.talaria.ui.components.EmptyState
import me.zerot2.talaria.ui.components.BotChoices
import me.zerot2.talaria.ui.components.BotSwitchButton
import me.zerot2.talaria.ui.components.PlaceholderLine
import me.zerot2.talaria.ui.components.SkeletonRows
import androidx.compose.foundation.combinedClickable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.tween
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.height
import androidx.compose.material3.pulltorefresh.PullToRefreshDefaults
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import me.zerot2.talaria.ui.components.BackdropSurface
import me.zerot2.talaria.ui.components.PressHighlight
import me.zerot2.talaria.ui.components.backdropSource
import me.zerot2.talaria.ui.components.rememberBackdrop
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import me.zerot2.talaria.ui.components.AppListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import me.zerot2.talaria.ui.components.AppBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import me.zerot2.talaria.ui.components.AppBackButton
import me.zerot2.talaria.ui.components.AppBarTitle
import me.zerot2.talaria.ui.components.AppTopBar
import me.zerot2.talaria.notify.AttentionItem
import me.zerot2.talaria.ui.notifications.AttentionShelf
import me.zerot2.talaria.ui.notifications.NotificationBell
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import me.zerot2.talaria.R
import me.zerot2.talaria.chat.SearchHit
import me.zerot2.talaria.chat.ChatActivity
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.chat.VisibleChatPreview
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import me.zerot2.talaria.chat.searchJumpText
import me.zerot2.talaria.chat.SessionRow
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.ui.theme.TalariaTheme
import me.zerot2.talaria.ui.theme.AppAppearance
import me.zerot2.talaria.ui.theme.ClassicFinish
import me.zerot2.talaria.ui.theme.LocalAppearance
import me.zerot2.talaria.ui.components.ChatAvatar

/** The callbacks of the chat list, bundled so the stateless content keeps a short signature. */
class ChatListActions(
    val onRefresh: () -> Unit = {},
    val onLoadMore: () -> Unit = {},
    val onOpen: (id: String, title: String) -> Unit = { _, _ -> },
    val onOpenMatch: (id: String, title: String, query: String) -> Unit = { id, title, _ -> onOpen(id, title) },
    val onSearchEarlier: ((String) -> Unit)? = null,
    val onNewChat: () -> Unit = {},
    val onShowArchived: (Boolean) -> Unit = {},
    val onShowPlatforms: (Boolean) -> Unit = {},
    val onSource: (String?) -> Unit = {},
    val onFilterActivity: (ChatFilter?) -> Unit = {},
    val previewOf: (SessionRow) -> VisibleChatPreview? = { null },
    val loadPreview: suspend (SessionRow) -> Unit = {},
    /** What the chat said last is still being read: its row shows a placeholder line. */
    val previewPending: (SessionRow) -> Boolean = { false },
    val onQuery: (String?) -> Unit = {},
    val onRename: (SessionRow, String) -> Unit = { _, _ -> },
    val onPin: (SessionRow, Boolean) -> Unit = { _, _ -> },
    val onArchive: (SessionRow, Boolean) -> Unit = { _, _ -> },
    val onDelete: (SessionRow) -> Unit = {},
    val onMove: ((SessionRow) -> Unit)? = null,
    val onUnread: ((SessionRow, Boolean) -> Unit)? = null,
    val onDismissError: () -> Unit = {},
    val onNewWindow: ((SessionRow) -> Unit)? = null,
    val onOpenBeside: ((SessionRow) -> Unit)? = null,
)

/**
 * What waits for the user, as the Chats tab shows it.
 *
 * @param count everything that waits, which the bell counts
 * @param items of those, what this list does not show itself: reports, and other bots' replies
 */
internal class HomeAttention(
    val hasRequests: Boolean,
    val count: Int,
    val items: List<AttentionItem>,
    val onOpen: (AttentionItem) -> Unit,
    val onRead: (AttentionItem) -> Unit,
    val onOpening: (AttentionItem) -> Unit,
    val onAll: () -> Unit,
)

@Composable
internal fun ChatListScreen(
    viewModel: ChatListViewModel,
    onOpen: (id: String, title: String) -> Unit,
    onNewChat: () -> Unit,
    onMove: (SessionRow) -> Unit,
    /** The project chips; null leaves them out. */
    projects: ProjectFilter? = null,
    /** Reads the projects again, with the list: on a pull, or on coming back. */
    onRefreshProjects: () -> Unit = {},
    /** A chat was archived or deleted from the list, so the chosen project hides it too. */
    onChatGone: (String) -> Unit = {},
    onOpenMatch: (id: String, title: String, query: String) -> Unit = { id, title, _ -> onOpen(id, title) },
    onSearchEarlier: ((String) -> Unit)? = null,
    /** Goes up each time the search is asked for from the keyboard. */
    searchAsked: Boolean = false,
    onSearchOpened: () -> Unit = {},
    /** The chat shown beside the list, on a window wide enough for both. */
    selectedId: String? = null,
    /** Opens a chat in a window of its own; null where there is no room for two. */
    onNewWindow: ((id: String, title: String) -> Unit)? = null,
    /** Opens a chat beside the one already open; null where there is no room, or none is open. */
    onOpenBeside: ((id: String, title: String) -> Unit)? = null,
    /** The dashboard's name, named in the search field when several are saved. */
    dashboardName: String? = null,
    onDashboards: () -> Unit = {},
    onCombinedChats: (() -> Unit)? = null,
    onPinnedReplies: (() -> Unit)? = null,
    /** The bots to switch between from the list; null with only one. */
    bots: BotChoices? = null,
    /** The bell, and the shelf of what waits beyond this list; null leaves both out. */
    attention: HomeAttention? = null,
    onBackToFeed: (() -> Unit)? = null,
    destinations: List<SearchDestination> = emptyList(),
    draftIds: suspend (List<SessionRow>) -> Set<String> = { emptySet() },
) {
    LaunchedEffect(searchAsked) {
        if (searchAsked) {
            onSearchOpened()
            if (viewModel.state.query == null) viewModel.setQuery("")
        }
    }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(viewModel, lifecycle, viewModel.state.archived, viewModel.state.platforms) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // The server's change events say when a reply starts or ends; polling backs them up.
            launch { viewModel.followChanges() }
            while (true) {
                viewModel.refreshActivity()
                delay(viewModel.activityPollMillis())
            }
        }
    }
    // Coming back from a chat or from the background: the list may have changed meanwhile.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        viewModel.refresh(byUser = false)
        onRefreshProjects()
    }
    val untitled = stringResource(R.string.chat_untitled)
    // One set of actions for as long as nothing they lead to changes: a new set each time would redraw the whole list with it.
    val refreshProjects by rememberUpdatedState(onRefreshProjects)
    val chatGone by rememberUpdatedState(onChatGone)
    val actions = remember(viewModel, onOpen, onOpenMatch, onSearchEarlier, onNewChat, onMove, onNewWindow, onOpenBeside, untitled) {
        ChatListActions(
                onRefresh = {
                    viewModel.refresh(byUser = true)
                    refreshProjects()
                },
                onLoadMore = viewModel::loadMore,
                onOpen = onOpen,
                onOpenMatch = onOpenMatch,
                onSearchEarlier = onSearchEarlier,
                onNewChat = onNewChat,
                onMove = onMove,
                onShowArchived = viewModel::showArchived,
                onShowPlatforms = viewModel::showPlatforms,
                onSource = viewModel::showSource,
                onFilterActivity = viewModel::filterActivity,
                previewOf = viewModel::preview,
                loadPreview = viewModel::loadPreview,
                previewPending = viewModel::previewPending,
                onQuery = viewModel::setQuery,
                onRename = viewModel::rename,
                onPin = viewModel::setPinned,
                onUnread = viewModel::setUnread,
                onArchive = { chat, archived ->
                    viewModel.setArchived(chat, archived)
                    if (archived) chatGone(chat.id)
                },
                onDelete = { chat ->
                    viewModel.delete(chat)
                    chatGone(chat.id)
                },
                onDismissError = viewModel::dismissActionError,
                onNewWindow = onNewWindow?.let { open -> { chat -> open(chat.id, chatTitle(chat, untitled)) } },
                onOpenBeside = onOpenBeside?.let { open -> { chat -> open(chat.id, chatTitle(chat, untitled)) } },
        )
    }
    ChatListContent(
        state = viewModel.state,
        actions = actions,
        projects = projects,
        selectedId = selectedId,
        dashboardName = dashboardName,
        onDashboards = onDashboards,
        onCombinedChats = onCombinedChats,
        onPinnedReplies = onPinnedReplies,
        ownList = viewModel.listState,
        onBackToFeed = onBackToFeed,
        destinations = destinations,
        draftIds = draftIds,
        bots = bots,
        attention = attention,
        onOpenChat = { chat ->
            if (attention != null && chat.unread) attention.onOpening(AttentionItem(me.zerot2.talaria.notify.NoteKind.Reply, null, chat.id, chat.title.orEmpty()))
            onOpen(chat.id, chatTitle(chat, untitled))
        },
    )
}

/** The name shown for a chat: its title, else the start of its first message, else [untitled]. */
fun chatTitle(chat: SessionRow, untitled: String): String =
    chat.title?.takeIf { it.isNotBlank() } ?: cleanPreview(chat.preview).ifEmpty { untitled }

// Whole markers anywhere, and a marker the server cut off at the end of the preview ("@imag...").
private val ATTACHMENT_MARKERS = Regex(
    """@(?:image|file):\S*|\[(?:screenshot|image|audio)]|@(?:i(?:m(?:a(?:ge?)?)?)?|f(?:i(?:le?)?)?):?\.{3}$""",
)

/** A message preview on one line, without the markers the server stores for attachments or the reply's Markdown marks. */
internal fun cleanPreview(preview: String): String =
    me.zerot2.talaria.chat.plainPreview(preview.replace(ATTACHMENT_MARKERS, " ").replace(WHITESPACE, " "))

private val WHITESPACE = Regex("\\s+")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatListContent(
    state: ChatListState,
    actions: ChatListActions,
    selectedId: String? = null,
    dashboardName: String? = null,
    onDashboards: () -> Unit = {},
    onCombinedChats: (() -> Unit)? = null,
    onPinnedReplies: (() -> Unit)? = null,
    /** Where the user's own chats are scrolled to; it outlives the tab. */
    ownList: LazyListState = rememberLazyListState(),
    projects: ProjectFilter? = null,
    /** The bots to switch between, by the portrait at the top right; null with only one. */
    bots: BotChoices? = null,
    attention: HomeAttention? = null,
    onBackToFeed: (() -> Unit)? = null,
    destinations: List<SearchDestination> = emptyList(),
    draftIds: suspend (List<SessionRow>) -> Set<String> = { emptySet() },
    onOpenChat: (SessionRow) -> Unit,
) {
    var selected by remember { mutableStateOf<SessionRow?>(null) }
    val searching = state.query != null
    val appearance = LocalAppearance.current
    // Away from the user's own chats: at the archived ones, or at those of the messaging platforms.
    val aside = state.archived || state.platforms
    val leaveAside = { if (state.archived) actions.onShowArchived(false) else actions.onShowPlatforms(false) }
    // The project chips belong to the user's own chats, not to the archive or the platforms.
    val filter = projects?.takeUnless { aside }
    val chosen = filter?.selected
    // The chosen project's chats, each as the list knows it where it has it (pinned or renamed just now), else as Hermes grouped it.
    val listed = remember(state, chosen, filter?.chats) {
        if (chosen == null) state else {
            val known = state.chats.associateBy { it.id }
            val rows = filter.chats?.map { known[it.id] ?: it }?.filter { !it.archived }
                ?.sortedWith(compareByDescending<SessionRow> { it.pinned }.thenByDescending { it.lastActive ?: it.startedAt })
            state.copy(chats = rows.orEmpty(), loaded = rows != null, loadingMore = false, hasMore = false)
        }
    }
    // Another project starts at the top of its chats; coming back to the tab keeps the place.
    val lastChosen = remember { mutableStateOf(chosen?.id) }
    LaunchedEffect(chosen?.id) {
        if (lastChosen.value != chosen?.id) {
            lastChosen.value = chosen?.id
            ownList.scrollToItem(0)
        }
    }
    BackHandler(enabled = searching || aside) {
        if (searching) actions.onQuery(null) else leaveAside()
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
        floatingActionButton = {
            if (!searching && !aside) {
                FloatingActionButton(
                    onClick = actions.onNewChat,
                    shape = appearance.look?.field ?: CircleShape,
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) {
                    Icon(painterResource(R.drawable.ic_add), stringResource(R.string.chat_new))
                }
            }
        },
        topBar = {
            if (searching) {
                SearchBar(state.query.orEmpty(), actions.onQuery)
            } else {
                if (aside) {
                    AppTopBar(
                        title = { AppBarTitle(stringResource(if (state.archived) R.string.chats_archived else R.string.chats_platforms)) },
                        navigationIcon = { AppBackButton(leaveAside) },
                        actions = {
                            IconButton(onClick = { actions.onQuery("") }) {
                                Icon(painterResource(R.drawable.ic_search), stringResource(R.string.action_search))
                            }
                        },
                    )
                } else if (onBackToFeed != null) {
                    me.zerot2.talaria.ui.components.BackBar(stringResource(R.string.feed_history), onBackToFeed)
                }
            }
        },
    ) { innerPadding ->
        if (searching) {
            SearchResults(state, actions.onOpenMatch, actions.onSearchEarlier, destinations, Modifier.padding(innerPadding))
        } else {
            val direction = LocalLayoutDirection.current
            // On the chats themselves the list runs under the status bar; under a bar (archive, platforms) it does not.
            val top = if (aside || onBackToFeed != null) 0.dp else innerPadding.calculateTopPadding()
            val home: (@Composable () -> Unit)? = if (aside) null else {
                {
                    HomeActions(
                        onSearch = { actions.onQuery("") },
                        project = chosen,
                        onNewProject = filter?.onNew,
                        onProjectAction = filter?.onAction,
                        defaultProject = filter?.defaultId,
                        onArchived = { actions.onShowArchived(true) },
                        onPlatforms = { actions.onShowPlatforms(true) },
                        onDashboards = onDashboards,
                        onCombinedChats = onCombinedChats,
                        onPinnedReplies = onPinnedReplies,
                        bots = bots,
                        attention = attention,
                    )
                }
            }
            // With projects to choose from, search and the menu sit at the end of the chips instead of on a heading.
            // The chips stand from the start, with placeholders until the projects are read, so the list does not move under them.
            val chips: (@Composable () -> Unit)? = filter?.let { { ProjectChips(it, home) } }
            Chats(listed, actions, selectedId, onOpenChat, onLongPress = { selected = it }, topInset = top, ownList = ownList,
                header = chips,
                draftIds = draftIds,
                attention = attention.takeUnless { aside },
                emptyText = if (chosen != null) R.string.project_chats_empty else null,
                modifier = Modifier.padding(
                    start = innerPadding.calculateStartPadding(direction), end = innerPadding.calculateEndPadding(direction),
                    top = innerPadding.calculateTopPadding() - top, bottom = innerPadding.calculateBottomPadding(),
                ),
                homeActions = home.takeIf { chips == null })
        }
    }

    selected?.let { chat ->
        ChatActionMenu(chat, actions, selectedId, state.archived) { selected = null }
    }
    state.actionError?.let { error ->
        AlertDialog(
            onDismissRequest = actions.onDismissError,
            text = { Text(errorText(error)) },
            confirmButton = { TextButton(onClick = actions.onDismissError) { Text(stringResource(R.string.action_ok)) } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ChatActionMenu(
    chat: SessionRow, actions: ChatListActions, selectedId: String? = null,
    archived: Boolean = false, manageAgent: (() -> Unit)? = null, dismiss: () -> Unit,
) {
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val context = androidx.compose.ui.platform.LocalContext.current
    if (!renaming && !deleting) {
        AppBottomSheet(onDismissRequest = dismiss) {
            androidx.compose.foundation.layout.Column(
                Modifier.verticalScroll(rememberScrollState()),
            ) {
                val untitled = stringResource(R.string.chat_untitled)
                Text(
                    text = chatTitle(chat, untitled),
                    modifier = Modifier.padding(horizontal = Spacing.extraLarge, vertical = Spacing.small),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                @Composable
                fun action(label: Int, run: () -> Unit) = AppListItem(
                    modifier = Modifier
                        .clickable {
                            run()
                            if (!renaming && !deleting) dismiss()
                        }
                        .padding(horizontal = Spacing.small),
                    headlineContent = { Text(stringResource(label)) },
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                )
                // Not the chat that is open already: one chat is not shown twice.
                actions.onOpenBeside?.takeIf { chat.id != selectedId }?.let { open -> action(R.string.chat_open_beside) { open(chat) } }
                actions.onNewWindow?.let { open -> action(R.string.chat_new_window) { open(chat) } }
                action(if (chat.pinned) R.string.chat_unpin else R.string.chat_pin) { actions.onPin(chat, !chat.pinned) }
                actions.onUnread?.let { mark ->
                    action(if (chat.unread) R.string.notify_action_read else R.string.chat_mark_unread) { mark(chat, !chat.unread) }
                }
                action(R.string.chat_copy_id) {
                    context.getSystemService(android.content.ClipboardManager::class.java)
                        .setPrimaryClip(android.content.ClipData.newPlainText("Talaria", chat.id))
                }
                if (manageAgent != null) {
                    action(R.string.bot_manage, manageAgent)
                } else {
                    actions.onMove?.let { move -> action(R.string.chat_move_project) { move(chat) } }
                    action(R.string.chat_rename) { renaming = true }
                    action(if (archived) R.string.chat_unarchive else R.string.chat_archive) {
                        actions.onArchive(chat, !archived)
                    }
                    action(R.string.chat_delete) { deleting = true }
                }
            }
        }
    }

    if (renaming) {
        var title by remember(chat.id) { mutableStateOf(chat.title.orEmpty()) }
        AlertDialog(
            onDismissRequest = { dismiss() },
            title = { Text(stringResource(R.string.chat_rename)) },
            text = {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it.take(100) },
                    singleLine = true,
                    label = { Text(stringResource(R.string.chat_title_label)) },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        dismiss()
                        actions.onRename(chat, title)
                    },
                    enabled = title.isNotBlank(),
                ) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = { TextButton(onClick = { dismiss() }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }

    if (deleting) {
        AlertDialog(
            onDismissRequest = { dismiss() },
            title = { Text(stringResource(R.string.chat_delete_title)) },
            text = { Text(stringResource(R.string.chat_delete_body, chatTitle(chat, stringResource(R.string.chat_untitled)))) },
            confirmButton = {
                TextButton(
                    onClick = {
                        dismiss()
                        actions.onDelete(chat)
                    },
                ) { Text(stringResource(R.string.chat_delete), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { dismiss() }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

/** Search and a menu with the archive and the saved dashboards, drawn at the end of the list's first heading. */
@Composable
private fun HomeActions(
    onSearch: () -> Unit,
    /** The project the list shows; its entries come first in the menu. */
    project: ChatProject?,
    onNewProject: (() -> Unit)?,
    onProjectAction: ((ProjectAction, ChatProject) -> Unit)?,
    /** The ID of the default project. */
    defaultProject: String?,
    onArchived: () -> Unit,
    onPlatforms: () -> Unit,
    onDashboards: () -> Unit,
    modifier: Modifier = Modifier,
    onCombinedChats: (() -> Unit)?,
    onPinnedReplies: (() -> Unit)?,
    bots: BotChoices? = null,
    attention: HomeAttention? = null,
) {
    Box(modifier) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            attention?.let { NotificationBell(it.count, it.hasRequests, it.onAll) }
            IconButton(onClick = onSearch) {
                Icon(painterResource(R.drawable.ic_search), stringResource(R.string.action_search))
            }
            Box {
                var menu by remember { mutableStateOf(false) }
                IconButton(onClick = { menu = true }, modifier = Modifier.padding(end = if (bots == null) Spacing.extraSmall else 0.dp)) {
                    Icon(painterResource(R.drawable.ic_more), stringResource(R.string.action_more))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (project != null && onProjectAction != null) ProjectMenuItems(project, project.id == defaultProject, onProjectAction, divider = true) { menu = false }
                    onNewProject?.let { create ->
                        DropdownMenuItem(text = { Text(stringResource(R.string.project_new)) }, onClick = {
                            menu = false
                            create()
                        })
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.chats_platforms)) },
                        onClick = {
                            menu = false
                            onPlatforms()
                        },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.chats_archived)) },
                        onClick = {
                            menu = false
                            onArchived()
                        },
                    )
                    if (onPinnedReplies != null) DropdownMenuItem(
                        text = { Text(stringResource(R.string.reply_pins_title)) },
                        onClick = { menu = false; onPinnedReplies() },
                    )
                    if (onCombinedChats != null) DropdownMenuItem(
                        text = { Text(stringResource(R.string.combined_chats_title)) },
                        onClick = { menu = false; onCombinedChats() },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.dashboards_title)) },
                        onClick = {
                            menu = false
                            onDashboards()
                        },
                    )
                }
            }
            bots?.let { BotSwitchButton(it, Modifier.padding(end = Spacing.extraSmall)) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SearchBar(query: String, onQuery: (String?) -> Unit, placeholder: String = stringResource(R.string.search_hint)) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    AppTopBar(
        navigationIcon = {
            AppBackButton { onQuery(null) }
        },
        title = {
            TextField(
                value = query,
                onValueChange = onQuery,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focus),
                singleLine = true,
                placeholder = { Text(placeholder) },
                textStyle = MaterialTheme.typography.bodyLarge,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
            )
        },
    )
}

@Composable
private fun SearchResults(
    state: ChatListState,
    onOpen: (String, String, String) -> Unit,
    onSearchEarlier: ((String) -> Unit)?,
    destinations: List<SearchDestination>,
    modifier: Modifier = Modifier,
) {
    val untitled = stringResource(R.string.chat_untitled)
    val matches = destinations.filter { it.matches(state.query.orEmpty()) }
    LazyColumn(modifier.fillMaxSize()) {
        items(matches) { target ->
            AppListItem(
                modifier = Modifier.clickable(onClick = target.open),
                overlineContent = { Text(target.group) },
                headlineContent = { Text(target.label) },
            )
        }
        if (!state.searching && state.hits.size >= ChatApi.MAX_SESSION_SEARCH_LIMIT && onSearchEarlier != null) item(key = "search-earlier") {
            TextButton(onClick = { onSearchEarlier(state.query.orEmpty().trim()) }, modifier = Modifier.padding(horizontal = Spacing.medium)) {
                Text(stringResource(R.string.combined_history_search))
            }
        }
        when {
            state.searching -> item {
                Box(Modifier.fillMaxWidth().padding(Spacing.roomy), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            }
            state.hits.isEmpty() && matches.isNotEmpty() -> Unit
            state.hits.isEmpty() -> item {
                Text(
                    text = stringResource(if (state.query.orEmpty().trim().length < 2) R.string.search_prompt else R.string.search_empty),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(Spacing.roomy),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
            }
            else -> items(state.hits, key = SearchHit::sessionId) { hit ->
                val title = hit.title?.takeIf { it.isNotBlank() } ?: untitled
                AppListItem(
                    modifier = Modifier.clickable { onOpen(hit.sessionId, title, searchJumpText(hit.snippet, state.query.orEmpty())) },
                    headlineContent = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = { Text(hit.snippet.replace(Regex("\\s+"), " ").trim(), maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    trailingContent = { Text(relativeTime(hit.lastActive ?: hit.started)) },
                )
            }
        }
    }
}

private const val PREVIEW_SETTLE_MILLIS = 150L

/** While moving, show the list response. Read newer previews only for rows that settle on screen. */
@Composable
private fun LoadVisiblePreviews(listState: LazyListState, rows: List<SessionRow>, actions: ChatListActions) {
    LaunchedEffect(listState, rows, actions) {
        val byId = rows.associateBy { it.id }
        snapshotFlow {
            if (listState.isScrollInProgress) emptyList() else {
                listState.layoutInfo.visibleItemsInfo.filter { it.contentType == "chat" }.mapNotNull { byId[it.key] }
            }
        }.collectLatest { visible ->
            if (visible.isEmpty()) return@collectLatest
            // A second flick can interrupt the first with a brief idle layout between gestures.
            delay(PREVIEW_SETTLE_MILLIS)
            coroutineScope {
                for (chat in visible) launch { actions.loadPreview(chat) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Chats(
    state: ChatListState,
    actions: ChatListActions,
    selectedId: String?,
    onOpenChat: (SessionRow) -> Unit,
    onLongPress: (SessionRow) -> Unit,
    modifier: Modifier = Modifier,
    /** Search and the menu, drawn at the end of the first heading in place of a bar. */
    homeActions: (@Composable () -> Unit)? = null,
    /** Drawn above everything else in the list: the project chips. */
    header: (@Composable () -> Unit)? = null,
    draftIds: suspend (List<SessionRow>) -> Set<String>,
    /** What waits for the user beyond this list, drawn as a shelf under what waits in it. */
    attention: HomeAttention? = null,
    /** What an empty list says instead of the usual words. */
    emptyText: Int? = null,
    /** The status bar's height: the list scrolls under it, which frosts over the chats. */
    topInset: Dp = 0.dp,
    /** Where the user's own chats are scrolled to; it outlives the tab. */
    ownList: LazyListState = rememberLazyListState(),
) {
    // The archived and platform chats start at the top each time; the user's own keep their place.
    val asideList = rememberLazyListState()
    val listState = if (state.archived || state.platforms) asideList else ownList
    val backdrop = rememberBackdrop()
    // The restrained appearances answer a touch with a highlight; Material keeps its ripple.
    val press = MaterialTheme.colorScheme.onSurface.copy(alpha = .08f)
    val indication = if (LocalAppearance.current == AppAppearance.Material) LocalIndication.current else remember(press) { PressHighlight(press) }
    Box(modifier.fillMaxSize()) {
    val refresh = rememberPullToRefreshState()
    PullToRefreshBox(
        isRefreshing = state.refreshing,
        onRefresh = actions.onRefresh,
        state = refresh,
        modifier = Modifier.fillMaxSize().then(if (topInset > 0.dp) Modifier.backdropSource(backdrop) else Modifier),
        indicator = {
            PullToRefreshDefaults.Indicator(
                state = refresh, isRefreshing = state.refreshing,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = topInset),
            )
        },
    ) {
        CompositionLocalProvider(LocalIndication provides indication) {
        val aside = state.archived || state.platforms
        val filter = state.activityFilter
        val draftFilter = filter == ChatFilter.Drafts
        var drafts by remember(state.chats, draftFilter, draftIds) { mutableStateOf(emptySet<String>()) }
        val lifecycle = LocalLifecycleOwner.current
        LaunchedEffect(lifecycle, state.chats, draftFilter, draftIds) {
            if (draftFilter) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                drafts = draftIds(state.chats)
            }
        }
        val rows = remember(state, drafts) {
            if (filter == null) state.chats else state.chats.filter { state.matches(it, drafts) }
        }
        // Filter the attention cards too. They must not leak into an unrelated status.
        val waiting = remember(rows, state.activity, state.connections, aside, state.activityAvailable) {
            if (aside) emptyList() else rows.filter { state.needsYou(it.id) }
        }
        val sections = remember(rows, waiting, aside) {
            val ids = waiting.mapTo(HashSet()) { it.id }
            val listed = if (ids.isEmpty()) rows else rows.filter { it.id !in ids }
            if (aside) listOf(0 to listed) else daySections(listed)
        }
        LoadVisiblePreviews(listState, rows, actions)
        val swipes = remember(actions, state.archived, state.platforms, state.source) { InboxSwipes() }
        LaunchedEffect(listState, swipes) {
            snapshotFlow { listState.isScrollInProgress }.collect { scrolling -> if (scrolling) swipes.close() }
        }
        BackHandler(enabled = swipes.isOpen, onBack = swipes::close)
        // A section that appears above the top (a chat just pinned, a chat now waiting) is shown rather than
        // pushed out of sight: the list keeps its place only when the user had scrolled away from the top.
        val topKey: Any? = if (waiting.isNotEmpty()) "needs-you" else sections.firstOrNull()?.let { "heading:${it.first}" }
        val previousTop = remember { mutableStateOf(topKey) }
        LaunchedEffect(topKey) {
            val old = previousTop.value
            previousTop.value = topKey
            if (old != topKey && listState.layoutInfo.visibleItemsInfo.any { it.key == old }) listState.scrollToItem(0)
        }
        // Tapping the Chats tab again goes back to the top, where search and the menu are.
        val taps = LocalTabReselect.current?.count ?: 0
        LaunchedEffect(taps) { if (taps > 0) listState.animateScrollToItem(0) }
        val appearance = LocalAppearance.current
        val nearEnd by remember {
            derivedStateOf {
                val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                last >= listState.layoutInfo.totalItemsCount - 10
            }
        }
        LaunchedEffect(nearEnd, state.chats.size, filter) {
            if (nearEnd && state.chats.isNotEmpty() && filter == null) actions.onLoadMore()
        }

        // Always a scrollable list, so pull-to-refresh also works on the empty and error states.
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = topInset, bottom = Spacing.large),
        ) {
            if (header != null) item(key = "projects", contentType = "projects") { header() }
            if (!aside && (state.chats.isNotEmpty() || filter != null)) item(key = "chat-filters") {
                val label = stringResource(R.string.work_filter)
                LazyRow(
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = label },
                    contentPadding = PaddingValues(horizontal = Spacing.large),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                ) {
                    items(ChatFilter.entries, key = { it.name }) { option ->
                        FilterChip(
                            selected = option == filter,
                            enabled = option == filter || state.activityAvailable ||
                                option == ChatFilter.Unread || option == ChatFilter.Drafts ||
                                (option == ChatFilter.NeedsYou && state.connections.isNotEmpty()),
                            onClick = { actions.onFilterActivity(option.takeUnless { it == filter }) },
                            label = { Text(stringResource(option.label)) },
                        )
                    }
                }
            }
            if (filter != null && state.hasMore && rows.isEmpty() && !state.loadingMore) item(key = "more-filter") {
                TextButton(onClick = actions.onLoadMore) { Text(stringResource(R.string.combined_search_more)) }
            }
            // What waits on the user: one card across the list, or several side by side in a row that scrolls sideways.
            if (waiting.isNotEmpty()) item(key = "needs-you", contentType = "needs-you") {
                NeedsYou(waiting, state, actions, onOpenChat, trailing = homeActions)
            }
            if (filter == null && attention != null && attention.items.isNotEmpty()) item(key = "attention", contentType = "attention") {
                AttentionShelf(attention.items, attention.count, attention.onOpen, attention.onRead, attention.onAll)
            }
            // With no heading to sit on (loading, empty, an error), search and the menu get a row of their own.
            if (homeActions != null && waiting.isEmpty() && (sections.isEmpty() || !state.loaded || rows.isEmpty())) item(key = "home-actions") {
                Row(Modifier.fillMaxWidth().padding(end = Spacing.extraSmall), horizontalArrangement = Arrangement.End) { homeActions() }
            }
            // With chats of more than one platform, a way to see those of one alone.
            if (state.platforms && state.sources.size > 1) item(key = "sources", contentType = "sources") { SourceFilters(state.sources, state.source, actions.onSource) }
            when {
                !state.loaded -> item {
                    SkeletonRows(Modifier.fillParentMaxWidth().fillParentMaxHeight(if (state.sources.size > 1) .7f else 1f))
                }
                rows.isEmpty() -> item {
                    EmptyState(
                        text = state.error?.let { errorText(it) }
                            ?: stringResource(if (filter != null) R.string.chat_activity_empty else emptyText ?: if (state.archived) R.string.chats_archived_empty else if (state.platforms) R.string.chats_platforms_empty else R.string.chats_empty),
                        modifier = Modifier.fillParentMaxWidth().fillParentMaxHeight(),
                        icon = R.drawable.ic_chat,
                        action = if (state.error != null) {
                            { Button(onClick = actions.onRefresh) { Text(stringResource(R.string.action_retry)) } }
                        } else {
                            null
                        },
                    )
                }
                else -> {
                    if (state.error != null) {
                        item(key = "error") {
                            Text(
                                text = stringResource(R.string.chats_stale, errorText(state.error)),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = Spacing.large, vertical = Spacing.small),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                    for ((heading, group) in sections) {
                    // The first heading, whichever it is (pinned, today or earlier), carries search and the menu.
                    val first = waiting.isEmpty() && heading == sections.first().first
                    if (heading != 0) item(key = "heading:$heading", contentType = "heading") {
                        ShelfHeading(stringResource(heading), homeActions.takeIf { first })
                    }
                    items(group, key = { chat -> chat.id }, contentType = { "chat" }) { chat ->
                        val latest by remember(actions, chat) {
                            derivedStateOf(structuralEqualityPolicy()) { actions.previewOf(chat) }
                        }
                        val preview = latest?.let {
                            if (it.mine) stringResource(R.string.chat_preview_you, it.text) else it.text
                        }
                        val pending by remember(actions, chat) { derivedStateOf { actions.previewPending(chat) } }
                        // A running chat shows a pulsing dot by its time instead of a word.
                        val running = state.activity[chat.id] == ChatActivity.Running
                        val activity = state.activity[chat.id]?.takeUnless { running }?.let { stringResource(it.label()) }
                        val summary = listOfNotNull(activity, preview ?: chat.preview.takeIf(String::isNotBlank).takeUnless { pending })
                            .joinToString(" · ").takeIf(String::isNotEmpty)
                        Column {
                            SwipeableChatRow(
                                chat = chat, preview = summary, previewLoading = pending && activity == null, selected = chat.id == selectedId, archived = state.archived, swipes = swipes,
                                avatar = false, showPin = aside, running = running,
                                onOpen = { onOpenChat(chat) }, onMore = { onLongPress(chat) },
                                onPin = { actions.onPin(chat, !chat.pinned) }, onArchive = { actions.onArchive(chat, !state.archived) },
                            )
                            if (appearance.hasRowDividers) {
                                HorizontalDivider(Modifier.padding(start = 16.dp, end = 16.dp), thickness = .5.dp)
                            }
                        }
                    }
                    }
                    if (filter != null && state.hasMore && !state.loadingMore) item(key = "more-filter") {
                        TextButton(onClick = actions.onLoadMore) { Text(stringResource(R.string.combined_search_more)) }
                    }
                    if (state.loadingMore) {
                        item(key = "more") {
                            Box(Modifier.fillMaxWidth().padding(Spacing.large), contentAlignment = Alignment.Center) {
                                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                            }
                        }
                    }
                }
            }
        }
        }
        }
        // Once chats pass under the status bar, it frosts over them, as a bar would.
        if (topInset > 0.dp) {
            val scrolled by remember { derivedStateOf { listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0 } }
            AnimatedVisibility(visible = scrolled, enter = fadeIn(tween(220)), exit = fadeOut(tween(220))) {
                val page = MaterialTheme.colorScheme.background
                BackdropSurface(backdrop, base = page, tint = page.copy(alpha = .72f), modifier = Modifier.fillMaxWidth().height(topInset)) {
                    HorizontalDivider(Modifier.align(Alignment.BottomCenter), thickness = .5.dp, color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = .6f))
                }
            }
        }
    }
}

/** Where a chat came from, when that is a messaging platform: a dot in the platform's colour and its name, on the preview's line. */
@Composable
private fun sourcePrefix(source: String): AnnotatedString {
    val tint = ChatSources.color(source) ?: MaterialTheme.colorScheme.tertiary
    val ink = MaterialTheme.colorScheme.onSurface
    return remember(source, tint, ink) {
        buildAnnotatedString {
            withStyle(SpanStyle(color = tint)) { append("● ") }
            withStyle(SpanStyle(color = ink, fontWeight = FontWeight.Medium)) { append(ChatSources.name(source)) }
        }
    }
}

/** The platforms the chats came from, to show the chats of one alone. */
@Composable
private fun SourceFilters(sources: List<String>, chosen: String?, onChoose: (String?) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Spacing.large),
        horizontalArrangement = Arrangement.spacedBy(Spacing.small),
    ) {
        FilterChip(selected = chosen == null, onClick = { onChoose(null) }, label = { Text(stringResource(R.string.chats_source_all)) })
        for (source in sources) {
            FilterChip(
                selected = chosen == source,
                onClick = { onChoose(source) },
                label = { Text(ChatSources.name(source)) },
                leadingIcon = { Spacer(Modifier.size(8.dp).background(ChatSources.color(source) ?: MaterialTheme.colorScheme.tertiary, CircleShape)) },
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ChatRow(
    chat: SessionRow,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    preview: String? = null,
    previewLoading: Boolean = false,
    /** Draw the bot's portrait; left out where every chat is the same bot's. */
    avatar: Boolean = true,
    /** Mark a pinned chat; left out under the Pinned heading, which says so already. */
    showPin: Boolean = true,
    /** The chat is working on a reply. */
    running: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val untitled = stringResource(R.string.chat_untitled)
    val appearance = LocalAppearance.current
    val classic = appearance == AppAppearance.Classic
    val colors = MaterialTheme.colorScheme
    // Worked out once for a row, not again each time it is drawn: tidying the text takes several passes over it.
    val title = remember(chat.title, chat.preview, untitled) { chatTitle(chat, untitled) }
    val supporting = remember(chat.preview, preview, title) { cleanPreview(preview ?: chat.preview).takeIf { it.isNotEmpty() && it != title }.orEmpty() }
    val source = chat.source.takeIf { it !in ChatSources.OWN }
    val unreadLabel = stringResource(R.string.chat_unread)
    AppListItem(
        modifier = (if (classic) Modifier.padding(horizontal = Spacing.small, vertical = 1.dp)
            .clip(RoundedCornerShape(16.dp)) else Modifier).then(modifier).combinedClickable(
            onClick = onClick,
            onLongClick = onLongClick,
            onLongClickLabel = stringResource(R.string.action_more),
        ).then(if (selected) Modifier.semantics { this.selected = true } else Modifier),
        // The chat open beside the list.
        // A look's selected colour is a strong fill that a row's text does not sit well on: a grey there.
        colors = ListItemDefaults.colors(
            containerColor = when {
                !selected -> Color.Transparent
                classic -> ClassicFinish.controlFill
                appearance.look != null -> colors.surfaceContainerHighest
                else -> colors.secondaryContainer
            },
        ),
        leadingContent = if (avatar) {
            { ChatAvatar(modifier = if (classic) Modifier.size(40.dp) else Modifier) }
        } else {
            null
        },
        headlineContent = {
            Text(
                text = title,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                fontWeight = when {
                    chat.unread -> FontWeight.Bold
                    classic -> FontWeight.Medium
                    else -> null
                },
            )
        },
        supportingContent = if (running || previewLoading || supporting.isNotEmpty() || source != null) {
            {
                // One line of text, so the row keeps one height whether or not the chat came from a platform.
                val prefix = source?.let { sourcePrefix(it) }
                if (running) {
                    // While the bot writes, the row says so in place of what was said last.
                    val replying = stringResource(R.string.chat_replying)
                    val accent = colors.primary
                    val line = remember(prefix, replying, accent) {
                        buildAnnotatedString {
                            prefix?.let { append(it); append("  ") }
                            withStyle(SpanStyle(color = accent)) { append(replying) }
                        }
                    }
                    Text(line, maxLines = 1, overflow = TextOverflow.Ellipsis)
                } else if (previewLoading) {
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small), verticalAlignment = Alignment.CenterVertically) {
                        if (prefix != null) Text(prefix, maxLines = 1)
                        PlaceholderLine(.7f)
                    }
                } else {
                    val line = remember(prefix, supporting) {
                        buildAnnotatedString {
                            prefix?.let { append(it); if (supporting.isNotEmpty()) append("  ") }
                            append(supporting)
                        }
                    }
                    Text(line, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        } else {
            null
        },
        trailingContent = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    when {
                        running -> RunningDot()
                        chat.unread -> Box(
                            Modifier.size(8.dp).background(colors.primary, CircleShape)
                                .semantics { contentDescription = unreadLabel },
                        )
                    }
                    Text(
                        text = relativeTime(chat.lastActive ?: chat.startedAt),
                        color = if (chat.unread) MaterialTheme.colorScheme.primary else Color.Unspecified,
                        fontWeight = if (chat.unread) FontWeight.SemiBold else null,
                    )
                }
                if (chat.pinned && showPin) {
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

/** A chat working on its reply: a dot that slowly fades in and out. */
@Composable
private fun RunningDot() {
    val label = stringResource(R.string.status_running)
    val pulse = rememberInfiniteTransition(label = "running")
    val alpha by pulse.animateFloat(
        initialValue = 1f, targetValue = .25f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse), label = "running",
    )
    Box(
        Modifier.size(8.dp).graphicsLayer { this.alpha = alpha }
            .background(MaterialTheme.colorScheme.primary, CircleShape)
            .semantics { contentDescription = label },
    )
}

/** A section's heading, small and in the accent colour as on the Bots tab, with [action] at its end. */
@Composable
private fun ShelfHeading(text: String, action: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(start = Spacing.large, end = if (action != null) Spacing.extraSmall else Spacing.large),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = text,
            modifier = Modifier.weight(1f).padding(top = Spacing.large, bottom = Spacing.extraSmall).semantics { heading() },
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
        action?.invoke()
    }
}

/** Pinned chats, then today's, then the rest; a section with nothing in it is left out. */
private fun daySections(rows: List<SessionRow>): List<Pair<Int, List<SessionRow>>> {
    val midnight = java.util.Calendar.getInstance().apply {
        set(java.util.Calendar.HOUR_OF_DAY, 0); set(java.util.Calendar.MINUTE, 0)
        set(java.util.Calendar.SECOND, 0); set(java.util.Calendar.MILLISECOND, 0)
    }.timeInMillis / 1000.0
    val (pinned, rest) = rows.partition { it.pinned }
    val (today, earlier) = rest.partition { (it.lastActive ?: it.startedAt) >= midnight }
    return listOf(R.string.shelf_pinned to pinned, R.string.chats_today to today, R.string.chats_earlier to earlier)
        .filter { it.second.isNotEmpty() }
}

/**
 * The chats waiting on an approval or an answer. One is a card across the list; several are cards side by side
 * in a row that scrolls sideways, so however many there are they take one card's height.
 */
@Composable
private fun NeedsYou(chats: List<SessionRow>, state: ChatListState, actions: ChatListActions, onOpen: (SessionRow) -> Unit,
    trailing: (@Composable () -> Unit)? = null) {
    ShelfHeading(stringResource(R.string.chats_needs_you) + " · " + chats.size, trailing)
    Spacer(Modifier.height(Spacing.small))
    if (chats.size == 1) {
        NeedsYouCard(chats.single(), state, actions, onOpen, Modifier.fillMaxWidth().padding(horizontal = Spacing.large))
    } else {
        LazyRow(contentPadding = PaddingValues(horizontal = Spacing.large), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            items(chats, key = { it.id }) { chat -> NeedsYouCard(chat, state, actions, onOpen, Modifier.width(300.dp)) }
        }
    }
}

@Composable
private fun NeedsYouCard(chat: SessionRow, state: ChatListState, actions: ChatListActions, onOpen: (SessionRow) -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val look = LocalAppearance.current.look
    val shape = look?.shapes?.large ?: RoundedCornerShape(20.dp)
    val untitled = stringResource(R.string.chat_untitled)
    val approval = state.activity[chat.id] == ChatActivity.NeedsApproval
    val connection = state.connections[chat.id]
    LaunchedEffect(chat.id, chat.lastActive) { actions.loadPreview(chat) }
    val said = actions.previewOf(chat)?.text ?: chat.preview
    val title = remember(chat.title, chat.preview, untitled) { chatTitle(chat, untitled) }
    val detail = remember(said, title) { cleanPreview(said).takeIf { it != title }.orEmpty() }
    Row(
        modifier.clip(shape).background(colors.surfaceContainerLow)
            .border(look?.stroke(colors) ?: BorderStroke(1.dp, colors.outlineVariant), shape)
            .clickable(role = Role.Button) { onOpen(chat) }.padding(start = 14.dp, end = 10.dp, top = 12.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Spacer(Modifier.size(8.dp).background(if (approval || connection != null) colors.error else colors.primary, CircleShape))
                val kind = when {
                    approval || connection == null -> stringResource((state.activity[chat.id] ?: ChatActivity.Waiting).label())
                    else -> stringResource(connectorTitle(connection.action), connection.label)
                }
                Text(kind + " · " + relativeTime(chat.lastActive ?: chat.startedAt),
                    style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(title, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail.isNotEmpty()) {
                Text(detail, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        FilledTonalButton(onClick = { onOpen(chat) }, contentPadding = PaddingValues(horizontal = Spacing.large),
            modifier = Modifier.heightIn(min = 36.dp), shape = look?.field ?: CircleShape) {
            Text(stringResource(if (approval || connection != null) R.string.chats_needs_you_review else R.string.chats_needs_you_reply))
        }
    }
}

@Composable
fun relativeTime(epochSeconds: Double): String {
    if (epochSeconds <= 0) return ""
    val now = System.currentTimeMillis()
    // Within a minute either way. Times ahead of now ("in 3 hr.") are formatted below like past ones.
    if (kotlin.math.abs(now - epochSeconds * 1000) < DateUtils.MINUTE_IN_MILLIS) return stringResource(R.string.time_just_now)
    return DateUtils.getRelativeTimeSpanString(
        (epochSeconds * 1000).toLong(),
        now,
        DateUtils.MINUTE_IN_MILLIS,
        DateUtils.FORMAT_ABBREV_ALL,
    ).toString()
}

@Preview(showBackground = true)
@Composable
private fun ChatListPreview() {
    val now = System.currentTimeMillis() / 1000.0
    TalariaTheme {
        ChatListContent(
            state = ChatListState(
                chats = listOf(
                    SessionRow("1", title = "Trip to Kyoto", preview = "Plan three days in Kyoto", lastActive = now - 300, pinned = true),
                    SessionRow("2", source = "telegram", preview = "What's on my calendar tomorrow?", lastActive = now - 7200, unread = true),
                    SessionRow("3", title = "Fix the nightly backup", preview = "The backup job failed again", lastActive = now - 200000),
                ),
                loaded = true,
            ),
            actions = ChatListActions(),
            onOpenChat = {},
        )
    }
}


private fun ChatActivity.label(): Int = when (this) {
    ChatActivity.Running -> R.string.status_running
    ChatActivity.NeedsApproval -> R.string.chat_activity_approval
    ChatActivity.Waiting -> R.string.chat_activity_waiting
}
