package me.zerot2.talaria.ui.transcript

import me.zerot2.talaria.chat.QueuedPrompt
import androidx.compose.ui.platform.LocalContext
import java.util.Date
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.Duration
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.Instant
import android.text.format.DateUtils
import android.text.format.DateFormat
import android.content.Context
import me.zerot2.talaria.ui.theme.outgoingShape
import me.zerot2.talaria.ui.theme.look
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.style.TextAlign
import me.zerot2.talaria.chat.isTextPath
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.zerot2.talaria.R
import me.zerot2.talaria.chat.AgentItem
import me.zerot2.talaria.chat.AssistantItem
import me.zerot2.talaria.chat.Link
import me.zerot2.talaria.chat.NoticeItem
import me.zerot2.talaria.chat.kanbanTask
import me.zerot2.talaria.chat.BACKGROUND_NOTICES
import me.zerot2.talaria.chat.FailureHint
import me.zerot2.talaria.chat.TurnFailure
import me.zerot2.talaria.chat.hintFor
import me.zerot2.talaria.chat.Reaction
import me.zerot2.talaria.chat.ToolItem
import me.zerot2.talaria.chat.TranscriptItem
import me.zerot2.talaria.chat.UserItem
import me.zerot2.talaria.chat.UserTag
import me.zerot2.talaria.chat.isPastedName
import me.zerot2.talaria.chat.pictures
import me.zerot2.talaria.chat.storedRowId
import me.zerot2.talaria.ui.DraftGallery
import me.zerot2.talaria.ui.RemoteImage
import me.zerot2.talaria.ui.ImageViewer
import me.zerot2.talaria.ui.LocalOpenPicture
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.ui.files.LocalOpenPath
import me.zerot2.talaria.ui.theme.AppStyle
import me.zerot2.talaria.ui.theme.AppAppearance
import me.zerot2.talaria.ui.theme.ClassicFinish
import me.zerot2.talaria.ui.theme.LocalAppearance
import me.zerot2.talaria.ui.theme.Spacing

// Request past the last row, letting LazyColumn clamp to the viewport even for a
// last reply many screens tall. Leave headroom for the padding and spacing math.
internal const val END_OFFSET = 1 shl 24

@Composable
private fun TranscriptList(
    listState: LazyListState,
    paused: Boolean,
    onResume: () -> Unit,
    content: LazyListScope.() -> Unit,
) {
    // Chronological layout anchors the top of the first visible row during
    // measurement. While paused, no scroll correction competes with Markdown
    // layout, the reader's finger or a fling, even inside a single tall reply.
    Box(Modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = Spacing.large, vertical = Spacing.medium),
            verticalArrangement = Arrangement.spacedBy(Spacing.large, Alignment.Bottom),
            content = content,
        )
        if (paused && listState.canScrollForward) {
            val colors = MaterialTheme.colorScheme
            IconButton(
                onClick = {
                    listState.requestScrollToItem((listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0), END_OFFSET)
                    onResume()
                },
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = Spacing.small).size(48.dp),
            ) {
                // Keep the full touch target, with a quieter disc over the transcript.
                Box(
                    Modifier.size(40.dp)
                        .background(colors.surfaceContainerHighest.copy(alpha = 0.76f), CircleShape)
                        .border(1.dp, colors.onSurface.copy(alpha = 0.09f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(painterResource(R.drawable.ic_up), stringResource(R.string.chat_back_to_bottom),
                        modifier = Modifier.size(22.dp).rotate(180f), tint = colors.onSurface.copy(alpha = 0.82f))
                }
            }
        }
    }
}

