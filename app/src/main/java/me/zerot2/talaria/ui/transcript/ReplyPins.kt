package me.zerot2.talaria.ui.transcript

import android.content.ClipData
import android.content.Context
import android.content.SharedPreferences
import android.text.format.DateFormat
import java.security.MessageDigest
import java.util.Date
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import me.zerot2.talaria.R
import me.zerot2.talaria.chat.AssistantItem
import me.zerot2.talaria.chat.TranscriptItem
import me.zerot2.talaria.chat.UserItem
import me.zerot2.talaria.chat.storedRowId
import me.zerot2.talaria.ui.theme.Spacing

@Serializable
internal data class ReplyPin(val message: String, val text: String, val excerpt: Boolean = false)

/** A route carries only a local lookup token for an unresolved pin, never the saved text. */
internal fun ReplyPin.destination(): String {
    if (pinnedReplyRow(message) != null) return message
    val digest = MessageDigest.getInstance("SHA-256").digest(Json.encodeToString(this).encodeToByteArray())
    return "pin:" + digest.joinToString("") { "%02x".format(it) }
}

internal data class ReplyReviewCandidate(val reply: AssistantItem, val question: String)

internal fun pinReviewCandidates(pin: ReplyPin, items: List<TranscriptItem>): List<ReplyReviewCandidate> =
    replyMatches(listOf(pin.text.trim()), items, pin.excerpt)

internal fun quoteReviewCandidates(message: UserItem, items: List<TranscriptItem>): List<ReplyReviewCandidate> {
    val at = items.indexOfFirst { it is UserItem && it.key == message.key }
    if (at <= 0) return emptyList()
    return replyMatches(quotedReplyBlocks(message.text), items.subList(0, at), excerpts = true)
}

private fun replyMatches(words: List<String>, items: List<TranscriptItem>, excerpts: Boolean): List<ReplyReviewCandidate> {
    val wanted = words.filter(String::isNotBlank)
    if (wanted.isEmpty()) return emptyList()
    var question = ""
    return buildList {
        for (item in items) {
            if (item is UserItem) question = item.text
            if (item is AssistantItem && !item.failed && pinnedReplyRow(item.key) != null) {
                val text = item.text.trim()
                if (wanted.any { if (excerpts) text.contains(it) else text == it }) add(ReplyReviewCandidate(item, question))
            }
        }
    }.asReversed()
}

internal fun quotedReplyBlocks(message: String): List<String> = buildList {
    var fence: String? = null
    val lines = mutableListOf<String>()
    fun flush() {
        val text = lines.joinToString("\n").trim()
        if (text.isNotBlank()) add(text)
        lines.clear()
    }
    for (line in message.lineSequence()) {
        val marker = QUOTE_FENCE.matchEntire(line)?.groupValues?.get(1)
        val opened = fence
        if (opened != null) {
            if (marker != null && marker[0] == opened[0] && marker.length >= opened.length &&
                line.trim().removePrefix(marker).isBlank()) fence = null
            continue
        }
        if (marker != null) {
            flush()
            fence = marker
        } else if (line == ">" || line.startsWith("> ") || line.startsWith(">\t")) {
            lines += line.drop(2)
        } else {
            flush()
        }
    }
    flush()
}.distinct()

private val QUOTE_FENCE = Regex("""^ {0,3}(`{3,}|~{3,}).*$""")

internal class PinnedReplyUnavailable : Exception()

internal fun pinnedReplyRow(key: String): Long? =
    key.takeIf { PINNED_REPLY_KEY.matches(it) }?.substringBefore('c')?.let(::storedRowId)

private val PINNED_REPLY_KEY = Regex("m[0-9]+(?:c[0-9]+)?")

/** Only compare a sealed segment with committed rows from its own turn. */
internal fun pinnedReplyMatch(reply: AssistantItem, items: List<TranscriptItem>): String? {
    if (reply.turnRows.isEmpty() || reply.text.isBlank()) return null
    return items.asSequence().filterIsInstance<AssistantItem>().filter {
        pinnedReplyRow(it.key) in reply.turnRows && it.text.trim() == reply.text.trim()
    }.singleOrNull()?.key
}

internal data class PinnedConversation(
    val profile: String,
    val chat: String,
    val title: String,
    val pins: List<ReplyPin>,
)

