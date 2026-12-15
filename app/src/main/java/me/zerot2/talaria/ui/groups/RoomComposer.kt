package me.zerot2.talaria.ui.groups

import me.zerot2.talaria.ui.components.launchSafely
import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.io.ByteArrayOutputStream
import java.io.IOException
import me.zerot2.talaria.R
import me.zerot2.talaria.groups.GroupState
import me.zerot2.talaria.groups.MAX_ROOM_FILE_BYTES
import me.zerot2.talaria.groups.Member
import me.zerot2.talaria.ui.theme.AppAppearance
import me.zerot2.talaria.ui.theme.LocalAppearance
import me.zerot2.talaria.ui.theme.Spacing
import me.zerot2.talaria.ui.transcript.InlineDraftField
import me.zerot2.talaria.ui.transcript.ComposerActionButton
import me.zerot2.talaria.ui.transcript.ComposerFrame
import me.zerot2.talaria.ui.transcript.attachmentDropTarget

@Composable
internal fun Composer(viewModel: GroupViewModel, state: GroupState, members: List<Member>) {
    viewModel.replyTo?.let { reply ->
        InputChip(
            selected = true,
            onClick = { viewModel.replyTo = null },
            label = { Text(stringResource(R.string.group_replying_to, reply.author.ifBlank { stringResource(R.string.group_you) }), maxLines = 1) },
            trailingIcon = { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.action_cancel), Modifier.size(16.dp)) },
        )
    }
    val context = LocalContext.current
    val canAttach = state.canSend && !viewModel.busy && !viewModel.importingFiles && state.can("groups.attachment.upload")
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { picked ->
        viewModel.importFiles(context.contentResolver, picked)
    }
    val dropTarget = Modifier.attachmentDropTarget(if (canAttach) {
        { uris -> viewModel.importFiles(context.contentResolver, uris.map(Uri::parse)) }
    } else null)
    if (viewModel.importingFiles) Text(stringResource(R.string.room_attachments_preparing), style = MaterialTheme.typography.bodySmall)
    if (viewModel.files.isNotEmpty()) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
            for (file in viewModel.files) {
                InputChip(
                    selected = false,
                    onClick = { viewModel.removeFile(file) },
                    label = { Text(file.name, Modifier.widthIn(max = 180.dp), maxLines = 1, overflow = TextOverflow.MiddleEllipsis) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_file), null, Modifier.size(18.dp)) },
                    trailingIcon = { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.action_remove_file), Modifier.size(16.dp)) },
                )
            }
        }
    }
    val appearance = LocalAppearance.current
    val unified = appearance == AppAppearance.Classic
    val localEnv = me.zerot2.talaria.ui.transcript.environmentCommand(viewModel.draft) != null
    if (localEnv) Text(stringResource(R.string.environment_single))
    val slash = !localEnv && state.canSend && !viewModel.busy && viewModel.draft.trimStart().startsWith("/")
    // Without a name in the message, every member answers.
    val hint = stringResource(if (members.isEmpty()) R.string.composer_hint else R.string.group_composer_hint)
    ComposerFrame(unified, modifier = dropTarget) {
        if (state.can("groups.attachment.upload")) {
            IconButton(onClick = { pick.launchSafely(arrayOf("*/*"), context) }, enabled = canAttach, modifier = Modifier.size(if (unified) 48.dp else 52.dp)) {
                Icon(painterResource(R.drawable.ic_add), stringResource(R.string.action_attach))
            }
        }
        if (unified) {
            InlineDraftField(viewModel.draft, { viewModel.draft = it }, hint,
                Modifier.weight(1f).padding(start = if (state.can("groups.attachment.upload")) 0.dp else Spacing.medium))
        } else {
            OutlinedTextField(
                value = viewModel.draft,
                onValueChange = { viewModel.draft = it },
                modifier = Modifier.weight(1f),
                placeholder = { Text(hint) },
                supportingText = if (slash) { { Text(stringResource(R.string.room_slash_literal)) } } else null,
                maxLines = 6,
                shape = MaterialTheme.shapes.extraLarge,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
        }
        ComposerActionButton(
            unified = unified,
            stop = false,
            onClick = viewModel::send,
            enabled = !localEnv && state.canSend && !viewModel.busy && !viewModel.importingFiles && (viewModel.draft.isNotBlank() || viewModel.files.isNotEmpty()),
        )
    }
    if (unified && slash) {
        Text(stringResource(R.string.room_slash_literal), modifier = Modifier.padding(horizontal = Spacing.medium),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Reads a picked or dropped document up to the room's per-file limit. */
internal fun roomFile(resolver: ContentResolver, address: Uri): RoomFile? {
    return try {
        var name = address.lastPathSegment?.substringAfterLast('/').orEmpty()
        resolver.query(address, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { row ->
            if (row.moveToFirst()) row.getString(0)?.takeIf { it.isNotBlank() }?.let { name = it }
        }
        name = name.ifEmpty { "file" }
        val read = ByteArrayOutputStream()
        val stream = resolver.openInputStream(address) ?: return null
        stream.use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                if (read.size().toLong() + count > MAX_ROOM_FILE_BYTES) throw RoomFileTooLarge(name)
                read.write(buffer, 0, count)
            }
        }
        RoomFile(name, resolver.getType(address) ?: "application/octet-stream", read.toByteArray())
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }
}