@Composable
internal fun Messages(
    state: TranscriptState,
    onLoadOlder: () -> Unit,
    onQuote: (String) -> Unit,
    onReact: (itemKey: String, emoji: String) -> Unit,
    onBranch: ((itemKey: String) -> Unit)?,
    onEditWaiting: (key: String) -> Unit,
    onRemoveWaiting: (key: String) -> Unit,
    onSendWaiting: () -> Unit,
    onRevealed: () -> Unit = {},
    /** The key of the message find in chat is showing, to be scrolled to and marked; null otherwise. */
    found: String? = null,
    onAgent: AgentControl? = null,
    onPinReply: ((AssistantItem, ReplyPin) -> Unit)? = null,
    onHistoryAction: ((MessageHistoryAction) -> Unit)? = null,
    onFindQuote: ((UserItem) -> Unit)? = null,
    onReadAloud: ((AssistantItem) -> Unit)? = null,
    onChangeQueued: (QueuedPrompt, String?) -> Unit = { _, _ -> },
    onSteerQueued: (QueuedPrompt) -> Unit = {},
    onSteerWaiting: (String) -> Unit = {},
    listState: LazyListState = rememberLazyListState(),
    readingKey: ReadingKey? = null,
) {
    // A user's message closes all preceding tool groups. Reuse those turns while the last
    // reply streams. A page, reaction or receipt that changes the prefix rebuilds it.
    val start = latestTurnStart(state.items)
    val earlier = state.items.subList(0, start)
    val latest = state.items.subList(start, state.items.size)
    val prefix = remember(earlier) { transcriptRows(earlier) }
    val tail = remember(latest) { transcriptRows(latest) }
    val rows = remember(prefix, tail) { joined(prefix, tail) }
    val context = LocalContext.current
    val locales = LocalConfiguration.current.locales
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var calendar by remember { mutableStateOf(ZonedDateTime.now()) }
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                val now = ZonedDateTime.now()
                calendar = now
                val midnight = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)
                delay(Duration.between(now, midnight).toMillis() + 1)
            }
        }
    }
    val zone = calendar.zone
    val today = calendar.toLocalDate()
    val earlierDays = remember(prefix, context, locales, zone, today) { dayLabels(context, prefix, zone, today) }
    val latestDays = remember(tail, context, locales, zone, today, earlierDays.last) {
        dayLabels(context, tail, zone, today, earlierDays.last)
    }
    val showWorking = state.running && !state.composerPaused
    val pendingReply = rows.lastOrNull()?.takeIf { showWorking && it.message == null }
    val separateWorking = showWorking && pendingReply == null
    val beforeMessages = if (state.loadingOlder || state.error != null) 1 else 0
    // A turn that is still waiting for its first words must not mark a previous turn as streaming.
    val newestReply = remember(rows) {
        rows.asReversed().asSequence().takeWhile { it.message !is UserItem }.firstOrNull { it.message is AssistantItem }?.key
    }
    var openDetail by rememberSaveable { mutableStateOf<String?>(null) }
    openDetail?.let { key ->
        val row = rows.firstOrNull { it.containsKey(key) }
        val group = row?.detailGroup(key)
        if (row != null && group != null) {
            TranscriptDetailDialog(row.detailGroups, group, onAgent, onSelect = { openDetail = it }, onDismiss = { openDetail = null })
        } else {
            LaunchedEffect(key) { openDetail = null }
        }
    }
    val targeted = found != null || state.reveal != null || state.historyTarget != null
    val opening = remember {
        if (readingKey != null && !targeted) rows.readingTarget(ReadingPlaces[readingKey], beforeMessages) else null
    }
    val turn = (latest.firstOrNull() as? UserItem)?.key
    var paused by rememberReadingPause(listState, opening, turn)
    val reply by rememberUpdatedState(remember(rows) { rows.latestReply() })
    val cachedReply = remember { if (state.cachedHistory) reply else null }
    var waitingForFresh by rememberSaveable { mutableStateOf(state.cachedHistory && !targeted) }
    // A cached preview may predate the reply. Don't reposition after a gesture or explicit navigation.
    LaunchedEffect(state.cachedHistory, readingKey, targeted) {
        val key = readingKey ?: return@LaunchedEffect
        if (targeted) waitingForFresh = false
        if (state.cachedHistory) {
            snapshotFlow { listState.isScrollInProgress }.collect { if (it) waitingForFresh = false }
        }
        if (waitingForFresh && reply != cachedReply && !listState.isScrollInProgress) {
            rows.readingTarget(null, beforeMessages)?.let {
                paused = true
                listState.scrollToItem(it.index)
            }
        }
        waitingForFresh = false
        snapshotFlow {
            val first = listState.layoutInfo.visibleItemsInfo.firstOrNull()
            if (first == null || listState.isScrollInProgress || first.key in listOf("older", "older-error")) null
            else if (!listState.canScrollForward) ReadingPlace(reply, null)
            else ReadingPlace(reply, first.key as? String, listState.firstVisibleItemScrollOffset)
        }.collect { if (it != null) ReadingPlaces[key] = it }
    }
    val nearOldest by remember(listState) {
        derivedStateOf {
            listState.firstVisibleItemIndex < 8 && (paused || !listState.canScrollForward)
        }
    }
    LaunchedEffect(nearOldest, state.items.size) { if (nearOldest && state.error == null) onLoadOlder() }

    // Explicit sends and commands can jump even if the reader has paused following.
    val request = state.scrollRequest()
    var previous by remember { mutableStateOf(request) }
    LaunchedEffect(request) {
        val jump = request.advances(previous)
        previous = request
        if (jump) {
            paused = false
            listState.scrollToItem((listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0), END_OFFSET)
        }
    }
    // Asked for from "Files in this chat": the message that names the file, or the next one that is shown.
    LaunchedEffect(state.reveal) {
        val wanted = state.reveal ?: return@LaunchedEffect
        val target = state.items.firstOrNull { storedRowId(it.key.substringBefore('c'))?.let { id -> id >= wanted } == true }
        val at = if (target == null) -1 else rows.indexOfFirst { it.containsKey(target.key) }
        if (at >= 0) {
            paused = true
            listState.scrollToItem(beforeMessages + at)
        }
        onRevealed()
    }
    LaunchedEffect(state.historyTarget) {
        val wanted = state.historyTarget ?: return@LaunchedEffect
        val at = rows.indexOfFirst { it.containsKey(wanted) }
        if (at >= 0) {
            paused = true
            listState.scrollToItem(beforeMessages + at)
            rows[at].detailGroup(wanted)?.let { openDetail = wanted }
        }
        onRevealed()
    }
    // Find in chat moved to another match: show the beginning of that message.
    LaunchedEffect(found) {
        if (found == null) return@LaunchedEffect
        val at = rows.indexOfFirst { it.containsKey(found) }
        if (at >= 0) {
            paused = true
            listState.scrollToItem(beforeMessages + at)
        }
    }

    TranscriptList(listState, paused, onResume = { paused = false }) {
        if (state.loadingOlder) {
            item(key = "older") {
                Box(Modifier.fillMaxWidth().padding(Spacing.small), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                }
            }
        } else if (state.error != null) {
            item(key = "older-error") {
                Text(
                    text = stringResource(R.string.transcript_older_failed, errorText(state.error)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(onClick = onLoadOlder)
                        .padding(Spacing.small),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
            }
        }
        items(rows, key = { it.key }, contentType = { it.message?.javaClass }) { row ->
            val item = row.message
            val queued = state.queueByKey[item?.key]
            if (queued != null && item is UserItem) {
                QueuedBubble(queued, item, state.link == Link.Ready && !state.changingQueue,
                    onSteer = if (state.canSteerQueue && queued.steerable) ({ onSteerQueued(queued) }) else null,
                    change = onChangeQueued)
                return@items
            }
            val pending = row.key == pendingReply?.key
            val history = item?.let(state::historyAction)
            // Plain values and the row itself, so that a row whose own values did not change is not
            // drawn again: while a reply streams in, that is every row but the one being written.
            MessageRow(
                row = row,
                today = today, zone = zone,
                day = latestDays.labels[row.key] ?: earlierDays.labels[row.key],
                marked = found != null && row.containsKey(found),
                streaming = state.running && item is AssistantItem && item.key == newestReply,
                canReact = item != null && state.canReact(item),
                canBranch = onBranch != null && item is AssistantItem && state.canBranch(item) &&
                    !(state.running && item.key == newestReply),
                branchAfter = state.running,
                status = if (pending) state.status else null,
                onQuote = onQuote,
                onPinReply = onPinReply,
                onFindQuote = onFindQuote,
                onReadAloud = onReadAloud,
                onHistory = if (history != null && onHistoryAction != null) { { onHistoryAction(history) } } else null,
                onReact = onReact,
                onBranch = onBranch,
                onOpenDetail = { openDetail = it },
            )
        }
        // What commands printed sits below the conversation: it is about the chat, not in it.
        items(state.commandOutputs, key = { it.key }) { CommandOutputCard(it) }
        if (separateWorking) {
            item(key = "working") { Working(state.status) }
        }
        items(state.waiting, key = { it.key }) { message ->
            WaitingBubble(message, onEdit = { onEditWaiting(message.key) }, onRemove = { onRemoveWaiting(message.key) },
                enabled = !state.changingQueue,
                onSteer = if (message.steerable && state.canSteerQueue && !state.waitingHeld && state.link == Link.Ready)
                    ({ onSteerWaiting(message.key) }) else null)
        }
        // Last of all, what has not been sent yet: it waits for the reply above it.
        if (state.waiting.isNotEmpty() && state.waitingHeld) {
            item(key = "waiting-held") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(R.string.waiting_held),
                        modifier = Modifier.weight(1f),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.End,
                    )
                    TextButton(onClick = onSendWaiting, enabled = state.link == Link.Ready && !state.running) {
                        Text(stringResource(R.string.action_send_now))
                    }
                }
            }
        }
    }
}

