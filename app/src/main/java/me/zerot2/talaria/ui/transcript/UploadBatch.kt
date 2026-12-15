package me.zerot2.talaria.ui.transcript

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.net.TransferSizeExceeded
import me.zerot2.talaria.ops.MAX_UPLOAD_BYTES
import me.zerot2.talaria.ui.LargeFile
import me.zerot2.talaria.ui.files.UploadTooLarge

internal fun List<LargeFile>.needsBatch(imageSlots: Int, fileSlots: Int): Boolean {
    val pictures = count { it.mime.startsWith("image/") && it.mime != "image/svg+xml" }
    return pictures > imageSlots || size - pictures > fileSlots
}

internal class HostUnavailable(val needsMount: Boolean) : Exception()
internal class BatchFailures(val names: List<String>) : Exception()

/** Process one source at a time. A failed file must neither stop its siblings nor hide earlier failures. */
internal suspend fun uploadBatch(
    files: List<LargeFile>,
    upload: suspend (Int, LargeFile) -> Unit,
): Exception? {
    val failures = mutableListOf<String>()
    var first: Exception? = null
    files.forEachIndexed { index, file ->
        currentCoroutineContext().ensureActive()
        val problem = try {
            if (file.size > MAX_UPLOAD_BYTES) throw TransferSizeExceeded()
            upload(index, file)
            null
        } catch (_: TransferSizeExceeded) {
            UploadTooLarge(file.name)
        } catch (error: HermesException) {
            if (error is HermesException.Server && error.status == 413) UploadTooLarge(file.name) else error
        }
        if (problem != null) {
            failures += file.name
            if (first == null) first = problem
        }
    }
    return if (failures.size > 1) BatchFailures(failures) else first
}
