package me.zerot2.talaria.ui.files

import android.text.format.Formatter
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import me.zerot2.talaria.R
import me.zerot2.talaria.chat.MARKDOWN_TYPES
import me.zerot2.talaria.chat.MAX_PAGE_BYTES
import me.zerot2.talaria.chat.HTML_TYPES
import me.zerot2.talaria.ui.transcript.HtmlDocument
import me.zerot2.talaria.ops.TextFile
import me.zerot2.talaria.ui.theme.AppStyle
import me.zerot2.talaria.ui.theme.Spacing
import me.zerot2.talaria.ui.transcript.GuardedMarkdown

/** Small, rectangular tables only. Keep the source intact for malformed or incomplete files. */
internal fun tableRows(extension: String, file: TextFile): List<List<String>>? {
    val delimiter = when (extension) {
        "csv" -> ','
        "tsv" -> '\t'
        else -> return null
    }
    val text = file.text
    if (file.binary || file.truncated || text.isEmpty()) return null
    val rows = mutableListOf<List<String>>()
    var row = mutableListOf<String>()
    var at = if (text.first() == '\uFEFF') 1 else 0
    var cells = 0
    while (at <= text.length) {
        if (row.size >= 32 || rows.size >= 500 || ++cells > 4000) return null
        val value = if (text.getOrNull(at) == '"') {
            at++
            val field = StringBuilder()
            while (true) {
                val end = text.indexOf('"', at)
                if (end < 0) return null
                field.append(text, at, end)
                at = end + 1
                if (text.getOrNull(at) != '"') break
                field.append('"')
                at++
            }
            field.toString()
        } else {
            val start = at
            while (at < text.length && text[at] != delimiter && text[at] != '\n' && text[at] != '\r') {
                if (text[at++] == '"') return null
            }
            text.substring(start, at)
        }
        if (value.length > 4096) return null
        row.add(value)
        when (text.getOrNull(at++)) {
            delimiter -> continue
            '\r' -> if (text.getOrNull(at) == '\n') at++
            '\n', null -> Unit
            else -> return null
        }
        if (rows.isNotEmpty() && rows.first().size != row.size) return null
        rows.add(row)
        row = mutableListOf()
        if (at >= text.length) break
    }
    return rows.takeIf { it.first().size > 1 }
}

@Composable
internal fun DocumentPreview(file: TextFile, extension: String, rows: List<List<String>>?) {
    val markdown = extension in MARKDOWN_TYPES
    val html = remember(file, extension) {
        extension in HTML_TYPES && !file.truncated && !file.binary && file.byteSize <= MAX_PAGE_BYTES &&
            '�' !in file.text && '\u0000' !in file.text
    }
    val formatted = (html || markdown || rows != null) && file.text.isNotEmpty()
    var source by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = Spacing.large),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(Spacing.small),
        ) {
            Text(Formatter.formatShortFileSize(LocalContext.current, file.byteSize), Modifier.weight(1f),
                style = typography.labelMedium, color = colors.onSurfaceVariant)
            if (formatted) {
                TextButton(onClick = { source = !source }) {
                    Text(stringResource(when {
                        !source -> R.string.files_show_source
                        html -> R.string.files_preview
                        else -> R.string.files_show_rendered
                    }))
                }
            }
        }
        if (file.truncated) {
            Text(stringResource(R.string.files_truncated), Modifier.padding(horizontal = Spacing.large, vertical = Spacing.small),
                style = typography.bodySmall, color = colors.onSurfaceVariant)
        }
        HorizontalDivider(color = colors.outlineVariant)
        key(source) {
            when {
                file.text.isEmpty() -> Text(stringResource(R.string.files_empty_document), Modifier.padding(Spacing.large), color = colors.onSurfaceVariant)
                html && !source -> HtmlDocument(file.text) { source = true }
                rows != null && !source -> TablePreview(rows)
                else -> Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Spacing.large)) {
                    SelectionContainer {
                        when {
                            markdown && !source -> GuardedMarkdown(file.text, Modifier.fillMaxWidth())
                            extension == "txt" || extension == "log" -> Text(file.text, style = typography.bodyMedium)
                            else -> Text(file.text, Modifier.horizontalScroll(rememberScrollState()),
                                style = typography.bodySmall, fontFamily = AppStyle.codeFont)
                        }
                    }
                }
            }
        }
    }
}

/** One horizontal scroll for the whole grid, including the heading. Cells are inert text. */
@Composable
private fun TablePreview(rows: List<List<String>>) {
    val colors = MaterialTheme.colorScheme
    val typography = MaterialTheme.typography
    Box(Modifier.fillMaxSize().horizontalScroll(rememberScrollState())) {
        LazyColumn {
            items(rows.size) { index ->
                Row(Modifier.background(if (index == 0) colors.surfaceVariant else colors.surface)) {
                    for (cell in rows[index]) {
                        SelectionContainer {
                            Text(cell, Modifier.width(156.dp).padding(Spacing.medium),
                                style = if (index == 0) typography.titleSmall else typography.bodyMedium)
                        }
                    }
                }
                HorizontalDivider(Modifier.width((156 * rows.first().size).dp), color = colors.outlineVariant)
            }
        }
    }
}
