package me.zerot2.talaria.ui.transcript

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.CollectionItemInfo
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.collectionItemInfo
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mikepenz.markdown.annotator.annotatorSettings
import com.mikepenz.markdown.annotator.buildMarkdownAnnotatedString
import com.mikepenz.markdown.compose.components.markdownComponents
import com.mikepenz.markdown.compose.LocalMarkdownColors
import com.mikepenz.markdown.compose.elements.MarkdownCodeBlock
import com.mikepenz.markdown.compose.elements.MarkdownCodeFence
import com.mikepenz.markdown.m3.elements.MarkdownCheckBox
import com.mikepenz.markdown.compose.elements.MarkdownTable
import com.mikepenz.markdown.compose.elements.MarkdownTableBasicText
import com.mikepenz.markdown.compose.elements.MarkdownTableHeader
import com.mikepenz.markdown.compose.elements.MarkdownTableRow
import com.mikepenz.markdown.m3.Markdown
import com.mikepenz.markdown.m3.markdownColor
import com.mikepenz.markdown.m3.markdownTypography
import com.mikepenz.markdown.model.markdownAnnotator
import com.mikepenz.markdown.model.rememberMarkdownState
import me.zerot2.talaria.chat.COMMAND_SCHEME
import me.zerot2.talaria.chat.pathOfLink
import me.zerot2.talaria.ui.theme.AppAppearance
import me.zerot2.talaria.ui.theme.ClassicFinish
import me.zerot2.talaria.ui.theme.LocalAppearance
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.MarkdownTokenTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.gfm.GFMElementTypes
import org.intellij.markdown.flavours.gfm.GFMTokenTypes

/** The longest text read as Markdown on the main thread: about two screens of it. */
private const val READ_AT_ONCE = 6000

/**
 * A reply rendered as Markdown, tuned for a chat: headings sized for a message rather than a
 * page, table cells that wrap instead of being cut to one line, code blocks with a header and
 * colours, and task lists with real checkboxes.
 *
 * @param streaming the text is still being written: its last block may be unfinished
 */
