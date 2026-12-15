package me.zerot2.talaria.ui.navigation

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.launch
import me.zerot2.talaria.chat.NEW_CHAT
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import java.util.UUID
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.integration.Inbox
import me.zerot2.talaria.integration.Incoming
import me.zerot2.talaria.ui.SECURE_DIALOG
import me.zerot2.talaria.ui.TranscriptRoute

// Pin the reviewed instructions. The client only inserts the URL in an editable draft.
internal const val INBOX_SKILL_URL = "https://raw.githubusercontent.com/0t2/talaria-cli/8ca8fc2a0cddc6374b44e69bff2c71f6df4e0da8/skills/talaria-private-inbox/SKILL.md"

/** A new, account-bound composer. Only a one-use token enters saved navigation state. */
internal fun inboxSetupRoute(inbox: Inbox, dashboard: String, account: String, profile: String, text: String) =
    TranscriptRoute(null, "", profile, incoming = inbox.put(Incoming(text)), fresh = UUID.randomUUID().toString(),
        dashboardId = dashboard, dashboardAccount = account)

@Composable
internal fun InboxSetupBots(dash: Dashboard, onCancel: () -> Unit, openDraft: (String, String) -> Unit) {
    val roster = rosterViewModel(dash, includeRooms = false)
    LifecycleStartEffect(roster) {
        roster.setActive(true)
        onStopOrDispose { roster.setActive(false) }
    }
    val state = roster.state
    val request = stringResource(R.string.private_request)
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var conflict by remember { mutableStateOf(false) }
    AlertDialog(
        properties = SECURE_DIALOG, onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.private_choose)) },
        confirmButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) } },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.private_preview))
                if (conflict) Text(stringResource(R.string.private_conflict), color = MaterialTheme.colorScheme.error)
                when {
                    state.error != null -> TextButton(onClick = {
                        roster.setActive(false)
                        roster.setActive(true)
                    }) { Text(stringResource(R.string.action_retry)) }
                    !state.loaded -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    state.bots.isEmpty() -> Text(stringResource(R.string.bots_empty))
                    else -> for (bot in state.bots) {
                        OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = !checking && bot.profile in state.rosterProfiles,
                            onClick = {
                                checking = true
                                scope.launch {
                                    val saved = dash.unsent.read(dash.session.dataScope(bot.profile), NEW_CHAT)
                                    checking = false
                                    conflict = saved != null && !saved.isEmpty
                                    if (conflict || bot.profile !in roster.state.rosterProfiles) return@launch
                                    openDraft(bot.profile, request + "\n\n" + INBOX_SKILL_URL)
                                }
                            }) {
                            Text(if (bot.title.isBlank() || bot.title == bot.profile) bot.profile else bot.title + " · " + bot.profile)
                        }
                    }
                }
            }
        },
    )
}
