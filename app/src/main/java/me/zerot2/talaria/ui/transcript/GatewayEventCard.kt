package me.zerot2.talaria.ui.transcript

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import me.zerot2.talaria.R
import me.zerot2.talaria.chat.EventDetails
import me.zerot2.talaria.chat.NoticeItem
import me.zerot2.talaria.chat.ToolOutputRisk
import me.zerot2.talaria.ui.theme.Spacing

@Composable
internal fun GatewayEventCard(item: NoticeItem, details: EventDetails) {
    OutlinedCard {
        Column(Modifier.padding(Spacing.medium), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
            val title = when (details) {
                is EventDetails.Plugin -> R.string.detail_plugin
                is EventDetails.Reference -> R.string.detail_reference
                is EventDetails.Task -> when (item.kind) {
                    "btw.complete" -> R.string.detail_side_question
                    "preview.restart.complete" -> R.string.detail_preview
                    else -> R.string.detail_background
                }
            }
            Text(stringResource(title), style = MaterialTheme.typography.titleSmall)
            when (details) {
                is EventDetails.Plugin -> {
                    Text(stringResource(R.string.detail_plugin_id, details.plugin, details.card))
                    details.directive?.let { Text(stringResource(R.string.detail_directive, it)) }
                    details.attrs.forEach { (name, value) -> Text(stringResource(R.string.detail_attribute, name, value)) }
                }
                is EventDetails.Reference -> {
                    details.label?.let { Text(it) }
                    details.index?.let { index ->
                        Text(if (details.count == null) stringResource(R.string.detail_slot, index)
                            else stringResource(R.string.detail_slots, index, details.count))
                    } ?: details.count?.let { Text(stringResource(R.string.detail_slot_count, it)) }
                }
                is EventDetails.Task -> {
                    details.id?.let { Text(stringResource(R.string.detail_task_id, it)) }
                    details.question?.let { Text(stringResource(R.string.detail_question, it)) }
                }
            }
            if (item.detail.isNotEmpty()) Text(item.detail)
        }
    }
}

@Composable
internal fun ToolRiskDetails(risk: ToolOutputRisk) {
    Column(Modifier.padding(Spacing.small)) {
        Text(stringResource(R.string.detail_risk), style = MaterialTheme.typography.titleSmall)
        if (risk.toolId.isNotEmpty()) Text(stringResource(R.string.detail_call_id, risk.toolId))
        risk.level?.let { Text(stringResource(R.string.detail_risk_level, it)) }
        risk.findings.forEach { Text(it) }
        risk.redacted?.let { Text(stringResource(if (it) R.string.detail_redacted else R.string.detail_unredacted)) }
    }
}
