package me.zerot2.talaria.ui.signin

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import me.zerot2.talaria.R

/**
 * Along the bottom of the sign-in screen: help with connecting, and behind "Advanced" what few
 * need, the extra headers a proxy asks for and the dashboards already saved.
 *
 * @param onGuide null where there is nothing new to connect: signing in again to a saved dashboard
 * @param onHeaders null in the same case
 * @param onDashboards null when there is no saved dashboard to go to, or a way back to them already
 */
@Composable
internal fun RowScope.SignInFooter(
    headerCount: Int,
    onGuide: (() -> Unit)?,
    onHeaders: (() -> Unit)?,
    onDashboards: (() -> Unit)?,
) {
    // Quiet, in the colour of secondary text: the sign-in button is what the screen is for.
    val quiet = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurfaceVariant)
    if (onGuide != null) TextButton(onClick = onGuide, colors = quiet) { Text(stringResource(R.string.guide_open)) }
    if (onHeaders == null && onDashboards == null) return
    if (onGuide != null) Text("·", color = MaterialTheme.colorScheme.onSurfaceVariant)
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }, colors = quiet) { Text(stringResource(R.string.signin_advanced)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            if (onHeaders != null) {
                DropdownMenuItem(
                    text = { Text(if (headerCount == 0) stringResource(R.string.headers_title) else stringResource(R.string.headers_count, headerCount)) },
                    onClick = {
                        open = false
                        onHeaders()
                    },
                )
            }
            if (onDashboards != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.dashboards_saved)) },
                    onClick = {
                        open = false
                        onDashboards()
                    },
                )
            }
        }
    }
}
