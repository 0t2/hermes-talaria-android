package me.zerot2.talaria.ui.management

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlinx.coroutines.CancellationException
import androidx.compose.runtime.saveable.rememberSaveable
import me.zerot2.talaria.ui.notifications.inboxDay
import me.zerot2.talaria.ui.chats.relativeTime
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.bots.Bot
import me.zerot2.talaria.gateway.GatewaySocket
import me.zerot2.talaria.gateway.RpcException
import me.zerot2.talaria.management.*
import me.zerot2.talaria.notify.ChatNotifications
import me.zerot2.talaria.ui.components.BotAvatar
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.ui.theme.Spacing

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ReportHome(
    dash: Dashboard, bots: List<Bot>, avatars: Map<String, ImageBitmap>, implicitOwner: String?,
    initialFilter: String?, onReport: (String, InboxEntry) -> Unit,
) {
    val context = LocalContext.current.applicationContext
    var onlyUnread by rememberSaveable { mutableStateOf(false) }
    val names = bots.map { it.profile }.distinct().sorted()
    var filter by rememberSaveable { mutableStateOf(initialFilter) }
    val selected = bots.find { it.profile == filter }
    var choosing by remember { mutableStateOf(false) }
    var limit by rememberSaveable { mutableIntStateOf(50) }
    var revision by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var failure by remember { mutableStateOf<Exception?>(null) }
    val pages = remember(dash) { mutableStateMapOf<String, InboxPage>() }
    val failures = remember(dash) { mutableStateMapOf<String, Exception>() }
    fun owner(name: String) = name.takeUnless { it == implicitOwner }
    fun account(name: String) = dash.session.dataScope(owner(name).orEmpty())
    val visible = filter?.let { listOf(it) } ?: names
    LifecycleStartEffect(dash, visible) {
        visible.forEach { dash.reports.showing(account(it), true) }
        onStopOrDispose { visible.forEach { dash.reports.showing(account(it), false) } }
    }
    LaunchedEffect(dash, visible) {
        dash.reports.arrivals.collect { id -> if (visible.any { account(it) == id }) revision++ }
    }
    // Read all counts on one connection. Keep successful inboxes available if one bot fails.
    LaunchedEffect(dash, names, limit, revision) {
        loading = true
        failure = null
        pages.keys.retainAll(names.toSet())
        failures.clear()
        try {
            val socket = dash.session.withTicket { server, ticket -> GatewaySocket.open(dash.socketHttp, server, ticket) }
            try {
                for (name in names) {
                    try {
                        val page = ScheduledInbox.list(socket, name, limit, 30_000L)
                        pages[name] = page
                        dash.reports.sawInbox(account(name), owner(name), bots.first { it.profile == name }.title, page)
                        ChatNotifications.cancelReports(context, dash.id, owner(name), page.items.filterNot { it.unread }.mapTo(HashSet()) { it.sessionId })
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) {
                        if (e is RpcException && e.code == -32601) throw e
                        failures[name] = e
                    }
                }
            } finally { socket.close() }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) { failure = e }
        finally { loading = false }
    }
    val rows = pages.reportsFor(filter).filter { !onlyUnread || it.second.unread }
    val busy = loading
    val all = stringResource(R.string.inbox_all_bots)
    val counts = pages.mapValues { it.value.unreadTotal }
    Column(Modifier.padding(horizontal = Spacing.large).fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { choosing = true }, modifier = Modifier.widthIn(max = 178.dp)) {
                Text(selected?.title?.ifBlank { selected.profile } ?: filter ?: all, Modifier.weight(1f, fill = false),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(painterResource(R.drawable.ic_expand), null)
            }
            FilterChip(selected = onlyUnread, onClick = { onlyUnread = !onlyUnread },
                label = { Text(stringResource(R.string.chat_unread)) })
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(if (pages.isEmpty() || failure != null || visible.any { it !in pages || it in failures }) "" else stringResource(R.string.inbox_unread_total, visible.sumOf { counts[it] ?: 0 }),
                Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
            TextButton(enabled = !busy, onClick = { revision++ }) { Text(stringResource(R.string.action_refresh)) }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        failure?.let { e -> Text(if (e is RpcException && e.code == -32601) stringResource(R.string.parity_inbox_unavailable)
            else errorText(e), color = MaterialTheme.colorScheme.error) }
        if (!busy && failure == null && rows.isEmpty() && visible.none { it in failures })
            Text(stringResource(R.string.parity_inbox_empty))
        key(filter, onlyUnread) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                items(visible.filter { it in failures }) { name ->
                    failures[name]?.let { Text("@$name · " + errorText(it), color = MaterialTheme.colorScheme.error) }
                }
                for ((day, group) in rows.groupBy { inboxDay(it.second.deliveredAt?.let { time -> (time * 1000).toLong() }) }) {
                    item(key = day) { Text(stringResource(day), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary) }
                    items(group, key = { (name, entry) -> "${name.length}:$name:${entry.sessionId}" }) { (name, entry) ->
                        val bot = bots.first { it.profile == name }
                        ListItem(
                            headlineContent = { Text(entry.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                            leadingContent = {
                                BadgedBox(badge = { if (entry.unread) Badge() }) {
                                    BotAvatar(name, bot.color, bot.title, 32.dp, image = avatars[name])
                                }
                            },
                            supportingContent = {
                                Text(listOfNotNull("@$name", entry.preview).joinToString(" · "), maxLines = 2, overflow = TextOverflow.Ellipsis)
                            },
                            trailingContent = {
                                if (entry.running == true) Text(stringResource(R.string.inbox_running))
                                else entry.deliveredAt?.let { Text(relativeTime(it)) }
                            },
                            modifier = Modifier.clickable { onReport(name, entry) },
                        )
                    }
                }
                if (limit < ScheduledInbox.MAX_ITEMS && visible.any { (pages[it]?.items?.size ?: 0) >= limit }) {
                    item { TextButton(enabled = !busy, onClick = { limit += 50 }) { Text(stringResource(R.string.parity_inbox_more)) } }
                }
            }
        }
    }
    if (choosing) ModalBottomSheet(onDismissRequest = { choosing = false }) {
        LazyColumn {
            items(listOf<Bot?>(null) + bots) { bot ->
                val name = bot?.profile
                val count = if (name == null) counts.values.sum() else counts[name]
                ListItem(
                    headlineContent = { Text(bot?.title?.ifBlank { name.orEmpty() } ?: all) },
                    supportingContent = if (name == null) null else ({ Text("@$name") }),
                    leadingContent = {
                        if (bot == null) Icon(painterResource(R.drawable.ic_inbox), null)
                        else BotAvatar(bot.profile, bot.color, bot.title, 28.dp, image = avatars[bot.profile])
                    },
                    trailingContent = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (count != null && count > 0) Text(stringResource(R.string.inbox_unread_total, count))
                            RadioButton(selected = name == selected?.profile, onClick = null)
                        }
                    },
                    modifier = Modifier.clickable { filter = name; choosing = false },
                )
            }
        }
    }
}
