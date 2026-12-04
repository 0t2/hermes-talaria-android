package me.zerot2.talaria.ui.groups

import android.content.ActivityNotFoundException
import android.content.Intent
import android.text.format.Formatter
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import me.zerot2.talaria.ui.components.AppBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import java.io.IOException
import me.zerot2.talaria.R
import me.zerot2.talaria.bots.Bot
import me.zerot2.talaria.groups.GroupLink
import me.zerot2.talaria.groups.GroupState
import me.zerot2.talaria.groups.RoomAttachment
import me.zerot2.talaria.groups.RoomItem
import me.zerot2.talaria.groups.RoomMessage
import me.zerot2.talaria.groups.RoomNotice
import me.zerot2.talaria.groups.Member
import me.zerot2.talaria.groups.memberName
import me.zerot2.talaria.ui.files.LocalFiles
import me.zerot2.talaria.ui.components.botColor
import me.zerot2.talaria.ui.theme.AppStyle
import me.zerot2.talaria.ui.theme.AppAppearance
import me.zerot2.talaria.ui.theme.ClassicFinish
import me.zerot2.talaria.ui.theme.LocalAppearance
import me.zerot2.talaria.ui.theme.Spacing
import me.zerot2.talaria.ui.transcript.MessageMarkdown
import me.zerot2.talaria.ui.transcript.quotedReplyBlocks
import me.zerot2.talaria.ui.errorText

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun Messages(
    viewModel: GroupViewModel,
    state: GroupState,
    titles: Map<String, String>,
    searching: Boolean = false,
    onCloseSearch: () -> Unit = {},
    onReadAloud: ((RoomMessage) -> Unit)? = null,
) {
    val list = rememberLazyListState()
    val items = viewModel.items
    var quoted by remember { mutableStateOf<RoomMessage?>(null) }
    var target by remember { mutableStateOf<String?>(null) }
    val scrollScope = rememberCoroutineScope()
    // Stay at the newest message as the conversation grows.
    LaunchedEffect(items.lastOrNull()?.key) {
        if (items.isNotEmpty() && target == null && !searching && quoted == null) list.scrollToItem(items.lastIndex + 1)
    }
    val working = state.driver?.activity?.filter { it.status == "running" }.orEmpty()
    val members = remember(state.room?.members) { state.room?.members.orEmpty().associateBy { it.id } }
    // How many messages each thread holds, counted once for the list rather than once for every row.
    val threadSizes = remember(items) { items.filterIsInstance<RoomMessage>().groupingBy { it.threadId }.eachCount() }
    var thread by rememberSaveable { mutableStateOf<String?>(null) }
    val context = LocalContext.current
    val shareCache = LocalFiles.current?.cache
    val failed = stringResource(R.string.viewer_failed)
    val noApp = stringResource(R.string.files_no_app)
    var notice by remember { mutableStateOf<String?>(null) }
    /** Fetches a file that came with a message and hands it to an app that can show it. */
    fun openFile(message: RoomMessage, file: RoomAttachment) = viewModel.open(message, file) { bytes ->
        val copy = try {
            shareCache?.share(file.name) { it.writeBytes(bytes) }
        } catch (_: IOException) {
            null
        }
        if (copy == null) {
            notice = failed
            return@open
        }
        val address = FileProvider.getUriForFile(context, "${context.packageName}.files", copy)
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(address, file.mime.ifEmpty { "application/octet-stream" }).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (_: ActivityNotFoundException) {
            notice = noApp
        }
    }
    notice?.let {
        AlertDialog(onDismissRequest = { notice = null }, text = { Text(it) }, confirmButton = { TextButton(onClick = { notice = null }) { Text(stringResource(R.string.action_ok)) } })
    }
    thread?.let { id ->
        ThreadSheet(items, id, members, viewModel, onDismiss = { thread = null })
    }
    if (searching || quoted != null) {
        val quoteSource = quoted
        var query by rememberSaveable(searching) { mutableStateOf("") }
        val matches = remember(items, query, quoteSource) { roomMessageMatches(items, query, quoteSource) }
        val close = { quoted = null; onCloseSearch() }
        AlertDialog(
            onDismissRequest = close,
            title = { Text(stringResource(if (quoteSource == null) R.string.group_find else R.string.quote_find_reply)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    if (quoteSource == null) {
                        OutlinedTextField(query, { query = it }, label = { Text(stringResource(R.string.action_search)) }, singleLine = true)
                    }
                    if (matches.isEmpty() && (query.isNotBlank() || quoteSource != null)) {
                        Text(stringResource(if (state.hasEarlier) R.string.group_find_loaded_empty else R.string.group_find_empty))
                    }
                    viewModel.actionError?.let { Text(errorText(it), color = MaterialTheme.colorScheme.error) }
                    LazyColumn(Modifier.heightIn(max = 300.dp)) {
                        items(matches, key = RoomMessage::key) { match ->
                            TextButton(onClick = {
                                val index = items.indexOfFirst { it.key == match.key }
                                if (index >= 0) scrollScope.launch { list.scrollToItem(index + if (state.hasEarlier) 1 else 0) }
                                target = match.key
                                close()
                            }, modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.fillMaxWidth()) {
                                    val whenSent = match.at.takeIf { it > 0 }?.let {
                                        java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.SHORT, java.text.DateFormat.SHORT)
                                            .format(java.util.Date((it * 1000).toLong()))
                                    }
                                    Text(listOfNotNull(match.author.takeIf(String::isNotBlank), whenSent).joinToString(" · "),
                                        style = MaterialTheme.typography.labelMedium)
                                    Text(match.text, maxLines = 3, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    if (state.hasEarlier) {
                        TextButton(onClick = viewModel::loadEarlier, enabled = state.link == GroupLink.Ready && !viewModel.busy) {
                            Text(stringResource(R.string.group_load_earlier))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.action_close)) } },
        )
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        state = list,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(
            start = Spacing.medium, end = Spacing.medium, top = Spacing.small, bottom = Spacing.small,
        ),
        verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
    ) {
        if (state.hasEarlier) {
            item(key = "earlier") {
                TextButton(onClick = viewModel::loadEarlier, enabled = state.link == GroupLink.Ready && !viewModel.busy, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.group_load_earlier))
                }
            }
        }
        itemsIndexed(items, key = { _, item -> item.key }) { index, item ->
            when (item) {
                is RoomMessage -> Bubble(
                    message = item,
                    bot = viewModel.bots[item.profile],
                    member = members[item.memberId],
                    previous = items.getOrNull(index - 1),
                    next = items.getOrNull(index + 1),
                    onReply = { viewModel.replyTo(item) },
                    onQuote = if (!state.disbanded && item.text.isNotBlank()) { { viewModel.quote(item) } } else null,
                    onFindQuote = if (quotedReplyBlocks(item.text).isNotEmpty()) { { quoted = item } } else null,
                    marked = target == item.key,
                    onReadAloud = if (onReadAloud != null && item.memberId.isNotBlank() && item.text.isNotBlank()) { { onReadAloud(item) } } else null,
                    // A thread of one message is the message.
                    onThread = if ((threadSizes[item.threadId] ?: 0) > 1) { { thread = item.threadId } } else null,
                    onOpen = if (state.can("groups.attachment.download") && state.link == GroupLink.Ready) { file -> openFile(item, file) } else null,
                )
                is RoomNotice -> Notice(
                    notice = item,
                    // More rounds for a discussion that stopped at its limit, while nothing else has happened since.
                    onContinue = if (item.discussion.isNotEmpty() && state.can("groups.continue") && state.link == GroupLink.Ready && state.driver?.busy != true && !viewModel.busy) {
                        { viewModel.continueDiscussion(item.discussion) }
                    } else {
                        null
                    },
                )
            }
        }
        item(key = "working") {
            // The only sign of progress: a member's reply arrives whole, when its turn ends.
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                for (activity in working) {
                    val name = members[activity.memberId]?.let { memberName(it, titles) } ?: activity.memberId
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                        CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp)
                        Text(
                            text = if (activity.tool.isBlank()) stringResource(R.string.group_member_writing, name) else stringResource(R.string.group_member_tool, name, activity.tool),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

internal fun roomMessageMatches(items: List<RoomItem>, query: String, quoteSource: RoomMessage?): List<RoomMessage> {
    val words = if (quoteSource == null) listOf(query.trim()).filter(String::isNotEmpty) else quotedReplyBlocks(quoteSource.text)
    if (words.isEmpty()) return emptyList()
    val cutoff = if (quoteSource == null) items.size else items.indexOfFirst { it.key == quoteSource.key }
    if (cutoff <= 0) return emptyList()
    val eligible = items.subList(0, cutoff).asSequence().filterIsInstance<RoomMessage>()
    return eligible.filter { message ->
        words.any { phrase ->
            message.text.contains(phrase, ignoreCase = quoteSource == null) ||
                (quoteSource == null && (message.author.contains(phrase, ignoreCase = true) ||
                    message.attachments.any { it.name.contains(phrase, ignoreCase = true) }))
        }
    }.toList().asReversed()
}

/** Only adjacent posts from the same known author in the same thread can share a silhouette. */
internal fun RoomMessage.joinsAfter(previous: RoomItem?): Boolean {
    if (previous !is RoomMessage || threadId.isEmpty() || threadId != previous.threadId ||
        continues.isNotEmpty() || scheduled || previous.scheduled || at <= 0 || previous.at <= 0 ||
        at - previous.at !in 0.0..300.0 || mine != previous.mine
    ) return false
    return mine || (memberId.isNotEmpty() && memberId == previous.memberId)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Bubble(
    message: RoomMessage,
    bot: Bot?,
    member: Member?,
    onReply: (() -> Unit)?,
    /** Shows the messages of this one's thread by themselves. */
    onThread: (() -> Unit)? = null,
    /** Opens a file that came with the message. */
    onOpen: ((RoomAttachment) -> Unit)? = null,
    previous: RoomItem?,
    next: RoomItem?,
    showContinuation: Boolean = true,
    onQuote: (() -> Unit)? = null,
    onFindQuote: (() -> Unit)? = null,
    marked: Boolean = false,
    onReadAloud: (() -> Unit)? = null,
) {
    var menu by remember { mutableStateOf(false) }
    val clipboard = LocalClipboardManager.current
    val classic = LocalAppearance.current == AppAppearance.Classic
    val joinsAbove = message.joinsAfter(previous)
    val joinsBelow = (next as? RoomMessage)?.joinsAfter(message) == true
    val tint = when {
        marked -> MaterialTheme.colorScheme.tertiaryContainer
        classic -> if (message.mine) ClassicFinish.userFill else ClassicFinish.controlFill
        message.mine -> MaterialTheme.colorScheme.primaryContainer
        else -> botColor(message.profile.ifEmpty { message.author }, bot?.color.orEmpty()).copy(alpha = 0.16f)
    }
    val bubble = if (classic) remember(message.mine, joinsAbove, joinsBelow) {
        val outer = 22.dp
        val joint = 6.dp
        RoundedCornerShape(
            topStart = if (!message.mine && joinsAbove) joint else outer,
            topEnd = if (message.mine && joinsAbove) joint else outer,
            bottomEnd = if (message.mine && joinsBelow) joint else outer,
            bottomStart = if (!message.mine && joinsBelow) joint else outer,
        )
    } else MaterialTheme.shapes.large
    val attribution = if (!message.mine && joinsAbove) Modifier.semantics { text = AnnotatedString(message.author) } else Modifier
    Box(Modifier.fillMaxWidth().padding(top = if (joinsAbove) 0.dp else 6.dp), contentAlignment = if (message.mine) Alignment.CenterEnd else Alignment.CenterStart) {
        Column(Modifier.widthIn(max = AppStyle.messageMaxWidth), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (!message.mine && !joinsAbove) {
                val label = if (message.scheduled) stringResource(R.string.group_scheduled, message.author) else message.author
                if (message.memberId.isNotEmpty()) {
                    RoomMemberName(member, message.profile, message.author, label)
                } else {
                    Text(label, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                }
            }
            Surface(
                modifier = Modifier.combinedClickable(onClick = {}, onLongClick = { menu = true }).then(attribution),
                color = tint,
                contentColor = if (classic) MaterialTheme.colorScheme.onSurface else androidx.compose.material3.contentColorFor(tint),
                shape = bubble,
            ) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                    if (showContinuation && message.continues.isNotEmpty()) {
                        Text(
                            text = stringResource(R.string.group_continues, message.continues),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (message.text.isNotBlank()) RoomText(message.text, plain = message.mine)
                    for (file in message.attachments) {
                        Text(
                            text = stringResource(R.string.transcript_attachment, file.name) + if (file.size > 0) " · " + Formatter.formatShortFileSize(LocalContext.current, file.size) else "",
                            modifier = if (onOpen != null) Modifier.clickable { onOpen(file) } else Modifier,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (onOpen != null) MaterialTheme.colorScheme.primary else Color.Unspecified,
                            textDecoration = if (onOpen != null) TextDecoration.Underline else null,
                        )
                    }
                }
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.action_copy)) },
                    onClick = {
                        menu = false
                        clipboard.setText(AnnotatedString(message.text))
                    },
                )
                if (onReply != null) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.group_reply)) },
                        onClick = {
                            menu = false
                            onReply()
                        },
                    )
                }
                if (onReadAloud != null) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.read_aloud_reply)) }, onClick = { menu = false; onReadAloud() })
                }
                if (onQuote != null) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.action_quote)) }, onClick = { menu = false; onQuote() })
                }
                if (onFindQuote != null) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.quote_find_reply)) }, onClick = { menu = false; onFindQuote() })
                }
                if (onThread != null) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.group_view_thread)) },
                        onClick = {
                            menu = false
                            onThread()
                        },
                    )
                }
            }
        }
    }
}

