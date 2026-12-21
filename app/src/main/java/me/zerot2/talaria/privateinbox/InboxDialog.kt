package me.zerot2.talaria.privateinbox

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.os.PersistableBundle
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.*
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.SessionState
import me.zerot2.talaria.integration.ShareActivity
import me.zerot2.talaria.ui.navigation.LocalWindowDashboard
import me.zerot2.talaria.ui.SECURE_DIALOG
import me.zerot2.talaria.ui.authenticate
import me.zerot2.talaria.ui.canLock
import me.zerot2.talaria.ui.maskedSemantics
import me.zerot2.talaria.ui.signin.GoogleCodeScanner

/** No saved state, previews, or automatic forwarding into a conversation. */
@Composable
internal fun InboxDialog(account: String, inbox: Inbox, registration: String?, pick: ((String) -> Unit)? = null, onSetup: (() -> Unit)? = null, close: () -> Unit) {
    val activity = LocalActivity.current as? FragmentActivity
    val title = stringResource(R.string.private_inbox)
    var unlocked by remember { mutableStateOf(false) }
    if (!unlocked) {
        AlertDialog(
            properties = SECURE_DIALOG, onDismissRequest = close,
            title = { Text(title) }, text = { Text(stringResource(R.string.private_unlock)) },
            confirmButton = {
                TextButton(enabled = activity != null && canLock(activity), onClick = {
                    activity?.let { authenticate(it, title) { ok -> if (ok) unlocked = true else close() } }
                }) { Text(stringResource(R.string.lock_unlock)) }
            },
            dismissButton = { TextButton(onClick = close) { Text(stringResource(R.string.action_close)) } },
        )
        return
    }
    UnlockedInbox(account, inbox, registration, pick, onSetup, close)
}