/**
 * One row of the conversation: a message, or the small sign of what was done before a reply came.
 * Under a message stand the time it was stored at and a way to copy the whole of it, and above the
 * first of a day, the day.
 *
 * @param day the day this row begins, as it is to be read; null for a row that begins none
 * @param marked find in chat is showing this row
 * @param streaming this is the reply being written now
 * @param status what the agent is doing, for the row that stands for a reply not yet begun; null for every other row
 */
@Composable
private fun MessageRow(
    row: TranscriptRow,
    today: LocalDate,
    zone: ZoneId,
    day: String?,
    marked: Boolean,
    streaming: Boolean,
    canReact: Boolean,
    canBranch: Boolean,
    branchAfter: Boolean,
    status: String?,
    onQuote: (String) -> Unit,
    onPinReply: ((AssistantItem, ReplyPin) -> Unit)?,
    onHistory: (() -> Unit)?,
    onFindQuote: ((UserItem) -> Unit)?,
    onReadAloud: ((AssistantItem) -> Unit)?,
    onReact: (itemKey: String, emoji: String) -> Unit,
    onBranch: ((itemKey: String) -> Unit)?,
    onOpenDetail: (String) -> Unit,
) {
    val item = row.message
    // The match being shown is marked as a whole: where in it the words are is for the reader to see.
    val mark = if (marked) {
        Modifier
            .background(MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.6f), MaterialTheme.shapes.large)
            .padding(Spacing.extraSmall)
    } else {
        Modifier
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
        if (day != null) {
            Text(
                text = day,
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(vertical = Spacing.small),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Column(mark.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
            when (item) {
                is UserItem -> UserMessage(item, onQuote, onHistory, onFindQuote)
                is AssistantItem -> AssistantMessage(
                    item = item,
                    onQuote = onQuote,
                    onPinReply = onPinReply,
                    onRetry = onHistory,
                    streaming = streaming,
                    onReact = if (canReact) { emoji -> onReact(item.key, emoji) } else null,
                    branchAfter = branchAfter,
                    onBranch = if (canBranch && onBranch != null) { { onBranch(item.key) } } else null,
                )
                is ToolItem -> ToolCall(item)
                is NoticeItem -> Notice(item)
                null -> if (status != null) Working(status)
                is AgentItem -> Unit
            }
            val words = when (item) {
                is UserItem -> item.text
                is AssistantItem -> item.text
                is NoticeItem -> if (item.kind in BACKGROUND_NOTICES) item.detail else ""
                else -> ""
            }
            val seconds = row.time
            val showMessageInfo = !streaming && (seconds > 0 || words.isNotEmpty())
            if (showMessageInfo || row.detailGroups.isNotEmpty()) {
                FlowRow(
                    modifier = Modifier.align(if (item is UserItem) Alignment.End else Alignment.Start),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    if (showMessageInfo && seconds > 0) {
                        val context = LocalContext.current
                        val locales = LocalConfiguration.current.locales
                        val yesterday = stringResource(R.string.inbox_yesterday)
                        val time = remember(seconds, context, locales, today, zone, yesterday) {
                            val millis = (seconds * 1000).toLong()
                            val date = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
                            val clock = DateFormat.getTimeFormat(context).format(Date(millis))
                            messageTimeText(date, today, clock, yesterday) {
                                DateUtils.formatDateTime(context, millis, DateUtils.FORMAT_SHOW_DATE or
                                    DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_SHOW_TIME)
                            }
                        }
                        Text(time, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (showMessageInfo && words.isNotEmpty()) CopyButton(words, R.string.transcript_copy_message, size = 32.dp, icon = 15.dp)
                    if (onReadAloud != null && item is AssistantItem && !item.failed && showMessageInfo && words.isNotBlank()) {
                        IconButton(onClick = { onReadAloud(item) }, modifier = Modifier.size(36.dp)) {
                            Icon(painterResource(R.drawable.ic_volume), stringResource(R.string.read_aloud_reply), Modifier.size(18.dp))
                        }
                    }
                    if (row.detailGroups.isNotEmpty()) ReplyDetailButton(row.detailGroups, onOpenDetail)
                }
            }
        }
    }
}

/** Compare local calendar days, even if midnight was just a few minutes ago. */
internal fun messageTimeText(date: LocalDate, today: LocalDate, clock: String, yesterday: String, older: () -> String) =
    when (date) {
        today -> clock
        today.minusDays(1) -> "$yesterday $clock"
        else -> older()
    }

private class DayLabels(val labels: Map<String, String>, val last: LocalDate?)

/** Label the first row of each day in chronological order, skipping rows without a time. */
private fun dayLabels(
    context: Context, rows: List<TranscriptRow>, zone: ZoneId, today: LocalDate, previous: LocalDate? = null,
): DayLabels {
    val labels = HashMap<String, String>()
    var last = previous
    for (row in rows) {
        val seconds = row.time
        if (seconds <= 0) continue
        val millis = (seconds * 1000).toLong()
        val day = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
        if (day == last) continue
        last = day
        labels[row.key] = if (!day.isBefore(today.minusDays(1)) && !day.isAfter(today)) {
            DateUtils.getRelativeTimeSpanString(millis, System.currentTimeMillis(), DateUtils.DAY_IN_MILLIS).toString()
        } else {
            DateUtils.formatDateTime(context, millis, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_WEEKDAY or DateUtils.FORMAT_ABBREV_ALL)
        }
    }
    return DayLabels(labels, last)
}

/** A file the agent sent with its reply: its name, and a tap opens it where files can be opened. */
@Composable
internal fun FileChip(path: String) {
    val open = LocalOpenPath.current
    val name = path.substringAfterLast('/')
    if (open == null) {
        Text(stringResource(R.string.transcript_attachment, name), style = MaterialTheme.typography.labelMedium)
        return
    }
    Surface(
        onClick = { open(path) },
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(
            Modifier.heightIn(min = 44.dp).padding(horizontal = Spacing.medium, vertical = Spacing.extraSmall),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            Icon(painterResource(R.drawable.ic_file), null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(name, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyMedium,
                maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            if (isTextPath(path) || path.endsWith(".pdf", ignoreCase = true)) {
                Text(stringResource(R.string.files_preview), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

/** Lets a tap on any picture in [content] open it on the whole screen, among the chat's other pictures. */
@Composable
internal fun WithPictureViewer(items: List<TranscriptItem>, sessionId: String? = null, content: @Composable () -> Unit) {
    var viewing by remember(sessionId) { mutableStateOf<String?>(null) }
    val openFile = LocalOpenPath.current
    val playback = remember(sessionId) { ChatVideoPlayback(sessionId) }
    CompositionLocalProvider(
        LocalChatVideo provides playback,
        LocalOpenPath provides openFile?.let { open -> { path -> playback.active = null; open(path) } },
        LocalOpenPicture provides { path: String -> playback.active = null; viewing = path },
        content = content,
    )
    viewing?.let { path ->
        val all = remember(items, path) { pictures(items).let { if (path in it) it else it + path } }
        ImageViewer(all, start = all.indexOf(path), onDismiss = { viewing = null })
    }
}

/** A message that has not been sent: it waits for the running reply, and can still be changed or dropped. */
@Composable
internal fun QueuedBubble(
    input: QueuedPrompt, item: UserItem, enabled: Boolean, onSteer: (() -> Unit)? = null,
    change: (QueuedPrompt, String?) -> Unit,
) {
    var editing by remember(input.id) { mutableStateOf(false) }
    if (editing) {
        var text by remember(input.id) { mutableStateOf(input.text) }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text(stringResource(R.string.parity_edit_queued_message)) },
            text = {
                OutlinedTextField(value = text, onValueChange = { text = it }, maxLines = 8,
                    supportingText = { Text(stringResource(R.string.queue_edit_tail)) })
            },
            confirmButton = {
                TextButton(enabled = enabled && text.isNotBlank() && text != input.text,
                    onClick = { editing = false; change(input, text) }) { Text(stringResource(R.string.action_save)) }
            },
            dismissButton = { TextButton(onClick = { editing = false }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
    WaitingBubble(WaitingMessage(item.key, item.text), onEdit = if (input.editable) ({ editing = true }) else null,
        onRemove = { change(input, null) }, enabled = enabled, server = item, onSteer = onSteer)
}

@Composable
internal fun WaitingBubble(
    message: WaitingMessage, onEdit: (() -> Unit)?, onRemove: () -> Unit, enabled: Boolean = true, server: UserItem? = null,
    onSteer: (() -> Unit)? = null,
) {
    val classic = LocalAppearance.current == AppAppearance.Classic
    Box(Modifier.fillMaxWidth().padding(start = Spacing.roomy), contentAlignment = Alignment.CenterEnd) {
        Surface(
            modifier = Modifier.widthIn(max = AppStyle.messageMaxWidth),
            color = if (classic) ClassicFinish.insetFill else MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = if (classic) ClassicFinish.userBubbleShape else AppStyle.outgoingBubble,
        ) {
            Column(Modifier.padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 2.dp)) {
                val text = message.shownAs ?: message.text
                if (text.isNotEmpty()) {
                    Text(text, Modifier.padding(end = Spacing.small), style = MaterialTheme.typography.bodyLarge, maxLines = 6, overflow = TextOverflow.Ellipsis)
                }
                val paths = server?.images.orEmpty()
                if (message.images.isNotEmpty() || paths.isNotEmpty()) {
                    var preview by remember(message.key, message.images) { mutableStateOf<Int?>(null) }
                    preview?.let { DraftGallery(message.images, it) { preview = null } }
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = Spacing.extraSmall),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                        val tile = Modifier.size(56.dp).clip(MaterialTheme.shapes.medium)
                        message.images.forEachIndexed { index, image ->
                            Image(image.preview, stringResource(R.string.photo_stack_open, index + 1,
                                message.images.size, image.outgoing.name), tile.clickable { preview = index },
                                contentScale = ContentScale.Crop)
                        }
                        paths.forEach { path -> RemoteImage(path, tile, ContentScale.Crop) }
                    }
                }
                val files = server?.attachments.orEmpty().filterIndexed { i, _ ->
                    server?.attachmentPaths?.getOrNull(i) !in paths
                }
                (message.files.map { it.name } + files).forEach { name ->
                    Text(stringResource(R.string.transcript_attachment, name), style = MaterialTheme.typography.labelMedium)
                }
                if (message.lostAttachments > 0) {
                    // Written before the app was ended: the words were kept, what went with them was not.
                    Text(
                        text = pluralStringResource(R.plurals.waiting_lost_attachments, message.lostAttachments, message.lostAttachments),
                        modifier = Modifier.padding(end = Spacing.small),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                FlowRow(horizontalArrangement = Arrangement.End, itemVerticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = stringResource(if (server == null) R.string.waiting_label else R.string.tag_queued),
                        style = MaterialTheme.typography.labelSmall,
                        fontStyle = FontStyle.Italic,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (onSteer != null) TextButton(enabled = enabled, onClick = onSteer) { Text(stringResource(R.string.queue_steer)) }
                    if (onEdit != null) TextButton(enabled = enabled, onClick = onEdit) { Text(stringResource(R.string.action_edit)) }
                    TextButton(enabled = enabled, onClick = onRemove) { Text(stringResource(R.string.queue_withdraw)) }
                }
            }
        }
    }
}

/** Shown under the newest message while a reply is in progress. */
@Composable
private fun Working(status: String) {
    Row(
        Modifier.heightIn(min = 32.dp),
        horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        Text(
            text = status.ifEmpty { stringResource(R.string.transcript_working) },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun UserMessage(item: UserItem, onQuote: (String) -> Unit, onEdit: (() -> Unit)?, onFindQuote: ((UserItem) -> Unit)?) {
    val appearance = LocalAppearance.current
    val classic = appearance == AppAppearance.Classic
    val look = appearance.look
    var menu by remember { mutableStateOf(false) }
    var selecting by remember(item.key) { mutableStateOf(false) }
    val parts = remember(item.text) { splitQuotes(item.text) }
    val hasQuote = remember(item.text) { quotedReplyBlocks(item.text).isNotEmpty() }
    Box(Modifier.fillMaxWidth().padding(start = Spacing.roomy), contentAlignment = Alignment.CenterEnd) {
        MessageMenu(menu, item.text, onQuote, onSelect = { selecting = true }, onDismiss = { menu = false },
            historyLabel = R.string.history_edit, onHistory = onEdit)
        Surface(
            modifier = Modifier
                .widthIn(max = AppStyle.messageMaxWidth)
                .combinedClickable(enabled = item.text.isNotEmpty() && !selecting, onClick = {}, onLongClick = { menu = true }),
            color = if (classic) ClassicFinish.userFill else MaterialTheme.colorScheme.secondaryContainer,
            contentColor = if (classic) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSecondaryContainer,
            shape = if (classic) ClassicFinish.userBubbleShape else appearance.outgoingShape,
            border = look?.stroke(MaterialTheme.colorScheme),
        ) {
            Column(
                Modifier.padding(horizontal = Spacing.large, vertical = Spacing.medium),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (hasQuote && onFindQuote != null) TextButton(onClick = { onFindQuote(item) }) {
                    Text(stringResource(R.string.quote_find_reply))
                }
                if (selecting) {
                    SelectionContainer { Text(item.text, style = MaterialTheme.typography.bodyLarge) }
                } else {
                    QuoteCards(parts)
                    if (parts.body.isNotEmpty()) Text(parts.body, style = MaterialTheme.typography.bodyLarge)
                }
                when (item.tag) {
                    UserTag.Queued -> R.string.tag_queued
                    UserTag.Steered -> R.string.tag_steered
                    UserTag.Redirected -> R.string.tag_redirected
                    UserTag.Dropped -> R.string.tag_dropped
                    UserTag.None -> null
                }?.let { Text(stringResource(it), style = MaterialTheme.typography.labelSmall, fontStyle = FontStyle.Italic) }
                MessagePhotos(item.images)
                val pictured = item.images.mapTo(HashSet()) { it.substringAfterLast('/') }
                item.attachments.forEachIndexed { index, name ->
                    val path = item.attachmentPaths.getOrNull(index)
                    if (path != null && isVideoAttachment(path)) {
                        VideoAttachment(path)
                    } else if (path != null && '/' in path && "://" !in path && !path.startsWith("//") &&
                        !isPastedName(name) && isTextPath(path) && name !in pictured) {
                        FileChip(path)
                    } else if (name !in pictured) Text(
                        text = stringResource(R.string.transcript_attachment, if (isPastedName(name)) stringResource(R.string.paste_name) else name),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                // Only the agent reacts to what the user wrote, and only in chats a desktop app made.
                ReactionChips(item.reactions, onReact = null)
            }
        }
    }
}

@Composable
private fun AssistantMessage(
    item: AssistantItem,
    onQuote: (String) -> Unit,
    onPinReply: ((AssistantItem, ReplyPin) -> Unit)?,
    onRetry: (() -> Unit)?,
    onReact: ((emoji: String) -> Unit)?,
    onBranch: (() -> Unit)?,
    branchAfter: Boolean,
    /** The reply is still being written. */
    streaming: Boolean = false,
) {
    var menu by remember { mutableStateOf(false) }
    var selecting by remember(item.key) { mutableStateOf(false) }
    var pickingExcerpt by remember(item.key) { mutableStateOf(false) }
    val pin = onPinReply.takeIf { !streaming && !item.failed && item.text.isNotBlank() }
    if (pickingExcerpt && pin != null) ReplyExcerptDialog(item.text, close = { pickingExcerpt = false }) { excerpt ->
        pickingExcerpt = false
        pin(item, ReplyPin(item.key, excerpt, excerpt = true))
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
        MessageMenu(
            shown = menu,
            text = item.text,
            onQuote = onQuote,
            onSelect = { selecting = true },
            onDismiss = { menu = false },
            mine = item.reactions.firstOrNull { it.author == "user" }?.emoji,
            onReact = onReact,
            onBranch = onBranch,
            branchAfter = branchAfter,
            historyLabel = R.string.history_retry,
            onHistory = onRetry,
            onPin = pin?.let { { it(item, ReplyPin(item.key, item.text)) } },
            onPinExcerpt = pin?.let { { pickingExcerpt = true } },
        )
        if (item.incomplete) {
            Text(
                text = stringResource(R.string.transcript_incomplete),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (item.text.isNotEmpty()) {
            val appearance = LocalAppearance.current
            val colors = MaterialTheme.colorScheme
            val look = appearance.look
            val frame = if (appearance.hasPlainReplies || look == null) Modifier else {
                Modifier.background(colors.surfaceContainerHigh, look.incoming)
                    .then(look.stroke(colors)?.let { Modifier.border(it, look.incoming) } ?: Modifier)
            }
            val bubble = frame.then(if (appearance.hasPlainReplies) Modifier else Modifier.padding(horizontal = Spacing.medium, vertical = Spacing.small))
            if (selecting) {
                SelectionContainer { ReplyBody(item.text, item.key, bubble.fillMaxWidth(), streaming) }
            } else {
                // A long press offers actions for the whole message, including text selection.
                Box(Modifier.combinedClickable(onClick = {}, onLongClick = { menu = true })) {
                    ReplyBody(item.text, item.key, bubble.fillMaxWidth(), streaming)
                }
            }
        }
        MessageAttachments(item.media)
        if (item.failed) {
            Text(
                text = stringResource(R.string.transcript_failed),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        ReactionChips(item.reactions, onReact)
    }
}

/**
 * The reactions a message has. The user's own can be taken off with a tap, when [onReact] is
 * given; the agent's are only shown.
 */
@Composable
private fun ReactionChips(reactions: List<Reaction>, onReact: ((emoji: String) -> Unit)?) {
    if (reactions.isEmpty()) return
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        reactions.forEach { reaction ->
            val mine = reaction.author == "user"
            val label = stringResource(if (mine) R.string.reaction_yours else R.string.reaction_agents, reaction.emoji)
            Surface(
                modifier = Modifier
                    .semantics { contentDescription = label }
                    .then(if (mine && onReact != null) Modifier.clickable { onReact(reaction.emoji) } else Modifier),
                color = if (mine) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = MaterialTheme.shapes.small,
            ) {
                Text(reaction.emoji, Modifier.padding(horizontal = Spacing.small, vertical = 2.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

/** What a command printed. Set apart from the conversation: the agent never saw it and the server does not keep it. */
@Composable
private fun CommandOutputCard(output: CommandOutput) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = stringResource(R.string.command_output_title, output.command),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            SelectionContainer {
                Text(
                    text = when {
                        output.notHere -> stringResource(R.string.command_not_here)
                        output.text.isBlank() -> stringResource(R.string.command_no_output)
                        else -> output.text.trimEnd()
                    },
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    style = MaterialTheme.typography.bodySmall,
                    fontFamily = if (output.notHere) MaterialTheme.typography.bodySmall.fontFamily else AppStyle.codeFont,
                )
            }
            if (output.warning.isNotBlank()) {
                Text(output.warning, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

/** What can be done with a whole message. */
@Composable
private fun MessageMenu(
    shown: Boolean,
    text: String,
    onQuote: (String) -> Unit,
    onSelect: () -> Unit,
    onDismiss: () -> Unit,
    /** The emoji the user has on the message now. */
    mine: String? = null,
    /** Given when the message can take a reaction. */
    onReact: ((emoji: String) -> Unit)? = null,
    /** Given when a new chat can be branched off at the message. */
    onBranch: (() -> Unit)? = null,
    branchAfter: Boolean = false,
    onPin: (() -> Unit)? = null,
    onPinExcerpt: (() -> Unit)? = null,
    historyLabel: Int = R.string.history_edit,
    onHistory: (() -> Unit)? = null,
) {
    val clipboard = LocalClipboardManager.current
    DropdownMenu(expanded = shown, onDismissRequest = onDismiss) {
        if (onReact != null) {
            Row(Modifier.padding(horizontal = Spacing.small), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                QUICK_REACTIONS.forEach { emoji ->
                    val label = stringResource(if (emoji == mine) R.string.reaction_remove else R.string.reaction_add, emoji)
                    Surface(
                        modifier = Modifier
                            .semantics { contentDescription = label }
                            .clickable {
                                onDismiss()
                                onReact(emoji)
                            },
                        color = if (emoji == mine) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent,
                        shape = MaterialTheme.shapes.small,
                    ) {
                        Text(emoji, Modifier.padding(horizontal = Spacing.small, vertical = Spacing.small), style = MaterialTheme.typography.titleLarge)
                    }
                }
            }
        }
        DropdownMenuItem(
            text = { Text(stringResource(R.string.action_copy)) },
            onClick = {
                onDismiss()
                // The message as it was written, Markdown marks and all.
                clipboard.setText(AnnotatedString(text))
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.action_quote)) },
            onClick = {
                onDismiss()
                onQuote(text)
            },
        )
        DropdownMenuItem(
            text = { Text(stringResource(R.string.action_select_text)) },
            onClick = {
                onDismiss()
                onSelect()
            },
        )
        if (onHistory != null) DropdownMenuItem(
            text = { Text(stringResource(historyLabel)) },
            onClick = { onDismiss(); onHistory() },
        )
        if (onPin != null) DropdownMenuItem(
            text = { Text(stringResource(R.string.reply_pin)) },
            onClick = { onDismiss(); onPin() },
        )
        if (onPinExcerpt != null) DropdownMenuItem(
            text = { Text(stringResource(R.string.reply_pin_excerpt)) },
            onClick = { onDismiss(); onPinExcerpt() },
        )
        if (onBranch != null) {
            DropdownMenuItem(
                text = { Text(stringResource(if (branchAfter) R.string.action_branch_after else R.string.action_branch)) },
                onClick = {
                    onDismiss()
                    onBranch()
                },
            )
        }
    }
}

/** What to do about a failed turn, in the app's words, or null when the app has none for how Hermes classified it. */
@Composable
internal fun failureHintText(failure: TurnFailure): String? = when (val hint = hintFor(failure)) {
    null -> null
    FailureHint.Auth -> stringResource(R.string.turn_failure_auth)
    FailureHint.Billing -> stringResource(R.string.turn_failure_billing)
    FailureHint.Endpoint -> stringResource(R.string.turn_failure_endpoint)
    FailureHint.Streaming -> stringResource(R.string.turn_failure_streaming)
    FailureHint.Gateway -> stringResource(R.string.turn_failure_gateway)
    FailureHint.Disk -> stringResource(R.string.turn_failure_disk)
    FailureHint.Provider -> stringResource(R.string.turn_failure_provider)
    FailureHint.ContextOverflow -> stringResource(R.string.turn_failure_context)
    FailureHint.NoProvider -> stringResource(R.string.turn_failure_no_provider)
    is FailureHint.RateLimit -> {
        val millis = hint.resetsAt?.let { (it * 1000).toLong() }?.takeIf { it > System.currentTimeMillis() }
        if (millis == null) {
            stringResource(R.string.turn_failure_rate_limit)
        } else {
            val context = LocalContext.current
            val sameDay = DateUtils.isToday(millis)
            val time = DateUtils.formatDateTime(
                context, millis,
                DateUtils.FORMAT_SHOW_TIME or (if (sameDay) 0 else DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH),
            )
            stringResource(R.string.turn_failure_rate_limit_until, time)
        }
    }
}

/** The reactions offered in a message's menu. */
private val QUICK_REACTIONS = listOf("👍", "❤️", "😂", "🎉", "🤔", "👎")

@Composable
private fun NotificationCard(item: NoticeItem, label: String) {
    var expanded by rememberSaveable(item.key) { mutableStateOf(true) }
    val hasBody = item.detail.isNotBlank()
    OutlinedCard(Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth()
                .then(if (hasBody) Modifier.clickable { expanded = !expanded } else Modifier)
                .heightIn(min = 48.dp)
                .padding(horizontal = Spacing.medium),
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_bell_outline), null, Modifier.size(18.dp))
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            if (hasBody) Chevron(expanded)
        }
        val body = Modifier.fillMaxWidth().padding(start = Spacing.medium, end = Spacing.medium, bottom = Spacing.medium)
        if (!hasBody) {
            Text(stringResource(R.string.notice_no_body), body, style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else if (expanded) {
            ReplyBody(item.detail, item.key, body)
            val open = LocalOpenReceipt.current
            val task = remember(item) { item.kanbanTask() }
            if (open != null && task != null) {
                TextButton(onClick = { open(task) }, modifier = Modifier.padding(horizontal = Spacing.small)) {
                    Text(stringResource(R.string.notice_view_task))
                }
            }
        }
    }
}

@Composable
private fun Notice(item: NoticeItem) {
    val report = remember(item.detail) { me.zerot2.talaria.chat.ScheduledReport.parse(item.detail) }
    if (report != null) {
        ScheduledReportCard(report, item.key)
        return
    }
    if (item.details != null) {
        GatewayEventCard(item, item.details)
        return
    }
    val hint = item.failure?.let { failureHintText(it) }
    val label = hint ?: stringResource(
        when (item.kind) {
            "review.summary" -> R.string.review_summary_title
            "voice_silence" -> R.string.review_voice_silence
            "voice_typed_stop" -> R.string.review_voice_typed_stop
            "voice_spoken_stop" -> R.string.review_voice_spoken_stop
            "model_switch" -> R.string.notice_model_switch
            "personality_switch" -> R.string.notice_personality_switch
            "auto_continue" -> R.string.notice_auto_continue
            "interrupted" -> R.string.notice_interrupted
            "async_delegation_complete", "process_complete" -> R.string.notice_background_done
            else -> R.string.notice_other
        },
    )
    if (item.kind in BACKGROUND_NOTICES || item.kind == "notification.show" || item.kind == "notice") {
        NotificationCard(item, label)
        return
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.medium),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        HorizontalDivider(Modifier.weight(1f))
        Text(
            text = if (item.detail.isEmpty() || hint != null) label else "$label · ${item.detail}",
            modifier = Modifier.weight(3f, fill = false),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        HorizontalDivider(Modifier.weight(1f))
    }
}
