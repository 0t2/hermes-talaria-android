package me.zerot2.talaria.ui.transcript

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import me.zerot2.talaria.R
import me.zerot2.talaria.TalariaApplication
import me.zerot2.talaria.chat.reportParts
import me.zerot2.talaria.chat.reportPreview
import me.zerot2.talaria.ui.RemoteImage
import me.zerot2.talaria.ui.files.LocalOpenPath
import me.zerot2.talaria.chat.ScheduledReport
import me.zerot2.talaria.ui.theme.Spacing

internal val LocalReportSession = staticCompositionLocalOf<String?> { null }

@Composable
internal fun ReportBody(text: String, rowKey: String, sessionId: String? = LocalReportSession.current) {
    var opened by remember(text, sessionId) { mutableStateOf<me.zerot2.talaria.chat.ReportPart?>(null) }
    val loader = me.zerot2.talaria.ui.rememberSessionMedia(sessionId)
    CompositionLocalProvider(me.zerot2.talaria.ui.LocalMediaLoader provides loader, LocalReportSession provides sessionId) {
        opened?.let { part ->
            val path = requireNotNull(part.path)
            if (part.image) me.zerot2.talaria.ui.ImageViewer(listOf(path), 0, onDismiss = { opened = null })
            else me.zerot2.talaria.ui.files.FileViewer(path, sessionId, onDismiss = { opened = null })
        }
        remember(text) { reportParts(text) }.forEachIndexed { index, part ->
            val path = part.path
            if (path == null) ReplyBody(part.text, "$rowKey:$index")
            else {
                if (part.image) RemoteImage(path, onClick = { opened = part })
                CompositionLocalProvider(LocalOpenPath provides { _: String -> opened = part }) { FileChip(path) }
            }
        }
    }
}

@Composable
internal fun ScheduledReportCard(report: ScheduledReport, rowKey: String) {
    val prefs = (LocalContext.current.applicationContext as TalariaApplication).container.preferences
    var expanded by rememberSaveable(rowKey, prefs.expandedReports) { mutableStateOf(prefs.expandedReports) }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(Spacing.medium)) {
            Text(report.job, style = MaterialTheme.typography.titleMedium)
            if (expanded) ReportBody(report.body, rowKey)
            else Text(remember(report.body) { reportPreview(report.body) }, maxLines = 3, overflow = TextOverflow.Ellipsis)
            TextButton(onClick = { expanded = !expanded }) {
                Text(stringResource(if (expanded) R.string.report_less else R.string.report_more))
            }
        }
    }
}
