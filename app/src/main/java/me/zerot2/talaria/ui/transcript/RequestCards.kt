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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.Alignment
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
import androidx.compose.material3.FilterChip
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
        if (request.subject.isNotEmpty()) {
            Text(
                text = request.subject,
                modifier = Modifier.fillMaxWidth()
                    .background(colors.surface.copy(alpha = .55f), MaterialTheme.shapes.small)
                    .then(if (expanded) Modifier.heightIn(max = 200.dp).verticalScroll(rememberScrollState()) else Modifier)
                    .padding(horizontal = Spacing.medium, vertical = Spacing.small),
                style = MaterialTheme.typography.bodySmall,
                fontFamily = AppStyle.codeFont,
                maxLines = if (expanded) Int.MAX_VALUE else 3,
                overflow = TextOverflow.Ellipsis,
                onTextLayout = { if (it.hasVisualOverflow) overflows = true },
            )
        }
        if (overflows || expanded) {
            TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(horizontal = Spacing.small),
                modifier = Modifier.heightIn(min = 32.dp)) {
                Text(stringResource(if (expanded) R.string.approval_show_less else R.string.approval_show_all),
                    style = MaterialTheme.typography.labelLarge)
            }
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
@OptIn(ExperimentalLayoutApi::class)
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
        Column(
            modifier = Modifier
                .heightIn(max = 320.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            if (request.owner != null) Text(stringResource(R.string.gateway_plugin_question), style = MaterialTheme.typography.labelMedium)
            for (question in request.questions) {
                Text(question.question, style = MaterialTheme.typography.titleSmall)
                val state = draft(question)
                if (state.wasLocked) Text(stringResource(if (state.saved == null) R.string.batch_skipped else R.string.batch_saved))
                val options = question.choices + state.picked.filterNot { it in question.choices }
                if (options.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                        for (choice in options) {
                            val selected = choice in state.picked
                            FilterChip(
                                selected = selected,
                                onClick = {
                                    val picked = when {
                                        selected -> state.picked - choice
                                        question.multiSelect -> state.picked + choice
                                        else -> setOf(choice)
                                    }
                                    edits[question.qid] = state.copy(picked = picked, typed = if (question.multiSelect) state.typed else "")
                                },
                                label = { Text(choice) },
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = state.typed,
                    onValueChange = {
                        edits[question.qid] = state.copy(typed = it,
                            picked = if (!question.multiSelect && it.isNotBlank()) emptySet() else state.picked)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    placeholder = {
                        Text(
                            stringResource(
                                if (question.choices.isEmpty()) R.string.clarify_answer else R.string.clarify_other_answer,
                            ),
                        )
                    },
                    maxLines = 3,
                )
                if (onLock != null && request.generation == null && request.questions.size > 1) {
                    val value = state.answer(question.multiSelect)
                    TextButton(onClick = { onLock(question.qid, value) }, enabled = !state.wasLocked ||
                        (edits[question.qid] == state && value != state.saved)) {
                        Text(stringResource(if (value == null) R.string.batch_skip_one else R.string.batch_save_one))
                    }
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
            val answers = request.questions.mapNotNull { question ->
                val state = draft(question)
                val answer = state.answer(question.multiSelect)
                if (edits[question.qid] == state && (!state.wasLocked || answer != state.saved)) question.qid to answer else null
            }.toMap()
            Button(onClick = { onAnswer(answers) }, enabled = answers.isNotEmpty() || request.answers.isNotEmpty()) {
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
    var value by remember(request, dashboard, profile) { mutableStateOf("") }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_STOP) { value = "" }
    RequestSurface(modifier) {
        if (profile.isNotBlank()) Text(profile, style = MaterialTheme.typography.labelLarge)
        Text(
            text = stringResource(if (request.kind == "sudo") R.string.secret_title_sudo else R.string.secret_title_key),
            style = MaterialTheme.typography.titleSmall,
        )
        if (request.subject.isNotEmpty()) {
            Text(request.subject, style = MaterialTheme.typography.bodyMedium, fontFamily = AppStyle.codeFont)
        }
        if (request.prompt.isNotEmpty()) {
            Text(request.prompt, style = MaterialTheme.typography.bodySmall)
        }
        OutlinedTextField(
            value = value,
            onValueChange = { value = it },
            modifier = Modifier.fillMaxWidth(),
            placeholder = {
                Text(stringResource(if (request.kind == "sudo") R.string.secret_hint_sudo else R.string.secret_hint_key))
            },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false),
        )
        Text(stringResource(R.string.secret_note), style = MaterialTheme.typography.bodySmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
            if (request.kind == "secret") me.zerot2.talaria.ui.providers.PrivateFill(dashboard) { value = it }
            androidx.compose.runtime.key(request.id) {
                me.zerot2.talaria.ui.providers.CredentialSubmit(stringResource(R.string.secret_submit), value.isNotEmpty()) {
                    onAnswer(value)
                    value = ""
                }
            }
            // An empty value is how the request is declined.
            TextButton(onClick = { onAnswer("") }) { Text(stringResource(R.string.clarify_skip)) }
        }
    }
}

@Composable
internal fun RequestSurface(modifier: Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        shape = MaterialTheme.shapes.large,
    ) {
        Column(Modifier.padding(Spacing.large), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
    }
}