@Composable
private fun UnlockedInbox(account: String, inbox: Inbox, registration: String?, pick: ((String) -> Unit)?, onSetup: (() -> Unit)?, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var manual by remember { mutableStateOf(onSetup == null) }
    var guide by remember { mutableStateOf(false) }
    var device by remember { mutableStateOf<Device?>(null) }
    var code by remember { mutableStateOf("") }
    var rows by remember { mutableStateOf(emptyList<Row>()) }
    var choice by remember { mutableStateOf<InboxChoice?>(null) }
    var opened by remember { mutableStateOf<Pair<Row, Letter>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var external by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<Row?>(null) }
    var confirm by remember { mutableIntStateOf(0) }
    val scanner = remember(context) { GoogleCodeScanner(context) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { if (!external) close() }

    fun work(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        failed = false
        scope.launch {
            try { block() }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) { failed = true }
            finally { busy = false }
        }
    }
    suspend fun load(pair: String? = null) {
        code = ""
        val key = withContext(Dispatchers.IO) {
            val keys = InboxKeys(account)
            if (pair == null) keys.load() else keys.pair(pair)
        }
        device = key
        if (pair != null) guide = true
        rows = if (key == null) emptyList() else inbox.list(key)
    }
    LaunchedEffect(account) { work { load() } }
    val key = device
    val selected = opened
    val letter = selected?.second
    val shortText = letter?.text?.takeIf { it.length <= 49152 }
    val expiry = choice?.expiry ?: letter?.exp
    LaunchedEffect(expiry) {
        if (expiry != null) {
            delay(expiry * 1000 - System.currentTimeMillis())
            close()
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        external = false
        if (uri != null && letter != null) work {
            withContext(Dispatchers.IO) {
                checkNotNull(context.contentResolver.openOutputStream(uri, "wt")).use { it.write(letter.bytes()) }
            }
            close()
        } else close()
    }

    if (confirm != 0) {
        AlertDialog(
            properties = SECURE_DIALOG, onDismissRequest = { confirm = 0 },
            text = { Text(stringResource(confirm)) },
            dismissButton = { TextButton(onClick = { confirm = 0 }) { Text(stringResource(R.string.action_cancel)) } },
            confirmButton = {
                TextButton(onClick = {
                    val choice = confirm
                    confirm = 0
                    work {
                        when (choice) {
                            R.string.inbox_open_confirm -> {
                                val row = checkNotNull(pending)
                                pending = null
                                val result = inbox.open(checkNotNull(key), row)
                                if (result.once) rows = rows - row
                                opened = row to result
                            }
                            R.string.private_forget -> {
                                withContext(Dispatchers.IO) { InboxKeys(account).forget(checkNotNull(key)) }
                                close()
                            }
                            R.string.private_delete -> {
                                val row = checkNotNull(selected).first
                                inbox.remove(row)
                                rows = rows - row
                                opened = null
                            }
                            R.string.private_warn -> {
                                context.startActivity(Intent(context, ShareActivity::class.java).apply {
                                    action = Intent.ACTION_SEND
                                    type = "text/plain"
                                    putExtra(Intent.EXTRA_TEXT, checkNotNull(shortText))
                                })
                                close()
                            }
                        }
                    }
                }) { Text(stringResource(R.string.action_ok)) }
            },
        )
    }
    AlertDialog(
        properties = SECURE_DIALOG, onDismissRequest = close,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.private_inbox), Modifier.weight(1f))
                if (letter == null && choice == null) IconButton(onClick = { guide = true }) {
                    Icon(painterResource(R.drawable.ic_info_outline), stringResource(R.string.private_guide), Modifier.size(22.dp))
                }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.action_close)) } },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (failed) Text(stringResource(R.string.private_error), color = MaterialTheme.colorScheme.error)
                if (key == null && busy) return@Column
                if (key == null && !manual && onSetup != null) {
                    Text(stringResource(R.string.private_intro))
                    Text(stringResource(R.string.private_cli), style = MaterialTheme.typography.bodySmall)
                    Button(onClick = onSetup, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.private_assist))
                    }
                    OutlinedButton(onClick = { manual = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.private_manual))
                    }
                } else if (key == null) {
                    Text(stringResource(R.string.private_cli), style = MaterialTheme.typography.bodySmall)
                    if (scanner.available) Button(
                        modifier = Modifier.fillMaxWidth(), enabled = !busy, onClick = { work {
                            external = true
                            val scanned = try { scanner.scan() } finally { external = false }
                            if (scanned != null) load(scanned)
                        } },
                    ) { Text(stringResource(R.string.private_scan)) }
                    OutlinedTextField(
                        code, { if (it.length <= 128) code = it }, Modifier.fillMaxWidth().maskedSemantics { code.length },
                        enabled = !busy, singleLine = true,
                        label = { Text(stringResource(R.string.private_code)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        visualTransformation = PasswordVisualTransformation(),
                    )
                    OutlinedButton(enabled = !busy && code.isNotBlank(), onClick = { work { load(code) } }) {
                        Text(stringResource(R.string.private_pair))
                    }
                    if (onSetup != null) TextButton(enabled = !busy, onClick = {
                        code = ""
                        failed = false
                        manual = false
                    }) { Text(stringResource(R.string.action_back)) }
                } else if (pick != null && choice != null) {
                    val use = choice?.use
                    if (use == null) {
                        Text(stringResource(R.string.environment_value_invalid))
                    } else {
                        TextButton(enabled = !busy, onClick = { work {
                            pick(use())
                            close()
                        } }) { Text(stringResource(R.string.environment_use)) }
                    }
                    TextButton(enabled = !busy, onClick = { choice = null; failed = false }) {
                        Text(stringResource(R.string.action_back))
                    }
                } else if (letter == null) {
                    Row {
                        TextButton(enabled = !busy, onClick = { work { load() } }) { Text(stringResource(R.string.files_reload)) }
                        TextButton(enabled = !busy, onClick = { confirm = R.string.private_forget }) {
                            Text(stringResource(R.string.providers_disconnect))
                        }
                    }
                    if (rows.isEmpty() && !failed && !busy) Text(stringResource(R.string.private_empty))
                    for (row in rows) {
                        TextButton(enabled = !busy, onClick = {
                            if (pick != null) work { choice = inbox.choose(key, row) }
                            else {
                                pending = row
                                confirm = R.string.inbox_open_confirm
                            }
                        }) {
                            Text(stringResource(R.string.private_message) + " · " +
                                DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date((row.time * 1000).toLong())))
                        }
                    }
                } else {
                    Text(letter.title, style = MaterialTheme.typography.titleMedium)
                    if (shortText != null) {
                        TextButton(enabled = !busy, onClick = { work {
                            val clip = ClipData.newPlainText("", shortText)
                            clip.description.extras = PersistableBundle().apply { putBoolean("android.content.extra.IS_SENSITIVE", true) }
                            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
                        } }) { Text(stringResource(R.string.action_copy)) }
                        TextButton(enabled = !busy, onClick = { confirm = R.string.private_warn }) {
                            Text(stringResource(R.string.private_draft))
                        }
                    }
                    TextButton(enabled = !busy, onClick = { work {
                        external = true
                        try { save.launch(if (letter.text != null) "talaria.txt" else "talaria.bin") }
                        catch (e: Exception) { external = false; throw e }
                    } }) { Text(stringResource(R.string.action_save)) }
                    if (!letter.once) TextButton(enabled = !busy, onClick = { confirm = R.string.private_delete }) {
                        Text(stringResource(R.string.chat_delete))
                    }
                    letter.text?.let { Text(it, fontFamily = FontFamily.Monospace) }
                }
            }
        },
    )
    if (guide) AlertDialog(
        properties = SECURE_DIALOG, onDismissRequest = { guide = false },
        title = { Text(stringResource(R.string.private_guide)) },
        confirmButton = { TextButton(onClick = { guide = false }) { Text(stringResource(R.string.action_close)) } },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (key == null) {
                    PairingGuide()
                } else {
                    Text(stringResource(R.string.private_compare), style = MaterialTheme.typography.bodyMedium)
                    PairingCommand("talaria confirm NAME " + key.id.take(16))
                    Text(stringResource(R.string.private_alias), style = MaterialTheme.typography.bodySmall)
                    if (onSetup != null) TextButton(onClick = {
                        guide = false
                        onSetup()
                    }) { Text(stringResource(R.string.private_teach)) }
                    if (!registration.isNullOrBlank()) {
                        Text(stringResource(R.string.private_push_hint), style = MaterialTheme.typography.bodyMedium)
                        PairingCommand("talaria push NAME " + pushCode(registration))
                    }
                }
                LoginGuide(account)
            }
        },
    )
}

