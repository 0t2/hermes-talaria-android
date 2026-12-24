package me.zerot2.talaria.ui.more

import android.content.res.Resources
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.expand
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.time.LocalDate
import java.time.ZoneId
import java.util.Date
import me.zerot2.talaria.R
import me.zerot2.talaria.ops.ChatRef
import me.zerot2.talaria.ops.IssueBadge
import me.zerot2.talaria.ops.Matter
import me.zerot2.talaria.ops.MatterState
import me.zerot2.talaria.ops.RecentStep
import me.zerot2.talaria.ops.StepKind
import me.zerot2.talaria.ops.SumWords
import me.zerot2.talaria.ops.askAllText
import me.zerot2.talaria.ops.askText
import me.zerot2.talaria.ops.dateOf
import me.zerot2.talaria.ops.groupDays
import me.zerot2.talaria.ops.isLong
import me.zerot2.talaria.ops.isStale
import me.zerot2.talaria.ops.rowLinks
import me.zerot2.talaria.ops.safeLink
import me.zerot2.talaria.ui.components.AppBackButton
import me.zerot2.talaria.ui.components.AppTopBar
import me.zerot2.talaria.ui.components.EmptyState
import me.zerot2.talaria.ui.components.PlaceholderLine
import me.zerot2.talaria.ui.components.SkeletonRows
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.ui.navigation.LocalTabReselect
import me.zerot2.talaria.ui.theme.Spacing
import me.zerot2.talaria.ui.transcript.messageTimeText
import okhttp3.HttpUrl

private val MarkSize = 24.dp
private val Gap = 10.dp
private val ListWidth = 720.dp
private val CodeShape = RoundedCornerShape(6.dp)

/**
 * What is stuck, under way or done lately, one row per matter by day, and the course of the one that
 * is open: beside the list where there is room for both (each on its own side of a vertical fold),
 * in its place on a phone.
 *
 * @param bar the bar of the tab
 */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
internal fun RecentPage(
    model: RecentViewModel,
    profileInUse: String,
    openCard: (board: String, id: String) -> Unit,
    openChat: (ChatRef, title: String) -> Unit,
    ask: (text: String) -> Unit,
    hinge: Rect? = currentWindowAdaptiveInfoV2().windowPosture.hingeList.firstOrNull {
        it.isVertical && (it.isSeparating || it.isOccluding || !it.isFlat)
    }?.bounds,
    bar: @Composable () -> Unit,
) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(model, lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) { model.poll() } }
    val list = rememberLazyListState()
    val open = model.open
    BackHandler(open != null, model::close)
    // Tapping the Boards tab again goes back to the list; from there, to its top.
    val taps = LocalTabReselect.current?.count ?: 0
    LaunchedEffect(taps) {
        if (taps > 0) {
            if (model.open != null) model.close() else list.animateScrollToItem(0)
        }
    }
    var left by remember { mutableFloatStateOf(0f) }
    BoxWithConstraints(Modifier.fillMaxSize().onGloballyPositioned { left = it.positionInWindow().x }) {
        val density = LocalDensity.current
        val start = with(density) { ((hinge?.left ?: 0f) - left).toDp() }
        val end = with(density) { ((hinge?.right ?: 0f) - left).toDp() }
        val book = hinge != null && start > 0.dp && end < maxWidth
        val pane = (maxWidth * .45f).coerceAtMost(440.dp)
        if (open != null && !book && maxWidth < ListWidth) {
            Scaffold(topBar = { AppTopBar(title = {}, navigationIcon = { AppBackButton(model::close) }) }) { padding ->
                MatterDetail(model, open, openCard, openChat, ask, Modifier.padding(padding))
            }
        } else Scaffold(topBar = bar) { padding ->
            Row(Modifier.padding(padding).fillMaxSize()) {
                Box(if (open != null && book) Modifier.width(start) else Modifier.weight(1f), contentAlignment = Alignment.TopCenter) {
                    MatterList(model, list, ask, Modifier.widthIn(max = ListWidth)) { model.open(it, profileInUse) }
                }
                if (open != null) Surface(
                    (if (book) Modifier.padding(start = end - start).weight(1f) else Modifier.width(pane)).fillMaxHeight(),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                ) { MatterDetail(model, open, openCard, openChat, ask, onClose = model::close) }
            }
        }
    }
}

