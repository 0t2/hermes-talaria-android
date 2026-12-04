package me.zerot2.talaria.ui.signin

import me.zerot2.talaria.ui.theme.Spacing
import me.zerot2.talaria.ui.theme.AppStyle
import androidx.compose.material3.ListItemDefaults
import androidx.compose.ui.graphics.Color
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import me.zerot2.talaria.ui.components.AppListItem
import androidx.compose.material3.MaterialTheme
import me.zerot2.talaria.ui.components.AppBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import me.zerot2.talaria.R

/** How the phone will reach the computer Hermes runs on. */
enum class Reach { Tailscale, SameWifi, OwnHttps }

/**
 * The words to send to Hermes, wherever the user already talks to it, so that it sets its own
 * dashboard up for the app. The app sends nothing itself. The words are in the app's language
 * (`connect_prompt.xml` in each `res/values` folder); the link and the commands in them are not translated.
 *
 * Whatever the answers, the prompt keeps sign-in on and the port off the internet: a dashboard
 * without sign-in gives whoever reaches it the computer.
 *
 * @param text reads a string resource, as `Resources.getString` does
 * @param running the dashboard is already running
 * @param hasLogin it already has a username and password
 */
fun connectPrompt(text: (Int) -> String, running: Boolean, hasLogin: Boolean, reach: Reach): String {
    val steps = listOf(
        listOf(text(if (running) R.string.connect_prompt_running else R.string.connect_prompt_start)),
        listOf(text(if (hasLogin) R.string.connect_prompt_has_login else R.string.connect_prompt_new_login), text(R.string.connect_prompt_keep_sign_in)),
        listOf(text(R.string.connect_prompt_secret)),
        listOf(
            text(
                when (reach) {
                    Reach.Tailscale -> R.string.connect_prompt_tailscale
                    Reach.SameWifi -> R.string.connect_prompt_wifi
                    Reach.OwnHttps -> R.string.connect_prompt_https
                },
            ),
            text(R.string.connect_prompt_no_internet),
        ),
        listOf(text(R.string.connect_prompt_check)),
        listOf(text(R.string.connect_prompt_report), LINK_SHAPE, text(R.string.connect_prompt_no_password), text(R.string.connect_prompt_qr)),
    )
    return buildString {
        appendLine(text(R.string.connect_prompt_intro))
        for ((index, lines) in steps.withIndex()) {
            appendLine()
            append("${index + 1}. ").appendLine(lines.first())
            for (line in lines.drop(1)) append("   ").appendLine(line)
        }
    }.trimEnd()
}

/** The link the prompt asks for, with the places to fill in. */
const val LINK_SHAPE = "talaria://connect?url=ADDRESS&username=USERNAME"

/** "Need help connecting?": three questions, and the prompt they make, to copy or share. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectGuide(onDismiss: () -> Unit) {
    var running by rememberSaveable { mutableStateOf(true) }
    var hasLogin by rememberSaveable { mutableStateOf(false) }
    var reach by rememberSaveable { mutableStateOf(Reach.Tailscale) }
    val context = LocalContext.current
    val prompt = connectPrompt(context::getString, running, hasLogin, reach)
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    AppBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(bottom = Spacing.extraLarge)) {
            Text(stringResource(R.string.guide_title), Modifier.padding(horizontal = Spacing.extraLarge), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.guide_help), Modifier.padding(horizontal = Spacing.extraLarge, vertical = Spacing.small), color = MaterialTheme.colorScheme.onSurfaceVariant)
            AppListItem(
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.toggleable(value = running, role = Role.Switch, onValueChange = { running = it }),
                headlineContent = { Text(stringResource(R.string.guide_running)) },
                trailingContent = { Switch(checked = running, onCheckedChange = null) },
            )
            AppListItem(
                colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                modifier = Modifier.toggleable(value = hasLogin, role = Role.Switch, onValueChange = { hasLogin = it }),
                headlineContent = { Text(stringResource(R.string.guide_has_login)) },
                trailingContent = { Switch(checked = hasLogin, onCheckedChange = null) },
            )
            Text(stringResource(R.string.guide_reach), Modifier.padding(horizontal = Spacing.extraLarge, vertical = Spacing.small), style = MaterialTheme.typography.titleSmall)
            for ((way, label) in listOf(Reach.Tailscale to R.string.guide_reach_tailscale, Reach.SameWifi to R.string.guide_reach_wifi, Reach.OwnHttps to R.string.guide_reach_https)) {
                AppListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    modifier = Modifier.clickable { reach = way },
                    leadingContent = { RadioButton(selected = reach == way, onClick = null) },
                    headlineContent = { Text(stringResource(label)) },
                )
            }
            Surface(Modifier.padding(horizontal = Spacing.extraLarge, vertical = Spacing.small).fillMaxWidth().heightIn(max = 220.dp), color = MaterialTheme.colorScheme.surfaceContainerHighest, shape = MaterialTheme.shapes.medium) {
                Text(prompt, Modifier.verticalScroll(rememberScrollState()).padding(Spacing.medium), style = MaterialTheme.typography.bodySmall, fontFamily = AppStyle.codeFont)
            }
            Row(Modifier.padding(horizontal = Spacing.extraLarge), horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                Button(onClick = { scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Talaria", prompt))) } }) { Text(stringResource(R.string.action_copy)) }
                OutlinedButton(
                    onClick = {
                        try {
                            context.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, prompt), null))
                        } catch (_: ActivityNotFoundException) {
                        }
                    },
                ) { Text(stringResource(R.string.action_share)) }
            }
        }
    }
}
