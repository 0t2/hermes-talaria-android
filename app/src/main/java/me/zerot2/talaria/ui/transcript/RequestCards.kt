package me.zerot2.talaria.ui.transcript

import me.zerot2.talaria.ui.theme.Spacing
import me.zerot2.talaria.ui.theme.AppStyle
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.material3.ButtonDefaults
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Checkbox
import androidx.compose.material3.RadioButton
import androidx.compose.runtime.key
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import me.zerot2.talaria.R
import me.zerot2.talaria.chat.ApprovalRequest
import me.zerot2.talaria.chat.ClarifyQuestion
import me.zerot2.talaria.chat.ClarifyRequest
import me.zerot2.talaria.chat.SecretRequest

/**
 * The agent asks for consent before running a command or reaching a path or host. Docked above the
 * message field, it stays short: what is asked in one line, the command in three, the common answers
 * as two buttons and the wider grants in a menu.
 */
@Composable
fun ApprovalCard(request: ApprovalRequest, onAnswer: (String) -> Unit, modifier: Modifier = Modifier, title: String? = null) {
    var expanded by remember(request.id) { mutableStateOf(false) }
    var overflows by remember(request.id) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    RequestSurface(modifier) {
        RequestBody {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                Icon(
                    painterResource(if (request.kind == "access") R.drawable.ic_folder else if (request.kind == "network") R.drawable.ic_lock else R.drawable.ic_terminal),
                    contentDescription = null,
                    modifier = Modifier.size(36.dp).background(colors.onTertiaryContainer.copy(alpha = .10f), CircleShape).padding(8.dp),
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        // A group chat says which member is asking.
                        text = title ?: stringResource(
                            when (request.kind) {
                                "access" -> R.string.approval_title_access
                                "network" -> R.string.approval_title_network
                                else -> R.string.approval_title_command
                            },
                        ),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    if (request.description.isNotEmpty()) {
                        Text(request.description, style = MaterialTheme.typography.bodySmall,
                            color = colors.onTertiaryContainer.copy(alpha = .78f),
                            maxLines = if (expanded) Int.MAX_VALUE else 1, overflow = TextOverflow.Ellipsis,
                            onTextLayout = { if (it.hasVisualOverflow) overflows = true })
                    }
                }
            }
            if (request.subject.isNotEmpty()) RequestSubject(request.subject, expanded) { overflows = true }
            if (overflows || expanded) ExpandToggle(expanded) { expanded = !expanded }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
            if ("deny" in request.choices) {
                OutlinedButton(onClick = { onAnswer("deny") }, modifier = Modifier.weight(1f),
                    border = BorderStroke(1.dp, colors.onTertiaryContainer.copy(alpha = .38f)),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.onTertiaryContainer)) {
                    Text(stringResource(R.string.approval_deny), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if ("once" in request.choices) {
                Button(onClick = { onAnswer("once") }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.approval_once), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            // The wider grants are a step away, so that the quick answer is never the broad one.
            val wider = request.choices.filter { it == "session" || it == "always" }
            if (wider.isNotEmpty()) {
                Box {
                    var menu by remember { mutableStateOf(false) }
                    IconButton(onClick = { menu = true }) {
                        Icon(painterResource(R.drawable.ic_more), stringResource(R.string.approval_more))
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        for (choice in wider) {
                            DropdownMenuItem(
                                text = { Text(stringResource(if (choice == "session") R.string.approval_session else R.string.approval_always)) },
                                onClick = { menu = false; onAnswer(choice) },
                            )
                        }
                    }
                }
            }
        }
    }
}

// Only a trailing recommendation marker is presentation. Always send the original choice.
private val recommendation = Regex("""\s*[（(](?:recommended|推薦|推荐|推奨|추천|empfohlen|recommandé|recomendado|consigliato)[)）]\s*$""", RegexOption.IGNORE_CASE)

internal fun choiceLabel(choice: String) = choice.replace(recommendation, "").ifBlank { choice }

@Composable
private fun AnswerChoice(choice: String, multi: Boolean, selected: Boolean, onSelect: () -> Unit) {
    val label = remember(choice) { choiceLabel(choice) }
    var expanded by remember(choice, selected) { mutableStateOf(selected) }
    var long by remember(choice) { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val select = if (multi) Modifier.toggleable(selected, role = Role.Checkbox) { onSelect() }
        else Modifier.selectable(selected, role = Role.RadioButton, onClick = onSelect)
    Surface(
        shape = MaterialTheme.shapes.medium,
        color = if (selected) colors.primaryContainer else colors.surface,
        contentColor = if (selected) colors.onPrimaryContainer else colors.onSurface,
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) colors.primary else colors.outlineVariant),
    ) {
        Row(Modifier.fillMaxWidth().then(select).heightIn(min = 48.dp).padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
            if (multi) Checkbox(checked = selected, onCheckedChange = null, modifier = Modifier.padding(top = 2.dp))
            else RadioButton(selected = selected, onClick = null, modifier = Modifier.padding(top = 2.dp))
            Column(Modifier.weight(1f)) {
                if (label != choice) {
                    Surface(shape = MaterialTheme.shapes.small, color = colors.primary, contentColor = colors.onPrimary) {
                        Text(stringResource(R.string.prompt_recommended), style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp))
                    }
                }
                Text(label, style = MaterialTheme.typography.bodyMedium,
                    maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis,
                    onTextLayout = { long = it.hasVisualOverflow || it.lineCount > 2 })
                if (long) {
                    TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                        Text(stringResource(if (expanded) R.string.prompt_collapse else R.string.prompt_expand))
                    }
                }
            }
        }
    }
}