// ---- The list ------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun MatterList(model: RecentViewModel, state: LazyListState, ask: (text: String) -> Unit, modifier: Modifier, onOpen: (Matter) -> Unit) {
    val snapshot = model.snapshot
    val matters = snapshot?.matters.orEmpty()
    val filter = model.filter
    val seen = model.seen
    val news = remember(matters, seen) { matters.filter { seen?.isNews(it) == true }.mapTo(HashSet()) { it.key } }
    val narrowed = model.onlyNews && news.isNotEmpty()
    val days = remember(matters, filter, news, narrowed) {
        groupDays(if (narrowed) matters.filter { it.key in news } else matters, filter, fold = filter == null && !narrowed)
    }
    val times = rememberTimes()
    Column(modifier.fillMaxSize()) {
        if (snapshot != null) LazyRow(
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            contentPadding = PaddingValues(horizontal = Spacing.large),
        ) {
            items(listOf(null) + MatterState.entries) { one ->
                val count = if (one == null) "" else " ${matters.count { it.state == one }}"
                FilterChip(selected = filter == one, onClick = { model.filter = one }, label = { Text(stateWord(one) + count) })
            }
        }
        if (matters.isNotEmpty()) FlowRow(
            Modifier.padding(horizontal = Spacing.large), horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) {
            if (news.isNotEmpty()) FilterChip(
                selected = narrowed, onClick = { model.onlyNews = !narrowed },
                label = { Text(stringResource(R.string.recent_news, news.size)) }, leadingIcon = { NewDot(described = false) },
            )
            val resources = LocalContext.current.resources
            AssistChip(
                onClick = { ask(resources.sumUp(matters)) }, label = { Text(stringResource(R.string.recent_sum)) },
                leadingIcon = { Icon(painterResource(R.drawable.ic_chat_plus), null, Modifier.size(AssistChipDefaults.IconSize)) },
            )
        }
        PullToRefreshBox(isRefreshing = false, onRefresh = { model.refresh() }, modifier = Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize(), state, contentPadding = PaddingValues(bottom = Spacing.roomy)) {
                val error = model.error
                if (snapshot == null) {
                    item {
                        if (!model.loaded) SkeletonRows(Modifier.fillParentMaxSize(), leading = MarkSize)
                        else EmptyState(
                            error?.let { errorText(it) } ?: stringResource(R.string.board_unavailable), Modifier.fillParentMaxSize(),
                            action = if (error == null) null else { { Button(onClick = { model.refresh() }) { Text(stringResource(R.string.action_retry)) } } },
                        )
                    }
                    return@LazyColumn
                }
                if (snapshot.partial || error != null) item(key = "partial") {
                    Note(stringResource(R.string.recent_partial)) { model.refresh() }
                }
                val issuesAt = snapshot.issuesAt
                if (issuesAt != null && isStale(issuesAt, model.readAt)) item(key = "dated") {
                    Note(stringResource(R.string.recent_dated, times.full(issuesAt)))
                }
                if (days.isEmpty()) item(key = "empty") {
                    EmptyState(stringResource(R.string.recent_empty), Modifier.fillParentMaxSize(), icon = R.drawable.ic_schedule)
                }
                fun rows(matters: List<Matter>) = items(matters, key = { it.key }) { matter ->
                    MatterRow(matter, matter.key in news, matter.key == model.open?.key, times) { onOpen(matter) }
                }
                for (day in days) {
                    item(key = "day/${day.date}") { DayTitle(times.day(day.at), Modifier.padding(horizontal = Spacing.large)) }
                    rows(day.rows)
                    if (day.finished.isEmpty()) continue
                    val unfolded = day.date in model.unfolded
                    item(key = "finished/${day.date}") { FinishedRow(day.finished.size, day.finished.any { it.key in news }, unfolded, times) { model.toggleDay(day.date) } }
                    if (unfolded) rows(day.finished)
                }
            }
        }
    }
}

