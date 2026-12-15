package me.zerot2.talaria.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import me.zerot2.talaria.R
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavHostController
import androidx.navigation.compose.composable
import androidx.navigation.toRoute
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import me.zerot2.talaria.AppContainer
import me.zerot2.talaria.auth.ConnectLink
import me.zerot2.talaria.auth.FoundLink
import me.zerot2.talaria.auth.DashboardsState
import me.zerot2.talaria.ui.DashboardsRoute
import me.zerot2.talaria.ui.SignInRoute
import me.zerot2.talaria.ui.dashboards.DashboardsScreen
import me.zerot2.talaria.ui.dashboards.HeadersSheet
import me.zerot2.talaria.net.ServerAddress
import me.zerot2.talaria.ui.signin.ConnectGuide
import me.zerot2.talaria.ui.signin.ConnectRequest
import me.zerot2.talaria.ui.signin.GoogleCodeScanner
import me.zerot2.talaria.ui.signin.SignInFooter
import me.zerot2.talaria.ui.signin.SignInScreen
import me.zerot2.talaria.ui.signin.SignInViewModel

@Composable
internal fun SignInDestination(
    navController: NavHostController,
    container: AppContainer,
    ready: DashboardsState.Ready,
    entry: NavBackStackEntry,
    expired: Boolean,
    filling: ConnectLink?,
    onFilled: () -> Unit,
    onConnect: (ConnectRequest) -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val scanner = remember(context) { GoogleCodeScanner(context) }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val into = remember { entry.toRoute<SignInRoute>().into?.let(container.dashboards::record) }
    // Pushed on top of something: adding a dashboard, with a way back.
    val pushed = navController.previousBackStackEntry != null
    val form = viewModel { SignInViewModel(container.dashboards, into) }
    // Signing out clears the authenticated stack. Back must choose a dashboard, never reopen a chat.
    val chooseSaved = !pushed && into != null
    fun showSaved() {
        scope.launch { container.dashboards.activate(null) }
    }
    BackHandler(enabled = chooseSaved) { showSaved() }
    var editingHeaders by remember { mutableStateOf(false) }
    // A scan or paste that found nothing to connect to says so for a moment, rather than doing nothing at all.
    var missed by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(missed) {
        if (missed != null) {
            delay(5_000)
            missed = null
        }
    }
    var guide by rememberSaveable { mutableStateOf(false) }
    if (guide) ConnectGuide(onDismiss = { guide = false })
    if (editingHeaders) {
        val owner = remember { ServerAddress.parseOrNull(form.address) }
        HeadersSheet(
            initial = form.headers,
            address = owner,
            onSave = {
                form.saveHeaders(owner, it)
                editingHeaders = false
            },
            onDismiss = { editingHeaders = false },
        )
    }
    // What a confirmed link said goes into the form once. With a password (a scanned code) that is the sign-in.
    LaunchedEffect(filling) {
        val link = filling ?: return@LaunchedEffect
        if (into != null) return@LaunchedEffect
        onFilled()
        form.fill(link)
        if (link.password != null) form.submit()
    }
    SignInScreen(
        viewModel = form,
        sessionExpired = form.reconnecting && expired,
        onBack = when {
            pushed -> ({
                navController.popBackStack()
                Unit
            })
            chooseSaved -> ::showSaved
            else -> null
        },
        onAddDashboard = if (into != null) ({ navController.navigate(SignInRoute()) }) else null,
        onScan = if (into == null && scanner.available) {
            {
                missed = null
                container.appLock.expectReturn()
                scope.launch {
                    try {
                        // Null when the scan was cancelled: nothing to say then.
                        val code = scanner.scan() ?: return@launch
                        val link = ConnectLink.read(code)
                        if (link == null) missed = R.string.connect_scan_not_link else onConnect(ConnectRequest(link))
                    } finally {
                        container.appLock.finishExpectedReturn()
                    }
                }
            }
        } else {
            null
        },
        onPaste = if (into == null) {
            {
                missed = null
                scope.launch {
                    val clip = clipboard.getClipEntry()?.clipData
                    val text = clip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString().orEmpty()
                    // Copied text may say more than the link: a sentence from a chat naming the address, say.
                    when (val found = ConnectLink.findIn(text)) {
                        is FoundLink.One -> onConnect(ConnectRequest(found.link.withoutPassword(), passwordDropped = found.link.password != null))
                        FoundLink.Several -> missed = R.string.connect_paste_several
                        FoundLink.None -> missed = R.string.connect_paste_nothing
                    }
                }
            }
        } else {
            null
        },
        missed = missed?.let { stringResource(it) },
        note = if (!form.reconnecting && form.headers.isNotEmpty()) stringResource(R.string.headers_browser_note) else null,
        footer = {
            SignInFooter(
                headerCount = form.headers.size,
                onGuide = if (!form.reconnecting) ({ guide = true }) else null,
                onHeaders = if (!form.reconnecting) ({ editingHeaders = true }) else null,
                onDashboards = if (!pushed && ready.list.isNotEmpty()) ({ navController.navigate(DashboardsRoute) }) else null,
            )
        },
    )
}

internal fun NavGraphBuilder.dashboardsDestination(
    navController: NavHostController,
    container: AppContainer,
    ready: DashboardsState.Ready,
) {
    composable<DashboardsRoute> {
        val pushed = navController.previousBackStackEntry != null
        DashboardsScreen(
            dashboards = container.dashboards,
            preferences = container.preferences,
            appScope = container.appScope,
            // Picking the one already shown changes nothing: back to where the user was.
            onPicked = { id -> if (id == ready.activeId && pushed) navController.popBackStack() },
            onAdd = { navController.navigate(SignInRoute()) },
            onBack = if (pushed) {
                { navController.popBackStack() }
            } else {
                null
            },
        )
    }
}