/**
 * Text from a room. It may come from a bot on another machine, and a bot can be talked into
 * writing anything: it is shown for reading, loads nothing by itself, and a link opens only
 * after the user has seen where it goes.
 */
@Composable
private fun RoomText(text: String, plain: Boolean) {
    if (plain) {
        Text(text, style = MaterialTheme.typography.bodyLarge)
        return
    }
    val open = LocalUriHandler.current
    var asked by remember { mutableStateOf<String?>(null) }
    val guard = remember {
        object : UriHandler {
            override fun openUri(uri: String) {
                // Only web links, and only after a look at the address.
                if (uri.startsWith("https://", ignoreCase = true) || uri.startsWith("http://", ignoreCase = true)) asked = uri
            }
        }
    }
    CompositionLocalProvider(LocalUriHandler provides guard) { MessageMarkdown(text) }
    asked?.let { url ->
        AlertDialog(
            onDismissRequest = { asked = null },
            title = { Text(stringResource(R.string.group_link_title)) },
            text = { Text(url, fontFamily = AppStyle.codeFont) },
            confirmButton = {
                TextButton(onClick = {
                    asked = null
                    open.openUri(url)
                }) { Text(stringResource(R.string.group_link_open)) }
            },
            dismissButton = { TextButton(onClick = { asked = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

/** The messages of one thread by themselves: what the members had before them when they answered in it. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ThreadSheet(items: List<RoomItem>, threadId: String, members: Map<String, Member>, viewModel: GroupViewModel, onDismiss: () -> Unit) {
    val messages = remember(items, threadId) { messagesInThread(items, threadId) }
    AppBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier.verticalScroll(rememberScrollState()).padding(horizontal = Spacing.medium).padding(bottom = Spacing.extraLarge),
            verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall),
        ) {
            Text(stringResource(R.string.group_thread), Modifier.padding(horizontal = Spacing.small), style = MaterialTheme.typography.titleMedium)
            for ((index, message) in messages) {
                // Without the "continues" line: here every message is of the one thread.
                Bubble(message, viewModel.bots[message.profile], members[message.memberId], onReply = null,
                    previous = items.getOrNull(index - 1), next = items.getOrNull(index + 1), showContinuation = false)
            }
            messages.lastOrNull()?.value?.let { last ->
                TextButton(
                    onClick = {
                        viewModel.replyTo(last)
                        onDismiss()
                    },
                ) { Text(stringResource(R.string.group_reply_in_thread)) }
            }
        }
    }
}

/** Retain log positions so the sheet respects intervening notices and messages in other threads. */
internal fun messagesInThread(items: List<RoomItem>, threadId: String): List<IndexedValue<RoomMessage>> =
    items.mapIndexedNotNull { index, item ->
        if (item is RoomMessage && item.threadId == threadId) IndexedValue(index, item) else null
    }

@Composable
private fun Notice(notice: RoomNotice, onContinue: (() -> Unit)? = null) {
    val text = when (notice.kind) {
        RoomNotice.Kind.Created -> stringResource(R.string.group_notice_created)
        RoomNotice.Kind.Disbanded -> stringResource(R.string.group_notice_disbanded)
        RoomNotice.Kind.TurnFailed -> stringResource(R.string.group_notice_failed, notice.who)
        RoomNotice.Kind.TurnStopped -> stringResource(R.string.group_notice_stopped, notice.who)
        RoomNotice.Kind.TurnWaiting -> stringResource(R.string.group_notice_waiting, notice.who)
        RoomNotice.Kind.MemberUnavailable -> stringResource(R.string.group_notice_unavailable, notice.who)
        RoomNotice.Kind.LimitReached -> stringResource(R.string.group_notice_limit)
        RoomNotice.Kind.Assigned -> if (notice.who.isBlank()) stringResource(R.string.group_notice_everyone) else stringResource(R.string.group_notice_assigned, notice.who)
        RoomNotice.Kind.Continued -> stringResource(R.string.group_notice_continued)
        RoomNotice.Kind.StopRequested -> stringResource(R.string.group_stop_requested)
        RoomNotice.Kind.Renamed -> stringResource(R.string.group_notice_renamed)
        RoomNotice.Kind.MembersChanged -> stringResource(R.string.group_notice_members)
        RoomNotice.Kind.AuthorityLost -> stringResource(R.string.group_notice_authority)
        RoomNotice.Kind.Announcement -> notice.detail
    }
    // A known reason becomes a sentence; an unknown code adds nothing; a raw code never reaches the screen.
    val reason = when (notice.reason) {
        "provider_rate_limit" -> stringResource(R.string.group_reason_rate_limit)
        "missing_config" -> stringResource(R.string.group_reason_missing_config)
        "model_unavailable" -> stringResource(R.string.group_reason_model_unavailable)
        "superseded_by_newer_user_event" -> stringResource(R.string.group_reason_superseded)
        else -> null
    }
    var expanded by remember(notice.key) { mutableStateOf(false) }
    val hasDetail = notice.detail.isNotBlank() && notice.kind != RoomNotice.Kind.Announcement
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = listOfNotNull(text, reason).joinToString(" "),
            modifier = Modifier.padding(horizontal = Spacing.large),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (hasDetail) {
            if (expanded) {
                // The server's own words: plain text, never Markdown.
                Text(notice.detail, Modifier.padding(horizontal = Spacing.large), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                TextButton(onClick = { expanded = true }) { Text(stringResource(R.string.group_notice_details)) }
            }
        }
        if (onContinue != null) TextButton(onClick = onContinue) { Text(stringResource(R.string.group_continue)) }
    }
}
