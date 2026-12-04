package me.zerot2.talaria.ui.voice

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.LifecycleStartEffect
import kotlinx.coroutines.launch
import me.zerot2.talaria.R
import me.zerot2.talaria.voice.speechReport
import me.zerot2.talaria.voice.edgeVoiceFor
import me.zerot2.talaria.voice.SpeechReport
import me.zerot2.talaria.chat.SettingsApi
import androidx.compose.ui.platform.LocalConfiguration
import kotlinx.coroutines.coroutineScope
import me.zerot2.talaria.voice.offer
import me.zerot2.talaria.voice.LiveVoiceApi
import me.zerot2.talaria.voice.LiveOffer
import me.zerot2.talaria.auth.Dashboard
import me.zerot2.talaria.capabilities.CapabilitiesApi
import me.zerot2.talaria.ui.theme.Spacing
import me.zerot2.talaria.voice.SpeechFault
import me.zerot2.talaria.voice.SpeechIssue

internal class SpeechSetup(val profile: String, val report: SpeechReport?, val live: LiveOffer, val checking: Boolean, val recheck: () -> Unit) {
    val issues: List<SpeechIssue> get() = report?.issues.orEmpty()
}

/**
 * Asks how a profile's speech stands each time the screen comes into view, so that coming back
 * from the settings or from the host shows how things are now.
 */
@Composable
internal fun rememberSpeechSetup(dash: Dashboard, profile: String): SpeechSetup {
    val target = profile.ifEmpty { null }
    val tools = remember(dash, profile) { CapabilitiesApi(dash.dashboard, target) }
    val calls = remember(dash, profile) { LiveVoiceApi(dash.dashboard, target) }
    val settings = remember(dash, profile) { SettingsApi(dash.dashboard) { target } }
    val language = LocalConfiguration.current.locales[0]
    var report by remember(tools) { mutableStateOf<SpeechReport?>(null) }
    var live by remember(calls) { mutableStateOf(LiveOffer.Asking) }
    var checking by remember(tools) { mutableStateOf(false) }
    var asked by remember(tools) { mutableIntStateOf(0) }
    val scope = rememberCoroutineScope()
    LifecycleStartEffect(tools, asked, language) {
        val job = scope.launch {
            checking = true
            try {
                coroutineScope {
                    launch { live = calls.offer() }
                    report = tools.speechReport(language, { calls.offer() == LiveOffer.Available }, settings::edgeVoice)
                }
            } finally {
                checking = false
            }
        }
        onStopOrDispose { job.cancel() }
    }
    return SpeechSetup(profile, report, live, checking) { asked++ }
}

/** Whether something about the chosen way of talking has to be told. */
internal fun SpeechSetup.stands(inLive: Boolean): Boolean =
    if (inLive) live == LiveOffer.NeedsKey || live == LiveOffer.Unknown else issues.isNotEmpty()

/** What each thing wrong with taking turns is, a line apiece. */
@Composable
internal fun speechIssueLines(issues: List<SpeechIssue>): List<String> = issues.map { issue ->
    val what = stringResource(if (issue.hearing) R.string.voice_setup_hearing else R.string.voice_setup_speaking)
    val why = when (issue.fault) {
        SpeechFault.Off -> stringResource(R.string.voice_setup_off)
        SpeechFault.NeedsKey -> stringResource(R.string.voice_setup_needs_key, issue.provider)
        SpeechFault.NeedsSignIn -> stringResource(R.string.voice_setup_needs_sign_in, issue.provider)
        SpeechFault.NotInstalled -> stringResource(R.string.voice_setup_not_installed, issue.provider)
        SpeechFault.WrongVoice -> stringResource(R.string.voice_setup_wrong_voice, issue.provider)
    }
    stringResource(R.string.voice_setup_issue, what, why)
}

/** What the chosen way of talking lacks, what to do about it, and the other way where that one will do. */
@Composable
internal fun SpeechSetupCard(setup: SpeechSetup, inLive: Boolean, onOpenSettings: () -> Unit, onSwitch: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Spacing.large), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
            Text(stringResource(if (inLive) R.string.voice_talk_live_title else R.string.voice_setup_title), style = MaterialTheme.typography.titleMedium)
            val lines = if (inLive) listOf(stringResource(if (setup.live == LiveOffer.NeedsKey) R.string.voice_talk_live_needs_key else R.string.voice_talk_live_unknown))
            else speechIssueLines(setup.issues)
            for (line in lines) Text(line, style = MaterialTheme.typography.bodyMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                Button(onClick = onOpenSettings) { Text(stringResource(R.string.voice_setup_open)) }
                TextButton(onClick = setup.recheck, enabled = !setup.checking) { Text(stringResource(R.string.voice_setup_recheck)) }
                if (inLive) TextButton(onClick = onSwitch) { Text(stringResource(R.string.voice_talk_use_chained)) }
                else if (setup.live == LiveOffer.Available) TextButton(onClick = onSwitch) { Text(stringResource(R.string.voice_talk_use_live)) }
            }
            val general = stringResource(R.string.voice_setup_how)
            val restart = stringResource(R.string.voice_setup_restart)
            val liveHow = stringResource(R.string.voice_talk_live_how)
            val profile = setup.profile.ifEmpty { "default" }
            val command = "hermes -p $profile config set tts.edge.voice ${edgeVoiceFor(LocalConfiguration.current.locales[0])}"
            val voiceHow = stringResource(R.string.voice_setup_voice_how, command)
            val how = buildList {
                if (!inLive) {
                    if (setup.issues.any { it.fault != SpeechFault.WrongVoice }) add(general)
                    if (setup.issues.any { it.fault == SpeechFault.WrongVoice }) add(voiceHow)
                    if (setup.issues.any { it.fault == SpeechFault.NotInstalled }) add(restart)
                } else if (setup.live == LiveOffer.NeedsKey) add(liveHow)
            }
            for (line in how) Text(line, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
