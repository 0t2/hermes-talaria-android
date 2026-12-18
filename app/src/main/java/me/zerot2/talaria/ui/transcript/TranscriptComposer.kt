package me.zerot2.talaria.ui.transcript

import me.zerot2.talaria.ui.theme.look
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.BorderStroke
import android.content.res.Configuration
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import me.zerot2.talaria.ui.components.AppBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.zerot2.talaria.R
import me.zerot2.talaria.chat.Link
import me.zerot2.talaria.chat.SendMode
import me.zerot2.talaria.chat.SlashCommand
import me.zerot2.talaria.ui.components.AppTopBar
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.ui.theme.AppStyle
import me.zerot2.talaria.ui.theme.AppAppearance
import me.zerot2.talaria.ui.theme.ClassicFinish
import me.zerot2.talaria.ui.theme.LocalAppearance
import me.zerot2.talaria.ui.theme.Spacing

/** The top bar while find in chat is open: what is looked for, which match of how many, and the way to the next. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun FindBar(
    find: FindState,
    /** Which match is shown, counted from the oldest; -1 when there is none. */
    position: Int,
    count: Int,
    onQuery: (String) -> Unit,
    onOlder: () -> Unit,
    onNewer: () -> Unit,
    onClose: () -> Unit,
) {
    val field = remember { FocusRequester() }
    LaunchedEffect(Unit) { if (find.focusField) field.requestFocus() }
    AppTopBar(
        title = {
            TextField(
                value = find.query,
                onValueChange = onQuery,
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(field),
                placeholder = { Text(stringResource(R.string.find_action), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyLarge,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                colors = TextFieldDefaults.colors(
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    focusedIndicatorColor = Color.Transparent,
                    unfocusedIndicatorColor = Color.Transparent,
                ),
            )
        },
        navigationIcon = {
            IconButton(onClick = onClose) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.action_close)) }
        },
        actions = {
            if (find.reading) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            if (find.query.isNotBlank()) {
                Text(
                    text = stringResource(R.string.find_position, position + 1, count),
                    modifier = Modifier.padding(horizontal = Spacing.small),
                    style = MaterialTheme.typography.labelLarge,
                    color = if (count == 0 && !find.reading) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
            IconButton(onClick = onOlder, enabled = position > 0) {
                Icon(painterResource(R.drawable.ic_up), stringResource(R.string.find_older))
            }
            IconButton(onClick = onNewer, enabled = position in 0 until count - 1) {
                Icon(painterResource(R.drawable.ic_up), stringResource(R.string.find_newer), Modifier.rotate(180f))
            }
        },
    )
}

/** Says that the server is holding messages back, with the one thing that lets them go on. */
@Composable
internal fun QueueNotice(text: String, action: String, enabled: Boolean, onClick: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
        Text(
            text = text,
            modifier = Modifier.weight(1f).padding(horizontal = Spacing.extraSmall),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = onClick, enabled = enabled) { Text(action) }
    }
}