@Composable
private fun PairingCommand(command: String) {
    Surface(
        modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerHighest,
    ) {
        Text(command, Modifier.padding(10.dp), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun PairingGuide() {
    Text(stringResource(R.string.private_cli))
    var install by remember { mutableStateOf(false) }
    TextButton(onClick = { install = !install }) {
        Text(stringResource(if (install) R.string.action_collapse else R.string.private_missing))
    }
    if (install) {
        val links = LocalUriHandler.current
        val repo = "https://github.com/0t2/talaria-cli"
        var unavailable by remember { mutableStateOf(false) }
        TextButton(onClick = {
            try { links.openUri(repo + "#install") } catch (_: IllegalArgumentException) { unavailable = true }
        }) { Text("Talaria CLI · GitHub") }
        if (unavailable) PairingCommand(repo)
        Text(stringResource(R.string.private_install), style = MaterialTheme.typography.bodySmall)
        PairingCommand("make install")
    }
    Text(stringResource(R.string.private_hint), style = MaterialTheme.typography.titleSmall)
    Text(stringResource(R.string.private_choose_alias), style = MaterialTheme.typography.bodySmall)
    PairingCommand("talaria pair NAME")
    Text(stringResource(R.string.private_phone), style = MaterialTheme.typography.titleSmall)
    Text(stringResource(R.string.private_keep), style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun LoginGuide(account: String) {
    val session = LocalWindowDashboard.current?.session
    val state = session?.state?.collectAsState()?.value
    val owner = (state as? SessionState.SignedIn)?.takeIf { session?.accountScope == account }
    val login = owner?.let { inboxLoginCommand(it.server, it.username) }
    Text(stringResource(R.string.private_login), style = MaterialTheme.typography.titleSmall)
    Text(stringResource(R.string.private_login_other), style = MaterialTheme.typography.bodySmall)
    if (login != null) {
        Text(stringResource(R.string.private_password), style = MaterialTheme.typography.bodySmall)
        PairingCommand(login)
    }
}
