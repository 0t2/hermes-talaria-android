package me.zerot2.talaria.ui.navigation

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.material3.ripple
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBarDefaults
import androidx.compose.material3.NavigationRailDefaults
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.ui.graphics.Color
import me.zerot2.talaria.ui.theme.look
import me.zerot2.talaria.ui.theme.LocalAppearance
import me.zerot2.talaria.ui.theme.AppAppearance
import me.zerot2.talaria.ui.theme.ClassicFinish
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import me.zerot2.talaria.R
import me.zerot2.talaria.ui.AccountRoute
import me.zerot2.talaria.ui.BoardRoute
import me.zerot2.talaria.ui.InboxHomeRoute
import me.zerot2.talaria.ui.FilesHomeRoute
import me.zerot2.talaria.ui.RoutinesHomeRoute
import me.zerot2.talaria.ui.ChatsRoute

/** The top-level screens of a signed-in dashboard, in the order they are shown. */
internal enum class HomeTab(@StringRes val label: Int, @DrawableRes val icon: Int, val route: Any, @StringRes val shortLabel: Int = label) {
    Chats(R.string.tab_chats, R.drawable.ic_chat, ChatsRoute, R.string.nav_short_chats),
    Inbox(R.string.tab_inbox, R.drawable.ic_inbox, InboxHomeRoute),
    Files(R.string.files_title, R.drawable.ic_folder, FilesHomeRoute),
    Routines(R.string.feed_routines, R.drawable.ic_schedule, RoutinesHomeRoute),
    Board(R.string.board_title, R.drawable.ic_board, BoardRoute),
    Settings(R.string.tab_settings, R.drawable.ic_settings_outline, AccountRoute),
}

internal val LocalGroupActivity = compositionLocalOf { false }
internal val LocalInboxUnread = compositionLocalOf { 0 }

@Composable
internal fun HomeTabIcon(tab: HomeTab?, tint: Color = LocalContentColor.current, inboxInMore: Boolean = HomeTab.Inbox in LocalHomeMenu.current.hidden) {
    val count = LocalInboxUnread.current
    val icon = tab?.icon ?: R.drawable.ic_more
    val inbox = tab == HomeTab.Inbox || tab == null && inboxInMore
    if (inbox && (count > 0 || LocalGroupActivity.current)) {
        BadgedBox(badge = { if (count == 0) Badge() else Badge { Text(if (count > 99) "99+" else count.toString()) } }) {
            Icon(painterResource(icon), contentDescription = null, tint = tint)
        }
    } else Icon(painterResource(icon), contentDescription = null, tint = tint)
}

/** Prefer the full name, switching to the local short name when it would wrap in the tab. */
@Composable
private fun HomeTabLabel(tab: HomeTab?, labelStyle: TextStyle = LocalTextStyle.current) {
    val name = stringResource(tab?.label ?: R.string.action_more)
    val compact = stringResource(tab?.shortLabel ?: R.string.action_more)
    val style = labelStyle.copy(textAlign = TextAlign.Center)
    if (compact == name) {
        Text(name, style = style)
    } else {
        val measurer = rememberTextMeasurer()
        BoxWithConstraints {
            val fits = measurer.measure(name, style, softWrap = false).size.width <= constraints.maxWidth
            Text(
                if (fits) name else compact,
                modifier = if (fits) Modifier else Modifier.semantics { contentDescription = name },
                style = style,
            )
        }
    }
}

/** The bottom bar reserves a second line for its text labels. */
private val TabBarHeight = 68.dp

/** The active tab has a pill behind its icon. Keep the full name for screen readers. */
@Composable
private fun TabButton(tab: HomeTab?, inboxInMore: Boolean, selected: Boolean, pill: Color, tint: Color, modifier: Modifier, onClick: () -> Unit) {
    val name = stringResource(tab?.label ?: R.string.action_more)
    val fill by animateColorAsState(if (selected) pill else Color.Transparent, label = "tab")
    Box(
        modifier
            .fillMaxHeight()
            .selectable(
                selected = selected, role = Role.Tab, onClick = onClick,
                interactionSource = null, indication = ripple(bounded = false, radius = 32.dp),
            )
            .semantics { contentDescription = name },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.size(width = 56.dp, height = 32.dp).background(fill, CircleShape), contentAlignment = Alignment.Center) {
                HomeTabIcon(tab, tint, inboxInMore)
            }
            Text(stringResource(tab?.shortLabel ?: R.string.action_more), style = MaterialTheme.typography.labelSmall, color = tint,
                maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        }
    }
}

/** Counts taps on the tab already on screen; a list goes back to its top on each one. */
internal class TabReselect {
    var count by mutableIntStateOf(0)
}

internal val LocalTabReselect = compositionLocalOf<TabReselect?> { null }

/** A control the screen on show puts at the top of the rail, such as the chat list's show and hide. */
internal class RailHeader {
    var content by mutableStateOf<(@Composable () -> Unit)?>(null)
}

