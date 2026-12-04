package me.zerot2.talaria.ui.components

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.max

/**
 * A row's touch feedback without a ripple: the colour is there as soon as the press registers and
 * fades after release. Quieter than a ripple, for the restrained appearances.
 */
internal class PressHighlight(private val color: Color) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = HighlightNode(interactionSource, color)
    override fun equals(other: Any?) = other is PressHighlight && other.color == color
    override fun hashCode() = color.hashCode()

    private class HighlightNode(private val source: InteractionSource, private val color: Color) : Modifier.Node(), DrawModifierNode {
        private val alpha = Animatable(0f)

        override fun onAttach() {
            coroutineScope.launch {
                source.interactions.collect { interaction ->
                    when (interaction) {
                        is PressInteraction.Press -> launch { alpha.snapTo(1f) }
                        is PressInteraction.Release, is PressInteraction.Cancel -> launch { alpha.animateTo(0f, tween(320)) }
                    }
                }
            }
        }

        override fun ContentDrawScope.draw() {
            if (alpha.value > 0f) drawRect(color, alpha = alpha.value)
            drawContent()
        }
    }
}

/** What lies behind a [BackdropSurface]: the content it blurs, recorded as it is drawn. */
@Stable
internal class Backdrop(internal val layer: GraphicsLayer) {
    internal var origin = Offset.Zero
}

@Composable
internal fun rememberBackdrop(): Backdrop {
    val layer = rememberGraphicsLayer()
    return remember(layer) { Backdrop(layer) }
}

/** Records this content for the [BackdropSurface]s drawn over it, and draws it as usual. */
internal fun Modifier.backdropSource(backdrop: Backdrop) = this
    .onGloballyPositioned { backdrop.origin = it.positionInRoot() }
    .drawWithContent {
        backdrop.layer.record { this@drawWithContent.drawContent() }
        drawLayer(backdrop.layer)
    }

/**
 * A frosted panel: the [backdrop] behind it, blurred over the opaque [base], under a wash of
 * [tint]. Before Android 12, which cannot blur while drawing, the wash is made nearly opaque.
 * It must not lie inside the content recorded for [backdrop].
 */
@Composable
internal fun BackdropSurface(
    backdrop: Backdrop,
    base: Color,
    tint: Color,
    modifier: Modifier = Modifier,
    blur: Dp = 24.dp,
    content: @Composable BoxScope.() -> Unit = {},
) {
    val blurred = rememberGraphicsLayer()
    val position = remember { floatArrayOf(0f, 0f) }
    Box(
        modifier
            .onGloballyPositioned {
                val p = it.positionInRoot()
                position[0] = p.x
                position[1] = p.y
            }
            .drawBehind {
                drawRect(base)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val radius = blur.toPx()
                    blurred.renderEffect = BlurEffect(radius, radius, TileMode.Clamp)
                    blurred.clip = true
                    blurred.record {
                        translate(backdrop.origin.x - position[0], backdrop.origin.y - position[1]) {
                            drawLayer(backdrop.layer)
                        }
                    }
                    drawLayer(blurred)
                    drawRect(tint)
                } else {
                    drawRect(tint.copy(alpha = max(tint.alpha, .96f)))
                }
            },
        content = content,
    )
}