private data class QuestionDraft(
    val saved: String?, val wasLocked: Boolean, val picked: Set<String>, val typed: String,
) {
    fun answer(multi: Boolean): String? {
        val values = picked + listOfNotNull(typed.trim().ifEmpty { null })
        return when {
            values.isEmpty() -> null
            multi -> JsonArray(values.map(::JsonPrimitive)).toString()
            else -> values.first()
        }
    }
}

/** The agent asks one or more questions, each with suggested answers, free text, or both. */
@Composable
fun ClarifyCard(request: ClarifyRequest, onAnswer: (Map<String, String?>) -> Unit, modifier: Modifier = Modifier,
    onLock: ((String, String?) -> Unit)? = null,
    onSkip: () -> Unit = { onAnswer(emptyMap()) },
) {
    val edits = remember(request.id) { mutableStateMapOf<String, QuestionDraft>() }
    fun draft(question: ClarifyQuestion): QuestionDraft {
        val saved = request.answers[question.qid]
        val present = question.qid in request.answers
        edits[question.qid]?.takeIf { it.saved == saved && it.wasLocked == present }?.let { return it }
        val values = if (question.multiSelect && saved != null) {
            (runCatching { Json.parseToJsonElement(saved) }.getOrNull() as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.content } ?: listOf(saved)
        } else listOfNotNull(saved)
        val typed = values.lastOrNull { it !in question.choices }.orEmpty()
        return QuestionDraft(saved, present, values.filterNot { it == typed }.toSet(), typed)
    }
    RequestSurface(modifier) {
        RequestBody(Spacing.small) {
            if (request.owner != null) Text(stringResource(R.string.gateway_plugin_question), style = MaterialTheme.typography.labelMedium)
            for (question in request.questions) key(request.id, question.qid) {
                Text(question.question, style = MaterialTheme.typography.titleSmall)
                val state = draft(question)
                if (state.wasLocked) Text(stringResource(if (state.saved == null) R.string.batch_skipped else R.string.batch_saved))
                val options = question.choices + state.picked.filterNot { it in question.choices }
                var other by remember { mutableStateOf(false) }
                if (options.isNotEmpty()) {
                    Text(stringResource(if (question.multiSelect) R.string.prompt_multi else R.string.prompt_single),
                        style = MaterialTheme.typography.labelMedium)
                    for (choice in options.distinct()) {
                        val selected = choice in state.picked
                        AnswerChoice(choice, question.multiSelect, selected) {
                            val picked = when {
                                selected -> state.picked - choice
                                question.multiSelect -> state.picked + choice
                                else -> setOf(choice)
                            }
                            if (!question.multiSelect) other = false
                            edits[question.qid] = state.copy(picked = picked, typed = if (question.multiSelect) state.typed else "")
                        }
                    }
                }
                if (options.isNotEmpty() && !other && state.typed.isEmpty()) {
                    TextButton(onClick = { other = true }) {
                        Icon(painterResource(R.drawable.ic_add), null)
                        Text(stringResource(R.string.prompt_other))
                    }
                } else {
                    OutlinedTextField(
                        value = state.typed,
                        onValueChange = {
                            edits[question.qid] = state.copy(typed = it,
                                picked = if (!question.multiSelect && it.isNotBlank()) emptySet() else state.picked)
                        },
                        modifier = Modifier.fillMaxWidth(),
                        placeholder = { Text(stringResource(if (options.isEmpty()) R.string.clarify_answer else R.string.clarify_other_answer)) },
                        maxLines = 3,
                    )
                }
                if (onLock != null && request.generation == null && request.questions.size > 1) {
                    val value = state.answer(question.multiSelect)
                    TextButton(onClick = { onLock(question.qid, value) }, enabled = !state.wasLocked ||
                        (edits[question.qid] == state && value != state.saved)) {
                        Text(stringResource(if (value == null) R.string.batch_skip_one else R.string.batch_save_one))
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
            val answers = request.questions.mapNotNull { question ->
                val state = draft(question)
                val answer = state.answer(question.multiSelect)
                if (edits[question.qid] == state && (!state.wasLocked || answer != state.saved)) question.qid to answer else null
            }.toMap()
            Button(onClick = { onAnswer(answers) }, modifier = Modifier.weight(1f),
                enabled = answers.values.any { it != null } || request.answers.isNotEmpty()) {
                Text(stringResource(R.string.clarify_submit))
            }
            TextButton(onClick = onSkip) { Text(stringResource(R.string.clarify_skip)) }
        }
    }
}

/**
 * The agent needs a password or a key typed in. What is typed is held only until it is sent:
 * it is not remembered across a configuration change, and never written anywhere.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SecretCard(request: SecretRequest, onAnswer: (String) -> Unit, modifier: Modifier = Modifier,
               dashboard: me.zerot2.talaria.auth.Dashboard? = null, profile: String = "") {
    if (request.kind.startsWith("vault.")) {
        VaultCard(request, dashboard, profile, onAnswer)
        return
    }
    me.zerot2.talaria.ui.SecureWindow()
    if (request.kind == "secret") {
        var open by remember(request, dashboard, profile) { mutableStateOf(false) }
        val owner = profile.ifBlank { me.zerot2.talaria.ui.components.LocalChatProfile.current }
        RequestSurface(modifier) {
            RequestBody {
                Text(stringResource(R.string.secret_title_key), style = MaterialTheme.typography.titleSmall)
                Text(request.subject, fontFamily = AppStyle.codeFont)
                if (request.prompt.isNotEmpty()) Text(request.prompt)
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                Button(onClick = { open = true }) { Text(stringResource(R.string.web_open)) }
                TextButton(onClick = { onAnswer("") }) { Text(stringResource(R.string.clarify_skip)) }
            }
        }
        if (open) {
            me.zerot2.talaria.ui.account.EnvironmentForm(
                request.subject, listOf(owner, request.prompt, stringResource(R.string.secret_note))
                    .filter(String::isNotBlank).joinToString("\n"),
                dismiss = { open = false }, requireValue = true, action = R.string.secret_submit,
            ) { _, value ->
                open = false
                onAnswer(value)
            }
        }
        return
    }
    var value by remember(request, dashboard, profile) { mutableStateOf("") }
    var expanded by remember(request.id) { mutableStateOf(false) }
    var overflows by remember(request.id) { mutableStateOf(false) }
    val verification = remember(request, dashboard, profile) { me.zerot2.talaria.ui.providers.CredentialVerification() }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { if (!verification.asking) value = "" }
    val field = @Composable { width: Modifier ->
        OutlinedTextField(
            value = value,
            onValueChange = { value = it },
            modifier = width,
            placeholder = {
                Text(stringResource(if (request.kind == "sudo") R.string.secret_hint_sudo else R.string.secret_hint_key))
            },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        )
    }
    val buttons = @Composable {
        androidx.compose.runtime.key(request.id) {
            me.zerot2.talaria.ui.providers.CredentialSubmit(stringResource(R.string.secret_submit), value.isNotEmpty(), verification) {
                onAnswer(value)
                value = ""
            }
        }
        // An empty value is how the request is declined.
        TextButton(onClick = { onAnswer("") }) { Text(stringResource(R.string.clarify_skip)) }
    }
    // On a short screen the field shares a row with the buttons, and an open keyboard leaves room for
    // that row alone. The row is there before the keyboard is, so that the field keeps its focus.
    val short = shortScreen()
    RequestSurface(modifier) {
        if (!short || !WindowInsets.isImeVisible) RequestBody {
            if (profile.isNotBlank()) Text(profile, style = MaterialTheme.typography.labelLarge)
            Text(
                text = stringResource(if (request.kind == "sudo") R.string.secret_title_sudo else R.string.secret_title_key),
                style = MaterialTheme.typography.titleSmall,
            )
            if (request.subject.isNotEmpty()) {
                RequestSubject(request.subject, expanded) { overflows = true }
                if (overflows || expanded) ExpandToggle(expanded) { expanded = !expanded }
            }
            if (request.prompt.isNotEmpty()) {
                Text(request.prompt, style = MaterialTheme.typography.bodySmall)
            }
            if (!short) field(Modifier.fillMaxWidth())
            Text(stringResource(R.string.secret_note), style = MaterialTheme.typography.bodySmall)
        }
        if (short) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
            field(Modifier.weight(1f))
            buttons()
        } else FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) { buttons() }
    }
}

/** A phone on its side, or a small window. */
@Composable
private fun shortScreen() = LocalConfiguration.current.screenHeightDp < 480

/** What the request is about, often a command: three lines of it, or all of it in a box that scrolls. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RequestSubject(text: String, expanded: Boolean, onOverflow: () -> Unit) {
    // Lower while typing and on a short screen, so that the rest of the card and the message field fit too.
    val height = if (shortScreen() || WindowInsets.isImeVisible) 96.dp else 200.dp
    Text(
        text = text,
        modifier = Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface.copy(alpha = .55f), MaterialTheme.shapes.small)
            .then(if (expanded) Modifier.heightIn(max = height).verticalScroll(rememberScrollState()) else Modifier)
            .padding(horizontal = Spacing.medium, vertical = Spacing.small),
        style = MaterialTheme.typography.bodySmall,
        fontFamily = AppStyle.codeFont,
        maxLines = if (expanded) Int.MAX_VALUE else 3,
        overflow = TextOverflow.Ellipsis,
        onTextLayout = { if (it.hasVisualOverflow) onOverflow() },
    )
}

@Composable
private fun ExpandToggle(expanded: Boolean, onClick: () -> Unit) {
    TextButton(onClick = onClick, contentPadding = PaddingValues(horizontal = Spacing.small),
        modifier = Modifier.heightIn(min = 32.dp)) {
        Text(stringResource(if (expanded) R.string.approval_show_less else R.string.approval_show_all),
            style = MaterialTheme.typography.labelLarge)
    }
}

/**
 * The part of a request above its buttons. It gives way and scrolls when the screen is short or the
 * keyboard is open, so that however long the request is, the buttons under it stay on screen.
 */
@Composable
private fun ColumnScope.RequestBody(spacing: androidx.compose.ui.unit.Dp = 10.dp, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = Modifier.weight(1f, fill = false).heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(spacing),
        content = content,
    )
}

@Composable
internal fun RequestSurface(modifier: Modifier, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        shape = MaterialTheme.shapes.large,
    ) {
        Column(Modifier.padding(Spacing.large), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
    }
}
