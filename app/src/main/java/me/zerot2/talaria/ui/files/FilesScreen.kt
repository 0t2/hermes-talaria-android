package me.zerot2.talaria.ui.files

import me.zerot2.talaria.ui.components.launchSafely
import me.zerot2.talaria.ui.theme.Spacing
import me.zerot2.talaria.ui.theme.AppStyle
import me.zerot2.talaria.ops.CopyNotVerified
import me.zerot2.talaria.ops.TooLargeToCarry
import me.zerot2.talaria.ops.copyName
import android.content.ContentResolver
import android.net.Uri
import android.provider.OpenableColumns
import android.text.format.DateUtils
import android.text.format.Formatter
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import me.zerot2.talaria.ui.components.AppListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import me.zerot2.talaria.ui.components.AppBackButton
import me.zerot2.talaria.ui.components.AppTopBar
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.ui.errorText

/** The file browser: a folder of the Hermes host, its files to open, and, where the server allows it, to add and remove. */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun FilesScreen(viewModel: FilesViewModel, onGit: (String) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    // Back returns through the folders opened, then leaves the browser.
    BackHandler(enabled = viewModel.canGoBack) { viewModel.goBack() }
    var adding by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf<Boolean?>(null) } // true = a folder, false = a file
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { picked ->
        viewModel.upload(picked.mapNotNull { uploadSource(context.contentResolver, it) }, context.isMetered())
    }

    Scaffold(
        topBar = {
            AppTopBar(
                title = {
                    Text(
                        text = viewModel.path.trimEnd('/').substringAfterLast('/').ifEmpty { stringResource(R.string.files_title) },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    AppBackButton { if (viewModel.canGoBack) viewModel.goBack() else onBack() }
                },
                actions = {
                    IconButton(onClick = viewModel::goUp, enabled = viewModel.canGoUp) {
                        Icon(painterResource(R.drawable.ic_up), stringResource(R.string.files_up))
                    }
                    TextButton(onClick = { onGit(viewModel.path) }, enabled = viewModel.loaded) { Text(stringResource(R.string.git_workspace)) }
                    if (viewModel.manageable) {
                        Box {
                            IconButton(onClick = { adding = true }, enabled = viewModel.loaded && viewModel.listError == null) {
                                Icon(painterResource(R.drawable.ic_add), stringResource(R.string.files_add))
                            }
                            DropdownMenu(expanded = adding, onDismissRequest = { adding = false }) {
                                DropdownMenuItem(text = { Text(stringResource(R.string.files_new_file)) }, onClick = { adding = false; naming = false })
                                DropdownMenuItem(text = { Text(stringResource(R.string.files_new_folder)) }, onClick = { adding = false; naming = true })
                                DropdownMenuItem(text = { Text(stringResource(R.string.files_upload)) }, onClick = { adding = false; pick.launchSafely(arrayOf("*/*"), context) })
                            }
                        }
                    }
                },
            )
        },
    ) { innerPadding ->
        Column(Modifier.padding(innerPadding)) {
            Text(
                text = viewModel.path,
                modifier = Modifier.padding(horizontal = Spacing.large, vertical = Spacing.extraSmall),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = AppStyle.codeFont,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.StartEllipsis,
            )
            if (viewModel.rows.size > 8 || viewModel.filter.isNotEmpty()) {
                OutlinedTextField(
                    value = viewModel.filter,
                    onValueChange = { viewModel.filter = it },
                    modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.large, vertical = Spacing.extraSmall),
                    placeholder = { Text(stringResource(R.string.files_filter)) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.extraLarge,
                )
            }
            viewModel.transfer?.let { sending ->
                Row(Modifier.fillMaxWidth().padding(horizontal = Spacing.large, vertical = Spacing.extraSmall), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.files_uploading, sending.name) + if (sending.left > 0) pluralStringResource(R.plurals.files_more_waiting, sending.left, sending.left) else "",
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.MiddleEllipsis,
                        )
                        if (sending.total > 0) {
                            LinearProgressIndicator(progress = { (sending.sent.toFloat() / sending.total).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                        } else {
                            LinearProgressIndicator(Modifier.fillMaxWidth())
                        }
                    }
                    TextButton(onClick = viewModel::cancelUpload) { Text(stringResource(R.string.action_cancel)) }
                }
            }
            PullToRefreshBox(isRefreshing = false, onRefresh = viewModel::refresh, modifier = Modifier.fillMaxSize()) {
                val shown = viewModel.shown
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 88.dp)) {
                    when {
                        !viewModel.loaded -> item {
                            Box(Modifier.fillParentMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                        }
                        shown.isEmpty() -> item {
                            Column(
                                modifier = Modifier.fillParentMaxSize().padding(Spacing.roomy),
                                verticalArrangement = Arrangement.spacedBy(Spacing.large, Alignment.CenterVertically),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                Text(
                                    text = viewModel.error?.let { errorText(it) } ?: when {
                                        viewModel.listError == "EACCES" -> stringResource(R.string.files_denied)
                                        viewModel.listError != null -> stringResource(R.string.files_unreadable)
                                        viewModel.filter.isNotBlank() -> stringResource(R.string.files_none_match)
                                        else -> stringResource(R.string.files_empty)
                                    },
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    textAlign = TextAlign.Center,
                                )
                                if (viewModel.error != null) Button(onClick = viewModel::refresh) { Text(stringResource(R.string.action_retry)) }
                            }
                        }
                        else -> items(shown, key = { it.path + "\n" + it.name }) { row -> FileLine(row, viewModel) }
                    }
                }
            }
        }
    }

    viewModel.viewing?.let { path ->
        FileViewer(path, onDismiss = viewModel::closeViewer, onFolder = viewModel::openFolder, onChanged = viewModel::refresh)
    }
    naming?.let { folder ->
        NameDialog(
            title = stringResource(if (folder) R.string.files_new_folder else R.string.files_new_file),
            onDone = { name ->
                naming = null
                if (folder) viewModel.newFolder(name) else viewModel.newFile(name)
            },
            onDismiss = { naming = null },
        )
    }
    viewModel.prompt?.let { asked -> PromptDialog(asked, viewModel) }
    viewModel.actionError?.let { error ->
        AlertDialog(
            onDismissRequest = viewModel::dismissError,
            text = {
                Text(
                    when (error) {
                        is BadFileName -> stringResource(R.string.files_bad_name)
                        is FileNameTaken -> stringResource(R.string.files_name_taken, error.name)
                        is UploadTooLarge -> stringResource(R.string.files_too_large, error.name)
                        is RenameUnsupported -> stringResource(R.string.files_rename_unsupported)
                        is HermesException, is TooLargeToCarry, is CopyNotVerified -> errorText(error)
                        else -> stringResource(R.string.files_action_failed)
                    },
                )
            },
            confirmButton = { TextButton(onClick = viewModel::dismissError) { Text(stringResource(R.string.action_ok)) } },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileLine(row: FileRow, viewModel: FilesViewModel) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var menu by remember { mutableStateOf(false) }
    var carrying by remember { mutableStateOf<Carry?>(null) }
    carrying?.let { kind -> CarryDialog(kind, row, viewModel, onDismiss = { carrying = null }) }
    Box {
        AppListItem(
            modifier = Modifier.combinedClickable(onClick = { viewModel.open(row) }, onLongClick = { menu = true }),
            leadingContent = {
                Icon(
                    painterResource(if (row.isDirectory) R.drawable.ic_folder else R.drawable.ic_file),
                    contentDescription = stringResource(if (row.isDirectory) R.string.files_folder else R.string.files_file),
                    tint = if (row.isDirectory) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            headlineContent = { Text(row.name, maxLines = 1, overflow = TextOverflow.MiddleEllipsis) },
            supportingContent = {
                val details = listOfNotNull(
                    row.linkTo?.let { stringResource(R.string.files_link_to, it) },
                    row.size?.takeIf { !row.isDirectory }?.let { Formatter.formatShortFileSize(context, it) },
                    row.modified?.let { DateUtils.getRelativeTimeSpanString((it * 1000).toLong(), System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString() },
                )
                if (details.isNotEmpty()) Text(details.joinToString(" · "), maxLines = 1, overflow = TextOverflow.Ellipsis)
            },
            trailingContent = {
                IconButton(onClick = { menu = true }) { Icon(painterResource(R.drawable.ic_more), stringResource(R.string.action_more)) }
            },
        )
        Box(Modifier.align(Alignment.TopEnd)) {
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.files_copy_path)) }, onClick = { menu = false; clipboard.setText(AnnotatedString(row.path)) })
                if (viewModel.canRename(row)) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.files_rename)) }, onClick = { menu = false; carrying = Carry.Rename })
                }
                if (viewModel.canCarry(row)) {
                    for ((label, kind) in listOf(R.string.files_move to Carry.Move, R.string.files_copy to Carry.Copy)) {
                        DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = { menu = false; carrying = kind })
                    }
                }
                if (viewModel.manageable && row.hasHostEntry) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.files_delete)) }, onClick = { menu = false; viewModel.askDelete(row) })
                }
            }
        }
    }
}

