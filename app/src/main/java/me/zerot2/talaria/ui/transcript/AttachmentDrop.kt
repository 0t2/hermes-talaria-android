package me.zerot2.talaria.ui.transcript

import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.border
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job

internal class AttachmentSlotsFull : Exception()
internal class AttachmentUnreadable : Exception()

@Composable
internal fun Modifier.attachmentDropTarget(onDrop: ((List<String>) -> Job?)?): Modifier {
    val activity = LocalActivity.current ?: return this
    if (onDrop == null) return this
    val import by rememberUpdatedState(onDrop)
    var highlighted by remember { mutableStateOf(false) }
    val target = remember(activity) {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) { highlighted = true }
            override fun onExited(event: DragAndDropEvent) { highlighted = false }
            override fun onEnded(event: DragAndDropEvent) { highlighted = false }

            override fun onDrop(event: DragAndDropEvent): Boolean {
                highlighted = false
                val androidEvent = event.toAndroidDragEvent()
                val data = androidEvent.clipData ?: return false
                val uris = (0 until minOf(data.itemCount, 32)).mapNotNull { index ->
                    data.getItemAt(index).uri?.takeIf { it.scheme == "content" }?.toString()
                }.distinct()
                if (uris.isEmpty()) return false
                val permission = activity.requestDragAndDropPermissions(androidEvent)
                val job = import(uris)
                if (job == null) permission?.release()
                else job.invokeOnCompletion { permission?.release() }
                return job != null
            }
        }
    }
    val outline = if (highlighted) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, MaterialTheme.shapes.large) else Modifier
    return dragAndDropTarget(shouldStartDragAndDrop = { true }, target = target).then(outline)
}
