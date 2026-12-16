package me.zerot2.talaria.ui.transcript

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.LocalTime
import me.zerot2.talaria.R
import me.zerot2.talaria.ui.chats.ChatProjectsViewModel
import me.zerot2.talaria.ui.chats.folderName
import me.zerot2.talaria.ui.components.AppBottomSheet
import me.zerot2.talaria.ui.components.AppListItem
import me.zerot2.talaria.ui.components.ChatAvatar
import me.zerot2.talaria.ui.theme.Spacing

/**
 * Where a chat not yet begun will work, and who will answer it: [bot] by the name the user gave it,
 * [place] the project or folder it starts in. [onChange] asks for another place.
 */
internal class NewChatStart(val bot: String, val profile: String, val place: String, val onChange: () -> Unit)

/** Set only while a new chat has nothing in it; where it starts can be changed until the first message. */
internal val LocalNewChatStart = compositionLocalOf<NewChatStart?> { null }

private val greetings = ChatGreetings()

/** Keep the greeting while the user drafts a message or chooses a folder. */
@Composable
internal fun NewChatStartPanel(start: NewChatStart, modifier: Modifier = Modifier) {
    val greeting = rememberSaveable(start.profile) { greetings.next(LocalTime.now().hour) }
    val identity = if (start.profile.isBlank() || start.profile == start.bot) start.bot else "${start.bot} · @${start.profile}"
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(horizontal = Spacing.roomy),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(Spacing.medium),
    ) {
        ChatAvatar(Modifier.size(48.dp))
        Text(
            identity,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Text(
            stringResource(greeting),
            style = MaterialTheme.typography.headlineSmall.copy(lineBreak = LineBreak.Heading),
            fontFamily = FontFamily.Serif,
            textAlign = TextAlign.Center,
        )
    }
}

/** A single localized label above the composer, with the chosen place emphasized. */
@Composable
internal fun StartInButton(start: NewChatStart) {
    val label = stringResource(R.string.start_in, start.place)
    val emphasis = SpanStyle(color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
    TextButton(onClick = start.onChange, modifier = Modifier.padding(start = Spacing.small)) {
        Text(
            buildAnnotatedString {
                append(label)
                val from = label.lastIndexOf(start.place)
                if (from >= 0) addStyle(emphasis, from, from + start.place.length)
            },
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false),
        )
        Icon(painterResource(R.drawable.ic_expand), null, Modifier.padding(start = 4.dp).size(18.dp),
            tint = MaterialTheme.colorScheme.onSurface)
    }
}

/** What the start button says for [cwd]: the project working there, else the folder's name; the default folder for null. */
@Composable
internal fun startPlace(projects: ChatProjectsViewModel, cwd: String?): String =
    if (cwd == null) stringResource(R.string.start_in_default_folder)
    else projects.projects.firstOrNull { !it.isNoProject && it.workspace == cwd }?.label ?: folderName(cwd).ifEmpty { cwd }

/**
 * Where a new chat starts: one of the profile's projects, the default project marked, Hermes' default folder,
 * or another folder on the host.
 *
 * @param defaultFolder Hermes' default folder as the server says it; null while it is not known
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun StartInSheet(
    projects: ChatProjectsViewModel,
    cwd: String?,
    defaultFolder: String?,
    onChoose: (String?) -> Unit,
    onOther: () -> Unit,
    onDismiss: () -> Unit,
) {
    val targets = projects.chips.filter { !it.isNoProject && it.workspace != null }
    AppBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(
                stringResource(R.string.start_in_title),
                Modifier.padding(horizontal = Spacing.extraLarge, vertical = Spacing.small),
                style = MaterialTheme.typography.titleMedium,
            )
            if (targets.isNotEmpty()) Text(
                stringResource(R.string.start_in_projects),
                Modifier.padding(horizontal = Spacing.extraLarge, vertical = Spacing.small),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            for (project in targets) {
                val path = project.workspace!!
                StartRow(
                    icon = R.drawable.ic_folder_outline,
                    title = project.label,
                    badge = if (project.id == projects.activeId) stringResource(R.string.project_default) else null,
                    path = path,
                    chosen = cwd == path,
                ) { onChoose(path) }
            }
            if (targets.isNotEmpty()) HorizontalDivider(Modifier.padding(vertical = Spacing.small))
            StartRow(
                icon = R.drawable.ic_folder,
                title = stringResource(R.string.start_in_default_folder),
                path = defaultFolder,
                chosen = cwd == null,
            ) { onChoose(null) }
            StartRow(icon = R.drawable.ic_add, title = stringResource(R.string.start_in_other), chosen = false, onClick = onOther)
            HorizontalDivider(Modifier.padding(top = Spacing.small))
            Text(
                stringResource(R.string.start_in_hint),
                Modifier.padding(horizontal = Spacing.extraLarge, vertical = Spacing.medium),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(Spacing.large))
        }
    }
}

@Composable
private fun StartRow(icon: Int, title: String, chosen: Boolean, badge: String? = null, path: String? = null, onClick: () -> Unit) {
    AppListItem(
        modifier = Modifier.semantics { selected = chosen }.clickable(onClick = onClick),
        leadingContent = { Icon(painterResource(icon), null) },
        headlineContent = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                badge?.let {
                    Surface(shape = CircleShape, color = MaterialTheme.colorScheme.secondaryContainer) {
                        Text(it, Modifier.padding(horizontal = 8.dp, vertical = 2.dp), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        },
        supportingContent = path?.let { { Text(it, maxLines = 1, overflow = TextOverflow.Ellipsis) } },
        trailingContent = if (chosen) ({ Icon(painterResource(R.drawable.ic_check), stringResource(R.string.bot_in_use)) }) else null,
        colors = ListItemDefaults.colors(containerColor = Color.Transparent),
    )
}
