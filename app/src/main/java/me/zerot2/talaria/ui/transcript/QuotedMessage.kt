package me.zerot2.talaria.ui.transcript

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import me.zerot2.talaria.R
import me.zerot2.talaria.chat.plainPreview

/** Keep the original Markdown in drafts, queue entries and history. Only the input displays the body alone. */
internal data class QuotedMessage(val blocks: List<String>, val body: String) {
    fun compose(reply: String = body): String = blocks.joinToString("") { "$it\n\n" } + reply

    fun addQuote(text: String): String {
        val block = text.trim().lines().joinToString("\n") { "> $it" }
        return copy(blocks = blocks + block).compose()
    }
}

internal fun splitQuotes(text: String, composing: Boolean = false): QuotedMessage {
    val blocks = mutableListOf<String>()
    var start = 0
    while (text.startsWith("> ", start)) {
        val end = text.indexOf("\n\n", start)
        if (end < 0 && composing) break
        val block = text.substring(start, if (end < 0) text.length else end)
        if (block.lineSequence().any { !it.startsWith("> ") }) break
        blocks.add(block)
        start = if (end < 0) text.length else end + 2
    }
    return QuotedMessage(blocks, text.substring(start))
}

@Composable
internal fun QuoteCards(message: QuotedMessage, onChange: ((String) -> Unit)? = null) {
    if (message.blocks.isEmpty()) return
    val limit = if (onChange == null) Modifier else Modifier.heightIn(max = 156.dp).verticalScroll(rememberScrollState())
    Column(limit, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        message.blocks.forEachIndexed { index, block ->
            var expanded by remember(block) { mutableStateOf(false) }
            val text = remember(block) { block.lineSequence().joinToString("\n") { it.removePrefix("> ") } }
            val preview = remember(text) { plainPreview(text.take(512)).ifBlank { text.take(512) } }
            val ink = LocalContentColor.current
            Row(
                Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).background(ink.copy(alpha = 0.07f)),
                verticalAlignment = Alignment.Top,
            ) {
                Row(Modifier.weight(1f).clickable { expanded = !expanded }.padding(10.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.action_quote), style = MaterialTheme.typography.labelMedium)
                        Text(
                            if (expanded) text else preview,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = if (expanded) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Icon(painterResource(R.drawable.ic_up), stringResource(if (expanded) R.string.action_collapse else R.string.action_expand),
                        Modifier.size(18.dp).rotate(if (expanded) 0f else 180f))
                }
                if (onChange != null) IconButton(onClick = {
                    onChange(message.copy(blocks = message.blocks.filterIndexed { i, _ -> i != index }).compose())
                }) {
                    Icon(painterResource(R.drawable.ic_close), stringResource(R.string.action_remove))
                }
            }
        }
    }
}
