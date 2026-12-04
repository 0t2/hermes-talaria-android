package me.zerot2.talaria.ui.transcript

import android.content.ActivityNotFoundException
import android.content.Intent
import android.text.format.Formatter
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import me.zerot2.talaria.R
import me.zerot2.talaria.ui.PickedFile
import me.zerot2.talaria.ui.PickedImage
import me.zerot2.talaria.ui.files.LocalFiles
import me.zerot2.talaria.ui.theme.Spacing
import java.io.IOException

internal class HistoryAttachmentReview(
    val action: MessageHistoryAction,
    val images: List<PickedImage>,
    val files: List<PickedFile>,
) {
    val decision = CompletableDeferred<Boolean>()
}

@Composable
internal fun HistoryAttachmentsDialog(review: HistoryAttachmentReview) {
    val context = LocalContext.current
    val cache = LocalFiles.current?.cache
    val scope = rememberCoroutineScope()
    var problem by remember(review) { mutableStateOf<Int?>(null) }
    DisposableEffect(review) { onDispose { review.decision.complete(false) } }
    AlertDialog(
        onDismissRequest = { review.decision.complete(false) },
        title = { Text(stringResource(R.string.history_review_attachments)) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                Text(stringResource(if (review.action.retry) R.string.history_retry_confirm else R.string.history_edit_confirm))
                Text(stringResource(R.string.history_review_files_from_path))
                for (image in review.images) {
                    Text(image.outgoing.name)
                    Image(image.bitmap.asImageBitmap(), contentDescription = image.outgoing.name,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 180.dp))
                }
                for (file in review.files) {
                    val outgoing = file.outgoing
                    Text(outgoing.name)
                    Text(Formatter.formatShortFileSize(context, outgoing.bytes.size.toLong()))
                    if (cache != null) TextButton(onClick = {
                        scope.launch {
                            problem = try {
                                val copy = cache.share(outgoing.name) { it.writeBytes(outgoing.bytes) }
                                val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", copy)
                                context.startActivity(Intent(Intent.ACTION_VIEW)
                                    .setDataAndType(uri, outgoing.mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
                                null
                            } catch (_: ActivityNotFoundException) {
                                R.string.files_no_app
                            } catch (_: IOException) {
                                R.string.viewer_failed
                            }
                        }
                    }) { Text(stringResource(R.string.history_preview_file)) }
                }
                problem?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = { review.decision.complete(true) }) {
                Text(stringResource(if (review.action.retry) R.string.history_retry else R.string.action_edit))
            }
        },
        dismissButton = { TextButton(onClick = { review.decision.complete(false) }) { Text(stringResource(R.string.action_cancel)) } },
    )
}
