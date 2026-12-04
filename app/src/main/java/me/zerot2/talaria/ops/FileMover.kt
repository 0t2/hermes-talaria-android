package me.zerot2.talaria.ops

import java.io.File
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.net.TransferSizeExceeded

/** The file is larger than can be carried through the phone. */
class TooLargeToCarry(val name: String) : Exception()

/** The copy on the host is not the size of the original. The original was left where it was. */
class CopyNotVerified(val name: String) : Exception()

/**
 * Copies, renames and moves a file on the Hermes host **through the phone**. A stock Hermes has
 * no call for any of the three, so this is an imitation: the file is fetched here and sent back
 * to the new place, and for a rename or a move the original is deleted once the copy is seen to
 * have the same size.
 *
 * What it costs: the file travels twice, its date, owner and permissions are not kept, and for a
 * moment both files exist. It is offered for one file of up to 100 MiB, never for a folder or a
 * link. If any step fails, the original is still there.
 *
 * @param scratch a folder on the phone for the file on its way; emptied after each use
 */
class FileMover(private val api: FilesApi, private val scratch: File) {
    /**
     * @param from the file's path on the host
     * @param to the new path; refused by the server when something is there already
     * @param keepOriginal true to copy, false to rename or move
     * @param onProgress bytes carried so far out of the total of both legs
     * @throws HermesException `Server(409)` when [to] is taken
     * @throws TooLargeToCarry
     * @throws CopyNotVerified
     */
    suspend fun carry(from: String, to: String, keepOriginal: Boolean, onProgress: (done: Long, total: Long) -> Unit = { _, _ -> }) {
        val name = from.substringAfterLast('/')
        val size = api.info(from).size
        if (size != null && size > MAX_UPLOAD_BYTES) throw TooLargeToCarry(name)
        scratch.mkdirs()
        val held = File(scratch, "carry-${System.nanoTime()}")
        try {
            val fetched = api.download(from, held, maxBytes = MAX_UPLOAD_BYTES) { have, total -> onProgress(have, (total ?: size ?: have) * 2) }
            val length = held.length()
            if (length > MAX_UPLOAD_BYTES) throw TooLargeToCarry(name)
            // Never over something that is there: a rename must not be a way to lose another file.
            api.upload(to, fetched.type.ifBlank { "application/octet-stream" }, length, overwrite = false, open = { held.inputStream() }) { sent -> onProgress(length + sent, length * 2) }
            if (keepOriginal) return
            // The original goes only when the copy is there in full.
            if (api.info(to).size != length) throw CopyNotVerified(name)
            api.delete(from)
        } catch (_: TransferSizeExceeded) {
            throw TooLargeToCarry(name)
        } finally {
            held.delete()
        }
    }
}

/** The name a copy of [name] gets beside it: "notes copy.md", then "notes copy 2.md". */
fun copyName(name: String, taken: Set<String>): String {
    val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
    val stem = name.substring(0, dot)
    val extension = name.substring(dot)
    return generateSequence(1) { it + 1 }.map { if (it == 1) "$stem copy$extension" else "$stem copy $it$extension" }.first { it !in taken }
}
