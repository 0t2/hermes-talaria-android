package me.zerot2.talaria.ui.transcript

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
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
        // Scroll just the text for a single notice so its close button stays in place.
        val single = notices.size == 1
        val panel = Modifier.fillMaxWidth().heightIn(max = 160.dp)
        Column(if (single) panel else panel.verticalScroll(rememberScrollState())) {
            for (notice in notices) key(notice.key) {
                Row(Modifier.fillMaxWidth()) {
                    val body = Modifier.weight(1f)
                    val text = if (single) body.verticalScroll(rememberScrollState()) else body
                    Column(text.padding(start = Spacing.medium, top = Spacing.small, bottom = Spacing.small)) {
                        Text(notice.text, style = MaterialTheme.typography.titleSmall)
                        if (notice.detail.isNotEmpty() && notice.detail != notice.text) Text(notice.detail)
                    }
                    IconButton(onClick = { onDismiss(notice) }) {
                        Icon(painterResource(R.drawable.ic_close), stringResource(R.string.gateway_notice_dismiss))
                    }
                }
            }
        }
    }
}
