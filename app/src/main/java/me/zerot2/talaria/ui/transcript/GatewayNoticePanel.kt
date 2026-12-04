package me.zerot2.talaria.ui.transcript

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.zerot2.talaria.R
import me.zerot2.talaria.chat.GatewayNotice
import me.zerot2.talaria.ui.theme.Spacing

@Composable
internal fun GatewayNoticePanel(model: TranscriptViewModel) {
    val notices by model.gatewayNotices.collectAsStateWithLifecycle(initialValue = emptyList())
    GatewayNoticeList(notices, model::dismissGatewayNotice)
}

@Composable
internal fun GatewayNoticeList(notices: List<GatewayNotice>, onDismiss: (GatewayNotice) -> Unit) {
    if (notices.isNotEmpty()) Surface(color = MaterialTheme.colorScheme.secondaryContainer, shape = MaterialTheme.shapes.medium) {
        Column(Modifier.fillMaxWidth().heightIn(max = 160.dp).verticalScroll(rememberScrollState()).padding(Spacing.small)) {
            for (notice in notices) key(notice.key) {
                Text(notice.text, style = MaterialTheme.typography.titleSmall)
                if (notice.detail.isNotEmpty() && notice.detail != notice.text) Text(notice.detail)
                TextButton(onClick = { onDismiss(notice) }) { Text(stringResource(R.string.gateway_notice_dismiss)) }
            }
        }
    }
}