internal class ReplyPins(
    context: Context,
    private val dashboard: String,
    private val account: String,
    private val profile: String? = null,
    private val chat: String? = null,
) {
    private val prefs = context.getSharedPreferences("reply-pins", Context.MODE_PRIVATE)
    var conversations by mutableStateOf(read())
        private set
    val entries get() = conversations.firstOrNull { it.profile == profile && it.chat == chat }?.pins.orEmpty()

    fun watch(): () -> Unit {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, changed ->
            if (changed == null || owns(changed)) conversations = read()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        conversations = read()
        return { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    fun add(pin: ReplyPin, title: String = "") {
        update(checkNotNull(profile), checkNotNull(chat), title) { listOf(pin) + it.filterNot { old -> old == pin } }
    }

    fun associate(pin: ReplyPin, storedKey: String): Boolean {
        if (pinnedReplyRow(storedKey) == null || pin !in entries) return false
        var linked = false
        update(checkNotNull(profile), checkNotNull(chat)) { previous ->
            linked = pin in previous
            previous.map { if (it == pin) it.copy(message = storedKey) else it }.distinct()
        }
        return linked
    }

    fun remove(pin: ReplyPin) = remove(checkNotNull(profile), checkNotNull(chat), pin)

    fun remove(profile: String, chat: String, pin: ReplyPin) {
        update(profile, chat) { it.filterNot { old -> old == pin } }
    }

    private fun coordinates(key: String): List<String> =
        runCatching { Json.decodeFromString<List<String>>(key) }.getOrNull().orEmpty()

    private fun owns(key: String): Boolean {
        val owner = coordinates(key)
        return owner.size >= 4 && owner[0] == dashboard && owner[1] == account
    }

    private fun read(): List<PinnedConversation> = prefs.all.mapNotNull { (key, raw) ->
        val owner = coordinates(key)
        if (owner.size != 4 || owner[0] != dashboard || owner[1] != account) return@mapNotNull null
        val pins = decode(raw as? String)
        if (pins.isEmpty()) return@mapNotNull null
        val title = prefs.getString(titleKey(owner[2], owner[3]), null).orEmpty()
        PinnedConversation(owner[2], owner[3], title, pins)
    }.sortedWith(compareBy({ it.profile }, { it.title.ifBlank { it.chat } }, { it.chat }))

    private fun update(profile: String, chat: String, title: String = "", change: (List<ReplyPin>) -> List<ReplyPin>) {
        val key = Json.encodeToString(listOf(dashboard, account, profile, chat))
        val next = change(decode(prefs.getString(key, null)))
        prefs.edit {
            if (next.isEmpty()) {
                remove(key)
                remove(titleKey(profile, chat))
            } else {
                putString(key, Json.encodeToString(next))
                if (title.isNotBlank()) putString(titleKey(profile, chat), title)
            }
        }
        conversations = read()
    }

    private fun titleKey(profile: String, chat: String): String =
        Json.encodeToString(listOf(dashboard, account, profile, chat, "title"))

    private fun decode(raw: String?): List<ReplyPin> = raw?.let {
        runCatching { Json.decodeFromString<List<ReplyPin>>(it) }.getOrNull()
    }.orEmpty()
}

@Composable
internal fun PinnedRepliesDialog(
    pins: ReplyPins,
    currentChat: Pair<String, String>? = null,
    onOpen: ((PinnedConversation, String?) -> Unit)? = null,
    onJumpInChat: ((String) -> Unit)? = null,
    onReviewInChat: ((ReplyPin) -> Unit)? = null,
    close: () -> Unit,
) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var allChats by remember(pins, currentChat) { mutableStateOf(currentChat == null) }
    val conversations = pins.conversations.filter { allChats || currentChat == (it.profile to it.chat) }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.reply_pins_title)) },
        text = {
            Column {
                if (currentChat != null) Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                    FilterChip(selected = !allChats, onClick = { allChats = false }, label = { Text(stringResource(R.string.reply_pins_this_chat)) })
                    FilterChip(selected = allChats, onClick = { allChats = true }, label = { Text(stringResource(R.string.reply_pins_all_chats)) })
                }
                if (conversations.isEmpty()) {
                    Text(stringResource(R.string.reply_pins_empty))
                } else {
                    LazyColumn(Modifier.heightIn(max = 440.dp)) {
                        for (conversation in conversations) {
                            val name = conversation.title.ifBlank { conversation.chat }
                            val identity = Json.encodeToString(listOf(conversation.profile, conversation.chat))
                            if (allChats) item(key = identity) {
                                Column(Modifier.padding(top = Spacing.small)) {
                                    Text(name, style = MaterialTheme.typography.titleSmall)
                                    if (conversation.profile.isNotBlank()) Text(conversation.profile, style = MaterialTheme.typography.bodySmall)
                                    if (onOpen != null && currentChat != (conversation.profile to conversation.chat)) {
                                        TextButton(onClick = { close(); onOpen(conversation, null) }) { Text(stringResource(R.string.reply_pins_open_chat)) }
                                    }
                                }
                            }
                            items(conversation.pins) { pin ->
                                val inChat = currentChat == (conversation.profile to conversation.chat)
                                var expanded by remember(pin) { mutableStateOf(false) }
                                ListItem(
                                    supportingContent = {
                                        Column {
                                            Text(pin.text, maxLines = if (expanded) Int.MAX_VALUE else 5, overflow = TextOverflow.Ellipsis)
                                            val linked = pinnedReplyRow(pin.message) != null
                                            val canOpen = if (!inChat) onOpen != null else if (linked) onJumpInChat != null else onReviewInChat != null
                                            if (canOpen) {
                                                TextButton(onClick = {
                                                    close()
                                                    when {
                                                        !inChat -> onOpen?.invoke(conversation, pin.destination())
                                                        linked -> onJumpInChat?.invoke(pin.message)
                                                        else -> onReviewInChat?.invoke(pin)
                                                    }
                                                }) {
                                                    Text(stringResource(if (linked) R.string.reply_pins_jump else R.string.reply_pins_review))
                                                }
                                            }
                                            TextButton(onClick = { expanded = !expanded }) {
                                                Text(stringResource(if (expanded) R.string.reply_pin_collapse else R.string.reply_pin_expand))
                                            }
                                        }
                                    },
                                    trailingContent = {
                                        Row {
                                            val label = stringResource(R.string.action_copy)
                                            IconButton(onClick = { scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText(label, pin.text))) } }) {
                                                Icon(painterResource(R.drawable.ic_copy), label)
                                            }
                                            IconButton(onClick = { pins.remove(conversation.profile, conversation.chat, pin) }) {
                                                Icon(painterResource(R.drawable.ic_close), stringResource(R.string.reply_pin_remove))
                                            }
                                        }
                                    },
                                ) {
                                    Text(stringResource(if (pin.excerpt) R.string.reply_pin_label_excerpt else R.string.reply_pin_label_reply))
                                }
                                HorizontalDivider()
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.action_close)) } },
    )
}

