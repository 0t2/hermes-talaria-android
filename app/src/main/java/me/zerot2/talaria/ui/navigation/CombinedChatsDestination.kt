package me.zerot2.talaria.ui.navigation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import kotlinx.coroutines.Job
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import me.zerot2.talaria.AppContainer
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.DashboardsState
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.SessionState
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.chat.ChatStoreUnavailable
import me.zerot2.talaria.chat.Profile
import me.zerot2.talaria.chat.SearchHit
import me.zerot2.talaria.chat.searchJumpText
import me.zerot2.talaria.chat.SessionPage
import me.zerot2.talaria.chat.SessionRow
import me.zerot2.talaria.ui.CombinedChatsRoute
import me.zerot2.talaria.ui.FilesRoute
import me.zerot2.talaria.ui.ProvidersRoute
import me.zerot2.talaria.ui.TranscriptRoute
import me.zerot2.talaria.ui.chats.ChatSources
import me.zerot2.talaria.ui.chats.chatTitle
import me.zerot2.talaria.ui.components.AppBackButton
import me.zerot2.talaria.ui.components.AppTopBar
import me.zerot2.talaria.ui.theme.Spacing

internal data class CombinedSource(
    val id: String,
    val account: String,
    val name: String,
    val profile: String,
)

internal data class CombinedChat(val source: CombinedSource, val profile: Profile, val row: SessionRow) {
    val route: TranscriptRoute get() =
        TranscriptRoute(row.id, "", profile.name, dashboardId = source.id, dashboardAccount = source.account)
}

internal data class CombinedProfile(val source: CombinedSource, val profile: Profile)
internal data class CombinedResult(
    val chats: List<CombinedChat>,
    val catalogFailures: List<String> = emptyList(),
    val pending: Map<CombinedProfile, Int> = emptyMap(),
    val pageFailures: List<String> = emptyList(),
    val cappedScopes: List<HistorySearchScope> = emptyList(),
    val historySearch: CombinedHistorySearch? = null,
    val profiles: List<Profile> = emptyList(),
) {
    val searchCapped get() = cappedScopes.isNotEmpty()
    val incomplete get() = (catalogFailures + pageFailures).distinct()
}

private suspend fun combinedProfiles(
    sources: List<CombinedSource>,
    profiles: suspend (CombinedSource) -> List<Profile>,
    limit: Semaphore,
): Pair<List<CombinedProfile>, List<String>> = coroutineScope {
    val catalogs = sources.map { source ->
        async { source to limit.withPermit { combinedRead { profiles(source) } } }
    }.awaitAll()
    val targets = catalogs.flatMap { (source, catalog) ->
        val owners = catalog.orEmpty().distinctBy(Profile::name).ifEmpty { listOf(Profile(source.profile)) }
        owners.map { CombinedProfile(source, it) }
    }
    targets to catalogs.filter { it.second == null }.map { it.first.name }
}

internal suspend fun loadCombinedChats(
    sources: List<CombinedSource>,
    profiles: suspend (CombinedSource) -> List<Profile>,
    fetch: suspend (CombinedProfile, Int) -> SessionPage,
): CombinedResult {
    val (targets, failures) = combinedProfiles(sources, profiles, Semaphore(4))
    val initial = CombinedResult(chats = emptyList(), catalogFailures = failures, pending = targets.associateWith { 0 })
    return loadMoreCombinedChats(initial, fetch)
}

