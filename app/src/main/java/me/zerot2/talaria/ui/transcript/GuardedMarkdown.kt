package me.zerot2.talaria.ui.transcript

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import me.zerot2.talaria.TalariaApplication
import java.net.URI
import java.net.URISyntaxException
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.res.stringResource
import me.zerot2.talaria.R
import me.zerot2.talaria.chat.COMMAND_SCHEME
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
    val preferences = (LocalContext.current.applicationContext as TalariaApplication).container.preferences
    fun launch(url: String) {
        try {
            open.openUri(url)
        } catch (_: IllegalArgumentException) {
            // Android has no handler for the address.
        }
    }
    var asked by remember { mutableStateOf<String?>(null) }
    val commands = LocalReplyCommands.current
    val guard = remember(openPath, open, preferences, commands) {
        object : UriHandler {
            override fun openUri(uri: String) {
                if (openPath != null && uri.startsWith(COMMAND_SCHEME)) {
                    commands?.pick?.invoke(uri.removePrefix(COMMAND_SCHEME))
                    return
                }
                val path = if (openPath != null) pathOfLink(uri) else null
                if (path != null) openPath?.invoke(path)
                else if (isWebLink(uri)) {
                    val host = trustableHost(uri)
                    if (host != null && host in preferences.trustedDomains) launch(uri) else asked = uri
                }
            }
        }
    }
    CompositionLocalProvider(LocalUriHandler provides guard) {
        MessageMarkdown(text, modifier, streaming, guardLinks = true, allowPaths = openPath != null)
    }
    asked?.let { url ->
        val host = remember(url) { trustableHost(url) }
        var trust by remember(url) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { asked = null },
            title = { Text(stringResource(R.string.group_link_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(url, fontFamily = AppStyle.codeFont)
                    if (host != null) {
                        Row(
                            Modifier.fillMaxWidth().toggleable(trust, role = Role.Checkbox) { trust = it }.heightIn(min = 48.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = trust, onCheckedChange = null, modifier = Modifier.padding(end = 10.dp))
                            Text(stringResource(R.string.link_trust, host))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    asked = null
                    if (trust && host != null) preferences.trustDomain(host, true)
                    launch(url)
                }) { Text(stringResource(R.string.group_link_open)) }
            },
            dismissButton = { TextButton(onClick = { asked = null }) { Text(stringResource(R.string.action_cancel)) } },
        )
    }
}

internal fun isWebLink(uri: String): Boolean =
    uri.startsWith("https://", ignoreCase = true) || uri.startsWith("http://", ignoreCase = true)

/** Do not remember ambiguous authorities or URLs containing credentials. */
internal fun trustableHost(link: String): String? {
    val uri = try { URI(link) } catch (_: URISyntaxException) { return null }
    if (!uri.scheme.equals("https", ignoreCase = true) || uri.rawUserInfo != null) return null
    val host = uri.host?.lowercase() ?: return null
    val port = uri.port
    if (port != -1 && port !in 1..65535) return null
    val authority = if (port == -1) host else "$host:$port"
    if (!authority.equals(uri.rawAuthority, ignoreCase = true)) return null
    return if (port == 443) host else authority
}