@Composable
private fun Note(text: String, onRetry: (() -> Unit)? = null) {
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = Spacing.large), verticalAlignment = Alignment.CenterVertically) {
        Text(text, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (onRetry != null) TextButton(onClick = onRetry) { Text(stringResource(R.string.action_retry)) }
    }
}

@Composable
private fun DayTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.padding(top = Spacing.large, bottom = Spacing.extraSmall).semantics { heading() },
        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun MatterRow(matter: Matter, news: Boolean, open: Boolean, times: Times, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val quiet = if (open) colors.onSecondaryContainer else colors.onSurfaceVariant
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (open) colors.secondaryContainer else Color.Transparent)
            .clickable(onClick = onClick)
            .semantics { if (open) selected = true }
            .heightIn(min = 56.dp)
            .padding(horizontal = Spacing.large, vertical = Gap),
        horizontalArrangement = Arrangement.spacedBy(Gap),
    ) {
        if (!times.stacked) TimeText(matter.at, times, quiet)
        Mark(matter.state.icon, matter.state.color(), stateWord(matter.state))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (times.stacked) TimeText(matter.at, times, quiet)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (news) NewDot()
                Text(matter.title, style = MaterialTheme.typography.titleSmall, maxLines = 3, overflow = TextOverflow.Ellipsis,
                    color = if (open) colors.onSecondaryContainer else colors.onSurface)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small), verticalAlignment = Alignment.CenterVertically) {
                val issues = matter.issues.filter { it.code.isNotEmpty() }
                if (issues.isNotEmpty()) issues.first().let { RowChip(it.code, it.url, stringResource(R.string.recent_issue, it.code), open) }
                if (issues.size > 1) Text("+${issues.size - 1}", style = MaterialTheme.typography.labelSmall.tabular(), color = quiet, maxLines = 1, softWrap = false)
                Text(lineText(matter.line), Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodySmall, color = quiet,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val links = remember(matter.links) { rowLinks(matter.links) }
            // The pull request keeps its number; the page's address gives way.
            if (links.isNotEmpty()) Row(Modifier.padding(top = Spacing.extraSmall), horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                for (link in links) Box(if (link.pull) Modifier else Modifier.weight(1f, fill = false)) {
                    RowChip(link.label, link.url, stringResource(R.string.recent_link, link.label), open, Modifier.heightIn(min = 26.dp), R.drawable.ic_open_external)
                }
            }
        }
    }
}

/** Marks what changed since the last visit. */
@Composable
private fun NewDot(described: Boolean = true) {
    val label = stringResource(R.string.recent_new)
    Box(Modifier.size(8.dp).background(MaterialTheme.colorScheme.primary, CircleShape).semantics { if (described) contentDescription = label })
}

