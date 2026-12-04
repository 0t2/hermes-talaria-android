package me.zerot2.talaria.ui.dashboards

import me.zerot2.talaria.ui.theme.Spacing
import me.zerot2.talaria.ui.SECURE_SHEET
import me.zerot2.talaria.ui.SecureWindow
import androidx.compose.material3.ListItemDefaults
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import me.zerot2.talaria.ui.components.AppListItem
import androidx.compose.material3.MaterialTheme
import me.zerot2.talaria.ui.components.AppBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.ExtraHeader
import me.zerot2.talaria.net.ExtraHeaderRules
import me.zerot2.talaria.net.HeaderProblem
import me.zerot2.talaria.net.ServerAddress

/**
 * The extra headers sent to one dashboard, for a proxy in front of it that wants a credential of
 * its own. Values are typed like passwords and, once in the list, shown as dots: whoever holds
 * the unlocked phone can replace a value, not read it.
 *
 * What is typed here is held in memory only until [onSave]: never in the saved state of the screen.
 *
 * @param address the dashboard, to say why a plain-http one can have none
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HeadersSheet(initial: List<ExtraHeader>, address: ServerAddress?, onSave: (List<ExtraHeader>) -> Unit, onDismiss: () -> Unit) {
    var headers by remember { mutableStateOf(initial) }
    // What is being added: nothing, one header, or the two of a Cloudflare Access service token.
    var adding by remember { mutableStateOf<Boolean?>(null) }
    var name by remember { mutableStateOf("") }
    var value by remember { mutableStateOf("") }
    var problem by remember { mutableStateOf<HeaderProblem?>(null) }
    val canAdd = address?.isHttps == true

    /** Puts [added] in the list if every one of them may be a header. */
    fun add(added: List<ExtraHeader>) {
        val next = added.fold(headers, ExtraHeaderRules::with)
        problem = added.firstNotNullOfOrNull(ExtraHeaderRules::problem) ?: ExtraHeaderRules.problem(address, next)
        if (problem == null) {
            headers = next
            adding = null
            name = ""
            value = ""
        }
    }

    // A header's value is a secret of the same rank as a token.
    SecureWindow()
    AppBottomSheet(onDismissRequest = onDismiss, properties = SECURE_SHEET) {
        Column(
            modifier = Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = Spacing.extraLarge).padding(bottom = Spacing.extraLarge),
            verticalArrangement = Arrangement.spacedBy(Spacing.medium),
        ) {
            Text(stringResource(R.string.headers_title), style = MaterialTheme.typography.titleLarge)
            Text(
                text = stringResource(if (canAdd) R.string.headers_help else R.string.headers_needs_https),
                style = MaterialTheme.typography.bodyMedium,
                color = if (canAdd) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
            )
            for (header in headers) {
                AppListItem(
                    colors = ListItemDefaults.colors(containerColor = Color.Transparent),
                    headlineContent = { Text(header.name) },
                    supportingContent = { Text("••••••••") },
                    trailingContent = {
                        IconButton(onClick = { headers = headers - header }) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.headers_remove, header.name)) }
                    },
                )
            }
            if (canAdd) {
                when (adding) {
                    null -> Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                        OutlinedButton(onClick = { adding = false }) { Text(stringResource(R.string.headers_add)) }
                        OutlinedButton(onClick = { adding = true }) { Text(stringResource(R.string.headers_cloudflare)) }
                    }
                    else -> {
                        val cloudflare = adding == true
                        OutlinedTextField(
                            value = name,
                            onValueChange = { name = it.trim() },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text(stringResource(if (cloudflare) R.string.headers_cloudflare_id else R.string.headers_name)) },
                            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.None, autoCorrectEnabled = false, keyboardType = KeyboardType.Ascii),
                        )
                        OutlinedTextField(
                            value = value,
                            onValueChange = { value = it },
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            label = { Text(stringResource(if (cloudflare) R.string.headers_cloudflare_secret else R.string.headers_value)) },
                            // A password to the keyboard too: it does not learn it, or offer it again.
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                            TextButton(
                                onClick = {
                                    adding = null
                                    problem = null
                                },
                            ) { Text(stringResource(R.string.action_cancel)) }
                            Button(
                                onClick = {
                                    add(
                                        if (cloudflare) {
                                            listOf(ExtraHeader(ExtraHeaderRules.CLOUDFLARE_ID, name), ExtraHeader(ExtraHeaderRules.CLOUDFLARE_SECRET, value.trim()))
                                        } else {
                                            listOf(ExtraHeader(name, value))
                                        },
                                    )
                                },
                                enabled = name.isNotEmpty() && value.isNotEmpty(),
                            ) { Text(stringResource(R.string.headers_add)) }
                        }
                    }
                }
            }
            problem?.let {
                Text(
                    text = stringResource(
                        when (it) {
                            HeaderProblem.NAME -> R.string.headers_problem_name
                            HeaderProblem.RESERVED -> R.string.headers_problem_reserved
                            HeaderProblem.VALUE -> R.string.headers_problem_value
                            HeaderProblem.TOO_LONG -> R.string.headers_problem_long
                            HeaderProblem.TOO_MANY -> R.string.headers_problem_many
                            HeaderProblem.NEEDS_HTTPS -> R.string.headers_needs_https
                        },
                    ),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            Button(onClick = { onSave(headers) }, modifier = Modifier.fillMaxWidth(), enabled = adding == null) { Text(stringResource(R.string.action_save)) }
        }
    }
}