@Composable
internal fun ReplyPinReviewDialog(
    pin: ReplyPin,
    items: List<TranscriptItem>,
    readHistory: suspend () -> Boolean,
    close: () -> Unit,
    link: (String) -> Unit,
) {
    val candidates = remember(pin, items) { pinReviewCandidates(pin, items) }
    ReplyMatchDialog(pin, candidates, R.string.reply_pins_review, R.string.reply_pins_review_help,
        R.string.reply_pins_unavailable, R.string.reply_pins_link, readHistory, close, link)
}

@Composable
internal fun QuoteReviewDialog(
    message: UserItem,
    items: List<TranscriptItem>,
    readHistory: suspend () -> Boolean,
    close: () -> Unit,
    jump: (String) -> Unit,
) {
    val candidates = remember(message, items) { quoteReviewCandidates(message, items) }
    ReplyMatchDialog(message, candidates, R.string.quote_find_reply, null,
        R.string.quote_reply_unavailable, R.string.reply_pins_jump, readHistory, close, jump)
}

@Composable
private fun ReplyMatchDialog(
    identity: Any,
    candidates: List<ReplyReviewCandidate>,
    title: Int,
    instructions: Int?,
    unavailable: Int,
    action: Int,
    readHistory: suspend () -> Boolean,
    close: () -> Unit,
    choose: (String) -> Unit,
) {
    val context = LocalContext.current
    var complete by remember(identity) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(identity) { complete = readHistory() }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                if (instructions != null) Text(stringResource(instructions))
                when (complete) {
                    null -> Text(stringResource(R.string.chat_history_loading))
                    false -> Text(stringResource(R.string.find_partial))
                    true -> if (candidates.isEmpty()) Text(stringResource(unavailable))
                }
                if (candidates.isNotEmpty()) {
                    LazyColumn(Modifier.heightIn(max = 400.dp)) {
                        items(candidates, key = { it.reply.key }) { candidate ->
                            var expanded by remember { mutableStateOf(false) }
                            var clipped by remember { mutableStateOf(false) }
                            Column(Modifier.padding(vertical = Spacing.small), verticalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                                if (candidate.reply.time > 0) {
                                    val date = Date((candidate.reply.time * 1_000).toLong())
                                    val dateTime = DateFormat.getDateFormat(context).format(date) + " · " + DateFormat.getTimeFormat(context).format(date)
                                    Text(dateTime, style = MaterialTheme.typography.labelMedium)
                                }
                                if (candidate.question.isNotBlank()) {
                                    Text(candidate.question, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall)
                                }
                                Text(
                                    candidate.reply.text,
                                    maxLines = if (expanded) Int.MAX_VALUE else 4,
                                    overflow = TextOverflow.Ellipsis,
                                    onTextLayout = { clipped = it.hasVisualOverflow },
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                if (expanded || clipped) {
                                    TextButton(onClick = { expanded = !expanded }) {
                                        Text(stringResource(if (expanded) R.string.reply_pin_collapse else R.string.reply_pin_expand))
                                    }
                                }
                                TextButton(onClick = { choose(candidate.reply.key) }) { Text(stringResource(action)) }
                            }
                            HorizontalDivider()
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.action_close)) } },
    )
}

@Composable
internal fun ReplyExcerptDialog(text: String, close: () -> Unit, onPin: (String) -> Unit) {
    var selection by remember(text) { mutableStateOf(TextFieldValue(text)) }
    val excerpt = text.substring(selection.selection.min, selection.selection.max)
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(R.string.reply_pin_excerpt)) },
        text = {
            OutlinedTextField(
                value = selection,
                onValueChange = { selection = it },
                readOnly = true,
                label = { Text(stringResource(R.string.reply_pin_select)) },
                modifier = Modifier.fillMaxWidth(),
                maxLines = 10,
            )
        },
        confirmButton = {
            TextButton(onClick = { onPin(excerpt) }, enabled = excerpt.isNotBlank()) { Text(stringResource(R.string.reply_pin_excerpt)) }
        },
        dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.action_cancel)) } },
    )
}