/** The number of a row's issue, or one of its results, small; it opens the address when there is one. */
@Composable
private fun RowChip(text: String, url: String, label: String, open: Boolean, modifier: Modifier = Modifier, @DrawableRes icon: Int? = null) {
    val colors = MaterialTheme.colorScheme
    val link = remember(url) { safeLink(url) }
    val ink = if (open) colors.onSecondaryContainer else if (link != null) colors.primary else colors.onSurfaceVariant
    val touches = remember { MutableInteractionSource() }
    Box {
        Row(
            modifier
                .clip(CodeShape)
                .indication(touches, ripple())
                .border(1.dp, if (open) ink.copy(alpha = .35f) else colors.outlineVariant, CodeShape)
                .padding(horizontal = 6.dp, vertical = 1.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        ) {
            if (icon != null) Icon(painterResource(icon), null, Modifier.size(12.dp), tint = ink)
            Text(text, style = MaterialTheme.typography.labelSmall.tabular(), color = ink, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
        }
        if (link == null) return@Box
        val uris = LocalUriHandler.current
        // Room for a finger: 48 dp wide, from under the title down to the row's edge, and no further.
        // Compose would widen it to 48 dp each way by itself, over the title.
        val around = LocalViewConfiguration.current
        val exact = remember(around) { object : ViewConfiguration by around { override val minimumTouchTargetSize = DpSize.Zero } }
        CompositionLocalProvider(LocalViewConfiguration provides exact) {
            Box(
                Modifier
                    .matchParentSize()
                    .layout { measurable, constraints ->
                        val side = maxOf(4.dp.roundToPx(), (48.dp.roundToPx() - constraints.maxWidth + 1) / 2)
                        val above = 2.dp.roundToPx()
                        val room = measurable.measure(Constraints.fixed(constraints.maxWidth + side * 2, constraints.maxHeight + above + Gap.roundToPx()))
                        layout(constraints.maxWidth, constraints.maxHeight) { room.place(-side, -above) }
                    }
                    .clickable(touches, indication = null, role = Role.Button) { uris.open(link) }
                    .semantics { contentDescription = label },
            )
        }
    }
}

/** The finished matters of a day, folded into one line. */
@Composable
private fun FinishedRow(count: Int, news: Boolean, unfolded: Boolean, times: Times, onToggle: () -> Unit) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Row(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .semantics { if (unfolded) collapse { onToggle(); true } else expand { onToggle(); true } }
            .heightIn(min = 48.dp)
            .padding(horizontal = Spacing.large, vertical = Spacing.small),
        horizontalArrangement = Arrangement.spacedBy(Gap), verticalAlignment = Alignment.CenterVertically,
    ) {
        if (!times.stacked) Box(Modifier.width(times.width))
        Box(Modifier.size(MarkSize), contentAlignment = Alignment.Center) {
            Icon(painterResource(R.drawable.ic_check), null, Modifier.size(16.dp), tint = quiet)
        }
        Text(stringResource(R.string.recent_finished, count), Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyMedium, color = quiet)
        if (news) NewDot()
        Icon(painterResource(R.drawable.ic_expand), null, Modifier.size(16.dp).rotate(if (unfolded) 180f else 0f), tint = quiet)
    }
}

// ---- One matter ----------------------------------------------------------------------------------

/** @param onClose closes the pane; null where the bar has the way back */
@Composable
private fun MatterDetail(
    model: RecentViewModel,
    matter: Matter,
    openCard: (board: String, id: String) -> Unit,
    openChat: (ChatRef, title: String) -> Unit,
    ask: (text: String) -> Unit,
    modifier: Modifier = Modifier,
    onClose: (() -> Unit)? = null,
) {
    val times = rememberTimes()
    val steps = remember(matter.steps) { matter.steps.asReversed() }
    val state = remember(matter.key) { LazyListState() }
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        LazyColumn(Modifier.widthIn(max = ListWidth).fillMaxSize(), state, contentPadding = PaddingValues(Spacing.large)) {
            item(key = "head") { MatterHead(matter, model.chat, openChat, ask, onClose) }
            model.courseError?.let { error ->
                item(key = "error") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(errorText(error), Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = model::readCourse) { Text(stringResource(R.string.action_retry)) }
                    }
                }
            }
            item(key = "timeline") { SectionTitle(stringResource(R.string.recent_timeline), Modifier.semantics { heading() }) }
            if (model.reading && !matter.full) item(key = "reading") {
                Column(Modifier.padding(top = Spacing.large), verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                    for (part in listOf(.7f, .9f, .5f, .8f)) PlaceholderLine(part)
                }
            } else timeline(matter.key, steps, times)
            matter.card?.let { card ->
                item(key = "card") {
                    HorizontalDivider(Modifier.padding(top = Spacing.small))
                    TextButton(onClick = { openCard(card.board, card.id) }, contentPadding = PaddingValues(vertical = Spacing.small)) {
                        Text("${card.boardName} · ${card.id}", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MatterHead(matter: Matter, chat: ChatRef?, openChat: (ChatRef, title: String) -> Unit,
    ask: (text: String) -> Unit, onClose: (() -> Unit)?) {
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
            Mark(matter.state.icon, matter.state.color())
            Text(stateWord(matter.state), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = matter.state.color())
            if (onClose != null) IconButton(onClick = onClose) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.action_close)) }
        }
        SelectionContainer {
            Text(matter.title, Modifier.padding(top = Spacing.small).semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        }
        if (matter.issues.isNotEmpty()) FlowRow(
            Modifier.padding(top = Spacing.extraSmall), horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            itemVerticalAlignment = Alignment.CenterVertically,
        ) { for (issue in matter.issues) IssueCode(issue) }
        if (matter.links.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
            for (link in matter.links) LinkChip(if (link.pull) link.label else link.url.removePrefix("https://").removeSuffix("/"), link.url, stringResource(R.string.recent_link, link.label))
        }
        FlowRow(Modifier.padding(top = Spacing.small), horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
            val words = stringResource(R.string.recent_ask_text)
            HeadButton(R.drawable.ic_chat_plus, stringResource(R.string.recent_ask)) { ask(matter.askText(words)) }
            if (chat != null) HeadButton(R.drawable.ic_chat, stringResource(R.string.recent_chat)) { openChat(chat, matter.title) }
        }
    }
}

@Composable
private fun HeadButton(@DrawableRes icon: Int, label: String, onClick: () -> Unit) {
    OutlinedButton(onClick, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) {
        Icon(painterResource(icon), null, Modifier.size(ButtonDefaults.IconSize))
        Text(label, Modifier.padding(start = ButtonDefaults.IconSpacing))
    }
}

/** The number of an issue of the open matter; one whose address is known opens the issue. */
@Composable
private fun IssueCode(issue: IssueBadge) {
    val text = issue.code.ifEmpty { safeLink(issue.url)?.host ?: return }
    LinkChip(text, issue.url, stringResource(R.string.recent_issue, text))
}

@Composable
private fun LinkChip(text: String, url: String, label: String) {
    val link = remember(url) { safeLink(url) }
    val shape = RoundedCornerShape(8.dp)
    val border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    val content: @Composable () -> Unit = {
        Row(Modifier.heightIn(min = 32.dp).padding(horizontal = Gap), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
            Text(text, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.labelMedium.tabular(), maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (link != null) Icon(painterResource(R.drawable.ic_open_external), null, Modifier.size(16.dp))
        }
    }
    if (link == null) {
        Surface(shape = shape, color = Color.Transparent, border = border, content = content)
        return
    }
    val uris = LocalUriHandler.current
    // Material keeps 48 dp free for the finger around it.
    Surface(onClick = { uris.open(link) }, Modifier.semantics { contentDescription = label }, shape = shape, color = Color.Transparent, border = border) {
        Box(Modifier.clearAndSetSemantics {}) { content() }
    }
}

private fun UriHandler.open(link: HttpUrl) {
    try {
        openUri(link.toString())
    } catch (_: IllegalArgumentException) {
        // Nothing on the device opens web addresses.
    }
}

/** @param steps newest first */
private fun LazyListScope.timeline(matter: String, steps: List<RecentStep>, times: Times) = itemsIndexed(
    steps, key = { i, step -> "$matter/${step.at}/${step.kind}/${steps.size - i}" },
) { i, step ->
    val day = dateOf(step.at)
    Column {
        if (i == 0 || dateOf(steps[i - 1].at) != day) DayTitle(times.day(step.at), Modifier.padding(bottom = Spacing.extraSmall))
        StepRow(step, times, goesOn = i < steps.lastIndex && dateOf(steps[i + 1].at) == day)
    }
}

/** @param goesOn an older step of the same day follows: the line leads on to it */
@Composable
private fun StepRow(step: RecentStep, times: Times, goesOn: Boolean) {
    val colors = MaterialTheme.colorScheme
    val line = colors.outlineVariant
    val before = if (times.stacked) 0.dp else times.width + Gap
    Row(
        Modifier
            .fillMaxWidth()
            .drawBehind {
                if (!goesOn) return@drawBehind
                val along = (before + MarkSize / 2).toPx()
                val x = if (layoutDirection == LayoutDirection.Rtl) size.width - along else along
                drawLine(line, Offset(x, MarkSize.toPx()), Offset(x, size.height), 1.dp.toPx())
            }
            .padding(bottom = Spacing.large),
        horizontalArrangement = Arrangement.spacedBy(Gap),
    ) {
        if (!times.stacked) TimeText(step.at, times, colors.onSurfaceVariant)
        Mark(step.kind.icon, step.kind.color())
        Column(Modifier.weight(1f)) {
            if (times.stacked) TimeText(step.at, times, colors.onSurfaceVariant)
            Text(
                buildAnnotatedString {
                    append(stepWord(step))
                    if (step.by.isNotEmpty()) withStyle(SpanStyle(color = colors.onSurfaceVariant, fontWeight = FontWeight.Normal)) { append(" · ${step.by}") }
                },
                Modifier.padding(top = 2.dp), style = MaterialTheme.typography.titleSmall,
            )
            if (step.text.isNotEmpty()) StepText(step.text)
        }
    }
}

@Composable
private fun StepText(text: String) {
    val long = remember(text) { isLong(text) }
    var more by rememberSaveable { mutableStateOf(false) }
    SelectionContainer {
        Text(text, Modifier.padding(top = 2.dp), style = MaterialTheme.typography.bodyMedium,
            maxLines = if (long && !more) 3 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
    }
    if (long) TextButton(onClick = { more = !more }, contentPadding = PaddingValues(vertical = Spacing.small)) {
        Text(stringResource(if (more) R.string.recent_less else R.string.recent_more))
    }
}

// ---- Shared pieces -------------------------------------------------------------------------------

/** A round icon in its colour, over a tint of it. */
@Composable
private fun Mark(@DrawableRes icon: Int, color: Color, label: String? = null) {
    Box(
        Modifier.size(MarkSize).background(color.copy(alpha = .13f).compositeOver(MaterialTheme.colorScheme.surface), CircleShape),
        contentAlignment = Alignment.Center,
    ) { Icon(painterResource(icon), label, Modifier.size(14.dp), tint = color) }
}

@Composable
private fun TimeText(at: Long, times: Times, color: Color) {
    Text(times.clock(at), if (times.stacked) Modifier else Modifier.width(times.width).padding(top = 3.dp),
        style = times.style, color = color, maxLines = 1, softWrap = false)
}

private fun TextStyle.tabular() = copy(fontFeatureSettings = "tnum")

/**
 * Times as the reader's settings write them.
 *
 * @param width room for any clock time
 * @param stacked with large text the time stands over the words, not beside them
 */
private class Times(val style: TextStyle, val width: Dp, val stacked: Boolean, val clock: (Long) -> String, val day: (Long) -> String, val full: (Long) -> String)

@Composable
private fun rememberTimes(): Times {
    val context = LocalContext.current
    val locales = LocalConfiguration.current.locales
    val density = LocalDensity.current
    val today = LocalDate.now()
    val todayWord = stringResource(R.string.chats_today)
    val yesterday = stringResource(R.string.inbox_yesterday)
    val style = MaterialTheme.typography.labelMedium.tabular()
    val measurer = rememberTextMeasurer()
    val hours24 = DateFormat.is24HourFormat(context)
    return remember(context, locales, density, today, todayWord, yesterday, style, measurer, hours24) {
        val format = DateFormat.getTimeFormat(context)
        val clock = { at: Long -> format.format(Date(at * 1000)) }
        // Late morning and late evening: two digits everywhere, and both halves of the day.
        val midnight = today.atStartOfDay(ZoneId.systemDefault()).toEpochSecond()
        val widest = listOf(10L, 22L).maxOf { measurer.measure(clock(midnight + it * 3600 + 58 * 60), style).size.width }
        Times(
            style, with(density) { widest.toDp() } + 1.dp, density.fontScale > 1.3f, clock,
            day = { at ->
                when (dateOf(at)) {
                    today -> todayWord
                    today.minusDays(1) -> yesterday
                    else -> DateUtils.formatDateTime(context, at * 1000, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_ALL)
                }
            },
            full = { at ->
                messageTimeText(dateOf(at), today, clock(at), yesterday) {
                    DateUtils.formatDateTime(context, at * 1000, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_SHOW_TIME)
                }
            },
        )
    }
}

@Composable
private fun stateWord(state: MatterState?): String = stringResource(state?.word ?: R.string.recent_all)

private val MatterState.word: Int @StringRes get() = when (this) {
    MatterState.Stuck -> R.string.recent_stuck
    MatterState.Doing -> R.string.recent_doing
    MatterState.Done -> R.string.recent_done
}

@Composable
private fun stepWord(step: RecentStep): String = stringResource(step.word)

private val RecentStep.word: Int @StringRes get() = when (outcome) {
    "gave_up" -> R.string.recent_outcome_gave_up
    "crashed" -> R.string.recent_outcome_crashed
    "timed_out" -> R.string.recent_outcome_timed_out
    "spawn_failed" -> R.string.recent_outcome_spawn_failed
    else -> when (kind) {
        StepKind.Opened -> R.string.recent_step_opened
        StepKind.Started -> R.string.recent_step_started
        StepKind.Said -> R.string.recent_step_said
        StepKind.Handed -> R.string.recent_step_handed
        StepKind.Stuck -> R.string.recent_step_stuck
        StepKind.Resumed -> R.string.recent_step_resumed
        StepKind.Failed -> R.string.recent_step_failed
        StepKind.Done -> R.string.recent_step_done
    }
}

/** A row's second line: the words of the step, or what it was when it has none. */
@Composable
private fun lineText(line: RecentStep): String = lineText(line, stepWord(line))

private fun lineText(line: RecentStep, word: String): String =
    when {
        line.text.isEmpty() -> listOf(word, line.by).filter { it.isNotEmpty() }.joinToString(" · ")
        line.kind == StepKind.Failed -> "$word · ${line.text}"
        else -> line.text
    }

/** The message that asks Hermes about all of [matters]. */
private fun Resources.sumUp(matters: List<Matter>): String = askAllText(
    matters,
    SumWords(getString(R.string.recent_sum_text), MatterState.entries.associateWith { getString(it.word) }) { getString(R.string.recent_sum_more, it) },
    System.currentTimeMillis() / 1000,
) { lineText(it, getString(it.word)) }

private val MatterState.icon: Int
    @DrawableRes get() = when (this) {
        MatterState.Stuck -> R.drawable.ic_hand
        MatterState.Doing -> R.drawable.ic_play
        MatterState.Done -> R.drawable.ic_check
    }

@Composable
private fun MatterState.color(): Color = when (this) {
    MatterState.Stuck -> statusColor("blocked")
    MatterState.Doing -> statusColor("running")
    MatterState.Done -> MaterialTheme.colorScheme.onSurfaceVariant
}

private val StepKind.icon: Int
    @DrawableRes get() = when (this) {
        StepKind.Opened -> R.drawable.ic_add
        StepKind.Started -> R.drawable.ic_play
        StepKind.Said -> R.drawable.ic_chat
        StepKind.Handed -> R.drawable.ic_arrow_forward
        StepKind.Stuck -> R.drawable.ic_hand
        StepKind.Resumed -> R.drawable.ic_resume
        StepKind.Failed -> R.drawable.ic_close
        StepKind.Done -> R.drawable.ic_check
    }

@Composable
private fun StepKind.color(): Color = when (this) {
    StepKind.Stuck, StepKind.Failed -> statusColor("blocked")
    StepKind.Started, StepKind.Resumed, StepKind.Handed -> statusColor("running")
    StepKind.Opened, StepKind.Said, StepKind.Done -> MaterialTheme.colorScheme.onSurfaceVariant
}