@Composable
fun MessageMarkdown(
    text: String,
    modifier: Modifier = Modifier,
    streaming: Boolean = false,
    guardLinks: Boolean = false,
    allowPaths: Boolean = false,
) {
    val type = MaterialTheme.typography
    val classic = LocalAppearance.current == AppAppearance.Classic
    val body = if (classic) type.bodyLarge.copy(lineHeight = 25.sp, letterSpacing = 0.1.sp) else type.bodyLarge
    // What is shown stays while the text is read again: without this a reply goes blank and comes
    // back at every piece that streams in, changing its height twice each time. A finished reply
    // of ordinary length is read at once, so that a row scrolling into view has its height from
    // its first frame; a very long one is read in the background and appears a moment later.
    val parsed = rememberMarkdownState(text, retainState = true, immediate = !streaming && text.length <= READ_AT_ONCE)
    val colors = if (classic) markdownColor(
        inlineCodeBackground = ClassicFinish.insetFill,
        dividerColor = ClassicFinish.hairline,
        tableBackground = MaterialTheme.colorScheme.surface,
    ) else markdownColor()
    val typography = markdownTypography(
        h1 = type.headlineSmall,
        h2 = type.titleLarge,
        h3 = type.titleMedium,
        h4 = type.titleMedium,
        h5 = type.titleSmall,
        h6 = type.titleSmall,
        text = body,
        paragraph = body,
        ordered = body,
        bullet = body,
        list = body,
    )
    val annotator = if (guardLinks) {
        val state by parsed.state.collectAsState()
        val settings = annotatorSettings(
            referenceLinkHandler = state.referenceLinkHandler,
            linkTextSpanStyle = typography.textLink,
            codeSpanStyle = typography.code.toSpanStyle().copy(background = colors.inlineCodeBackground),
            highlightSpanStyle = SpanStyle(color = colors.highlightText, background = colors.highlightBackground),
        )
        remember(
            settings.referenceLinkHandler,
            settings.linkTextSpanStyle,
            settings.codeSpanStyle,
            settings.highlightSpanStyle,
            settings.annotator,
            settings.linkInteractionListener,
            allowPaths,
        ) {
            markdownAnnotator { content, node ->
                if (node.type !in LINK_NODES) return@markdownAnnotator false
                // Keep the renderer's formatted label, including reference links and autolinks.
                val rendered = AnnotatedString.Builder().apply {
                    buildMarkdownAnnotatedString(content, listOf(node), settings)
                }.toAnnotatedString()
                val blocked = rendered.getLinkAnnotations(0, rendered.length).filter { link ->
                    val url = (link.item as? LinkAnnotation.Url)?.url
                    url != null && !isWebLink(url) && !(allowPaths && (pathOfLink(url) != null || url.startsWith(COMMAND_SCHEME)))
                }
                if (blocked.isEmpty()) return@markdownAnnotator false
                append(rendered.flatMapAnnotations { if (it in blocked) emptyList() else listOf(it) })
                true
            }
        }
    } else remember { markdownAnnotator() }
    Markdown(
        markdownState = parsed,
        annotator = annotator,
        modifier = modifier,
        colors = colors,
        typography = typography,
        components = markdownComponents(
            codeFence = { model ->
                MarkdownCodeFence(model.content, model.node, model.typography.code) { code, language, _ ->
                    // A fence at the very end of a reply in progress is still being written.
                    val open = streaming && model.node.endOffset >= model.content.trimEnd().length
                    if (language?.trim()?.lowercase() == "mermaid" && !open) MermaidBlock(code) else CodeBlock(code, language, colour = !open)
                }
            },
            codeBlock = { model ->
                MarkdownCodeBlock(model.content, model.node, model.typography.code) { code, language, _ -> CodeBlock(code, language) }
            },
            checkbox = { model -> MarkdownCheckBox(model.content, model.node, model.typography.text) },
            table = table@{ model ->
                val rows = remember(model.node) {
                    model.node.children.filter { it.type == GFMElementTypes.HEADER || it.type == GFMElementTypes.ROW }
                        .map { row -> row.children.filter { it.type == GFMTokenTypes.CELL } }
                }
                val columns = rows.maxOfOrNull { it.size } ?: 0
                if (columns in 1..3) {
                    CompactTable(model.content, rows, columns, model.typography.table)
                    return@table
                }
                MarkdownTable(
                    content = model.content,
                    node = model.node,
                    style = model.typography.table,
                    headerBlock = { content, header, tableWidth, style ->
                        TableBand(header, heading = true) {
                            MarkdownTableHeader(content, header, tableWidth, style, maxLines = Int.MAX_VALUE)
                        }
                    },
                    rowBlock = { content, row, tableWidth, style ->
                        TableBand(row, heading = false) {
                            MarkdownTableRow(content, row, tableWidth, style, maxLines = Int.MAX_VALUE)
                        }
                    },
                )
            },
        ),
    )
}

/** Fit common phone tables to the transcript. Wider tables retain the renderer's horizontal scroll. */
@Composable
private fun CompactTable(content: String, rows: List<List<ASTNode>>, columns: Int, style: TextStyle) = BoxWithConstraints {
    val measurer = rememberTextMeasurer()
    val cellPadding = with(androidx.compose.ui.platform.LocalDensity.current) { 20.dp.toPx() }
    val total = constraints.maxWidth.toFloat()
    val weights = remember(content, rows, columns, style, measurer, total) {
        // A small sample distinguishes a time or price column from several words of description.
        val preferred = FloatArray(columns) { 1f }
        // The longest word of each column, which a line can only break by splitting it ("11:0" over "0").
        val longestWord = FloatArray(columns)
        for (row in rows.take(20)) {
            row.forEachIndexed { col, cell ->
                val text = content.substring(cell.startOffset, minOf(cell.endOffset, cell.startOffset + 200)).trim()
                val sample = text.take(32)
                val width = measurer.measure(sample, style, softWrap = false, maxLines = 1).size.width.toFloat()
                preferred[col] = maxOf(preferred[col], width)
                val word = text.split(WORD_GAP).maxByOrNull { it.length }.orEmpty().trim('*', '_', '`')
                if (word.isNotEmpty()) {
                    longestWord[col] = maxOf(longestWord[col], measurer.measure(word, style, softWrap = false, maxLines = 1).size.width.toFloat())
                }
            }
        }
        val sum = preferred.sum()
        val base = if (columns == 3) 0.19f else 0.15f
        val proportional = preferred.map { base + (1f - base * columns) * it / sum }
        if (total <= 0f) proportional else fitColumns(proportional, longestWord.map { (it + cellPadding) / total })
    }
    Column(Modifier.fillMaxWidth().background(LocalMarkdownColors.current.tableBackground)
        .semantics { collectionInfo = CollectionInfo(rows.size, columns) }) {
        rows.forEachIndexed { rowIndex, cells ->
            val header = rowIndex == 0
            TableBand(header, weights) {
                Row(Modifier.fillMaxWidth()) {
                    for (col in 0 until columns) {
                        Box(
                            Modifier.weight(weights[col]).semantics {
                                collectionItemInfo = CollectionItemInfo(rowIndex, 1, col, 1)
                                if (header) heading()
                            }.padding(horizontal = 10.dp, vertical = 9.dp),
                        ) {
                            cells.getOrNull(col)?.let { cell ->
                                MarkdownTableBasicText(content, cell, if (header) style.copy(fontWeight = FontWeight.SemiBold) else style,
                                    maxLines = Int.MAX_VALUE)
                            }
                        }
                    }
                }
            }
        }
    }
}

