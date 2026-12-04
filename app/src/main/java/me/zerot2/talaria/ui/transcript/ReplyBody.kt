package me.zerot2.talaria.ui.transcript

import me.zerot2.talaria.ui.theme.Spacing
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import me.zerot2.talaria.chat.linkPaths
import me.zerot2.talaria.chat.pathOfLink
import me.zerot2.talaria.ui.files.LocalOpenPath
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import me.zerot2.talaria.R
import me.zerot2.talaria.chat.ReplySegment
import me.zerot2.talaria.chat.inlineMathAsText
import me.zerot2.talaria.chat.inlineTagsAsMarkdown
import me.zerot2.talaria.chat.replySegments

/**
 * The text of a reply, drawn: Markdown, and between it the parts Markdown has no word for:
 * formulas, pages the agent wrote, parts to fold away.
 *
 * @param key what tells this reply from the others on screen: folds remember by it whether they are open
 * @param streaming the reply is still being written
 */
@Composable
fun ReplyBody(text: String, key: String, modifier: Modifier = Modifier, streaming: Boolean = false) {
    val segments = remember(text, streaming) { replySegments(text, streaming) }
    // Where files can be opened, a path in the text is a link to the file, and a link that is a path opens it.
    val openPath = LocalOpenPath.current
    val web = LocalUriHandler.current
    val links = remember(openPath, web) {
        object : UriHandler {
            override fun openUri(uri: String) {
                val path = if (openPath != null) pathOfLink(uri) else null
                if (path != null) openPath?.invoke(path) else web.openUri(uri)
            }
        }
    }
    CompositionLocalProvider(LocalUriHandler provides links) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
        var next = 0
        while (next < segments.size) {
            val index = next++
            val segment = segments[index]
            when (segment) {
                is ReplySegment.Markdown -> MessageMarkdown(
                    text = remember(segment.text, openPath != null) {
                        inlineMathAsText(inlineTagsAsMarkdown(segment.text)).let { if (openPath != null) linkPaths(it) else it }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    streaming = streaming && index == segments.lastIndex,
                )
                is ReplySegment.Math -> MathBlock(segment.source)
                is ReplySegment.Preview -> PreviewCard(segment.file, waiting = streaming)
                is ReplySegment.Attachment -> {
                    val paths = buildList {
                        add(segment.path)
                        while (next < segments.size) {
                            val adjacent = segments[next] as? ReplySegment.Attachment ?: break
                            add(adjacent.path)
                            next++
                        }
                    }
                    MessageAttachments(paths)
                }
                is ReplySegment.Page -> PageCard(segment.html)
                is ReplySegment.Fold -> Disclosure(
                    label = segment.summary.ifEmpty { stringResource(R.string.reply_details) },
                    stateKey = "$key#$index",
                ) {
                    ReplyBody(segment.body, key = "$key#$index", modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
    }
}
