package me.zerot2.talaria.ui.chats

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.edit
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.chat.SessionRow
import me.zerot2.talaria.net.HermesJson
import me.zerot2.talaria.ui.components.BackBar
import me.zerot2.talaria.ui.theme.Spacing

@Serializable
internal data class CategorizedChat(val profile: String, val id: String)

@Serializable
internal data class ChatCategory(
    val id: String,
    val name: String,
    val chats: List<CategorizedChat> = emptyList(),
)

internal class ChatCategories(context: Context, dashboard: String, account: String) {
    private val prefs = context.getSharedPreferences("chat-categories", Context.MODE_PRIVATE)
    private val key = "$dashboard\n$account"
    var categories by mutableStateOf(read())
        private set

    private fun read(): List<ChatCategory> = prefs.getString(key, null)?.let {
        runCatching { HermesJson.decodeFromString<List<ChatCategory>>(it) }.getOrNull()
    }.orEmpty()

    fun watch(): () -> Unit {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, changed ->
            if (changed == key) categories = read()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        categories = read()
        return { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    private fun update(change: (List<ChatCategory>) -> List<ChatCategory>) {
        // UI actions are serialized on the main thread. Read the newest value across windows.
        val next = change(read())
        prefs.edit { putString(key, HermesJson.encodeToString(next)) }
        categories = next
    }

    fun add(name: String, chat: CategorizedChat?) = update { current ->
        if (current.any { it.name.equals(name, ignoreCase = true) }) current
        else current.map { it.copy(chats = it.chats.filterNot { entry -> entry == chat }) } +
            ChatCategory(UUID.randomUUID().toString(), name, listOfNotNull(chat))
    }

    fun rename(id: String, name: String) = update { current ->
        if (current.any { it.id != id && it.name.equals(name, ignoreCase = true) }) current
        else current.map { if (it.id == id) it.copy(name = name) else it }
    }

    fun remove(id: String) = update { current -> current.filterNot { it.id == id } }

    fun move(id: String, step: Int) = update { current ->
        val index = current.indexOfFirst { it.id == id }
        val destination = index + step
        if (index < 0 || destination !in current.indices) current
        else current.toMutableList().apply { add(destination, removeAt(index)) }
    }

    /** Keep explicit assignments of the latest chat if an older saved row also resolves to it. */
    fun advance(chat: CategorizedChat, latest: CategorizedChat) {
        if (chat.profile != latest.profile || chat == latest) return
        update { current ->
            val assigned = current.any { latest in it.chats }
            current.map { category ->
                category.copy(chats = when {
                    chat !in category.chats -> category.chats
                    assigned -> category.chats - chat
                    else -> category.chats.map { if (it == chat) latest else it }
                })
            }
        }
    }

    fun file(chat: CategorizedChat, id: String?) = update { current ->
        if (id != null && current.none { it.id == id }) current
        else current.map { category ->
            category.copy(chats = when {
                category.id == id && chat in category.chats -> category.chats
                category.id == id -> category.chats + chat
                else -> category.chats - chat
            })
        }
    }
}

@Composable
internal fun ChatCategoryPicker(store: ChatCategories, dashboard: Dashboard, chat: CategorizedChat, close: () -> Unit) {
    val target by produceState<CategorizedChat?>(null, store, dashboard, chat) {
        val api = ChatApi(dashboard.dashboard) { chat.profile.ifEmpty { null } }
        val filed = store.categories.flatMap { it.chats }.filter { it.profile == chat.profile }.distinct()
        var latest = chat
        withTimeoutOrNull(6000) {
            latest = chat.latest(api)
            store.advance(chat, latest)
            for (batch in filed.filterNot { it == chat || it == latest }.chunked(4)) {
                val continuations = coroutineScope { batch.map { older -> async { older to older.latest(api) } }.awaitAll() }
                continuations.forEach { (older, resolved) -> store.advance(older, resolved) }
            }
        }
        value = latest
    }
    val selectedChat = target
    if (selectedChat == null) {
        AlertDialog(onDismissRequest = close, title = { Text(stringResource(R.string.chat_category_move)) },
            text = { CircularProgressIndicator() },
            confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.action_cancel)) } })
        return
    }
    var creating by remember { mutableStateOf(false) }
    if (creating) {
        CategoryNameDialog(store.categories, null, onDismiss = { creating = false }, onSave = {
            store.add(it, selectedChat)
            close()
        })
    } else {
        val assigned = store.categories.firstOrNull { selectedChat in it.chats }
        AlertDialog(
            onDismissRequest = close,
            title = { Text(stringResource(R.string.chat_category_move)) },
            text = {
                LazyColumn {
                    item {
                        CategoryRow(stringResource(R.string.chat_category_none), selected = assigned == null) {
                            store.file(selectedChat, null)
                            close()
                        }
                    }
                    items(store.categories, key = { it.id }) { category ->
                        CategoryRow(category.name, selected = category.id == assigned?.id) {
                            store.file(selectedChat, category.id)
                            close()
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { creating = true }) { Text(stringResource(R.string.chat_category_new)) } },
            dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

@Composable
internal fun ChatCategoriesDialog(
    store: ChatCategories,
    dashboard: Dashboard,
    close: () -> Unit,
    openChat: (CategorizedChat, String) -> Unit,
) {
    var selection by remember { mutableStateOf<String?>(null) }
    var naming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var moving by remember { mutableStateOf<CategorizedChat?>(null) }
    val current = store.categories.firstOrNull { it.id == selection }
    val back = { if (current == null) close() else selection = null }
    Dialog(onDismissRequest = back, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Scaffold(
            Modifier.fillMaxSize(),
            topBar = { BackBar(current?.name ?: stringResource(R.string.chat_categories), back) },
        ) { padding ->
            if (current == null) {
                LazyColumn(Modifier.padding(padding)) {
                    item {
                        TextButton(onClick = { naming = true }) { Text(stringResource(R.string.chat_category_new)) }
                    }
                    items(store.categories, key = { it.id }) { category ->
                        CategoryRow(category.name) { selection = category.id }
                    }
                }
            } else {
                val position = store.categories.indexOf(current)
                val untitled = stringResource(R.string.chat_untitled)
                LazyColumn(Modifier.padding(padding)) {
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                            TextButton(onClick = { naming = true }) { Text(stringResource(R.string.chat_rename)) }
                            TextButton(onClick = { deleting = true }) { Text(stringResource(R.string.chat_category_delete)) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall)) {
                            TextButton(enabled = position > 0, onClick = { store.move(current.id, -1) }) {
                                Text(stringResource(R.string.chat_category_up))
                            }
                            TextButton(enabled = position < store.categories.lastIndex, onClick = { store.move(current.id, 1) }) {
                                Text(stringResource(R.string.chat_category_down))
                            }
                        }
                    }
                    if (current.chats.isEmpty()) item {
                        Text(stringResource(R.string.chat_category_empty), Modifier.padding(Spacing.large))
                    }
                    items(current.chats, key = { "${it.profile}\n${it.id}" }) { chat ->
                        CategorizedChatRow(store, dashboard, chat, untitled, openChat) { moving = chat }
                    }
                }
            }
        }
    }
    if (naming) CategoryNameDialog(store.categories, current, onDismiss = { naming = false }, onSave = { name ->
        if (current == null) store.add(name, null) else store.rename(current.id, name)
        naming = false
    })
    if (deleting && current != null) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text(stringResource(R.string.chat_category_delete)) },
        text = { Text(stringResource(R.string.chat_category_delete_body, current.name)) },
        confirmButton = {
            TextButton(onClick = {
                deleting = false
                store.remove(current.id)
                selection = null
            }) { Text(stringResource(R.string.chat_category_delete)) }
        },
        dismissButton = { TextButton(onClick = { deleting = false }) { Text(stringResource(R.string.action_cancel)) } },
    )
    moving?.let { ChatCategoryPicker(store, dashboard, it) { moving = null } }
}

