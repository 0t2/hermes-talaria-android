package me.zerot2.talaria.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.PermanentDrawerSheet
import androidx.compose.material3.PermanentNavigationDrawer
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import java.util.UUID
import kotlinx.coroutines.launch
import me.zerot2.talaria.AppContainer
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.bots.Bot
import me.zerot2.talaria.chat.ChatActivity
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.groups.Room
import me.zerot2.talaria.ui.ProvidersRoute
import me.zerot2.talaria.ui.TranscriptRoute
import me.zerot2.talaria.ui.VoiceRoute
import me.zerot2.talaria.ui.MinimalRoute
import me.zerot2.talaria.ui.bots.BotsViewModel
import me.zerot2.talaria.ui.components.BotAvatar
import me.zerot2.talaria.ui.components.ChatChrome
import me.zerot2.talaria.ui.components.EmptyState
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.ui.minimal.MinimalTarget
import me.zerot2.talaria.ui.theme.Spacing
import me.zerot2.talaria.ui.transcript.PinnedConversation

/**
 * The minimal interface's home: the conversation with one bot or one group, chosen from its title.
 * The rest of the app is behind the side panel, and opens over this.
 *
 * @param profileInUse the bot shown when none was chosen yet
 */
internal fun NavGraphBuilder.minimalDestination(
    navController: NavHostController,
    container: AppContainer,
    profileInUse: String,
    openTab: (HomeTab) -> Unit,
) {
    composable<MinimalRoute> {
        DashboardContent(container) { dash ->
            MinimalHome(container, dash, rosterViewModel(dash), navController, profileInUse, openTab)
        }
    }
}

@Composable
private fun MinimalHome(
    container: AppContainer,
    dash: Dashboard,
    roster: BotsViewModel,
    navController: NavHostController,
    profileInUse: String,
    openTab: (HomeTab) -> Unit,
) {
    LifecycleStartEffect(roster) {
        roster.setActive(true)
        onStopOrDispose { roster.setActive(false) }
    }
    val state = roster.state
    val bots = state.bots.filterNot { it.hidden }
    val rooms = state.groups.rooms.filter { it.disbandedAt == null }
    val saved = container.preferences.minimalTarget(dash.id)
    // The last one chosen, while it is still there; else the bot in use, else the first bot.
    val target: MinimalTarget? = when {
        saved is MinimalTarget.Bot && (!state.loaded || bots.any { it.profile == saved.profile }) -> saved
        saved is MinimalTarget.Room && !(state.loaded && state.groups.supported && rooms.none { it.id == saved.id }) -> saved
        else -> (bots.firstOrNull { it.profile == profileInUse } ?: bots.firstOrNull())?.let { MinimalTarget.Bot(it.profile) }
    }
    val bot = (target as? MinimalTarget.Bot)?.let { wanted -> bots.firstOrNull { it.profile == wanted.profile } }
    val choose = { chosen: MinimalTarget -> container.preferences.chooseMinimalTarget(dash.id, chosen) }

    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    BackHandler(enabled = drawer.isOpen) { scope.launch { drawer.close() } }
    // Before leaving for another screen, the panel is put away: back comes here, not to the panel.
    val leave = { go: () -> Unit ->
        scope.launch { drawer.snapTo(DrawerValue.Closed) }
        go()
    }
    val board = container.preferences.boardTab

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 840.dp
        val chrome = ChatChrome(
            title = {
                MinimalSwitcher(target, bot, rooms, bots, state.activity, roster, onChoose = choose)
            },
            onMenu = if (wide) null else ({ scope.launch { drawer.open() } }),
            onCall = bot?.let { { container.preferences.chooseVoiceBot(it.profile); navController.navigate(VoiceRoute) } },
            onNewTopic = bot?.let {
                { navController.navigate(TranscriptRoute(null, "", it.profile, fresh = UUID.randomUUID().toString())) }
            },
        )
        val panel: @Composable () -> Unit = {
            Spacer(Modifier.height(Spacing.medium))
            NavigationDrawerItem(
                label = { Text(stringResource(R.string.minimal_all_chats)) },
                icon = { Icon(painterResource(R.drawable.ic_chat), null) },
                selected = false,
                onClick = { leave { openTab(HomeTab.Chats) } },
                modifier = Modifier.padding(horizontal = Spacing.small),
            )
            if (board) NavigationDrawerItem(
                label = { Text(stringResource(R.string.board_title)) },
                icon = { Icon(painterResource(R.drawable.ic_board), null) },
                selected = false,
                onClick = { leave { openTab(HomeTab.Board) } },
                modifier = Modifier.padding(horizontal = Spacing.small),
            )
            NavigationDrawerItem(
                label = { Text(stringResource(R.string.tab_inbox)) },
                icon = { Icon(painterResource(R.drawable.ic_inbox), null) },
                selected = false,
                onClick = { leave { openTab(HomeTab.Inbox) } },
                modifier = Modifier.padding(horizontal = Spacing.small),
            )
            NavigationDrawerItem(
                label = { Text(stringResource(R.string.tab_settings)) },
                icon = { Icon(painterResource(R.drawable.ic_settings), null) },
                selected = false,
                onClick = { leave { openTab(HomeTab.Settings) } },
                modifier = Modifier.padding(horizontal = Spacing.small),
            )
        }
        val content: @Composable () -> Unit = {
            MinimalConversation(
                container, dash, roster, target, bot, chrome, navController,
                onLeave = { activity?.moveTaskToBack(true) },
            )
        }
        if (wide) {
            PermanentNavigationDrawer(drawerContent = { PermanentDrawerSheet(Modifier.widthIn(max = 280.dp)) { panel() } }, content = content)
        } else {
            ModalNavigationDrawer(
                drawerState = drawer,
                drawerContent = { ModalDrawerSheet(Modifier.widthIn(max = 320.dp)) { panel() } },
                content = content,
            )
        }
    }
}

