package me.zerot2.talaria.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.zerot2.talaria.R
import me.zerot2.talaria.integration.Launch
import me.zerot2.talaria.integration.WatchedChat

@Composable
internal fun RunningRepliesDialog(
    replies: List<WatchedChat>, dashboardName: (String) -> String?,
    choose: (Launch.Chat) -> Unit, dismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(R.string.status_running)) },
        text = {
            if (replies.isEmpty()) Text(stringResource(R.string.chat_activity_empty))
            else LazyColumn(Modifier.heightIn(max = 400.dp)) {
                items(replies) { reply ->
                    val chat = reply.chat
                    val detail = listOfNotNull(chat.dashboard?.let(dashboardName), reply.bot.takeIf {
                        it.isNotBlank() && it != chat.title && chat.title.isNotBlank()
                    }).joinToString(" · ")
                    ListItem(
                        modifier = Modifier.fillMaxWidth().clickable { choose(chat) },
                        headlineContent = {
                            Text(chat.title.ifBlank { reply.label(stringResource(R.string.chat_untitled)) },
                                maxLines = 2, overflow = TextOverflow.Ellipsis)
                        },
                        supportingContent = if (detail.isEmpty()) null else ({ Text(detail) }),
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.action_close)) } },
    )
}