internal suspend fun searchCombinedChats(
    sources: List<CombinedSource>,
    profiles: suspend (CombinedSource) -> List<Profile>,
    filters: List<String> = ChatSources.OWN.filter(String::isNotEmpty),
    profile: String? = null,
    find: suspend (CombinedProfile, String) -> List<SearchHit>,
): CombinedResult = coroutineScope {
    val limit = Semaphore(4)
    val (targets, failures) = combinedProfiles(sources, profiles, limit)
    val cap = ChatApi.MAX_SESSION_SEARCH_LIMIT
    val all = filters.joinToString(",")
    val results = targets.filter { profile == null || it.profile.name == profile }.map { owner ->
        async {
            suspend fun search(filter: String) = limit.withPermit { combinedRead { find(owner, filter) } }
            val initial = search(all)
            if (initial == null) {
                CombinedResult(chats = emptyList(), pageFailures = listOf(owner.source.name))
            } else {
                // The basic request is enough for narrow queries. A saturated request can still
                // be expanded through Hermes's documented source filters.
                val pages = if (initial.size >= cap && filters.size > 1) {
                    filters.map { filter -> async { filter to search(filter) } }.awaitAll()
                } else listOf(all to initial)
                val hits = (initial + pages.mapNotNull { it.second }.flatten()).distinctBy(SearchHit::sessionId)
                val incomplete = pages.any { it.second == null }
                val capped = pages.filter { (_, rows) -> rows == null || rows.size >= cap }
                    .map { (filter, _) -> HistorySearchScope(owner, filter) }
                CombinedResult(
                    chats = hits.map { hit ->
                        CombinedChat(owner.source, owner.profile,
                            SessionRow(hit.sessionId, title = hit.title, preview = hit.snippet, lastActive = hit.lastActive, startedAt = hit.started))
                    },
                    pageFailures = if (incomplete) listOf(owner.source.name) else emptyList(),
                    cappedScopes = capped,
                )
            }
        }
    }.awaitAll()
    val capped = results.flatMap(CombinedResult::cappedScopes)
    CombinedResult(
        chats = combinedOrder(results.flatMap(CombinedResult::chats)),
        catalogFailures = failures,
        pageFailures = results.flatMap(CombinedResult::pageFailures),
        cappedScopes = capped,
        historySearch = capped.takeIf { it.isNotEmpty() }?.let { scopes -> CombinedHistorySearch(scopes.map { HistorySearchPosition(it) }) },
        profiles = targets.map(CombinedProfile::profile).distinctBy(Profile::name),
    )
}

internal suspend fun loadMoreCombinedChats(
    previous: CombinedResult,
    fetch: suspend (CombinedProfile, Int) -> SessionPage,
): CombinedResult = coroutineScope {
    val limit = Semaphore(4)
    val pages = previous.pending.map { (owner, offset) ->
        async { owner to limit.withPermit { combinedRead { fetch(owner, offset) } } }
    }.awaitAll()
    val pending = buildMap {
        for ((owner, page) in pages) {
            val offset = previous.pending.getValue(owner)
            val next = offset + ChatApi.SESSION_PAGE_SIZE
            if (page == null) put(owner, offset)
            else if (next < page.total) put(owner, next)
        }
    }
    val added = pages.flatMap { (owner, page) ->
        page?.sessions.orEmpty().map { CombinedChat(owner.source, owner.profile, it) }
    }
    previous.copy(
        chats = combinedOrder(previous.chats + added),
        pending = pending,
        pageFailures = pages.filter { it.second == null }.map { it.first.source.name },
    )
}

internal fun combinedOrder(chats: List<CombinedChat>) =
    chats.distinctBy(CombinedChat::route).sortedByDescending { it.row.lastActive ?: it.row.startedAt }

internal suspend fun <T> combinedRead(read: suspend () -> T): T? = withTimeoutOrNull(8_000) {
    try {
        read()
    } catch (_: HermesException) {
        null
    } catch (_: ChatStoreUnavailable) {
        null
    }
}

internal data class CombinedQuery(
    val sources: List<CombinedSource>,
    val words: String,
    val profile: String? = null,
    val source: String? = null,
    val fixedProfile: String? = null,
)

internal class CombinedInboxModel(private val container: AppContainer) : ViewModel() {
    var query by mutableStateOf<CombinedQuery?>(null)
        private set
    var result by mutableStateOf<CombinedResult?>(null)
        private set
    var loading by mutableStateOf(false)
        private set
    private var job: Job? = null
    var searchingHistory by mutableStateOf(false)
        private set

    fun submit(request: CombinedQuery) {
        if (query == request) return
        query = request
        result = null
        refresh(debounce = request.words.isNotEmpty())
    }

    fun refresh(debounce: Boolean = false) {
        val request = query ?: return
        job?.cancel()
        searchingHistory = false
        loading = true
        job = viewModelScope.launch {
            if (debounce) delay(250)
            val profiles: suspend (CombinedSource) -> List<Profile> = { source ->
                request.fixedProfile?.let { listOf(Profile(it)) } ?: dashboard(source).settings.profiles()
            }
            result = when {
                request.words.isEmpty() -> loadCombinedChats(request.sources, profiles, ::page)
                request.words.length == 1 -> CombinedResult(emptyList())
                else -> searchCombinedChats(request.sources, profiles,
                    filters = request.source?.let(::listOf) ?: if (request.fixedProfile != null) listOf("")
                        else ChatSources.OWN.filter(String::isNotEmpty),
                    profile = request.profile,
                ) { owner, sources ->
                    chatApi(owner).search(request.words, sources = sources, limit = ChatApi.MAX_SESSION_SEARCH_LIMIT)
                }
            }
            loading = false
        }
    }