/** The conversation itself: the bot's own chat, made when first needed, or the group's. */
@Composable
private fun MinimalConversation(
    container: AppContainer,
    dash: Dashboard,
    roster: BotsViewModel,
    target: MinimalTarget?,
    bot: Bot?,
    chrome: ChatChrome,
    navController: NavHostController,
    onLeave: () -> Unit,
) {
    val state = roster.state
    when {
        target is MinimalTarget.Room -> key(target.id) {
            RoomChat(container, dash, target.id, target.name, onBack = onLeave, chrome = chrome)
        }
        bot != null -> key(bot.profile) {
            // The chat the bot keeps for this; then where the server carried it on to. It is made when the
            // user asks for it, never by looking at this screen.
            var chat by remember { mutableStateOf(bot.chat?.id) }
            LaunchedEffect(bot.chat?.id) { bot.chat?.id?.let { chat = it } }
            val latest by produceState(chat, dash, chat) {
                val asked = chat
                value = asked
                if (asked != null) value = try {
                    ChatApi(dash.dashboard) { bot.profile.ifEmpty { null } }.latestDescendant(asked)
                } catch (_: HermesException) {
                    asked
                }
            }
            val id = latest
            if (id == null) {
                val opening = state.opening == bot.profile
                Loading(
                    chrome, busy = opening,
                    problem = if (opening) null else state.openError?.let { errorText(it) } ?: stringResource(R.string.minimal_no_chat, bot.title),
                    action = if (opening) null else ({
                        Button(onClick = { roster.open(bot) { chat = it } }) { Text(stringResource(R.string.minimal_start)) }
                    }),
                )
            } else {
                val account = dash.session.accountScope
                BotChat(
                    container, dash, bot.profile, id, bot.title, botChatKey(dash, id, bot.profile, null),
                    onOpenChat = { child, title -> navController.navigate(TranscriptRoute(child, title, bot.profile, dashboardId = dash.id, dashboardAccount = account)) },
                    onBack = onLeave,
                    onAddKey = { navController.navigate(ProvidersRoute(bot.profile)) },
                    onOpenPinnedChat = { pin: PinnedConversation, reply: String? ->
                        navController.navigate(TranscriptRoute(pin.chat, pin.title, pin.profile, dashboardId = dash.id, dashboardAccount = account, pinnedReply = reply))
                    },
                    chrome = chrome,
                )
            }
        }
        !state.loaded -> Loading(chrome, busy = true)
        else -> Loading(chrome, problem = state.error?.let { errorText(it) } ?: stringResource(R.string.bots_empty))
    }
}

