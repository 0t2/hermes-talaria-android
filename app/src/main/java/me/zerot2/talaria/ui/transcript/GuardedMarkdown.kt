package me.zerot2.talaria.ui.transcript

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.stringResource
import me.zerot2.talaria.R
import me.zerot2.talaria.chat.pathOfLink
import me.zerot2.talaria.ui.theme.AppStyle

/** Opens host files in Talaria and asks before handing a web link to Android. */
@Composable
internal fun GuardedMarkdown(
    text: String,
    modifier: Modifier = Modifier,
    streaming: Boolean = false,
    openPath: ((String) -> Unit)? = null,
) {
    val open = LocalUriHandler.current
    var asked by remember { mutableStateOf<String?>(null) }
    val guard = remember(openPath) {
        object : UriHandler {
            override fun openUri(uri: String) {
                val path = if (openPath != null) pathOfLink(uri) else null
                if (path != null) openPath?.invoke(path)
                else if (isWebLink(uri)) asked = uri
            }
        }
    }
    CompositionLocalProvider(LocalUriHandler provides guard) {
        MessageMarkdown(text, modifier, streaming, guardLinks = true, allowPaths = openPath != null)
    }
    asked?.let { url ->
        AlertDialog(
            onDismissRequest = { asked = null },
            title = { Text(stringResource(R.string.group_link_title)) },
            text = { Text(url, fontFamily = AppStyle.codeFont) },
            confirmButton = {
                TextButton(onClick = {
                    asked = null
                    try {
                        open.openUri(url)
                    } catch (_: IllegalArgumentException) {
                        // Android has no handler for the address.
                    }
                }) { Text(stringResource(R.string.group_link_open)) }
            },
            dismissButton = { TextButton(onClick = { asked = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

internal fun isWebLink(uri: String): Boolean =
    uri.startsWith("https://", ignoreCase = true) || uri.startsWith("http://", ignoreCase = true)
