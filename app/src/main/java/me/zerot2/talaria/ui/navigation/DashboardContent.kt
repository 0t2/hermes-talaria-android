package me.zerot2.talaria.ui.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import me.zerot2.talaria.AppContainer
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.auth.DashboardsState
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.SessionState
import me.zerot2.talaria.chat.MediaApi
import me.zerot2.talaria.ops.FilesApi
import me.zerot2.talaria.gateway.RpcException
import me.zerot2.talaria.ui.LocalMediaLoader
import me.zerot2.talaria.ui.MediaLoader
import me.zerot2.talaria.ui.components.LocalChatAvatar
import me.zerot2.talaria.ui.components.LocalChatProfile
import me.zerot2.talaria.ui.components.LocalChatProfileTitles
import me.zerot2.talaria.ui.components.LocalChatProfileColors
import me.zerot2.talaria.bots.Bot
import me.zerot2.talaria.bots.ProfileLooks
import me.zerot2.talaria.ui.bots.BOTS_CACHE_KEY
import kotlinx.serialization.builtins.ListSerializer
import me.zerot2.talaria.ui.files.FileAccess
import me.zerot2.talaria.ui.files.LocalFiles

/** A separate chat window stays with its dashboard when the main window switches. */
internal val LocalWindowDashboard = androidx.compose.runtime.staticCompositionLocalOf<Dashboard?> { null }

/** Resolves an explicit route owner while reacting to removal, sign-out and account changes. */
@Composable
internal fun routedDashboard(container: AppContainer, id: String?, account: String?): Dashboard? {
    if (id == null || account.isNullOrEmpty()) return null
    val dashboards by container.dashboards.state.collectAsStateWithLifecycle()
    val dash = (dashboards as? DashboardsState.Ready)?.list?.firstOrNull { it.id == id } ?: return null
    val login by dash.session.state.collectAsStateWithLifecycle()
    return dash.takeIf { login is SessionState.SignedIn && it.session.accountScope == account }
}

/** Bind a destination to the dashboard it opened on, including while it leaves the screen. */
@Composable
internal fun DashboardContent(
    container: AppContainer,
    fixedProfile: String? = null,
    target: Dashboard? = null,
    content: @Composable (Dashboard) -> Unit,
) {
    val dash = target ?: LocalWindowDashboard.current ?: remember { container.active } ?: return
    val session by dash.session.state.collectAsStateWithLifecycle()
    val signedIn = session as? SessionState.SignedIn ?: return
    val selected = fixedProfile ?: signedIn.profile
    val profile = selected.ifEmpty { null }
    val scope = dash.session.dataScope(selected)
    val files = remember(dash, scope) { FileAccess(FilesApi(dash.dashboard) { profile }, dash.fileCache, scope) }
    val media = remember(dash, scope) { MediaLoader(MediaApi(dash.dashboard) { profile }) }
    // The bots' colours with no request of their own: as the chat screens last read them, else as
    // the Bots tab last cached its roster. Chat screens provide a fresh read over this.
    val account = dash.session.accountScope
    val colors by key(dash, account) {
        produceState(initialValue = dash.avatars.cachedLooks(account).colors) {
            if (value.isNotEmpty() || account.isEmpty()) return@produceState
            val roster = dash.cache.read(dash.session.dataScope, BOTS_CACHE_KEY, ListSerializer(Bot.serializer()))
            if (roster != null) value = ProfileLooks.of(roster).colors
        }
    }
    CompositionLocalProvider(
        LocalWindowDashboard provides dash, LocalMediaLoader provides media, LocalFiles provides files,
        LocalChatProfileColors provides colors,
    ) { content(dash) }
}

/** Resolve the owner once per visible chat screen or workspace, including its list and detail panes. */
@Composable
internal fun ChatDashboardContent(
    container: AppContainer,
    profile: String,
    target: Dashboard? = null,
    content: @Composable (Dashboard) -> Unit,
) {
    DashboardContent(container, fixedProfile = profile.takeIf { target != null }, target = target) { dash ->
        val account = dash.session.accountScope
        val named = profile.takeUnless { it.isBlank() || it.equals("current", ignoreCase = true) }
        var resolved by remember(dash, account, named) { mutableStateOf(named ?: dash.avatars.cachedOwner(account).orEmpty()) }
        val owner = LocalLifecycleOwner.current
        val portrait by key(dash, account, named) {
            produceState<ImageBitmap?>(initialValue = dash.avatars.cached(account, resolved), owner) {
                if (account.isEmpty()) return@produceState
                owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    try {
                        val name = named ?: dash.settings.ownProfile().also { dash.avatars.rememberOwner(account, it) }
                        resolved = name
                        value = dash.avatars.cached(account, name)
                        if (name.isNotBlank()) value = dash.avatars.refresh(account, name)
                    } catch (_: HermesException) {
                        // Keep the last portrait of this profile while the dashboard is unavailable.
                    } catch (_: RpcException) {
                        // An avatar lookup must not interrupt the conversation.
                    }
                }
            }
        }
        val looks by key(dash, account) {
            produceState(initialValue = dash.avatars.cachedLooks(account), owner) {
                if (account.isEmpty()) return@produceState
                owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                    try {
                        value = dash.avatars.refreshLooks(account)
                    } catch (_: HermesException) {
                        // Keep the names and colours last read; a portrait falls back to the profile's own name.
                    } catch (_: RpcException) {
                    }
                }
            }
        }
        // Colours read here win; until then, those the outer dashboard content found.
        val colors = looks.colors.takeIf { looks.titles.isNotEmpty() } ?: LocalChatProfileColors.current
        CompositionLocalProvider(
            LocalChatAvatar provides portrait,
            LocalChatProfile provides resolved,
            LocalChatProfileTitles provides looks.titles,
            LocalChatProfileColors provides colors,
        ) { content(dash) }
    }
}