/** Nothing to talk to yet: the bar stays, so the panel and the other conversations are still there. */
@Composable
private fun Loading(chrome: ChatChrome, problem: String? = null, busy: Boolean = problem == null, action: (@Composable () -> Unit)? = null) {
    androidx.compose.material3.Scaffold(
        topBar = {
            me.zerot2.talaria.ui.components.AppTopBar(
                title = { chrome.title?.invoke() },
                navigationIcon = { chrome.onMenu?.let { me.zerot2.talaria.ui.components.MenuButton(it) } },
            )
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
            if (busy || problem == null) CircularProgressIndicator() else EmptyState(problem, action = action)
        }
    }
}

/**
 * Who is being talked to, and the way to talk to another: the bots and the groups, never the chats.
 * A mark says another bot waits for the user's approval.
 */
@Composable
private fun MinimalSwitcher(
    target: MinimalTarget?,
    bot: Bot?,
    rooms: List<Room>,
    bots: List<Bot>,
    activity: Map<String, ChatActivity>,
    roster: BotsViewModel,
    onChoose: (MinimalTarget) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    val waiting = activity.any { (profile, now) -> now == ChatActivity.NeedsApproval && profile != bot?.profile }
    val switchLabel = stringResource(R.string.minimal_switch)
    val approvalLabel = stringResource(R.string.minimal_others_need_approval)
    Box {
        Row(
            Modifier
                .clickable(role = Role.Button, onClickLabel = switchLabel) { open = true }
                .padding(vertical = Spacing.extraSmall)
                .semantics { if (waiting) contentDescription = approvalLabel },
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            when {
                bot != null -> BotAvatar(bot.profile, bot.color, bot.title, 28.dp, image = roster.avatars[bot.profile])
                target is MinimalTarget.Room -> RoomBadge(28.dp)
            }
            Text(
                text = when {
                    bot != null -> bot.title
                    target is MinimalTarget.Room -> rooms.firstOrNull { it.id == target.id }?.name?.ifBlank { null } ?: target.name.ifBlank { stringResource(R.string.group_untitled) }
                    else -> ""
                },
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
            Icon(painterResource(R.drawable.ic_expand), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            if (waiting) Box(Modifier.size(8.dp).background(MaterialTheme.colorScheme.error, CircleShape))
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, modifier = Modifier.widthIn(min = 240.dp)) {
            for (one in bots) {
                val now = activity[one.profile]
                DropdownMenuItem(
                    text = { Text(one.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { BotAvatar(one.profile, one.color, one.title, 28.dp, image = roster.avatars[one.profile]) },
                    trailingIcon = when (now) {
                        ChatActivity.NeedsApproval -> ({ Text(stringResource(R.string.chat_activity_approval), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelMedium) })
                        ChatActivity.Running -> ({ Text(stringResource(R.string.minimal_replying), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.labelMedium) })
                        else -> null
                    },
                    onClick = { open = false; onChoose(MinimalTarget.Bot(one.profile)) },
                )
            }
            if (rooms.isNotEmpty()) {
                HorizontalDivider()
                for (room in rooms) {
                    DropdownMenuItem(
                        text = { Text(room.name.ifBlank { stringResource(R.string.group_untitled) }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingIcon = { RoomBadge(28.dp) },
                        onClick = { open = false; onChoose(MinimalTarget.Room(room.id, room.name)) },
                    )
                }
            }
        }
    }
}

@Composable
private fun RoomBadge(size: androidx.compose.ui.unit.Dp) {
    Box(Modifier.size(size).background(MaterialTheme.colorScheme.tertiaryContainer, CircleShape), contentAlignment = Alignment.Center) {
        Icon(painterResource(R.drawable.ic_group), null, Modifier.size(size * .55f), tint = MaterialTheme.colorScheme.onTertiaryContainer)
    }
}
