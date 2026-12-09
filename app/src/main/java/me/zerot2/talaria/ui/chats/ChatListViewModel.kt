package me.zerot2.talaria.ui.chats

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.SerializationException
import kotlinx.serialization.builtins.ListSerializer
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.cache.DiskCache
import me.zerot2.talaria.integration.RecentChats
import me.zerot2.talaria.integration.arranged
import me.zerot2.talaria.notify.SeenStore
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.chat.ChatActivity
import me.zerot2.talaria.chat.ActiveChatSession
import me.zerot2.talaria.chat.APPROVAL_CHECK_BATCH
import me.zerot2.talaria.chat.VisibleChatPreview
import me.zerot2.talaria.chat.activity
import me.zerot2.talaria.net.ReconnectWake
import me.zerot2.talaria.gateway.GatewaySocket
import me.zerot2.talaria.gateway.Inbound
import me.zerot2.talaria.gateway.RpcException
import me.zerot2.talaria.chat.ChatStoreUnavailable
import me.zerot2.talaria.chat.SearchHit
import me.zerot2.talaria.chat.SessionRow
import me.zerot2.talaria.chat.PendingConnection
import me.zerot2.talaria.chat.PendingConnectionStore

data class ChatListState(
    /** Pinned chats first, then most recently active first. */
    val chats: List<SessionRow> = emptyList(),
    /** False until the first read has finished, successfully or not. */
    val loaded: Boolean = false,
    /** The user pulled to refresh. */
    val refreshing: Boolean = false,
    val loadingMore: Boolean = false,
    /** The last read failed. [chats] still holds what was read before. */
    val error: Throwable? = null,
    /** Showing the archived chats instead of the current ones. */
    val archived: Boolean = false,
    /** What is typed in the search field; null while not searching. */
    val query: String? = null,
    /** Chats matching [query]. */
    val hits: List<SearchHit> = emptyList(),
    val searching: Boolean = false,
    /** A rename, pin, archive or delete failed. */
    val actionError: Throwable? = null,
    /** Showing the chats that came in through messaging platforms instead of the user's own. */
    val platforms: Boolean = false,
    /** While [platforms]: the platforms that the chats read so far came from, in the order met. */
    val sources: List<String> = emptyList(),
    /** While [platforms]: only chats from this platform are shown; null shows those of all. */
    val source: String? = null,
    val activityAvailable: Boolean = false,
    val activityFilter: ChatActivity? = null,
    val activity: Map<String, ChatActivity> = emptyMap(),
    /** Chats that asked for a connection the user left unanswered, as their chat recorded it. */
    val connections: Map<String, PendingConnection> = emptyMap(),
)

/**
 * @param cache where the last list is kept between launches, with [scope] naming whose list it is
 */
