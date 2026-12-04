package me.zerot2.talaria.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.progressSemantics
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import me.zerot2.talaria.ui.theme.Spacing

/**
 * A list that is still on its way, drawn as the rows it will hold: two lines each, after a portrait where [leading] gives one,
 * breathing slowly. It fills what [modifier] gives it and no more, and is read out as something loading.
 *
 * @param leading the size of what stands at the start of a row; nothing stands there where it is zero
 */
@Composable
internal fun SkeletonRows(modifier: Modifier = Modifier, leading: Dp = 0.dp) {
    val breath = rememberInfiniteTransition(label = "Skeleton")
    val alpha by breath.animateFloat(.45f, 1f, infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "Breath")
    val fill = MaterialTheme.colorScheme.surfaceContainerHighest
    val bar = MaterialTheme.shapes.extraSmall
    val portrait = CircleShape
    // More rows than any screen is tall, cut off where the list ends: nothing to scroll to while it loads.
    Box(modifier.clipToBounds().progressSemantics()) {
        // The alpha is read while drawing only, so the breathing redraws the rows without composing them again.
        Column(Modifier.wrapContentHeight(Alignment.Top, unbounded = true).graphicsLayer { this.alpha = alpha }) {
            repeat(14) { row ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = Spacing.large, vertical = Spacing.medium),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.large), verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (leading > 0.dp) Spacer(Modifier.size(leading).background(fill, portrait))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                        // Lines of different lengths, as titles and previews are.
                        Spacer(Modifier.fillMaxWidth(listOf(.55f, .7f, .45f)[row % 3]).height(14.dp).background(fill, bar))
                        Spacer(Modifier.fillMaxWidth(if (row % 2 == 0) .85f else .65f).height(11.dp).background(fill, bar))
                    }
                }
            }
        }
    }
}

/**
 * One line of text still on its way, in a row whose other text is there: as tall as a line of the
 * text around it, so that the row does not change height when the words arrive, and [fraction] as wide.
 */
@Composable
internal fun PlaceholderLine(fraction: Float, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth(fraction).clearAndSetSemantics {}, contentAlignment = Alignment.CenterStart) {
        Text(" ", maxLines = 1)
        Spacer(Modifier.matchParentSize().padding(vertical = 3.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, MaterialTheme.shapes.extraSmall))
    }
}