/** Says why sending is not possible right now. Nothing while connected. */
@Composable
internal fun LinkNotice(link: Link, onRetry: (() -> Unit)? = null) {
    val (text, isError) = when (link) {
        Link.Ready -> return
        Link.Connecting -> stringResource(R.string.link_connecting) to false
        is Link.Offline ->
            if (link.final) {
                errorText(link.error) to true
            } else {
                stringResource(R.string.link_retrying, errorText(link.error)) to true
            }
    }
    if (link is Link.Offline && !link.final && onRetry != null) {
        TextButton(onClick = onRetry) { Text(text) }
        return
    }
    Text(
        text = text,
        modifier = Modifier.padding(horizontal = Spacing.extraSmall),
        style = MaterialTheme.typography.bodySmall,
        color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun Composer(
    draft: String,
    onDraftChange: (String) -> Unit,
    hasAttachments: Boolean,
    onPickImages: () -> Unit,
    onPickFiles: () -> Unit,
    onCamera: (() -> Unit)?,
    blockSend: Boolean,
    onDropFiles: ((List<String>) -> kotlinx.coroutines.Job?)? = null,
    ready: Boolean,
    running: Boolean,
    paused: Boolean = false,
    command: Boolean = false,
    onSend: (SendMode) -> Unit,
    onEnvironment: () -> Unit = {},
    onStop: () -> Unit,
) {
    // With a keyboard attached, a chat opens ready to be typed in. Without one, focus would raise the on-screen keyboard over the chat.
    val field = remember { FocusRequester() }
    val hasKeyboard = LocalConfiguration.current.keyboard == Configuration.KEYBOARD_QWERTY
    LaunchedEffect(hasKeyboard, paused) {
        if (hasKeyboard && !paused) {
            try {
                field.requestFocus()
            } catch (_: IllegalStateException) {
                // Not laid out yet: the user clicks into the field as before.
            }
        }
    }
    val appearance = LocalAppearance.current
    val unified = appearance == AppAppearance.Classic
    val look = appearance.look
    val button = if (unified) 48.dp else 52.dp
    if (paused) {
        ComposerFrame(unified) {
            IconButton(onClick = {}, enabled = false, modifier = Modifier.size(button)) {
                Icon(painterResource(R.drawable.ic_add), stringResource(R.string.action_attach))
            }
            Text(
                stringResource(R.string.prompt_waiting), modifier = Modifier.weight(1f).align(Alignment.CenterVertically),
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
            )
            ComposerActionButton(unified = unified, stop = true, enabled = false, onClick = {})
        }
        return
    }
    val parts = remember(draft) { splitQuotes(draft, composing = true) }
    val (value, change) = draftEditor(parts.body) { onDraftChange(parts.compose(it)) }
    val colors = MaterialTheme.colorScheme
    val highlight = remember(command, colors) {
        if (!command) VisualTransformation.None else commandHighlight(
            SpanStyle(color = colors.onPrimaryContainer, background = colors.primaryContainer, fontWeight = FontWeight.SemiBold),
        )
    }
    QuoteCards(parts, onDraftChange)
    val dropTarget = Modifier.attachmentDropTarget(onDropFiles)
    ComposerFrame(unified, modifier = dropTarget) {
        Box {
            var choosing by remember { mutableStateOf(false) }
            IconButton(onClick = { choosing = true }, modifier = Modifier.size(button)) {
                Icon(painterResource(R.drawable.ic_add), stringResource(R.string.action_attach))
            }
            DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
                if (onCamera != null) DropdownMenuItem(
                    text = { Text(stringResource(R.string.attach_capture)) },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_camera), null) },
                    onClick = {
                        choosing = false
                        onCamera()
                    },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.attach_pictures)) },
                    onClick = {
                        choosing = false
                        onPickImages()
                    },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_image), null) },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.attach_files)) },
                    onClick = {
                        choosing = false
                        onPickFiles()
                    },
                    leadingIcon = { Icon(painterResource(R.drawable.ic_file), null) },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.environment_quick)) },
                    onClick = {
                        choosing = false
                        onEnvironment()
                    },
                )
            }
        }
        if (unified) {
            InlineDraftField(
                draft = value,
                highlight = highlight,
                onDraftChange = change,
                hint = stringResource(R.string.composer_hint),
                modifier = Modifier.weight(1f).focusRequester(field),
            )
        } else {
            OutlinedTextField(
                value = value,
                visualTransformation = highlight,
                onValueChange = change,
                modifier = Modifier.weight(1f).focusRequester(field),
                placeholder = { Text(stringResource(R.string.composer_hint)) },
                maxLines = 6,
                // A look's own field, unless that is a full pill, which a tall message would not fit.
                shape = look?.field?.takeIf { it != CircleShape } ?: MaterialTheme.shapes.extraLarge,
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    unfocusedBorderColor = look?.lineColor(MaterialTheme.colorScheme) ?: MaterialTheme.colorScheme.outlineVariant,
                ),
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
        }
        // While a reply is running and nothing is typed, the button stops the reply.
        if (running && draft.isBlank() && !hasAttachments) {
            ComposerActionButton(unified = unified, stop = true, enabled = ready, onClick = onStop)
        } else {
            Box {
                var choosing by remember { mutableStateOf(false) }
                ComposerActionButton(
                    unified = unified,
                    stop = false,
                    onClick = {
                        when {
                            !running || command || environmentCommand(parts.body) != null -> onSend(SendMode.Auto)
                            // Pictures and files can only wait their turn.
                            hasAttachments -> onSend(SendMode.Queue)
                            // A reply is running: the user says what the message is for.
                            else -> choosing = true
                        }
                    },
                    enabled = ready && !blockSend && (draft.isNotBlank() || hasAttachments),
                )
                DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
                    for ((mode, title, help) in listOf(
                        Triple(SendMode.Queue, R.string.send_queue, R.string.send_queue_help),
                        Triple(SendMode.Steer, R.string.send_steer, R.string.send_steer_help),
                        Triple(SendMode.Redirect, R.string.send_redirect, R.string.send_redirect_help),
                    )) {
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(stringResource(title))
                                    Text(
                                        text = stringResource(help),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            },
                            onClick = {
                                choosing = false
                                onSend(mode)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun draftEditor(body: String, onDraftChange: (String) -> Unit): Pair<TextFieldValue, (TextFieldValue) -> Unit> {
    // Keep the IME selection and composing range for edits. A returned queue entry
    // changes the draft outside the field, so place the caret after the entire body.
    var editing by remember { mutableStateOf(TextFieldValue()) }
    val value = if (editing.text == body) editing else TextFieldValue(body, TextRange(body.length))
    SideEffect { if (editing != value) editing = value }
    val change: (TextFieldValue) -> Unit = {
        editing = it
        if (it.text != body) onDraftChange(it.text)
    }
    return value to change
}

@Composable
internal fun InlineDraftField(draft: String, onDraftChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier) {
    val (value, change) = draftEditor(draft, onDraftChange)
    InlineDraftField(value, change, hint, modifier)
}

/** Highlight the spelling in the draft, including aliases, without changing any cursor offsets. */
internal fun commandHighlight(style: SpanStyle) = VisualTransformation { text ->
    val start = text.indexOfFirst { !it.isWhitespace() }
    val styled = if (start < 0 || text[start] != '/') text else {
        var end = start
        while (end < text.length && !text[end].isWhitespace()) end++
        AnnotatedString.Builder(text).apply { addStyle(style, start, end) }.toAnnotatedString()
    }
    TransformedText(styled, OffsetMapping.Identity)
}

@Composable
private fun InlineDraftField(
    draft: TextFieldValue,
    onDraftChange: (TextFieldValue) -> Unit,
    hint: String,
    modifier: Modifier,
    highlight: VisualTransformation = VisualTransformation.None,
) {
    val textStyle = MaterialTheme.typography.bodyLarge
    BasicTextField(
        value = draft,
        visualTransformation = highlight,
        onValueChange = onDraftChange,
        modifier = modifier,
        textStyle = textStyle.copy(color = MaterialTheme.colorScheme.onSurface),
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        maxLines = 6,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        decorationBox = { input ->
            Box(
                Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .padding(start = 2.dp, end = Spacing.small, top = Spacing.small, bottom = Spacing.small),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (draft.text.isEmpty()) {
                    Text(hint, style = textStyle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                input()
            }
        },
    )
}

@Composable
internal fun ComposerActionButton(unified: Boolean, stop: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val label = stringResource(if (stop) R.string.action_stop else R.string.action_send)
    if (unified) {
        val colors = MaterialTheme.colorScheme
        IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(48.dp)) {
            Icon(
                painterResource(if (stop) R.drawable.ic_stop else R.drawable.ic_up),
                contentDescription = label,
                modifier = Modifier.size(36.dp)
                    .background(if (enabled) colors.primary else ClassicFinish.insetFill, CircleShape)
                    .padding(8.dp),
                tint = if (enabled) colors.onPrimary else colors.onSurfaceVariant.copy(alpha = 0.64f),
            )
        }
    } else if (stop) {
        // The action takes the corner of the field beside it: square in 0t2, round elsewhere.
        FilledTonalIconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(52.dp),
            shape = LocalAppearance.current.look?.field ?: CircleShape) {
            Icon(painterResource(R.drawable.ic_stop), label)
        }
    } else {
        FilledIconButton(onClick = onClick, enabled = enabled, modifier = Modifier.size(52.dp),
            shape = LocalAppearance.current.look?.field ?: CircleShape) {
            Icon(painterResource(R.drawable.ic_send), label)
        }
    }
}

/** The field, attachment picker and send action share a single surface in Classic. */
@Composable
internal fun ComposerFrame(unified: Boolean, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    if (unified) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = ClassicFinish.controlFill,
            border = BorderStroke(0.5.dp, ClassicFinish.hairline),
        ) {
            Row(modifier.padding(horizontal = Spacing.extraSmall, vertical = 2.dp), verticalAlignment = Alignment.Bottom, content = content)
        }
    } else {
        Row(modifier, horizontalArrangement = Arrangement.spacedBy(Spacing.extraSmall), verticalAlignment = Alignment.Bottom, content = content)
    }
}

/** A long paste that is to travel as a file: its text, to change, to put back into the message, or to drop. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PasteSheet(text: String, onSave: (String) -> Unit, onPutBack: () -> Unit, onRemove: () -> Unit, onDismiss: () -> Unit) {
    var edited by remember(text) { mutableStateOf(text) }
    AppBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = Spacing.sheetInset).padding(bottom = Spacing.sheetInset), verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
            Text(stringResource(R.string.paste_title), style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = edited,
                onValueChange = { edited = it },
                modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                textStyle = MaterialTheme.typography.bodySmall.copy(fontFamily = AppStyle.codeFont),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { onRemove(); onDismiss() }) { Text(stringResource(R.string.action_remove)) }
                TextButton(onClick = { onPutBack(); onDismiss() }) { Text(stringResource(R.string.paste_put_back)) }
                TextButton(onClick = { onSave(edited); onDismiss() }, enabled = edited != text) { Text(stringResource(R.string.action_save)) }
            }
        }
    }
}

/** The commands that match what was typed after the slash. Picking one puts it in the field, ready for its argument. */
@Composable
internal fun SlashMenu(matches: List<SlashCommand>, onPick: (SlashCommand) -> Unit) {
    if (matches.isEmpty()) return
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = MaterialTheme.shapes.medium,
    ) {
        LazyColumn(Modifier.heightIn(max = 260.dp)) {
            items(matches, key = { it.name }) { command ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clickable { onPick(command) }
                        .padding(horizontal = 14.dp, vertical = Spacing.small),
                ) {
                    Text(command.name, style = MaterialTheme.typography.bodyMedium, fontFamily = AppStyle.codeFont)
                    if (command.description.isNotBlank()) {
                        Text(
                            text = command.description,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
