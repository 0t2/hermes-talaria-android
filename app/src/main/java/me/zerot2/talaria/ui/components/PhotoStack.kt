package me.zerot2.talaria.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import me.zerot2.talaria.R
import me.zerot2.talaria.ui.RemoteImage

/** Covers follow gallery order from the leading edge, with the first photo on top. */
@Composable
internal fun PhotoStack(
    paths: List<String>,
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (paths.isEmpty()) return
    if (paths.size == 1) {
        val path = paths.single()
        val label = stringResource(R.string.photo_stack_open, 1, 1, path.substringAfterLast('/'))
        Box(
            modifier.clip(MaterialTheme.shapes.medium).clickable(role = Role.Button) { onOpen(path) }
                .semantics { contentDescription = label }.sizeIn(minWidth = 48.dp, minHeight = 48.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            RemoteImage(path, Modifier.clearAndSetSemantics {}, onClick = null)
        }
        return
    }
    val covers = minOf(paths.size, 3)
    val width = if (covers == 3) 240.dp else 190.dp
    val shape = RoundedCornerShape(13.dp)
    val cardWidth = 120.dp
    val inset = 14.dp
    val step = (width - cardWidth - inset * 2) / (covers - 1)
    BoxWithConstraints(modifier.widthIn(max = width).fillMaxWidth()) {
        val scale = (maxWidth / width).coerceAtMost(1f)
        Box(Modifier.fillMaxWidth().height(187.dp * scale)) {
            for (index in covers - 1 downTo 0) {
                val path = paths[index]
                val x = inset + step * index
                val tilt = 6f * index
                val y = 8 + index * 10
                val label = stringResource(R.string.photo_stack_open, index + 1, paths.size, path.substringAfterLast('/'))
                key(path, index) {
                    Box(Modifier.offset(x * scale, y.dp * scale).size(cardWidth * scale, 147.dp * scale)
                        .rotate(tilt).shadow(2.dp, shape).clip(shape).background(MaterialTheme.colorScheme.surfaceContainer)
                        .border(.5.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                        .clickable(role = Role.Button) { onOpen(path) }.semantics { contentDescription = label }) {
                        RemoteImage(path, Modifier.fillMaxSize().clearAndSetSemantics {}, ContentScale.Crop,
                            previewSide = 147.dp * scale, onClick = null)
                        if (index == 0) {
                            Text(
                                pluralStringResource(R.plurals.photo_stack_more, paths.size - 1, paths.size - 1),
                                Modifier.align(Alignment.BottomCenter).padding(bottom = 6.dp)
                                    .background(Color.Black.copy(alpha = .74f), CircleShape).padding(horizontal = 8.dp, vertical = 2.dp),
                                color = Color.White, style = MaterialTheme.typography.labelMedium, maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}
