package me.zerot2.talaria.ui.transcript

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.zerot2.talaria.ui.SecureWindow
import me.zerot2.talaria.ui.theme.AppStyle
import me.zerot2.talaria.ui.theme.Spacing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.browser.customtabs.CustomTabsIntent
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*
import me.zerot2.talaria.R
import me.zerot2.talaria.ui.SECURE_DIALOG
import me.zerot2.talaria.ui.errorText
import me.zerot2.talaria.ui.management.ResultNode

@Composable
internal fun ChatConnectorCard(model: TranscriptViewModel, automatic: Boolean = true) {
    val current by model.connectorCard.collectAsState()
    val card = current ?: return
    val id = card["op_id"]?.jsonPrimitive?.contentOrNull ?: return
    key(id) {
        var open by remember { mutableStateOf(automatic) }
        if (!automatic) TextButton(onClick = { open = true }) { Text(stringResource(R.string.native_connections)) }
        var busy by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<Exception?>(null) }
        val scope = rememberCoroutineScope()
        fun respond(target: String? = null, approve: Boolean = false, values: Map<String, String> = emptyMap()) {
            if (busy) return
            busy = true
            error = null
            scope.launch {
                try { model.answerConnector(card, target, approve, values) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = e }
                finally { busy = false }
            }
        }
        if (open) AlertDialog(onDismissRequest = { open = false }, properties = SECURE_DIALOG, title = { Text(stringResource(R.string.native_connections)) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                if (busy) LinearProgressIndicator()
                error?.let { Text(errorText(it), color = MaterialTheme.colorScheme.error) }
                for (row in (card["targets"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()) {
                    val name = row["name"]?.jsonPrimitive?.contentOrNull ?: continue
                    key(name) {
                        val fields = (row["required_env"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
                        val values = remember(row["state"]) { mutableStateMapOf<String, String>() }
                        ResultNode(name, JsonObject(row - "connect_url"), 1, null)
                        if (row["resolved"]?.jsonPrimitive?.booleanOrNull != true) {
                            for (field in fields) {
                                val key = field["name"]?.jsonPrimitive?.contentOrNull ?: continue
                                OutlinedTextField(values[key].orEmpty(), { values[key] = it }, singleLine = true,
                                    label = { Text(key) }, visualTransformation = PasswordVisualTransformation(),
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false))
                            }
                            val ready = fields.filter { it["required"]?.jsonPrimitive?.booleanOrNull == true }.all {
                                !values[it["name"]?.jsonPrimitive?.content].isNullOrBlank()
                            }
                            ConnectorActions(row, busy, ready, { respond(name) }, { respond(name, true, values.toMap()) },
                                onReturn = { model.refreshConnector(card) })
                        }
                    }
                }
            } }, dismissButton = { TextButton(onClick = { open = false }) { Text(stringResource(R.string.action_close)) } },
            confirmButton = { TextButton(enabled = !busy, onClick = { respond() }) { Text(stringResource(R.string.native_connector_finish)) } })
    }
}

/**
 * A connection the agent asks for, docked above the message field like an approval: which app and
 * what will happen in one line, what it runs and how to sign in folded to two lines each, and the
 * answers as two buttons. Credentials, when an install needs them, are typed here, and the window
 * is then kept from capture.
 */
@Composable
internal fun ConnectorRequestCard(model: TranscriptViewModel) {
    val current by model.connectorCard.collectAsState()
    val card = current ?: return
    val id = card["op_id"]?.jsonPrimitive?.contentOrNull ?: return
    val targets = (card["targets"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
    if (targets.isEmpty()) return
    key(id) {
        var busy by remember { mutableStateOf(false) }
        var error by remember { mutableStateOf<Exception?>(null) }
        var expanded by remember { mutableStateOf(false) }
        var overflows by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        fun respond(target: String? = null, approve: Boolean = false, values: Map<String, String> = emptyMap()) {
            if (busy) return
            busy = true
            error = null
            scope.launch {
                try { model.answerConnector(card, target, approve, values) }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { error = e }
                finally { busy = false }
            }
        }
        fun JsonObject.text(name: String) = this[name]?.jsonPrimitive?.contentOrNull?.trim()?.ifEmpty { null }
        val open = targets.filter { it["resolved"]?.jsonPrimitive?.booleanOrNull != true }
        val first = open.firstOrNull() ?: targets.first()
        val label = first.text("display") ?: first.text("name").orEmpty().replaceFirstChar { it.uppercase() }
        val colors = MaterialTheme.colorScheme
        if (open.any { (it["required_env"] as? JsonArray).orEmpty().isNotEmpty() }) SecureWindow()
        RequestSurface(Modifier) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.medium)) {
                Icon(painterResource(R.drawable.ic_tool), null,
                    Modifier.size(36.dp).background(colors.onTertiaryContainer.copy(alpha = .10f), CircleShape).padding(8.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        if (open.size > 1) pluralStringResource(R.plurals.connector_title_many, open.size, open.size)
                        else stringResource(connectorTitle(first.text("action")), label),
                        style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                    )
                    val kind = first.text("kind")?.let { if (it == "mcp") "MCP" else it.replaceFirstChar(Char::uppercase) }
                    val summary = listOfNotNull(first.text("description") ?: first.text("detail"), kind).joinToString(" · ")
                    if (summary.isNotEmpty()) Text(summary, style = MaterialTheme.typography.bodySmall,
                        color = colors.onTertiaryContainer.copy(alpha = .78f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            error?.let { Text(errorText(it), style = MaterialTheme.typography.bodySmall, color = colors.error) }
            for (row in targets) {
                val name = row.text("name") ?: continue
                key(name) {
                    val resolved = row["resolved"]?.jsonPrimitive?.booleanOrNull == true
                    if (resolved) {
                        Text((row.text("display") ?: name) + " · " + stringResource(connectorState(row.text("state"))),
                            style = MaterialTheme.typography.bodySmall, color = colors.onTertiaryContainer.copy(alpha = .78f))
                    } else {
                        if (open.size > 1) Text(row.text("display") ?: name, style = MaterialTheme.typography.labelLarge)
                        val launch = (row["launch"] as? JsonObject)?.text("target")
                        if (launch != null) {
                            Text(stringResource(if (row.text("action") == "authorize") R.string.caps_server_url else R.string.connector_runs),
                                style = MaterialTheme.typography.labelMedium,
                                color = colors.onTertiaryContainer.copy(alpha = .78f))
                            Text(launch, Modifier.fillMaxWidth().background(colors.surface.copy(alpha = .55f), MaterialTheme.shapes.small)
                                .padding(horizontal = Spacing.medium, vertical = Spacing.small),
                                style = MaterialTheme.typography.bodySmall, fontFamily = AppStyle.codeFont,
                                maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis,
                                onTextLayout = { if (it.hasVisualOverflow) overflows = true })
                        }
                        (row.text("instructions") ?: row.text("hint"))?.let { help ->
                            Text(help.replace(Regex("\\s*\\n\\s*"), " "), style = MaterialTheme.typography.bodySmall,
                                maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis,
                                onTextLayout = { if (it.hasVisualOverflow) overflows = true })
                        }
                        val fields = (row["required_env"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
                        val values = remember(row["state"]) { mutableStateMapOf<String, String>() }
                        for (field in fields) {
                            val key = field.text("name") ?: continue
                            OutlinedTextField(values[key].orEmpty(), { values[key] = it }, singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text(field.text("prompt") ?: key) }, visualTransformation = PasswordVisualTransformation(),
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false))
                        }
                        val ready = fields.filter { it["required"]?.jsonPrimitive?.booleanOrNull == true }.all {
                            !values[it.text("name")].isNullOrBlank()
                        }
                        // Right under what it unfolds, above the answers.
                        if ((overflows || expanded) && row == open.firstOrNull()) {
                            TextButton(onClick = { expanded = !expanded }, contentPadding = PaddingValues(horizontal = Spacing.small),
                                modifier = Modifier.heightIn(min = 32.dp)) {
                                Text(stringResource(if (expanded) R.string.approval_show_less else R.string.approval_show_all),
                                    style = MaterialTheme.typography.labelLarge)
                            }
                        }
                        ConnectorActions(row, busy, ready, { respond(name) }, { respond(name, true, values.toMap()) },
                            onReturn = { model.refreshConnector(card) })
                    }
                }
            }
            // Everything answered: the agent waits for the word to go on.
            if (open.isEmpty()) {
                Button(onClick = { respond() }, enabled = !busy, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.native_connector_finish))
                }
            }
        }
    }
}

private val httpsLogin = Regex("""https://[^/\\?#@\s]+(?:[/?#][^\s\\]*)?""", RegexOption.IGNORE_CASE)

/** Only the server-issued browser link can start sign-in. launch.target is an MCP endpoint. */
internal fun connectorLoginUrl(raw: String?): HttpUrl? {
    if (raw == null || raw.any { it.isISOControl() } || !httpsLogin.matches(raw)) return null
    return raw.toHttpUrlOrNull()?.takeIf { it.isHttps && it.username.isEmpty() && it.password.isEmpty() }
}

@Composable
internal fun ConnectorActions(
    row: JsonObject, busy: Boolean, ready: Boolean,
    skip: () -> Unit, approve: () -> Unit, onReturn: suspend () -> Unit,
    open: ((HttpUrl) -> Unit)? = null,
) {
    fun text(key: String) = (row[key] as? JsonPrimitive)?.contentOrNull
    val retry = text("state") in setOf("failed", "expired")
    val raw = text("connect_url")
    val browser = !retry && (raw != null || text("action") == "authorize")
    val url = remember(raw) { connectorLoginUrl(raw) }.takeIf { browser }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var launched by remember(raw) { mutableStateOf(false) }
    var waiting by remember(raw) { mutableStateOf(false) }
    var failed by remember(raw) { mutableStateOf(false) }
    var refreshError by remember(raw) { mutableStateOf<Exception?>(null) }
    val refresh by rememberUpdatedState(onReturn)
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        if (launched) {
            launched = false
            scope.launch {
                try { refresh() }
                catch (e: CancellationException) { throw e }
                catch (e: Exception) { refreshError = e }
            }
        }
    }
    if (url != null) {
        Text(url.newBuilder().encodedPath("/").query(null).fragment(null).build().toString().removeSuffix("/"),
            style = MaterialTheme.typography.bodySmall)
        if (waiting) Text(stringResource(R.string.caps_sign_in_waiting), style = MaterialTheme.typography.bodySmall)
    } else if (browser) {
        Text(stringResource(R.string.connector_missing_sign_in), style = MaterialTheme.typography.bodySmall)
    }
    if (failed) Text(stringResource(R.string.providers_account_browser_unavailable), color = MaterialTheme.colorScheme.error)
    refreshError?.let { Text(errorText(it), color = MaterialTheme.colorScheme.error) }
    val colors = MaterialTheme.colorScheme
    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
        OutlinedButton(onClick = skip, enabled = !busy, modifier = Modifier.weight(1f),
            border = BorderStroke(1.dp, colors.onTertiaryContainer.copy(alpha = .38f)),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.onTertiaryContainer)) {
            Text(stringResource(R.string.clarify_skip), maxLines = 1)
        }
        if (url != null) {
            Button(onClick = {
                try {
                    if (open != null) open(url) else CustomTabsIntent.Builder().build().launchUrl(context, url.toString().toUri())
                    launched = true
                    waiting = true
                    failed = false
                    refreshError = null
                } catch (_: android.content.ActivityNotFoundException) { failed = true }
                catch (_: SecurityException) { failed = true }
            }, enabled = !busy, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.action_sign_in), maxLines = 1)
            }
        } else if (!browser) {
            Button(onClick = approve, enabled = ready && !busy, modifier = Modifier.weight(1f)) {
                Text(stringResource(if (retry) R.string.action_retry else R.string.parity_f_approve), maxLines = 1)
            }
        }
    }
}

internal fun connectorTitle(action: String?) = when (action) {
    "install" -> R.string.connector_title_install
    "authorize" -> R.string.connector_title_authorize
    "enable" -> R.string.connector_title_enable
    "reconnect" -> R.string.connector_title_reconnect
    else -> R.string.connector_title_connect
}

private fun connectorState(state: String?) = when (state) {
    "connected" -> R.string.connector_state_connected
    "skipped" -> R.string.connector_state_skipped
    "failed" -> R.string.connector_state_failed
    "expired" -> R.string.connector_state_expired
    else -> R.string.connector_state_pending
}
