package me.zerot2.talaria.ui.account

import android.content.ClipData
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import me.zerot2.talaria.R
import me.zerot2.talaria.notify.NotifyTrace
import me.zerot2.talaria.notify.shown
import me.zerot2.talaria.ui.theme.Spacing

/** The newest steps; the rest is in what is copied. */
private const val ON_SCREEN = 120

/** What became of each notification on this phone, newest first, to read or to copy into a bug report. */
@Composable
internal fun NotifyTraceRows(trace: NotifyTrace) {
    val lines by trace.lines.collectAsStateWithLifecycle()
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    LaunchedEffect(trace) { trace.load() }
    Column(Modifier.padding(horizontal = Spacing.large, vertical = Spacing.medium), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
        Text(stringResource(R.string.notify_trace_about), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
            TextButton(enabled = lines.isNotEmpty(), onClick = {
                val all = lines.joinToString("\n") { it.shown() }
                scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("Talaria", all))) }
            }) { Text(stringResource(R.string.action_copy)) }
            TextButton(enabled = lines.isNotEmpty(), onClick = { trace.clear() }) { Text(stringResource(R.string.notify_trace_clear)) }
        }
        if (lines.isEmpty()) Text(stringResource(R.string.notify_trace_empty), style = MaterialTheme.typography.bodyMedium)
        for (line in lines.takeLast(ON_SCREEN).asReversed()) {
            Text(line.shown(), style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
        }
    }
}
