package me.zerot2.talaria.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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

/** Keep the gallery in reading order. A third photo shares the trailing column with the second. */
@Composable
internal fun PhotoGrid(paths: List<String>, onOpen: (String) -> Unit) {
    if (paths.isEmpty()) return
    @Composable
    fun tile(index: Int, modifier: Modifier) {
        val path = paths[index]
        val label = stringResource(R.string.photo_stack_open, index + 1, paths.size, path.substringAfterLast('/'))
        key(path, index) {
            Box(modifier.clip(MaterialTheme.shapes.medium)
                .background(MaterialTheme.colorScheme.surfaceContainer)
                .clickable(role = Role.Button) { onOpen(path) }
                .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
                // Leave room for power-of-two downsampling and portrait crops on dense screens.
                val single = paths.size == 1
                RemoteImage(path, if (single) Modifier.clearAndSetSemantics {} else Modifier.fillMaxSize().clearAndSetSemantics {},
                    if (single) ContentScale.Fit else ContentScale.Crop,
                    previewSide = if (single) 640.dp else 480.dp, onClick = null)
                if (index == 3 && paths.size > 4) {
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .5f)), contentAlignment = Alignment.Center) {
                        Text(pluralStringResource(R.plurals.photo_stack_more, paths.size - 4, paths.size - 4),
                            color = Color.White, style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }
    val gap = Arrangement.spacedBy(4.dp)
    if (paths.size == 1) {
        tile(0, Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp))
    } else {
        BoxWithConstraints(Modifier.widthIn(max = 400.dp).fillMaxWidth()) {
            val height = maxWidth * when (paths.size) { 2 -> .62f; 3 -> .74f; else -> .86f }
            Column(Modifier.height(height), verticalArrangement = gap) {
                Row(Modifier.weight(1f), horizontalArrangement = gap) {
                    tile(0, Modifier.weight(if (paths.size == 3) 1.5f else 1f).fillMaxHeight())
                    if (paths.size == 3) {
                        Column(Modifier.weight(1f), verticalArrangement = gap) {
                            tile(1, Modifier.weight(1f).fillMaxWidth())
                            tile(2, Modifier.weight(1f).fillMaxWidth())
                        }
                    } else tile(1, Modifier.weight(1f).fillMaxHeight())
                }
                if (paths.size >= 4) Row(Modifier.weight(1f), horizontalArrangement = gap) {
                    tile(2, Modifier.weight(1f).fillMaxHeight())
                    tile(3, Modifier.weight(1f).fillMaxHeight())
                }
            }
        }
    }
}