    fun loadMore() {
        val request = query ?: return
        val previous = result ?: return
        if (loading || request.words.isNotEmpty() || previous.pending.isEmpty()) return
        loading = true
        job = viewModelScope.launch {
            result = loadMoreCombinedChats(previous, ::page)
            loading = false
        }
    }

    fun searchEarlier() {
        val request = query ?: return
        val previous = result ?: return
        if (loading || previous.historySearch?.positions.isNullOrEmpty()) return
        searchingHistory = true
        loading = true
        job = viewModelScope.launch(start = CoroutineStart.LAZY) {
            try {
                result = advanceCombinedHistorySearch(previous, request.words,
                    list = { scope, offset -> chatApi(scope.owner).historySearchSessions(offset, scope.sources, HISTORY_SESSION_PAGE) },
                    messages = { owner, id, offset -> chatApi(owner).historySearchMessages(id, offset, HISTORY_MESSAGE_PAGE) },
                )
            } finally {
                if (job === coroutineContext[Job]) {
                    loading = false
                    searchingHistory = false
                }
            }
        }
        job?.start()
    }

    fun stopHistorySearch() {
        if (!searchingHistory) return
        job?.cancel()
        job = null
        searchingHistory = false
        loading = false
    }

    private fun dashboard(source: CombinedSource) = container.dashboards.byId(source.id)
        ?.takeIf { it.session.accountScope == source.account }
        ?: throw HermesException.SessionExpired()

    private fun chatApi(owner: CombinedProfile) =
        ChatApi(dashboard(owner.source).dashboard) { owner.profile.name.ifEmpty { null } }

    private suspend fun page(owner: CombinedProfile, offset: Int): SessionPage =
        chatApi(owner).sessions(offset, sources = ChatSources.OWN_QUERY)

}

