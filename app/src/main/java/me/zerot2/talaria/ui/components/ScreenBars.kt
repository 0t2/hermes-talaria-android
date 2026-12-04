package me.zerot2.talaria.ui.components

import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import me.zerot2.talaria.R

/** Common toolbar used by feature, search and selection screens. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AppTopBar(
    title: @Composable () -> Unit,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
) {
    TopAppBar(
        title = title, navigationIcon = navigationIcon, actions = actions,
        colors = TopAppBarDefaults.topAppBarColors(),
    )
}

/**
 * The way back from a top-level screen, where there is one: in the minimal interface those screens
 * are opened from the side panel, over the conversation.
 */
internal val LocalTabBack = compositionLocalOf<(() -> Unit)?> { null }

/** The bar of a top-level tab: a title a size larger than a page's, and no way back but [LocalTabBack]. */
@Composable
internal fun TabBar(title: String, actions: @Composable RowScope.() -> Unit = {}) {
    val back = LocalTabBack.current
    AppTopBar(
        title = { AppBarTitle(title, MaterialTheme.typography.headlineSmall) },
        navigationIcon = { back?.let { AppBackButton(it) } },
        actions = actions,
    )
}

/** Let the Material bar grow with its title at larger font scales. */
@Composable
internal fun AppBarTitle(title: String, style: TextStyle = LocalTextStyle.current) {
    Text(
        title,
        style = style,
        maxLines = 4,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
internal fun AppBackButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(painterResource(R.drawable.ic_arrow_back), stringResource(R.string.action_back))
    }
}

@Composable
internal fun BackBar(title: String, onBack: () -> Unit, actions: @Composable () -> Unit = {}) {
    AppTopBar(
        title = { AppBarTitle(title) },
        navigationIcon = {
            AppBackButton(onBack)
        },
        actions = { actions() },
    )
}

/** Opens the side panel of the minimal interface. */
@Composable
internal fun MenuButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(painterResource(R.drawable.ic_menu), stringResource(R.string.minimal_menu))
    }
}

/** Talks to the bot out loud, on the Voice screen. */
@Composable
internal fun CallButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(painterResource(R.drawable.ic_voice_call), stringResource(R.string.minimal_call))
    }
}