@Composable
private fun CategorizedChatRow(
    store: ChatCategories,
    dashboard: Dashboard,
    chat: CategorizedChat,
    untitled: String,
    openChat: (CategorizedChat, String) -> Unit,
    onMove: () -> Unit,
) {
    var retry by remember(chat) { mutableIntStateOf(0) }
    val result by produceState<Result<SessionRow?>?>(null, dashboard, chat, retry) {
        value = null
        value = try {
            val api = ChatApi(dashboard.dashboard) { chat.profile.ifEmpty { null } }
            val resolved = chat.latest(api)
            store.advance(chat, resolved)
            Result.success(api.row(resolved.id))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }
    val row = result?.getOrNull()
    val title = row?.let { chatTitle(it, untitled) } ?: chat.id
    Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.medium), horizontalArrangement = Arrangement.SpaceBetween) {
        Column(Modifier.weight(1f).clickable(enabled = row != null) { if (row != null) openChat(chat.copy(id = row.id), title) }.padding(Spacing.small)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(chat.profile.ifEmpty { stringResource(R.string.native_profile_current) }, style = MaterialTheme.typography.bodySmall)
            if (result == null) CircularProgressIndicator()
            else if (result?.isSuccess == true && row == null) Text(stringResource(R.string.chat_category_unavailable))
            else if (row == null) TextButton(onClick = { retry++ }) { Text(stringResource(R.string.action_retry)) }
        }
        TextButton(onClick = onMove) { Text(stringResource(R.string.chat_category_move)) }
    }
}

private suspend fun CategorizedChat.latest(api: ChatApi): CategorizedChat = try {
    copy(id = api.latestDescendant(id))
} catch (_: me.zerot2.talaria.auth.HermesException) {
    this
}

@Composable
private fun CategoryNameDialog(
    categories: List<ChatCategory>,
    category: ChatCategory?,
    onDismiss: () -> Unit,
    onSave: (String) -> Unit,
) {
    var name by remember(category?.id) { mutableStateOf(category?.name.orEmpty()) }
    val clean = name.trim()
    val duplicate = categories.any { it.id != category?.id && it.name.equals(clean, ignoreCase = true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (category == null) R.string.chat_category_new else R.string.chat_category_rename)) },
        text = {
            OutlinedTextField(name, { name = it.take(80) }, label = { Text(stringResource(R.string.chat_category_name)) },
                isError = duplicate, singleLine = true,
                supportingText = if (duplicate) ({ Text(stringResource(R.string.chat_category_duplicate)) }) else null)
        },
        confirmButton = {
            TextButton(enabled = clean.isNotEmpty() && !duplicate, onClick = { onSave(clean) }) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun CategoryRow(title: String, selected: Boolean = false, onClick: () -> Unit) {
    Text(title, Modifier.fillMaxWidth().clickable(onClick = onClick).padding(Spacing.large),
        style = MaterialTheme.typography.bodyLarge,
        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
}
