package me.zerot2.talaria.ops

/** The largest file the server takes in one upload. */
const val MAX_UPLOAD_BYTES = 100L * 1024 * 1024

/** Above this, a transfer on a connection that is paid for by the megabyte asks first. */
const val METERED_ASK_BYTES = 10L * 1024 * 1024

/** Above this, a download asks first on any connection. */
const val LARGE_ASK_BYTES = 100L * 1024 * 1024

/**
 * Whether a name can be given to a new file or folder. The app only ever builds a path from a
 * folder the server listed and one name; a name must not be able to mean another folder.
 */
fun isValidFileName(name: String): Boolean =
    name.isNotBlank() && name != "." && name != ".." && name.none { it == '/' || it == '\\' || it == '\u0000' } && name.length <= 255

/** The path of [name] in [folder]. */
fun childPath(folder: String, name: String): String = folder.trimEnd('/') + "/" + name

/** The folder a path is in, or null for the root and for a path that names no folder. */
fun parentOf(path: String): String? {
    val trimmed = path.trimEnd('/')
    val cut = trimmed.lastIndexOf('/')
    return when {
        trimmed.isEmpty() || cut < 0 -> null
        cut == 0 -> "/"
        else -> trimmed.substring(0, cut)
    }
}

/**
 * Whether the browser may go up from [path]: not from the root, and not out of the one folder
 * an install keeps everything under.
 */
fun canGoUp(path: String, lockedRoot: String?): Boolean {
    val here = path.trimEnd('/').ifEmpty { "/" }
    return here != "/" && here != lockedRoot?.trimEnd('/')
}

/**
 * Whether an entry of the host's listing is a link. The host lists an entry under the path its
 * link leads to; an entry that is not at `<folder>/<name>` is somewhere else.
 */
fun isLink(entry: HostEntry, folder: String): Boolean = entry.path != childPath(folder, entry.name)

/**
 * Whether a file may be opened for editing: only one that was read whole and as the text it
 * is. Saving the first half of a longer file, or a re-encoded copy of one that is not UTF-8,
 * would destroy it.
 */
fun canEdit(file: TextFile): Boolean = !file.truncated && !file.binary && '�' !in file.text

/** Whether a transfer of [bytes] (unknown when null) should ask the user first. */
fun asksFirst(bytes: Long?, metered: Boolean, upload: Boolean): Boolean = when {
    bytes == null -> metered
    metered -> bytes > METERED_ASK_BYTES
    else -> !upload && bytes > LARGE_ASK_BYTES
}

/** A name for a second copy beside a file whose name is taken: `report (1).pdf`, then `(2)`, ... */
fun keepBothName(name: String, taken: Set<String>): String {
    val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
    val stem = name.substring(0, dot)
    val extension = name.substring(dot)
    var number = 1
    while ("$stem ($number)$extension" in taken) number++
    return "$stem ($number)$extension"
}
