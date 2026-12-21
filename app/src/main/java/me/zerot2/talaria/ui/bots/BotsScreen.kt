package me.zerot2.talaria.ui.bots

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.Surface
import me.zerot2.talaria.ui.chats.ChatFilter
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
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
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
import androidx.compose.ui.res.pluralStringResource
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
 * The home feed shows recent topics under each bot. The directory in Settings opens bot management.
 *
 * @param onOpen told the bot and the stored id of its chat
 */
@Composable
internal fun BotsScreen(
    feed: FeedActions? = null,
    onBack: (() -> Unit)? = null,
    viewModel: BotsViewModel,
    onOpen: (Bot, sessionId: String) -> Unit,
    onOpenRoom: (Room) -> Unit,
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
    var reload by remember { mutableStateOf(0) }
    val retry = remember(viewModel) { TopicRetry() }
    if (feed != null) RefreshTopics(feed.dash, viewModel.state.bots, reload, viewModel.feedState, retry)
    BotsContent(
        feed = feed,
        retry = retry,
        feedState = viewModel.feedState,
        onReload = { reload++ },
        onBack = onBack,
        state = viewModel.state,
        avatars = viewModel.avatars,
        onOpen = { bot ->
            if (feed == null) onManage(bot) else {
                viewModel.open(bot) { id -> onOpen(bot, id) }
            }
        },
        onOpenRoom = onOpenRoom,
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

@Composable
internal fun TopicRetryStatus(retry: TopicRetry) {
    val label = when (retry.phase) {
        RetryPhase.Loading -> R.string.topics_refreshing
        RetryPhase.Connecting -> R.string.topics_connecting
        RetryPhase.Updated -> R.string.topics_updated
        RetryPhase.Partial -> R.string.topics_still_partial
        RetryPhase.Idle -> R.string.notifications_partial
    }
    Column(Modifier.fillMaxWidth().semantics { liveRegion = LiveRegionMode.Polite }) {
        if (retry.busy || retry.phase == RetryPhase.Updated) {
            Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (retry.busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Text(stringResource(label), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
            }
        } else {
            Text(stringResource(label), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = retry::start, modifier = Modifier.padding(start = 4.dp)) {
                Text(stringResource(R.string.feed_topics) + " · " + stringResource(R.string.action_retry))
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BotsContent(
    feedState: AgentFeedState = remember { AgentFeedState() },
    retry: TopicRetry = remember { TopicRetry() },
    onReload: () -> Unit = {},
    feed: FeedActions? = null,
    onBack: (() -> Unit)? = null,
    state: BotsState,
    avatars: Map<String, ImageBitmap>,
    onOpen: (Bot) -> Unit,
    onOpenRoom: (Room) -> Unit,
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
    var filter by rememberSaveable { mutableStateOf<ChatFilter?>(null) }
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("chat-layout", 0) }
    val scope = "folded:" + feed?.dash?.id + ":" + feed?.dash?.session?.accountScope
    var folded by remember(scope) { mutableStateOf(prefs.getStringSet(scope, emptySet()).orEmpty()) }
    val pages = feedState.pages
    val partial = pages.values.any { it == null || it.stale }
    LaunchedEffect(retry.phase, partial) {
        if (retry.phase == RetryPhase.Updated) {
            kotlinx.coroutines.delay(2_000)
            retry.dismiss()
        } else if (!partial && retry.phase == RetryPhase.Partial) retry.dismiss()
    }
    val limits = feedState.limits
    var menuTopic by remember(feed?.dash, feed?.dash?.session?.accountScope) { mutableStateOf<Topic?>(null) }
    if (feed != null) TopicActions(feed, menuTopic, { menuTopic = null }, onReload, onPin, onManage)
    val recent = feed?.grouped == false
    val untitled = stringResource(R.string.chat_untitled)
    val filtered = filter != null || !query.isNullOrBlank()
    LaunchedEffect(filter, recent, query) { if (filtered || recent || searching) listState.scrollToItem(0) }
    val quickLabels = if (searching) listOf(R.string.feed_history, R.string.chat_new, R.string.bot_new, R.string.group_new,
        R.string.project_new, R.string.cron_new, R.string.environment_add, R.string.tab_settings).map { stringResource(it) } else emptyList()
    val actions = if (feed != null && searching) {
        val commands = feed.commands()
        if (query.isNullOrBlank()) quickLabels.mapNotNull { label -> commands.firstOrNull { it.label == label } }
        else commands.filter { it.matches(query.orEmpty()) }
    } else emptyList()
    val allTopics = state.bots.flatMap { bot ->
        val page = pages[bot.profile]
        val tags = projectTags(page?.folders.orEmpty())
        topicRows(bot, page?.rows.orEmpty()).map { row ->
            val visible = feed?.selected?.invoke(bot.profile, row.id) == true
            Topic(bot, if (visible || row.id in page?.checking.orEmpty()) row.copy(unread = false) else row,
                page?.activity?.get(row.id), project = tags[row.id])
        }
    }
    val topics = allTopics.filter { it.matches(filter, query) }
    val childrenByAgent = topics.filterNot { it.row.pinned }.groupBy { it.bot.profile }
    fun fixedActivity(bot: Bot) = pages[bot.profile]?.activity?.get(bot.chat?.id) ?: state.activity[bot.profile]
    fun fixedUnread(bot: Bot): Boolean {
        val id = bot.chat?.id ?: return false
        val page = pages[bot.profile]
        if (feed?.selected?.invoke(bot.profile, id) == true || id in page?.checking.orEmpty() || fixedActivity(bot) != null) return false
        return page?.rows?.find { it.id == id }?.unread ?: bot.unread(state.seen, previewOf(bot)?.mine == true)
    }
    val fixed = state.bots.mapNotNull { bot ->
        bot.chat?.takeIf { it.messageCount > 0 }?.let { chat ->
            Topic(bot, me.zerot2.talaria.chat.SessionRow(chat.id, title = bot.title, preview = chat.preview,
                startedAt = chat.startedAt, lastActive = chat.lastActive, unread = fixedUnread(bot),
                pinned = bot.pinned), fixedActivity(bot), fixed = true)
        }
    }.filter { it.matches(filter, query) }
    val hits = (topics + fixed).mapTo(hashSetOf()) { it.bot.profile }
    BackHandler(enabled = searching) { query = null }
    // The id of the room whose disbanding is being confirmed.
    var disbandRoom by rememberSaveable { mutableStateOf<String?>(null) }
    // The Hidden section at the end of the list is open. Not kept on the server: closed on each visit, as on Hermes Desktop.
    var hiddenOpen by rememberSaveable { mutableStateOf(false) }
    // Reselecting Chats scrolls to the top.
    val taps = LocalTabReselect.current?.count ?: 0
    LaunchedEffect(taps) { if (taps > 0) listState.animateScrollToItem(0) }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentColor = MaterialTheme.colorScheme.onBackground,
        topBar = {
            if (searching) SearchBar(query.orEmpty(), { query = it }, stringResource(if (feed == null) R.string.bots_search_hint else R.string.work_search))
            else if (onBack != null) me.zerot2.talaria.ui.components.BackBar(stringResource(R.string.feed_manage), onBack)
            else if (feed != null) Surface(Modifier.statusBarsPadding(), color = MaterialTheme.colorScheme.background) {
                FeedHeader(feed, filter, { filter = it }, { filter = null; query = "" })
            }
        },
        floatingActionButton = {
            // The management directory has a single create action.
            if (feed == null && !searching && state.loaded) {
                FloatingActionButton(
                    onClick = { onManage(null) },
                    shape = appearance.look?.field ?: CircleShape,
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) {
                    Icon(painterResource(R.drawable.ic_add), stringResource(R.string.bot_new))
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
                state.bots.isEmpty() && state.hiddenBots.isEmpty() && !searching -> EmptyState(
                    text = state.error?.let { errorText(it) } ?: stringResource(R.string.bots_empty),
                    icon = R.drawable.ic_bot.takeIf { state.error == null },
                )
                else -> {
                // A hairline between bots where the appearance has one between chats, and a bot that comes or goes is seen to.
                val dividers = appearance.hasRowDividers
                val now = rememberFeedTime()
                val newest = agentActivityTimes(state.bots, allTopics)
                val sections = when {
                    recent -> emptyList()
                    feed == null -> botSections(state.bots, now, query)
                    else -> agentsByActivity(state.bots, newest)
                        .filter { it.profile in hits || filter == null && it.matches(query) }
                        .groupBy { if (it.pinned) BotSection.Pinned else BotSection.Others }.toList().sortedBy { it.first.ordinal }
                }
                val (hasHidden, hiddenRows) = remember(state.hiddenBots, hiddenOpen, query) { hiddenSection(state.hiddenBots, hiddenOpen, query) }
                val groups = state.groups
                val rooms = if (!groups.supported) emptyList() else if (searching) {
                    val wanted = query.orEmpty().trim()
                    groups.rooms.filter { wanted.isEmpty() || it.name.contains(wanted, ignoreCase = true) }
                } else groups.rooms
                val search: (@Composable () -> Unit)? = if (searching || feed != null) null else {
                    {
                        IconButton(onClick = { query = "" }) {
                            Icon(painterResource(R.drawable.ic_search), stringResource(R.string.action_search))
                        }
                    }
                }
                // A section that appears above the top (the group chats once read, a bot just pinned) is
                // shown rather than left just out of sight, as the chat list does.
                // Group chats get a heading of their own only once there are some.
                val showGroups = groups.supported && rooms.isNotEmpty() && filter == null
                val top = sections.firstOrNull()?.first?.name ?: "groups".takeIf { showGroups }
                // A single agent can fill several screens. Re-entering the feed is not a section change.
                var previousTop by remember { mutableStateOf(top) }
                LaunchedEffect(top) {
                    if ((feed == null || previousTop != top) && listState.firstVisibleItemIndex <= 2) listState.scrollToItem(0)
                    previousTop = top
                }
                // The search button sits on whichever heading comes first.
                var firstHeading = true
                fun takeSearch(): (@Composable () -> Unit)? = search?.takeIf { firstHeading }.also { firstHeading = false }
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    // Room below the last bot for the button in the corner.
                    contentPadding = PaddingValues(bottom = if (feed == null) 96.dp else 8.dp),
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
                    if (feed != null) {
                        items(actions) { action ->
                            Row(Modifier.fillMaxWidth().clickable { query = null; action.open() }
                                .padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(action.label, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(action.group, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (!query.isNullOrBlank()) item("search-history") {
                            TextButton(onClick = { feed.searchHistory(query.orEmpty().trim()) }) {
                                Text(stringResource(R.string.combined_history_search))
                            }
                        }
                        if (!recent && !filtered && !searching) item("hint") {
                            var show by remember { mutableStateOf(true) }
                            val context = LocalContext.current
                            val prefs = remember { context.getSharedPreferences("chat-layout", 0) }
                            if (show && !prefs.getBoolean("hint-dismissed", false)) {
                                Text(stringResource(R.string.feed_hint), Modifier.fillMaxWidth().clickable {
                                    show = false
                                    prefs.edit().putBoolean("hint-dismissed", true).apply()
                                }.padding(horizontal = 18.dp, vertical = 12.dp), style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        val ordered = (if (recent) topics + fixed else topics.filter { it.row.pinned })
                            .sortedWith(topicOrder)
                        if (pages.size < state.bots.size) item("loading-topics") { androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth()) }
                        if (partial || retry.busy || retry.phase == RetryPhase.Updated) item("retry-topics") {
                            TopicRetryStatus(retry)
                        }
                        items(ordered, key = { "topic:${it.bot.profile.length}:${it.bot.profile}:${it.row.id}" }) { topic ->
                            TopicRow(topic, nested = false, dash = feed.dash, avatar = avatars[topic.bot.profile], onMenu = { menuTopic = it }) {
                                query = null
                                if (topic.fixed) onOpen(topic.bot) else feed.open(topic.bot, topic.row)
                            }
                        }
                        if (recent && pages.values.any { it?.more == true }) item("older") {
                            TextButton(onClick = feed.allHosts) { Text(stringResource(R.string.action_expand)) }
                        }
                        if (actions.isEmpty() && ordered.isEmpty() && sections.isEmpty() && !showGroups && pages.size == state.bots.size) item("empty-feed") {
                            Text(stringResource(if (filtered) R.string.chat_activity_empty else R.string.chats_empty), Modifier.padding(18.dp))
                        }
                    }
                    if (feed == null && sections.isEmpty() && !hasHidden && searching) {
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
                        if (feed == null) {
                            item(key = "header:" + section.name) { SectionHeader(stringResource(section.title()), action) }
                        }
                        items(bots, key = { "agent:" + it.profile }) { bot ->
                            // A late page can promote an entire off-screen group below the pins.
                            // Place it immediately so a scroll never exposes its empty destination.
                            Column(if (feed == null) Modifier.animateItem() else Modifier) {
                                val latest = previewOf(bot)
                                LaunchedEffect(bot.chat) {
                                    if (bot.chat != null) previewLimit.withPermit { loadPreview(bot) }
                                }
                                val preview = latest?.let { if (it.mine) stringResource(R.string.chat_preview_you, it.text) else it.text }
                                val unfolded = bot.profile !in folded || filtered
                                val page = pages[bot.profile]
                                val count = page?.let {
                                    topicRows(bot, it.rows).size + if (it.more) (it.total - it.rows.size).coerceAtLeast(0) else 0
                                }
                                val rows = childrenByAgent[bot.profile].orEmpty()
                                val limit = maxOf(topicPreviewSize(rows, now), limits[bot.profile] ?: 0)
                                val shown = if (!unfolded) emptyList() else if (filtered) rows else rows.take(limit)
                                val older = if (feed != null && !filtered && page?.more == true)
                                    olderReplies(feed, bot, page, retry.request) else 0
                                val hiddenUnread = hiddenReplies(rows, shown.size) + older
                                val hiddenWaiting = rows.subList(shown.size, rows.size).any { it.waiting }
                                BotRow(
                                    bot, avatars[bot.profile], opening = state.opening == bot.profile, preview = preview, previewLoading = previewPending(bot),
                                    unread = fixedUnread(bot),
                                    foldedUnread = if (unfolded) 0 else hiddenUnread,
                                    hiddenWaiting = hiddenWaiting,
                                    activity = fixedActivity(bot),
                                    topicCount = count,
                                    activityTime = newest[bot.profile]?.takeIf { it > 0 }?.let { relativeTime(it, (now * 1000).toLong()) },
                                    onClick = { query = null; onOpen(bot) }, onManage = { onManage(bot) }, onPin = { onPin(bot, !bot.pinned) },
                                    onHide = { onHide(bot, true) },
                                    onOpenBeside = onOpenBeside?.let { beside -> { beside(bot) } },
                                    open = bot.profile in selectedBots,
                                    expanded = unfolded,
                                    toggle = if (feed == null || filtered) null else ({
                                        folded = if (unfolded) folded + bot.profile else folded - bot.profile
                                        prefs.edit().putStringSet(scope, folded).apply()
                                    }),
                                    newTopic = feed?.let { { it.open(bot, null) } },
                                )
                                if (feed != null && unfolded) {
                                    for (topic in shown) {
                                        TopicRow(topic, true, dash = feed.dash, selected = feed.selected(bot.profile, topic.row.id), onMenu = { menuTopic = it }) {
                                            query = null
                                            feed.open(bot, topic.row)
                                        }
                                    }
                                    if (shown.size < rows.size || page?.more == true) {
                                        TextButton(onClick = {
                                            if (shown.size < rows.size) limits[bot.profile] = limit + 10
                                            else feed.more(bot)
                                        }, modifier = Modifier.padding(start = 54.dp)) {
                                            Text(stringResource(R.string.action_expand))
                                            if (hiddenUnread > 0) {
                                                Text(stringResource(R.string.inbox_unread_total, hiddenUnread),
                                                    modifier = Modifier.padding(start = 12.dp), style = MaterialTheme.typography.labelMedium)
                                            }
                                        }
                                    }
                                }
                                if (dividers) HorizontalDivider(Modifier.padding(start = 76.dp, end = 16.dp), thickness = .5.dp)
                            }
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
                    // The bots hidden from the list, here or on another client: closed until tapped, open while a search finds some.
                    if (hasHidden && !recent && filter == null) {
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
                                    activity = fixedActivity(bot),
                                    onClick = { query = null; onOpen(bot) }, onManage = { onManage(bot) }, onPin = { onPin(bot, !bot.pinned) },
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

internal fun ChatActivity.label(): Int = when (this) {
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
    topicCount: Int? = null,
    activityTime: String? = null,
    unread: Boolean = false,
    foldedUnread: Int = 0,
    hiddenWaiting: Boolean = false,
    activity: ChatActivity? = null,
    onClick: () -> Unit,
    onManage: () -> Unit = {},
    onPin: () -> Unit = {},
    /** Hides the bot from the list, or for a hidden bot shows it there again. */
    onHide: () -> Unit = {},
    /** Opens the bot's chat beside the one open; null where there is no room for a second. */
    onOpenBeside: (() -> Unit)? = null,
    open: Boolean = false,
    expanded: Boolean = false,
    toggle: (() -> Unit)? = null,
    newTopic: (() -> Unit)? = null,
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
    val waiting = hiddenWaiting || activity == ChatActivity.Waiting || activity == ChatActivity.NeedsApproval
    val dot = if (waiting) Color(0xFFD97725) else MaterialTheme.colorScheme.primary
    val marker = when {
        waiting -> stringResource(if (activity == ChatActivity.NeedsApproval) R.string.chat_activity_approval else R.string.chat_activity_waiting)
        unread -> stringResource(R.string.chat_unread)
        else -> null
    }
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
            Row(verticalAlignment = Alignment.CenterVertically) {
            Box {
                BotAvatar(bot.profile, bot.color, bot.title, 44.dp, image = avatar, textStyle = MaterialTheme.typography.titleMedium)
                if (marker != null) {
                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .semantics { stateDescription = marker }
                            .size(12.dp)
                            .background(ring, CircleShape)
                            .padding(2.dp)
                            .background(dot, CircleShape),
                    )
                }
            }
        } },
        headlineContent = {
            Text(bot.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = if (unread) FontWeight.Bold else null)
        },
        supportingContent = {
            // What it is doing, then what was last said, else what the bot is for, else an invitation.
            val line = preview ?: chat?.preview?.ifBlank { null } ?: bot.description.ifBlank { stringResource(R.string.bots_no_chat) }
            val status = activity?.let { stringResource(it.label()) }
            if (topicCount != null) Text(
                listOfNotNull(status ?: pluralStringResource(R.plurals.host_usage_model_chats, topicCount, topicCount),
                    activityTime).joinToString(" · "),
                maxLines = 1, style = MaterialTheme.typography.bodySmall,
                color = if (status != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            ) else if (previewLoading && status == null) PlaceholderLine(.75f) else Text(
                listOfNotNull(status, me.zerot2.talaria.chat.plainPreview(line)).joinToString(" · "),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                color = if (activity == ChatActivity.NeedsApproval) MaterialTheme.colorScheme.error else Color.Unspecified,
            )
        },
        trailingContent = {
            if (newTopic != null && !opening) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = newTopic) { Icon(painterResource(R.drawable.ic_chat_plus), stringResource(R.string.minimal_new_topic) + " · " + bot.title) }
                    if (toggle != null && foldedUnread > 0) {
                        val label = stringResource(R.string.inbox_unread_total, foldedUnread)
                        TextButton(onClick = toggle, modifier = Modifier.semantics { stateDescription = label }) {
                            Text(foldedUnread.toString(), style = MaterialTheme.typography.labelLarge)
                            Icon(painterResource(R.drawable.ic_chevron_end), stringResource(R.string.feed_topics))
                        }
                    } else if (toggle != null) IconButton(onClick = toggle) {
                        Icon(painterResource(R.drawable.ic_chevron_end), stringResource(if (expanded) R.string.action_collapse else R.string.feed_topics),
                            Modifier.rotate(if (expanded) 90f else 0f))
                    }
                }
            } else Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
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