internal val LocalRailHeader = compositionLocalOf<RailHeader?> { null }

/** The minimal interface is on: the top-level screens are shown without the tabs. */
internal val LocalMinimalMode = compositionLocalOf { false }

/** The interface or the tab it opens on was changed in Settings, and is put in place on leaving them. */
internal val LocalInterfacePending = compositionLocalOf { false }

internal val LocalHomeMenu = compositionLocalOf { HomeMenu() }

/**
 * A top-level screen with the tabs: along the bottom of a narrow window, down the side of a wide one.
 *
 * @param bare the screen alone, without the tabs, as every one is in the minimal interface
 */
@Composable
internal fun HomeFrame(current: HomeTab, onSelect: (HomeTab) -> Unit, bare: Boolean = false, content: @Composable () -> Unit) {
    @Suppress("NAME_SHADOWING") val bare = bare || LocalMinimalMode.current
    val plain = LocalAppearance.current.look?.tabPill == false
    val classic = LocalAppearance.current == AppAppearance.Classic
    val accent = MaterialTheme.colorScheme.primary
    val reselect = remember(current) { TabReselect() }
    val railHeader = remember(current) { RailHeader() }
    val menu = LocalHomeMenu.current
    val shown = menu.tabs(current)
    val inboxInMore = HomeTab.Inbox !in shown
    var more by remember(current) { mutableStateOf(false) }
    fun select(tab: HomeTab?) {
        when (tab) {
            null -> more = true
            current -> reselect.count++
            else -> onSelect(tab)
        }
    }
    if (more && !bare) MoreTabs(current, onDismiss = { more = false }, onSelect = onSelect)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val rail = maxWidth >= 600.dp
        // [content] is called from one place whichever way the tabs are drawn: what a screen
        // remembers and saves then survives a change of width, as on turning the phone.
        Row(Modifier.fillMaxSize()) {
            AnimatedVisibility(rail && !bare) {
                NavigationRail(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    containerColor = if (classic) MaterialTheme.colorScheme.surface else NavigationRailDefaults.ContainerColor,
                    header = railHeader.content?.let { control -> { control() } },
                ) {
                    for (tab in shown) {
                        NavigationRailItem(
                            selected = tab == current,
                            onClick = { select(tab) },
                            icon = { HomeTabIcon(tab, inboxInMore = inboxInMore) },
                            label = { HomeTabLabel(tab) },
                            colors = if (classic) {
                                NavigationRailItemDefaults.colors(
                                    indicatorColor = ClassicFinish.controlFill,
                                    selectedIconColor = accent,
                                    selectedTextColor = MaterialTheme.colorScheme.onSurface,
                                )
                            } else if (plain) {
                                NavigationRailItemDefaults.colors(indicatorColor = Color.Transparent, selectedIconColor = accent, selectedTextColor = accent)
                            } else {
                                NavigationRailItemDefaults.colors()
                            },
                        )
                    }
                }
            }
            Column(Modifier.weight(1f)) {
                // The rail has taken the space the system needs at the start edge; the bar stands on its navigation area.
                val taken = when {
                    bare -> WindowInsets(0, 0, 0, 0)
                    rail -> WindowInsets.systemBars.only(WindowInsetsSides.Start)
                    else -> WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)
                }
                Box(Modifier.weight(1f).consumeWindowInsets(taken)) { CompositionLocalProvider(LocalTabReselect provides reselect, LocalRailHeader provides railHeader, content = content) }
                AnimatedVisibility(!rail && !bare) {
                    val dock = RoundedCornerShape(28.dp)
                    Surface(
                        modifier = if (classic) {
                            Modifier.windowInsetsPadding(NavigationBarDefaults.windowInsets)
                                .padding(start = 8.dp, end = 8.dp, bottom = 4.dp)
                                .clip(dock).border(0.5.dp, ClassicFinish.hairline, dock)
                        } else Modifier,
                        color = if (classic) ClassicFinish.controlFill else NavigationBarDefaults.containerColor,
                        tonalElevation = if (classic) 0.dp else NavigationBarDefaults.Elevation,
                    ) {
                        Row(
                            Modifier.fillMaxWidth()
                                .then(if (classic) Modifier else Modifier.windowInsetsPadding(NavigationBarDefaults.windowInsets))
                                .height(TabBarHeight)
                                .selectableGroup(),
                            horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            for (tab in shown) {
                                TabButton(
                                    tab = tab,
                                    inboxInMore = inboxInMore,
                                    selected = tab == current,
                                    pill = when {
                                        classic -> ClassicFinish.insetFill
                                        plain -> Color.Transparent
                                        else -> MaterialTheme.colorScheme.secondaryContainer
                                    },
                                    tint = if (tab == current) {
                                        if (classic || plain) accent else MaterialTheme.colorScheme.onSecondaryContainer
                                    } else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.weight(1f),
                                ) { select(tab) }
                            }
                        }
                    }
                }
            }
        }
    }
}