internal class ChatListViewModel(
    private val api: ChatApi,
    private val cache: DiskCache? = null,
    private val scope: String = "",
    private val seen: SeenStore? = null,
    /** Reads which of the given chats are running or waiting, reusing the change socket when present. */
    private val activeSessions: (suspend (GatewaySocket?, List<SessionRow>, Int) -> List<ActiveChatSession>)? = null,
    /** Called with the list each time it was read afresh: what is shown outside the app follows it. */
    private val onListed: (List<SessionRow>, changed: Boolean) -> Unit = { _, _ -> },
    /** Opens a connection to the gateway to hear its change events; null leaves the list to polling alone. */
    private val openGateway: (suspend () -> GatewaySocket)? = null,
    private val networkAvailable: kotlinx.coroutines.flow.Flow<Unit> = kotlinx.coroutines.flow.emptyFlow(),
) : ViewModel() {
    /** Where the user's own chats are scrolled to, kept with the list so that coming back from another tab finds the same place. */
    val listState = LazyListState()

    var state by mutableStateOf(ChatListState())
        private set

    private var job: Job? = null
    private var pendingRefresh: Boolean? = null
    private var search: Job? = null
    private var nextOffset = 0
    private var total = 0
    /** [failed]: the read did not succeed; the list's own preview stands in, and the next look tries again. */
    private data class PreviewRead(val lastActive: Double?, val messageCount: Int, val value: VisibleChatPreview?, val failed: Boolean = false) {
        fun matches(chat: SessionRow) = lastActive == chat.lastActive && messageCount == chat.messageCount
    }

    private val previews = mutableStateMapOf<String, PreviewRead>()
    private val previewLimit = Semaphore(3)
    private var active: List<ActiveChatSession> = emptyList()
    private var approvalStart = 0

    internal fun preview(chat: SessionRow): VisibleChatPreview? =
        previews[chat.id]?.takeIf { it.matches(chat) }?.value

    /**
     * Not yet known what [chat] said last. The list's own preview is often its first message, so a row
     * shows a placeholder until then rather than one line that a moment later becomes another.
     */
    internal fun previewPending(chat: SessionRow): Boolean = previews[chat.id]?.matches(chat) != true

    suspend fun loadPreview(chat: SessionRow) {
        if (previews[chat.id]?.let { it.matches(chat) && !it.failed } == true) return
        previewLimit.withPermit {
            val read = try {
                PreviewRead(chat.lastActive, chat.messageCount, api.latestPreview(chat.id))
            } catch (_: HermesException) {
                PreviewRead(chat.lastActive, chat.messageCount, null, failed = true)
            }
            if (previews.size >= 120 && chat.id !in previews) previews.remove(previews.keys.first())
            previews[chat.id] = read
        }
    }

    fun filterActivity(filter: ChatActivity?) {
        state = state.copy(activityFilter = filter)
    }

    /** True while the server's change events are being heard: polling is then only a backstop. */
    internal var changeSocket: GatewaySocket? = null
        private set

    /** How long to wait before asking again which chats are running or waiting. */
    fun activityPollMillis(): Long {
        val running = ChatActivity.Running in state.activity.values
        return when {
            // Events tell when the bot in use starts or ends a reply; other bots' chats may not raise them.
            changeSocket != null -> if (running) 10_000 else 60_000
            running -> 5_000
            else -> 15_000
        }
    }

    /**
     * Listens for `sessions.changed` while the list is shown and reads the list and its activity again on each.
     * Returns at once when the server sends no change events. Reconnects after a failure; cancel to stop.
     */
    suspend fun followChanges() {
        val retry = ReconnectWake()
        retry.observe(networkAvailable) { followChanges(retry) }
    }

    private suspend fun followChanges(retry: ReconnectWake) {
        val open = openGateway ?: return
        var attempt = 0
        while (true) {
            retry.attempting()
            var socket: GatewaySocket? = null
            try {
                socket = open()
                if (!socket.hello.changeEvents) return
                changeSocket = socket
                attempt = 0
                while (true) {
                    when (val frame = socket.inbound.receive()) {
                        is Inbound.Event -> if (frame.type == "sessions.changed") {
                            // They come in bursts while a reply is written; one read answers them all.
                            delay(CHANGE_SETTLE_MILLIS)
                            while (true) {
                                val next = socket.inbound.tryReceive().getOrNull() ?: break
                                if (next is Inbound.Request) socket.decline(next.id, -32601, "no handler for server request: ${next.method}")
                            }
                            refresh(byUser = false)
                            refreshActivity()
                        }
                        // No chat is attached to this connection, so nothing here can be answered.
                        is Inbound.Request -> socket.decline(frame.id, -32601, "no handler for server request: ${frame.method}")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: HermesException) {
                if (e is HermesException.SessionExpired) return
            } catch (_: RpcException) {
            } catch (_: ClosedReceiveChannelException) {
            } finally {
                if (changeSocket === socket) changeSocket = null
                socket?.close()
            }
            retry.waitMillis(CHANGE_RETRY_MILLIS[minOf(attempt, CHANGE_RETRY_MILLIS.lastIndex)])
            attempt++
        }
    }

    suspend fun refreshActivity() {
        val reader = activeSessions ?: return
        if (state.archived || state.platforms) return
        val chats = state.chats
        val rows = try {
            reader(changeSocket, chats, approvalStart).also { approvalStart += APPROVAL_CHECK_BATCH }
        } catch (_: HermesException) {
            null
        } catch (_: RpcException) {
            null
        } catch (_: SerializationException) {
            null
        }
        if (state.archived || state.platforms) return
        active = rows.orEmpty()
        state = state.copy(activityAvailable = rows != null, activity = activityById(state.chats), connections = connections())
    }

    /** The unanswered connection cards that the chats listed recorded. */
    private suspend fun connections(): Map<String, PendingConnection> {
        val cache = cache ?: return emptyMap()
        val ids = state.chats.mapTo(HashSet()) { it.id }
        return PendingConnectionStore.read(cache, scope).filterKeys { it in ids }
    }

    private fun activityById(chats: List<SessionRow>) =
        chats.mapNotNull { chat -> active.activity(chat)?.let { chat.id to it } }.toMap()


    init {
        viewModelScope.launch {
            // What was on screen last time, until the server answers.
            val remembered = cache?.let { RecentChats.read(it, scope) }
            // Shown until the server answers, and also when it has already failed to: a server that refuses at once
            // must not win the race against the phone's own storage and leave an empty list. A list the server
            // did send, even an empty one, is never replaced by an older one.
            val nothingFromServer = !state.loaded || (state.error != null && state.chats.isEmpty())
            if (remembered != null && nothingFromServer && !state.archived && !state.platforms) state = state.copy(chats = remembered, loaded = true)
        }
        refresh(byUser = false)
    }

    /** Reads the loaded range again. A failure keeps the chats already shown. */
    fun refresh(byUser: Boolean) {
        if (job?.isActive == true) {
            pendingRefresh = byUser || pendingRefresh == true
            return
        }
        job = viewModelScope.launch { refreshes(byUser) }
    }

    /** A change noticed during either kind of read still needs a read after it. */
    private suspend fun refreshes(first: Boolean?) {
        var requested = first
        while (requested != null) {
            pendingRefresh = null
            refreshLoaded(requested)
            requested = pendingRefresh
        }
    }

    private suspend fun refreshLoaded(byUser: Boolean) {
        state = state.copy(refreshing = byUser)
        val archived = state.archived
        val platforms = state.platforms
        val source = state.source
        state = try {
            // /api/sessions caps limit at 100. Use offsets, as pinned rows can repeat.
            val through = nextOffset
            var offset = 0
            val rows = mutableListOf<SessionRow>()
            var serverTotal: Int
            do {
                val page = listed(offset, archived, platforms, source)
                rows += page.sessions
                serverTotal = page.total
                offset += ChatApi.SESSION_PAGE_SIZE
            } while (offset < through && offset < serverTotal)
            nextOffset = offset
            total = serverTotal
            val chats = arrange(rows)
            if (!archived && !platforms) {
                // Externally visible recents use the first page as before.
                val recents = chats.take(ChatApi.SESSION_PAGE_SIZE)
                val changed = cache?.let { RecentChats.writeIfChanged(it, scope, recents) } ?: true
                onListed(recents, changed)
                // The user is looking at these: the background check need not announce them.
                seen?.sawList(scope, recents)
            }
            state.copy(chats = chats, error = null, sources = sourcesWith(chats, platforms, source), activity = activityById(chats))
        } catch (e: HermesException) {
            state.copy(error = e)
        } catch (e: ChatStoreUnavailable) {
            state.copy(error = e)
        }.copy(loaded = true, refreshing = false)
    }

    /** Reads the next page, if there is one. Called as the list nears its end. */
    fun loadMore() {
        if (job?.isActive == true || !state.loaded || nextOffset >= total) return
        state = state.copy(loadingMore = true)
        val archived = state.archived
        val platforms = state.platforms
        val source = state.source
        job = viewModelScope.launch {
            state = try {
                val page = listed(nextOffset, archived, platforms, source).also {
                    nextOffset += ChatApi.SESSION_PAGE_SIZE
                    total = it.total
                }.sessions
                val chats = arrange(state.chats + page)
                state.copy(chats = chats, error = null, sources = sourcesWith(page, platforms, source), activity = activityById(chats))
            } catch (e: HermesException) {
                state.copy(error = e)
            } catch (e: ChatStoreUnavailable) {
                state.copy(error = e)
            }.copy(loadingMore = false)
            refreshes(pendingRefresh)
        }
    }

    /**
     * The user's own chats, or those of the messaging platforms, never both in one list. The
     * archived ones are few and already put away: they are listed together, each marked.
     */
    private suspend fun listed(offset: Int, archived: Boolean, platforms: Boolean, source: String?) = when {
        archived -> api.listed(offset, archived = true)
        !platforms -> api.listed(offset, archived = false, sources = ChatSources.OWN_QUERY)
        source != null -> api.listed(offset, archived = false, source = source)
        else -> api.listed(offset, archived = false, excludeSources = ChatSources.HIDDEN_QUERY + "," + ChatSources.OWN_QUERY)
    }

    /** The platforms known so far, with those of [rows] added. A read of one platform shows nothing new: the list stays. */
    private fun sourcesWith(rows: List<SessionRow>, platforms: Boolean, filter: String?): List<String> =
        if (!platforms || filter != null) state.sources else (state.sources + rows.map { it.source }.filter { it !in ChatSources.OWN }).distinct()

    /** Switches between the user's own chats and those that came in through messaging platforms. */
    fun showPlatforms(platforms: Boolean) {
        if (platforms == state.platforms) return
        job?.cancel()
        job = null
        pendingRefresh = null
        nextOffset = 0
        total = 0
        state = ChatListState(platforms = platforms)
        refresh(byUser = false)
    }

    /** While the platforms' chats are shown: only those of [source], or all of them again for null. */
    fun showSource(source: String?) {
        if (source == state.source || !state.platforms) return
        job?.cancel()
        job = null
        pendingRefresh = null
        nextOffset = 0
        total = 0
        state = state.copy(source = source, chats = emptyList(), loaded = false, error = null, loadingMore = false, refreshing = false)
        refresh(byUser = false)
    }

    /** Switches between the current chats and the archived ones. */
    fun showArchived(archived: Boolean) {
        if (archived == state.archived) return
        job?.cancel()
        job = null
        pendingRefresh = null
        nextOffset = 0
        total = 0
        state = ChatListState(archived = archived)
        refresh(byUser = false)
    }

    /** Sets the search text; null leaves search. Results follow shortly after typing stops. */
    fun setQuery(query: String?) {
        search?.cancel()
        state = state.copy(query = query, hits = if (query == null) emptyList() else state.hits, searching = false)
        val words = query?.trim().orEmpty()
        if (words.length < MIN_QUERY_LENGTH) {
            state = state.copy(hits = emptyList())
            return
        }
        state = state.copy(searching = true)
        search = viewModelScope.launch {
            delay(SEARCH_DELAY_MILLIS)
            state = try {
                state.copy(hits = api.search(words, limit = ChatApi.MAX_SESSION_SEARCH_LIMIT), error = null)
            } catch (e: HermesException) {
                state.copy(hits = emptyList(), actionError = e)
            }.copy(searching = false)
        }
    }

    fun rename(chat: SessionRow, title: String) = change { api.rename(chat.id, title.trim()) }

    fun setPinned(chat: SessionRow, pinned: Boolean) = change { api.setPinned(chat.id, pinned) }

    fun setArchived(chat: SessionRow, archived: Boolean) = change { api.setArchived(chat.id, archived) }

    fun delete(chat: SessionRow) = change { api.delete(chat.id) }

    /** Opening an unread chat marks it read. A failure only leaves the mark in place. */
    fun opened(chat: SessionRow) {
        if (!chat.unread) return
        viewModelScope.launch {
            try {
                api.markRead(chat.id)
            } catch (_: HermesException) {
            }
        }
    }

    fun dismissActionError() {
        state = state.copy(actionError = null)
    }

    private fun change(action: suspend () -> Unit) {
        state = state.copy(actionError = null)
        viewModelScope.launch {
            try {
                action()
            } catch (e: HermesException) {
                state = state.copy(actionError = e)
            }
            job?.join()
            refresh(byUser = false)
        }
    }

    /** Pinned chats repeat on every page, so duplicates are dropped; pinned ones go first. */
    private fun arrange(rows: List<SessionRow>): List<SessionRow> = arranged(rows)

    private companion object {
        const val MIN_QUERY_LENGTH = 2
        const val SEARCH_DELAY_MILLIS = 350L
        const val CHANGE_SETTLE_MILLIS = 800L
        val CHANGE_RETRY_MILLIS = longArrayOf(2_000, 5_000, 15_000, 30_000)
    }
}
