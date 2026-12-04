package me.zerot2.talaria.ui.transcript

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.snipme.highlights.Highlights
import dev.snipme.highlights.model.BoldHighlight
import dev.snipme.highlights.model.ColorHighlight
import dev.snipme.highlights.model.SyntaxLanguage
import dev.snipme.highlights.model.SyntaxThemes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import me.zerot2.talaria.R
import me.zerot2.talaria.ui.theme.AppAppearance
import me.zerot2.talaria.ui.theme.AppStyle
import me.zerot2.talaria.ui.theme.ClassicFinish
import me.zerot2.talaria.ui.theme.LocalAppearance
import me.zerot2.talaria.ui.theme.Spacing

/**
 * A block of code from a reply: a header with the language and Copy, the code in colour, and
 * sideways scrolling instead of wrapped lines.
 *
 * @param language the fence's info string, if it had one
 * @param colour false while the block is still being written: colouring a growing block again
 *   for every piece that arrives costs more the longer it gets
 */
@Composable
fun CodeBlock(code: String, language: String?, modifier: Modifier = Modifier, colour: Boolean = true) {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val syntax = if (colour) syntaxOf(language) else null
    val shown by produceState(coloured[Triple(code, syntax, dark)] ?: AnnotatedString(code), code, syntax, dark) {
        val key = Triple(code, syntax, dark)
        value = coloured[key] ?: AnnotatedString(code)
        if (syntax != null && key !in coloured && code.length <= MAX_COLOURED) {
            value = withContext(Dispatchers.Default) { highlight(code, syntax, dark) }.also { coloured[key] = it }
        }
    }
    val classic = LocalAppearance.current == AppAppearance.Classic
    val inset = if (classic) Spacing.large else Spacing.medium
    SourceCard(
        title = language?.trim().orEmpty().ifEmpty { stringResource(R.string.code_plain) },
        source = code,
        copyLabel = R.string.action_copy,
        modifier = modifier,
    ) {
        Text(
            text = shown,
            modifier = Modifier.horizontalScroll(rememberScrollState())
                .padding(start = inset, end = inset, top = if (classic) Spacing.medium else 0.dp, bottom = inset),
            style = if (classic) MaterialTheme.typography.bodyMedium else MaterialTheme.typography.bodySmall,
            fontFamily = AppStyle.codeFont,
            softWrap = false,
        )
    }
}

/** Shared frame for fenced code and its rendered diagram, with the source always available to copy. */
@Composable
internal fun SourceCard(
    title: String,
    source: String,
    copyLabel: Int,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val classic = LocalAppearance.current == AppAppearance.Classic
    Surface(
        modifier = modifier.fillMaxWidth(),
        color = if (classic) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = MaterialTheme.shapes.medium,
        border = if (classic) BorderStroke(Dp.Hairline, ClassicFinish.hairline) else null,
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().padding(start = if (classic) Spacing.large else Spacing.medium, end = Spacing.extraSmall),
                horizontalArrangement = Arrangement.spacedBy(if (classic) Spacing.small else 0.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (classic) {
                    Icon(
                        painterResource(R.drawable.ic_terminal), null, Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = title,
                    modifier = Modifier.weight(1f),
                    style = if (classic) MaterialTheme.typography.labelLarge else MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                CopyButton(source, copyLabel, size = 48.dp)
            }
            if (classic) HorizontalDivider(thickness = with(LocalDensity.current) { 1.toDp() }, color = ClassicFinish.secondaryLine)
            content()
        }
    }
}

/**
 * Copies [text] on a tap. The icon turns into a tick for a moment, to say that it did.
 *
 * @param label what the button is called for a screen reader, as a string resource
 * @param size how large the button is, and [icon] the sign in it: smaller where it stands in a line of small print
 */
@Composable
internal fun CopyButton(text: String, label: Int, size: Dp = 40.dp, icon: Dp = 18.dp) {
    val clipboard = LocalClipboardManager.current
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1_500)
            copied = false
        }
    }
    IconButton(
        onClick = {
            clipboard.setText(AnnotatedString(text))
            copied = true
        },
        modifier = Modifier.size(size),
    ) {
        Icon(
            painter = painterResource(if (copied) R.drawable.ic_check else R.drawable.ic_copy),
            contentDescription = stringResource(if (copied) R.string.code_copied else label),
            modifier = Modifier.size(icon),
            tint = if (copied) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

/** Longer code than this stays in one colour: nobody reads that much on a phone, and it would cost seconds. */
private const val MAX_COLOURED = 40_000

/** Coloured blocks seen lately, so that scrolling back to one does not show it plain first. */
private val coloured = object : LinkedHashMap<Triple<String, SyntaxLanguage?, Boolean>, AnnotatedString>(32, 0.75f, true) {
    override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Triple<String, SyntaxLanguage?, Boolean>, AnnotatedString>?) = size > 256
}

/**
 * How to colour a fence with the given info string, or null to leave it plain. Languages the
 * highlighter has no grammar for, but which are made of strings, numbers and punctuation like
 * any other, get its general rules; prose-like blocks get none.
 */
internal fun syntaxOf(language: String?): SyntaxLanguage? {
    val name = language?.trim()?.substringBefore(' ')?.lowercase().orEmpty()
    return when (name) {
        "", "text", "txt", "plain", "plaintext", "log", "output", "console", "diff", "patch", "markdown", "md", "mermaid", "csv" -> null
        "kotlin", "kt", "kts" -> SyntaxLanguage.KOTLIN
        "java" -> SyntaxLanguage.JAVA
        "python", "py", "python3" -> SyntaxLanguage.PYTHON
        "javascript", "js", "jsx", "mjs", "node" -> SyntaxLanguage.JAVASCRIPT
        "typescript", "ts", "tsx" -> SyntaxLanguage.TYPESCRIPT
        "sh", "bash", "zsh", "shell", "fish" -> SyntaxLanguage.SHELL
        "c", "h" -> SyntaxLanguage.C
        "cpp", "c++", "cc", "cxx", "hpp" -> SyntaxLanguage.CPP
        "csharp", "cs", "c#" -> SyntaxLanguage.CSHARP
        "rust", "rs" -> SyntaxLanguage.RUST
        "go", "golang" -> SyntaxLanguage.GO
        "swift" -> SyntaxLanguage.SWIFT
        "ruby", "rb" -> SyntaxLanguage.RUBY
        "php" -> SyntaxLanguage.PHP
        "dart" -> SyntaxLanguage.DART
        "perl", "pl" -> SyntaxLanguage.PERL
        "coffeescript", "coffee" -> SyntaxLanguage.COFFEESCRIPT
        else -> SyntaxLanguage.DEFAULT
    }
}

/** [code] with the highlighter's colours for [syntax], light or dark. */
internal fun highlight(code: String, syntax: SyntaxLanguage, dark: Boolean): AnnotatedString {
    val marks = try {
        Highlights.Builder().code(code).language(syntax).theme(SyntaxThemes.default(dark)).build().getHighlights()
    } catch (_: Exception) {
        // A grammar that trips over odd input must not take the message with it.
        emptyList()
    }
    val builder = AnnotatedString.Builder(code)
    for (mark in marks) {
        val start = mark.location.start.coerceIn(0, code.length)
        val end = mark.location.end.coerceIn(start, code.length)
        when (mark) {
            is ColorHighlight -> builder.addStyle(SpanStyle(color = Color(mark.rgb).copy(alpha = 1f)), start, end)
            is BoldHighlight -> builder.addStyle(SpanStyle(fontWeight = FontWeight.Bold), start, end)
        }
    }
    return builder.toAnnotatedString()
}