private val LINK_NODES = setOf(
    MarkdownElementTypes.INLINE_LINK,
    MarkdownElementTypes.FULL_REFERENCE_LINK,
    MarkdownElementTypes.SHORT_REFERENCE_LINK,
    MarkdownElementTypes.AUTOLINK,
    GFMTokenTypes.GFM_AUTOLINK,
    MarkdownTokenTypes.EMAIL_AUTOLINK,
)

private val WORD_GAP = Regex("""\s+""")

/**
 * Column shares that keep each column at least [minimum] wide (its longest word, at most 40% of the table), taking the
 * room from columns that have more than they need. Both lists are fractions of the table's width.
 */
internal fun fitColumns(preferred: List<Float>, minimum: List<Float>): List<Float> {
    var floors = minimum.map { it.coerceIn(0f, 0.4f) }
    val floorSum = floors.sum()
    if (floorSum > 1f) floors = floors.map { it / floorSum }
    val raised = preferred.zip(floors) { share, floor -> maxOf(share, floor) }
    val excess = raised.sum() - 1f
    if (excess <= 0f) return raised.map { it / raised.sum() }
    val spare = raised.zip(floors) { share, floor -> share - floor }
    val spareSum = spare.sum()
    if (spareSum <= 0f) return floors
    return raised.mapIndexed { i, share -> share - excess * spare[i] / spareSum }
}

/** The renderer gives each cell in a row equal width and supplies the rule under the heading. */
@Composable
private fun TableBand(row: ASTNode, heading: Boolean, content: @Composable () -> Unit) {
    if (LocalAppearance.current != AppAppearance.Classic) {
        content()
        return
    }
    val weights = remember(row) {
        val cells = row.children.count { it.type == GFMTokenTypes.CELL }
        List(cells) { 1f / cells }
    }
    TableBand(heading, weights, drawBottom = !heading, content = content)
}

@Composable
private fun TableBand(heading: Boolean, weights: List<Float>, drawBottom: Boolean = true, content: @Composable () -> Unit) {
    val line = MaterialTheme.colorScheme.outline.copy(alpha = 0.35f)
    val headingFill = if (LocalAppearance.current == AppAppearance.Classic) ClassicFinish.controlFill else MaterialTheme.colorScheme.surfaceContainerHigh
    Box(
        Modifier
            .background(if (heading) headingFill else Color.Transparent)
            .drawBehind {
                var fraction = 0f
                for (col in 0 until weights.lastIndex) {
                    fraction += weights[col]
                    val x = size.width * if (layoutDirection == LayoutDirection.Ltr) fraction else 1f - fraction
                    drawLine(line, Offset(x, 0f), Offset(x, size.height))
                }
                if (drawBottom) drawLine(line, Offset(0f, size.height - 0.5f), Offset(size.width, size.height - 0.5f))
            },
    ) { content() }
}
