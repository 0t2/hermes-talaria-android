package me.zerot2.talaria.ui.signin

import me.zerot2.talaria.ui.theme.Spacing
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import me.zerot2.talaria.ui.components.AppBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.ConnectLink
import me.zerot2.talaria.auth.Saved
import me.zerot2.talaria.net.AddressException
import me.zerot2.talaria.net.ServerAddress
import me.zerot2.talaria.ui.errorText

/** A connect link as the app took it, waiting for the user to say yes. Held in memory only. */
class ConnectRequest(
    val link: ConnectLink,
    /** The link carried a password and came from outside the app, where a password is not accepted. */
    val passwordDropped: Boolean = false,
)

/** What a connect link asks for, once looked at: what to show, and what may be offered. */
sealed interface ConnectOffer {
    /** The address is not one the app will go to. */
    data class Refused(val problem: AddressException) : ConnectOffer

    /** That dashboard and user are saved already: the link may switch to them, and change nothing. */
    data class Known(val saved: Saved) : ConnectOffer

    /** @param loopback the address is this device itself, where no Hermes runs */
    data class New(val server: ServerAddress, val loopback: Boolean) : ConnectOffer
}

/**
 * Looks at a link without sending anything anywhere: no probe, no name lookup. A link could
 * otherwise make the phone knock on any door, or tell whoever made it that the app is installed.
 */
fun connectOffer(link: ConnectLink, saved: Collection<Saved>): ConnectOffer {
    val server = try {
        ServerAddress.parse(link.url)
    } catch (e: AddressException) {
        return ConnectOffer.Refused(e)
    }
    // A link never changes a saved dashboard: it cannot move one to another address, and so cannot send its tokens or headers elsewhere.
    saved.firstOrNull { it.address == server.value && (link.username == null || it.username == link.username) }?.let { return ConnectOffer.Known(it) }
    val host = server.host
    return ConnectOffer.New(server, loopback = host == "localhost" || host.endsWith(".localhost") || host == "::1" || host.startsWith("127."))
}

/**
 * Shows what a link or a scanned code says and asks. Nothing connects until [onContinue].
 *
 * @param onContinue opens the sign-in form filled in from the link
 * @param onSwitch shows the saved dashboard the link names
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ConnectSheet(request: ConnectRequest, offer: ConnectOffer, onContinue: () -> Unit, onSwitch: (id: String) -> Unit, onDismiss: () -> Unit) {
    AppBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.extraLarge).padding(bottom = Spacing.extraLarge), verticalArrangement = Arrangement.spacedBy(Spacing.medium)) {
            Text(stringResource(R.string.connect_title), style = MaterialTheme.typography.titleLarge)
            when (offer) {
                is ConnectOffer.Refused -> {
                    Text(request.link.url.take(200), style = MaterialTheme.typography.bodyMedium)
                    Text(errorText(offer.problem), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.action_close)) }
                }
                is ConnectOffer.Known -> {
                    Text(offer.saved.name, style = MaterialTheme.typography.headlineSmall)
                    Text(listOf(offer.saved.address, offer.saved.username).filter { it.isNotBlank() }.joinToString(" · "), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(stringResource(R.string.connect_known))
                    Button(onClick = { onSwitch(offer.saved.id) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.connect_switch)) }
                }
                is ConnectOffer.New -> {
                    // The host as the connection will use it: a look-alike name in another script shows as what it is.
                    Text(offer.server.host, style = MaterialTheme.typography.headlineSmall)
                    Text(offer.server.value, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    if (!offer.server.isHttps) Text(stringResource(R.string.connect_not_encrypted), color = MaterialTheme.colorScheme.tertiary)
                    if (offer.loopback) Text(stringResource(R.string.connect_loopback), color = MaterialTheme.colorScheme.tertiary)
                    request.link.username?.let { Text(stringResource(R.string.connect_username, it)) }
                    when {
                        request.passwordDropped -> Text(stringResource(R.string.connect_password_dropped))
                        request.link.password != null -> Text(stringResource(R.string.connect_password_included))
                    }
                    Text(stringResource(R.string.connect_warning), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(onClick = onContinue, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(if (request.link.password != null) R.string.action_sign_in else R.string.connect_continue))
                    }
                }
            }
        }
    }
}