@Composable
internal fun NameDialog(title: String, onDone: (String) -> Unit, onDismiss: () -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text(stringResource(R.string.files_name)) }) },
        confirmButton = { TextButton(onClick = { onDone(name) }, enabled = name.isNotBlank()) { Text(stringResource(R.string.action_ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
private fun PromptDialog(asked: FilePrompt, viewModel: FilesViewModel) {
    val context = LocalContext.current
    val text = when (asked) {
        is FilePrompt.Delete -> stringResource(if (asked.row.isDirectory) R.string.files_ask_delete_folder else R.string.files_ask_delete, asked.row.name)
        is FilePrompt.DeleteAll -> stringResource(R.string.files_ask_delete_all, asked.row.name)
        is FilePrompt.IsLink -> stringResource(R.string.files_is_link, asked.row.name, asked.row.linkTo.orEmpty())
        is FilePrompt.Replace -> stringResource(R.string.files_ask_replace, asked.target)
        is FilePrompt.Metered -> asked.bytes?.let { stringResource(R.string.files_ask_upload, Formatter.formatShortFileSize(context, it)) }
            ?: stringResource(R.string.files_ask_upload_unknown)
    }
    AlertDialog(
        onDismissRequest = viewModel::dismissPrompt,
        text = { Text(text) },
        confirmButton = {
            when (asked) {
                is FilePrompt.IsLink -> TextButton(onClick = viewModel::dismissPrompt) { Text(stringResource(R.string.action_ok)) }
                is FilePrompt.Replace -> TextButton(onClick = { viewModel.confirm(asked) }) { Text(stringResource(R.string.files_replace)) }
                is FilePrompt.Metered -> TextButton(onClick = { viewModel.confirm(asked) }) { Text(stringResource(R.string.files_upload)) }
                else -> TextButton(onClick = { viewModel.confirm(asked) }) { Text(stringResource(R.string.files_delete)) }
            }
        },
        dismissButton = {
            when (asked) {
                is FilePrompt.IsLink -> Unit
                is FilePrompt.Replace -> Row {
                    TextButton(onClick = viewModel::dismissPrompt) { Text(stringResource(R.string.files_skip)) }
                    TextButton(onClick = { viewModel.keepBoth(asked) }) { Text(stringResource(R.string.files_keep_both)) }
                }
                else -> TextButton(onClick = viewModel::dismissPrompt) { Text(stringResource(R.string.action_cancel)) }
            }
        },
    )
}

/** What a picked document is called and how large it is, with the way to read it. Null when the phone cannot say. */
private fun uploadSource(resolver: ContentResolver, address: Uri): UploadSource? = try {
    var name = address.lastPathSegment?.substringAfterLast('/').orEmpty()
    var size = -1L
    resolver.query(address, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use { row ->
        if (row.moveToFirst()) {
            row.getString(0)?.takeIf { it.isNotBlank() }?.let { name = it }
            if (!row.isNull(1)) size = row.getLong(1)
        }
    }
    UploadSource(name, size, resolver.getType(address) ?: "application/octet-stream") {
        resolver.openInputStream(address) ?: throw java.io.IOException("Cannot read $name")
    }
} catch (_: SecurityException) {
    null
}

/** What is being done to a file or folder. */
private enum class Carry { Rename, Move, Copy }

/**
 * Asks where a file goes. A rename is the server's own where it has one; otherwise, as a move
 * and a copy always are, it is done through the phone, and the dialog says what that costs.
 */
@Composable
private fun CarryDialog(kind: Carry, row: FileRow, viewModel: FilesViewModel, onDismiss: () -> Unit) {
    val here = viewModel.path
    var name by remember { mutableStateOf(if (kind == Carry.Copy) copyName(row.name, viewModel.rows.map { it.name }.toSet()) else row.name) }
    var folder by remember { mutableStateOf(here) }
    AlertDialog(
        onDismissRequest = onDismiss,
        // The menu items end in an ellipsis because they open this dialog; its title does not.
        title = { Text(stringResource(when (kind) { Carry.Rename -> R.string.files_rename_title; Carry.Move -> R.string.files_move_title; Carry.Copy -> R.string.files_copy_title })) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                if (kind == Carry.Move) {
                    OutlinedTextField(folder, { folder = it }, label = { Text(stringResource(R.string.files_move_to)) }, singleLine = true)
                } else {
                    OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.files_name)) }, singleLine = true)
                }
                val about = when {
                    !viewModel.renamesInPlace -> R.string.files_carry_about
                    kind == Carry.Rename -> R.string.files_rename_in_place
                    else -> R.string.files_carry_about_copy_move
                }
                Text(stringResource(about), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (kind == Carry.Rename) viewModel.rename(row, name) else viewModel.carry(row, if (kind == Carry.Move) folder else here, name, keepOriginal = kind == Carry.Copy)
                    onDismiss()
                },
                enabled = if (kind == Carry.Move) folder.isNotBlank() && folder.trim().trimEnd('/') != here.trimEnd('/') else name.isNotBlank() && name.trim() != row.name,
            ) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