internal fun NavGraphBuilder.combinedChatsDestination(nav: NavHostController, container: AppContainer) {
    composable<CombinedChatsRoute> { entry ->
        val route = entry.toRoute<CombinedChatsRoute>()
        val state by container.dashboards.state.collectAsStateWithLifecycle()
        val ready = state as? DashboardsState.Ready
        val sources = ready?.list.orEmpty().mapNotNull { dash ->
            key(dash.id) {
                val login by dash.session.state.collectAsStateWithLifecycle()
                val signedIn = login as? SessionState.SignedIn
                val record = ready?.records?.get(dash.id)
                val account = dash.session.accountScope
                val matchesRoute = route.dashboardId == null || route.dashboardId == dash.id && route.account == account
                if (matchesRoute && signedIn != null && record != null && account.isNotEmpty()) {
                    CombinedSource(dash.id, account, record.name, signedIn.profile)
                } else null
            }
        }
        if (route.dashboardId != null && ready != null && sources.isEmpty()) {
            CombinedChatUnavailable { nav.popBackStack() }
            return@composable
        }
        CombinedChatsScreen(
            model = viewModel { CombinedInboxModel(container) },
            sources = sources,
            loadingAccounts = ready == null,
            initialWords = route.words,
            fixedProfile = route.profile,
            onBack = { nav.popBackStack() },
            onOpen = { chat, title, query -> nav.navigate(chat.route.copy(title = title, findQuery = query)) },
            onFiles = { chat ->
                nav.navigate(FilesRoute(profile = chat.profile.name, dashboardId = chat.source.id, dashboardAccount = chat.source.account))
            },
            onProviders = { chat ->
                nav.navigate(ProvidersRoute(chat.profile.name, chat.source.id, chat.source.account))
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CombinedChatsScreen(
    model: CombinedInboxModel,
    sources: List<CombinedSource>,
    loadingAccounts: Boolean,
    onBack: () -> Unit,
    onOpen: (CombinedChat, String, String?) -> Unit,
    onFiles: (CombinedChat) -> Unit,
    onProviders: (CombinedChat) -> Unit,
    initialWords: String = "",
    fixedProfile: String? = null,
) {
    var excluded by rememberSaveable(stateSaver = listSaver<List<String>, String>(save = { it }, restore = { it.toList() })) {
        mutableStateOf(emptyList())
    }
    val included = sources.filter { it.id !in excluded }.ifEmpty { sources }
    var words by rememberSaveable { mutableStateOf(initialWords) }
    var profile by rememberSaveable { mutableStateOf<String?>(null) }
    var source by rememberSaveable { mutableStateOf<String?>(null) }
    var refine by rememberSaveable { mutableStateOf(false) }
    val request = if (words.isBlank()) CombinedQuery(included, "", fixedProfile = fixedProfile)
        else CombinedQuery(included, words.trim(), profile, source, fixedProfile)
    LaunchedEffect(model, request) { model.submit(request) }
    LifecycleStartEffect(model) { onStopOrDispose { model.stopHistorySearch() } }
    val current = model.result.takeIf { model.query == request }
    var startHistory by rememberSaveable { mutableStateOf(initialWords.isNotBlank()) }
    LaunchedEffect(current != null, model.loading) {
        if (current != null && !model.loading && startHistory) {
            startHistory = false
            model.searchEarlier()
        }
    }
    var visibleHits by rememberSaveable(request) { mutableIntStateOf(SEARCH_RESULTS_PAGE) }
    val title = stringResource(if (fixedProfile == null) R.string.combined_chats_title else R.string.action_search)
    val untitled = stringResource(R.string.chat_untitled)
    Scaffold(topBar = { AppTopBar(title = { Text(title) }, navigationIcon = { AppBackButton(onBack) }) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(
                value = words, onValueChange = { words = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.medium),
                label = { Text(stringResource(R.string.search_hint)) },
                singleLine = true,
                trailingIcon = if (words.isEmpty()) null else {
                    {
                        IconButton(onClick = { words = "" }) {
                            Icon(painterResource(R.drawable.ic_close), stringResource(R.string.action_close))
                        }
                    }
                },
            )
            if (sources.size > 1) {
                Row(
                    Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Spacing.medium),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.small),
                ) {
                    for (source in sources) {
                        val selected = source in included
                        FilterChip(
                            selected = selected,
                            onClick = {
                                val hidden = sources.filter { it !in included }.map(CombinedSource::id)
                                excluded = if (selected) hidden + source.id else hidden - source.id
                            },
                            enabled = !selected || included.size > 1,
                            label = { Text(source.name) },
                        )
                    }
                }
            }
            if (fixedProfile == null && request.words.isNotEmpty() &&
                (current?.searchCapped == true || refine || profile != null || source != null)) {
                TextButton(onClick = { refine = !refine }, modifier = Modifier.padding(horizontal = Spacing.medium)) {
                    Text(stringResource(R.string.combined_refine_search))
                }
                if (refine) {
                    val all = stringResource(R.string.chat_activity_all)
                    CombinedSearchFilter(stringResource(R.string.profile_title), all, profile,
                        model.result?.profiles.orEmpty().map { it.name to it.label.ifBlank { it.name.ifBlank { all } } }) { profile = it }
                    CombinedSearchFilter(stringResource(R.string.combined_search_source), all, source,
                        ChatSources.OWN.filter(String::isNotEmpty).map { it to ChatSources.name(it) }) { source = it }
                }
            }
            if (loadingAccounts || current == null) {
                CircularProgressIndicator(Modifier.align(Alignment.CenterHorizontally).padding(Spacing.medium))
            } else PullToRefreshBox(isRefreshing = model.loading, onRefresh = { model.refresh() }) {
                val loaded = current
                LazyColumn(Modifier.fillMaxSize()) {
                    if (loaded.incomplete.isNotEmpty()) item {
                        Text(
                            stringResource(R.string.combined_chats_incomplete, loaded.incomplete.joinToString(", ")),
                            Modifier.padding(horizontal = Spacing.medium),
                            color = MaterialTheme.colorScheme.error,
                        )
                        TextButton(onClick = { model.refresh() }) { Text(stringResource(R.string.action_retry)) }
                    }
                    if (loaded.chats.isEmpty()) item {
                        val empty = when {
                            request.words.isEmpty() -> R.string.combined_chats_empty
                            request.words.length == 1 -> R.string.search_prompt
                            else -> R.string.search_empty
                        }
                        Text(stringResource(empty), Modifier.padding(Spacing.medium))
                    }
                    if (loaded.searchCapped) item {
                        Text(stringResource(R.string.combined_search_limit, ChatApi.MAX_SESSION_SEARCH_LIMIT),
                            Modifier.padding(horizontal = Spacing.medium), style = MaterialTheme.typography.bodySmall)
                    }
                    loaded.historySearch?.let { history ->
                        item(key = "older-history-search") {
                            Column(Modifier.padding(horizontal = Spacing.medium)) {
                                if (history.checked > 0 || history.positions.isEmpty()) {
                                    Text(stringResource(R.string.combined_history_checked, history.checked), style = MaterialTheme.typography.bodySmall)
                                }
                                if (history.failures.isNotEmpty()) {
                                    Text(stringResource(R.string.combined_chats_incomplete, history.failures.joinToString(", ")),
                                        color = MaterialTheme.colorScheme.error)
                                }
                                if (history.positions.isNotEmpty()) {
                                    Text(stringResource(R.string.combined_history_help), style = MaterialTheme.typography.bodySmall)
                                    TextButton(
                                        enabled = !model.loading || model.searchingHistory,
                                        onClick = if (model.searchingHistory) model::stopHistorySearch else model::searchEarlier,
                                    ) {
                                        Text(stringResource(if (model.searchingHistory) R.string.combined_history_stop else R.string.combined_history_search))
                                    }
                                }
                            }
                        }
                    }
                    val shown = if (request.words.isEmpty()) loaded.chats else loaded.chats.take(visibleHits)
                    items(shown, key = { ArrayList(listOf(it.source.id, it.source.account, it.profile.name, it.row.id)) }) { chat ->
                        val name = chatTitle(chat.row, untitled)
                        ListItem(
                            modifier = Modifier.clickable { onOpen(chat, name, request.words.takeIf(String::isNotEmpty)?.let { searchJumpText(chat.row.preview, it) }) },
                            supportingContent = {
                                Text(chat.source.name + " · " + chat.profile.label.ifBlank { stringResource(R.string.combined_chats_default_profile) })
                                if (request.words.isNotEmpty() && chat.row.preview.isNotBlank()) {
                                    Text(chat.row.preview, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            },
                            trailingContent = { CombinedChatMenu({ onFiles(chat) }, { onProviders(chat) }) },
                        ) {
                            Text(name, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.surfaceVariant)
                    }
                    if (request.words.isNotEmpty() && shown.size < loaded.chats.size) item {
                        TextButton(onClick = { visibleHits += SEARCH_RESULTS_PAGE }, modifier = Modifier.padding(Spacing.small)) {
                            Text(stringResource(R.string.combined_search_more))
                        }
                    }
                    if (request.words.isEmpty() && loaded.pending.isNotEmpty()) item {
                        TextButton(onClick = model::loadMore, enabled = !model.loading, modifier = Modifier.padding(Spacing.small)) {
                            Text(stringResource(R.string.combined_chats_load_older))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CombinedSearchFilter(label: String, all: String, selected: String?, options: List<Pair<String, String>>, onPick: (String?) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val value = selected?.let { key -> options.firstOrNull { it.first == key }?.second ?: key } ?: all
    Box(Modifier.padding(horizontal = Spacing.medium)) {
        FilterChip(selected != null, { expanded = true }, label = { Text("$label · $value") })
        DropdownMenu(expanded, { expanded = false }) {
            DropdownMenuItem(text = { Text(all) }, onClick = { expanded = false; onPick(null) })
            for ((key, name) in options) {
                DropdownMenuItem(text = { Text(name) }, onClick = { expanded = false; onPick(key) })
            }
        }
    }
}

@Composable
private fun CombinedChatMenu(onFiles: () -> Unit, onProviders: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { Icon(painterResource(R.drawable.ic_more), stringResource(R.string.action_more)) }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.files_title)) }, onClick = { open = false; onFiles() })
            DropdownMenuItem(text = { Text(stringResource(R.string.providers_title)) }, onClick = { open = false; onProviders() })
        }
    }
}

@Composable
internal fun CombinedChatUnavailable(onBack: () -> Unit) {
    Scaffold(topBar = {
        AppTopBar(title = { Text(stringResource(R.string.combined_chats_title)) }, navigationIcon = { AppBackButton(onBack) })
    }) { padding ->
        Text(stringResource(R.string.combined_chat_unavailable), Modifier.padding(padding).padding(Spacing.medium))
    }
}

private const val SEARCH_RESULTS_PAGE = 30
