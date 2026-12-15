package me.zerot2.talaria.ui.transcript

import me.zerot2.talaria.ui.theme.Spacing
import android.text.format.Formatter
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import me.zerot2.talaria.ui.components.AppListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import me.zerot2.talaria.ui.components.AppBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.chat.Artifact
import me.zerot2.talaria.chat.ArtifactSource
import me.zerot2.talaria.ops.parentOf
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.ui.files.LocalFiles

/** What a chat holds besides talk, while its sheet is open. */
data class ArtifactsState(
    val items: List<Artifact> = emptyList(),
    val loading: Boolean = true,
    val error: Throwable? = null,
    /** The chat is longer than what was read: its oldest messages were not looked at. */
    val partial: Boolean = false,
)

private enum class Kind(val label: Int) { All(R.string.artifacts_all), Pictures(R.string.artifacts_pictures), Files(R.string.artifacts_files), Links(R.string.artifacts_links) }

/**
 * "Files in this chat": the files the chat was sent, the ones the agent wrote and sent back,
 * the pages it drew, and the links in its replies, newest first. Worked out on the phone from
 * the chat's stored messages; a stock Hermes keeps no such list.
 *
 * @param sessionId the chat, so that a relative path means its folder
 * @param holds whether the message with this row id is among those on screen, to be scrolled to
 * @param onFolder opens the file browser at a folder; null where there is no browser to go to
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ArtifactsSheet(
    state: ArtifactsState,
    sessionId: String?,
    holds: (rowId: Long) -> Boolean,
    onOpen: (path: String) -> Unit,
    onReveal: (rowId: Long) -> Unit,
    onFolder: ((path: String) -> Unit)?,
    onDismiss: () -> Unit,
) {
    var kind by remember { mutableStateOf(Kind.All) }
    var query by remember(sessionId) { mutableStateOf("") }
    val links = LocalUriHandler.current
    AppBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(bottom = Spacing.large)) {
            Text(stringResource(R.string.artifacts_title), Modifier.padding(horizontal = Spacing.sheetInset), style = MaterialTheme.typography.titleMedium)
            if (state.items.isNotEmpty()) {
                androidx.compose.material3.OutlinedTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    label = { Text(stringResource(R.string.work_find)) },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.sheetInset),
                )
            }
            FlowRow(Modifier.padding(horizontal = Spacing.large, vertical = Spacing.small), horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                Kind.entries.forEach { FilterChip(selected = kind == it, onClick = { kind = it }, label = { Text(stringResource(it.label)) }) }
            }
            val term = query.trim()
            val shown = state.items.filter {
                if (!it.target.contains(term, ignoreCase = true)) return@filter false
                when (kind) {
                    Kind.All -> true
                    Kind.Pictures -> it.isPicture
                    Kind.Files -> !it.isLink && !it.isPicture
                    Kind.Links -> it.isLink
                }
            }
            when {
                state.loading -> Box(Modifier.fillMaxWidth().padding(40.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                state.error != null -> Note(errorText(state.error))
                shown.isEmpty() -> {
                    Note(stringResource(R.string.artifacts_none))
                    if (state.partial) Note(stringResource(R.string.artifacts_partial))
                }
                else -> LazyColumn {
                    items(shown, key = { it.target }) { item ->
                        ArtifactLine(
                            item = item,
                            sessionId = sessionId,
                            onOpen = { if (item.isLink) links.openUri(item.target) else onOpen(item.target) },
                            onReveal = if (holds(item.rowId)) { { onReveal(item.rowId) } } else null,
                            // Only a path that says where it is can be shown in its folder.
                            onFolder = if (onFolder != null && !item.isLink && item.target.startsWith("/")) parentOf(item.target)?.let { { onFolder(it) } } else null,
                        )
                    }
                    if (state.partial) item { Note(stringResource(R.string.artifacts_partial)) }
                }
            }
        }
    }
}

@Composable
private fun ArtifactLine(item: Artifact, sessionId: String?, onOpen: () -> Unit, onReveal: (() -> Unit)?, onFolder: (() -> Unit)?) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val files = LocalFiles.current
    var menu by remember { mutableStateOf(false) }
    // null = not known yet, -1 = not on the server any more, else the size.
    val size by produceState<Long?>(null, item.target, sessionId) {
        if (item.isLink || files == null) return@produceState
        value = try {
            files.api.info(item.target, sessionId).size
        } catch (e: HermesException.Server) {
            if (e.status == 404) -1L else null
        } catch (_: HermesException) {
            null
        }
    }
    val gone = size == -1L
    val source = stringResource(
        when (item.source) {
            ArtifactSource.Sent -> R.string.artifacts_sent
            ArtifactSource.Page -> R.string.artifacts_page
            ArtifactSource.Written -> R.string.artifacts_written
            ArtifactSource.Attached -> R.string.artifacts_attached
            ArtifactSource.Link -> R.string.artifacts_link
        },
    )
    AppListItem(
        modifier = Modifier.clickable(enabled = !gone, onClick = onOpen),
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
        leadingContent = {
            Icon(
                painterResource(if (item.isPicture) R.drawable.ic_image else R.drawable.ic_file),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (gone) 0.4f else 1f),
            )
        },
        headlineContent = {
            Text(item.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis, color = MaterialTheme.colorScheme.onSurface.copy(alpha = if (gone) 0.5f else 1f))
        },
        supportingContent = {
            val more = when {
                gone -> stringResource(R.string.artifacts_gone)
                (size ?: 0) > 0 -> Formatter.formatShortFileSize(context, size!!)
                else -> null
            }
            Text(listOfNotNull(source, more).joinToString(" · "), maxLines = 1)
        },
        trailingContent = {
            Box {
                IconButton(onClick = { menu = true }) { Icon(painterResource(R.drawable.ic_more), stringResource(R.string.action_more)) }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    if (onReveal != null) DropdownMenuItem(text = { Text(stringResource(R.string.artifacts_show_in_chat)) }, onClick = { menu = false; onReveal() })
                    if (onFolder != null) DropdownMenuItem(text = { Text(stringResource(R.string.artifacts_show_in_folder)) }, onClick = { menu = false; onFolder() })
                    DropdownMenuItem(
                        text = { Text(stringResource(if (item.isLink) R.string.artifacts_copy_link else R.string.files_copy_path)) },
                        onClick = {
                            menu = false
                            clipboard.setText(AnnotatedString(item.target))
                        },
                    )
                }
            }
        },
    )
}

@Composable
private fun Note(text: String) {
    Text(text, Modifier.fillMaxWidth().padding(horizontal = Spacing.sheetInset, vertical = Spacing.extraLarge), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
