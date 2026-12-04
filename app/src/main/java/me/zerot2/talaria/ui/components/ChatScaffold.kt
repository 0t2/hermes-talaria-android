package me.zerot2.talaria.ui.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp


/** Keep a single composition for the input and pending cards as the hinge or keyboard moves. */
@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
internal fun ChatScaffold(
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.background,
    contentColor: Color = contentColorFor(containerColor),
    hinge: Rect? = currentWindowAdaptiveInfoV2().windowPosture.hingeList.firstOrNull {
        !it.isVertical && (!it.isFlat || it.isSeparating || it.isOccluding)
    }?.bounds,
    topBar: @Composable () -> Unit,
    bottomBar: @Composable () -> Unit,
    content: @Composable (PaddingValues) -> Unit,
) {
    var top by remember { mutableFloatStateOf(0f) }
    val density = LocalDensity.current
    val scroll = rememberScrollState()
    BoxWithConstraints(modifier.fillMaxSize()
        .onGloballyPositioned { top = it.positionInWindow().y }) {
        val start = with(density) { ((hinge?.top ?: 0f) - top).toDp() }
        val end = with(density) { ((hinge?.bottom ?: 0f) - top).toDp() }
        val insets = WindowInsets.ime.union(WindowInsets.navigationBars)
        val obscured = with(density) { insets.getBottom(this).toDp() }
        val tabletop = hinge != null && start > 64.dp && maxHeight - end - obscured >= 72.dp
        val dock = if (tabletop) Modifier.fillMaxWidth().height(maxHeight - start)
            .padding(top = end - start).windowInsetsPadding(insets).verticalScroll(scroll) else Modifier
        Scaffold(containerColor = containerColor, contentColor = contentColor, topBar = topBar,
            bottomBar = { Box(dock) { bottomBar() } },
        ) { padding ->
            Box(Modifier.fillMaxSize()) { content(padding) }
        }
    }
}
