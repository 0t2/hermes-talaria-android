package me.zerot2.talaria.ui.files

import java.io.File
import java.io.IOException
import me.zerot2.talaria.ops.CopyNotVerified
import me.zerot2.talaria.ops.FileMover
import me.zerot2.talaria.ops.TooLargeToCarry
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.net.TransferSizeExceeded
import me.zerot2.talaria.ops.FilesApi
import me.zerot2.talaria.ops.HostEntry
import me.zerot2.talaria.ops.MAX_UPLOAD_BYTES
import me.zerot2.talaria.ops.RenameOutcome
import me.zerot2.talaria.ops.asksFirst
import me.zerot2.talaria.ops.canGoUp
import me.zerot2.talaria.ops.childPath
import me.zerot2.talaria.ops.isLink
import me.zerot2.talaria.ops.isValidFileName
import me.zerot2.talaria.ops.keepBothName
import me.zerot2.talaria.ops.parentOf

/** One line of the browser. */
data class FileRow(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val size: Long? = null,
    /** Unix seconds. */
    val modified: Double? = null,
    /** For a link: where it leads. Deleting it would delete that. */
    val linkTo: String? = null,
    /** The managed listing resolved this entry, so link checks are available. */
    val hasHostEntry: Boolean = false,
)

/** A file picked on the phone, to be sent to the folder on screen. */
class UploadSource(val name: String, val size: Long, val mime: String, val open: () -> InputStream)

/** A name that cannot be a file's or folder's name. */
class BadFileName : Exception()

/** The name is already used in the folder. */
class FileNameTaken(val name: String) : Exception()

/** Larger than the server takes. */
class UploadTooLarge(val name: String) : Exception()

/** The server cannot rename this, and carrying it through the phone is not possible either. */
class RenameUnsupported : Exception()

/** What the browser is asking the user. */
sealed interface FilePrompt {
    /** Delete this file, or this folder if it is empty? */
    data class Delete(val row: FileRow) : FilePrompt

    /** The folder is not empty: delete it and everything in it? */
    data class DeleteAll(val row: FileRow) : FilePrompt

    /** A link is not deleted: this says where it leads. */
    data class IsLink(val row: FileRow) : FilePrompt

    /** A file of this name is already in the folder. */
    data class Replace(val source: UploadSource, val target: String) : FilePrompt

    /** The connection is paid for by the megabyte: send this much? */
    data class Metered(val bytes: Long?) : FilePrompt
}

/** A file on its way to the server. */
data class Transfer(val name: String, val sent: Long, val total: Long, val left: Int)

/**
 * The file browser: one folder of the Hermes host, and what can be done in it. Everything the
 * screen shows after a change is what the server lists, not what the app expects.
 *
 * @param start the folder to open in, or null for the one new chats start in
 */
/**
 * @param scratch a folder on the phone for a file being renamed, moved or copied through it; null leaves those three out
 */
class FilesViewModel(private val api: FilesApi, private val start: String? = null, scratch: File? = null) : ViewModel() {
    private val mover = scratch?.let { FileMover(api, it) }

    /**
     * Whether the server renames in place for this profile: true when it said so, false when it
     * said not or turned out to have no such route, null while that is not known. Asked only
     * where renaming is offered at all.
     */
    private var inPlace by mutableStateOf<Boolean?>(null)
    private var renameCheck: Job? = null

    /**
     * The server renames here itself (Hermes 1.0.0 and later, for a profile working on its own
     * host or over SSH): in place, keeping date and permissions, and for folders and links too.
     */
    val renamesInPlace: Boolean get() = mover != null && inPlace == true

    /** Whether a file can be renamed, moved and copied here: through the phone, on a host that lets files be managed. */
    val canCarry: Boolean get() = mover != null && manageable

    /** A row that can be carried: a file itself, not a folder, and not a link to something elsewhere. */
    fun canCarry(row: FileRow): Boolean = canCarry && row.hasHostEntry && !row.isDirectory && row.linkTo == null && (row.size ?: 0) <= MAX_UPLOAD_BYTES

    /** A row that can be renamed: by the server in place, or else by carrying the file through the phone. */
    fun canRename(row: FileRow): Boolean = renamesInPlace || canCarry(row)

    /**
     * Gives [row] the name [name] in the folder it is in. The server's own rename is used where
     * it may have one; where it has none, or cannot rename for this profile, a file is carried
     * through the phone as before. Never over a name that is taken.
     */
    fun rename(row: FileRow, name: String) {
        if (!canRename(row) || sending?.isActive == true) return
        val wanted = name.trim()
        work {
            if (!isValidFileName(wanted)) throw BadFileName()
            if (wanted == row.name) return@work
            if (rows.any { it.name == wanted && it.path != row.path }) throw FileNameTaken(wanted)
            renameCheck?.join()
            // Tried while the server has not said it cannot: an older one answers that it has no such route, once per dashboard.
            val outcome = if (inPlace != false) {
                try {
                    api.rename(row.path, wanted)
                } catch (e: HermesException.Server) {
                    throw if (e.status == 409 && e.detail == NAME_TAKEN) FileNameTaken(wanted) else e
                }
            } else {
                RenameOutcome.Unsupported
            }
            when (outcome) {
                is RenameOutcome.Renamed -> inPlace = true
                RenameOutcome.NoRoute, RenameOutcome.Unsupported -> {
                    if (outcome == RenameOutcome.NoRoute) inPlace = false
                    // Only a file of the host's own disk can be carried; anything else stays as it is.
                    if (!canCarry(row)) throw RenameUnsupported()
                    carryNow(row, childPath(parentOf(row.path) ?: path, wanted), keepOriginal = false)
                }
            }
        }
    }

    /**
     * Renames, moves or copies [row] through the phone: see [FileMover].
     *
     * @param folder where it goes; the folder on screen for a rename or a copy
     * @param name its name there
     * @param keepOriginal true for a copy
     */
    fun carry(row: FileRow, folder: String, name: String, keepOriginal: Boolean) {
        if (mover == null || !canCarry(row) || sending?.isActive == true) return
        work {
            if (!isValidFileName(name.trim())) throw BadFileName()
            val target = childPath(folder.trim().trimEnd('/').ifEmpty { "/" }, name.trim())
            if (target == row.path) return@work
            carryNow(row, target, keepOriginal)
        }
    }

    private suspend fun carryNow(row: FileRow, target: String, keepOriginal: Boolean) {
        val carrier = mover ?: throw RenameUnsupported()
        transfer = Transfer(row.name, 0, row.size ?: 0, 0)
        try {
            carrier.carry(row.path, target, keepOriginal) { done, total -> transfer = Transfer(row.name, done, total, 0) }
        } catch (e: HermesException.Server) {
            // Something is there already: said as for a new file.
            throw if (e.status == 409) FileNameTaken(target.substringAfterLast('/')) else e
        }
    }

    /** Renames, moves or copies one entry, then lists the folder again whether it worked or not. */
    private fun work(action: suspend () -> Unit) {
        actionError = null
        sending = viewModelScope.launch {
            try {
                action()
            } catch (e: HermesException) {
                actionError = e
            } catch (e: BadFileName) {
                actionError = e
            } catch (e: FileNameTaken) {
                actionError = e
            } catch (e: RenameUnsupported) {
                actionError = e
            } catch (e: TooLargeToCarry) {
                actionError = e
            } catch (e: CopyNotVerified) {
                actionError = e
            } catch (e: IOException) {
                actionError = HermesException.Unreachable(e)
            } finally {
                transfer = null
                sending = null
            }
            list()
        }
    }

    /** The folder shown; empty until the starting folder is known. */
    var path by mutableStateOf("")
        private set
    var rows by mutableStateOf<List<FileRow>>(emptyList())
        private set

    /** False until the folder has been listed, successfully or not. */
    var loaded by mutableStateOf(false)
        private set
    var error by mutableStateOf<Throwable?>(null)
        private set

    /** Why the folder could not be listed (`ENOENT`, `EACCES`, ...), or null. */
    var listError by mutableStateOf<String?>(null)
        private set

    /** The last action failed. */
    var actionError by mutableStateOf<Throwable?>(null)
        private set
    var filter by mutableStateOf("")

    /**
     * Whether files can be added and removed here. Not for a profile that works on another
     * machine over SSH: the routes that add and remove act on the dashboard's own disk.
     */
    var manageable by mutableStateOf(false)
        private set
    var prompt by mutableStateOf<FilePrompt?>(null)
        private set
    var transfer by mutableStateOf<Transfer?>(null)
        private set

    /** The file open in the viewer. */
    var viewing by mutableStateOf<String?>(null)
        private set

    /** The one folder the install keeps everything under, if it has such a rule. */
    private var lockedRoot: String? = null
    // Observed: the screen's back handler is switched on by it, and must hear when the first folder is opened.
    private var history by mutableStateOf(emptyList<String>())
    private data class QueuedUpload(val source: UploadSource, val target: String)
    private var queue = emptyList<QueuedUpload>()
    private var sending: Job? = null

    init {
        loadStartingFolder()
    }

    private fun loadStartingFolder() {
        loaded = false
        error = null
        viewModelScope.launch {
            try {
                manageable = api.backend() != "ssh"
                if (manageable) lockedRoot = api.details().lockedRoot
            } catch (_: HermesException) {
                // The browser still browses.
            }
            // Beside the listing, which need not wait for it; a rename asked meanwhile does.
            if (mover != null && renameCheck == null) {
                renameCheck = viewModelScope.launch {
                    inPlace = if (api.renameRouteMissing) {
                        false
                    } else {
                        try {
                            api.renameAnnounced()
                        } catch (_: HermesException) {
                            null
                        }
                    }
                }
            }
            val initial = start ?: try {
                api.defaultFolder()
            } catch (e: HermesException) {
                if (path.isEmpty()) {
                    error = e
                    loaded = true
                }
                return@launch
            }
            // A project can be picked while the default directory is still being resolved.
            if (path.isEmpty()) show(initial)
        }
    }

    val shown: List<FileRow> get() = if (filter.isBlank()) rows else rows.filter { it.name.contains(filter.trim(), ignoreCase = true) }
    val canGoUp: Boolean get() = path.isNotEmpty() && canGoUp(path, lockedRoot)

    /** There is a folder the user came from to go back to. */
    val canGoBack: Boolean get() = history.isNotEmpty()

    fun open(row: FileRow) {
        if (row.isDirectory) openFolder(row.path) else viewing = row.path
    }

    /** Shows [folder], remembering the one on screen for Back. Also for a "file" that turned out to be a link to a folder. */
    fun openFolder(folder: String) {
        viewing = null
        if (path.isNotBlank() && path != folder) history = history + path
        show(folder)
    }

    fun goUp() {
        val parent = parentOf(path) ?: return
        if (canGoUp) openFolder(parent)
    }

    fun goBack() {
        val target = history.lastOrNull() ?: return
        history = history.dropLast(1)
        show(target)
    }

    fun closeViewer() {
        viewing = null
    }

    fun refresh() {
        if (path.isEmpty()) loadStartingFolder() else show(path)
    }

    fun dismissError() {
        actionError = null
    }

    fun dismissPrompt() {
        // Declining the question about one upload leaves the others in line.
        val asked = prompt
        prompt = null
        if (asked is FilePrompt.Replace) sendNext()
        if (asked is FilePrompt.Metered) queue = emptyList()
    }

    var creatingFolder by mutableStateOf(false)
        private set

    /** Makes a folder named [name] here. The server would not complain about one that exists, so the app looks first. */
    fun newFolder(name: String, openAfterCreate: Boolean = false) = change {
        if (!manageable || creatingFolder) return@change
        val parent = path
        val wanted = checked(name)
        val created = childPath(parent, wanted)
        creatingFolder = true
        try {
            api.makeFolder(created)
            if (openAfterCreate && parent == path) openFolder(created)
        } finally {
            creatingFolder = false
        }
    }

    /** Makes an empty file named [name] here, and opens it. */
    fun newFile(name: String) = change {
        val wanted = checked(name)
        val target = childPath(path, wanted)
        try {
            api.createFile(target)
        } catch (e: HermesException.Server) {
            throw if (e.status == 409) FileNameTaken(wanted) else e
        }
        viewing = target
    }

    private fun checked(name: String): String {
        val wanted = name.trim()
        if (!isValidFileName(wanted)) throw BadFileName()
        if (rows.any { it.name == wanted }) throw FileNameTaken(wanted)
        return wanted
    }

    /** Asks before anything is deleted; a link is not deleted at all. */
    fun askDelete(row: FileRow) {
        if (!manageable || !row.hasHostEntry) return
        prompt = if (row.linkTo != null) FilePrompt.IsLink(row) else FilePrompt.Delete(row)
    }

    /** The user said yes to [asked]. */
    fun confirm(asked: FilePrompt) {
        prompt = null
        when (asked) {
            is FilePrompt.Delete -> change {
                try {
                    api.delete(asked.row.path, recursive = false)
                } catch (e: HermesException.Server) {
                    // A folder with something in it: that is a second question.
                    if (e.status == 409 && asked.row.isDirectory) prompt = FilePrompt.DeleteAll(asked.row) else throw e
                }
            }
            is FilePrompt.DeleteAll -> change { api.delete(asked.row.path, recursive = true) }
            is FilePrompt.Replace -> send(asked.source, asked.target, overwrite = true)
            is FilePrompt.Metered -> {
                sendNext()
            }
            is FilePrompt.IsLink -> Unit
        }
    }

    /** Instead of replacing: sends the file under a name of its own, beside the one that is there. */
    fun keepBoth(asked: FilePrompt.Replace) {
        prompt = null
        val folder = parentOf(asked.target) ?: return
        val siblings = if (folder == path) rows.mapTo(HashSet()) { it.name } else emptySet()
        send(asked.source, childPath(folder, keepBothName(asked.target.substringAfterLast('/'), siblings)), overwrite = false)
    }

    /**
     * Sends [sources] to the folder on screen, one after the other. Nothing already there is
     * replaced without a yes.
     *
     * @param metered the connection is paid for by the megabyte
     */
    fun upload(sources: List<UploadSource>, metered: Boolean) {
        if (!manageable || sources.isEmpty()) return
        val tooLarge = sources.firstOrNull { it.size > MAX_UPLOAD_BYTES }
        if (tooLarge != null) actionError = UploadTooLarge(tooLarge.name)
        queue = queue + sources.filter { it.size <= MAX_UPLOAD_BYTES && isValidFileName(it.name) }.map { QueuedUpload(it, childPath(path, it.name)) }
        val total = if (queue.any { it.source.size < 0 }) null else queue.sumOf { it.source.size }
        if (asksFirst(total, metered, upload = true)) prompt = FilePrompt.Metered(total) else sendNext()
    }

    fun cancelUpload() {
        queue = emptyList()
        sending?.cancel()
    }

    private fun sendNext() {
        if (sending?.isActive == true || prompt != null) return
        val next = queue.firstOrNull()
        if (next == null) {
            transfer = null
            if (path.isNotEmpty()) refresh()
            return
        }
        queue = queue.drop(1)
        send(next.source, next.target, overwrite = false)
    }

    private fun send(source: UploadSource, target: String, overwrite: Boolean) {
        sending = viewModelScope.launch {
            transfer = Transfer(source.name, 0, source.size, queue.size)
            try {
                api.upload(target, source.mime, source.size, overwrite, source.open) { sent ->
                    transfer = Transfer(source.name, sent, source.size, queue.size)
                }
            } catch (e: HermesException.Server) {
                if (e.status == 409 && !overwrite && e.detail?.contains("directory", ignoreCase = true) != true) {
                    transfer = null
                    prompt = FilePrompt.Replace(source, target)
                    return@launch
                }
                actionError = e
            } catch (_: TransferSizeExceeded) {
                actionError = UploadTooLarge(source.name)
            } catch (e: HermesException) {
                actionError = e
                queue = emptyList()
            } catch (e: CancellationException) {
                // The server keeps nothing of an upload that did not finish.
                transfer = null
                refresh()
                throw e
            }
            sending = null
            sendNext()
        }
    }

    /** Runs a change, then lists the folder again whether it worked or not. */
    private fun change(action: suspend () -> Unit) {
        actionError = null
        viewModelScope.launch {
            val originalFolder = path
            try {
                action()
            } catch (e: HermesException) {
                actionError = e
            } catch (e: BadFileName) {
                actionError = e
            } catch (e: FileNameTaken) {
                actionError = e
            }
            if (path == originalFolder) list()
        }
    }

    private fun show(folder: String) {
        // A path from a reply may end in a slash; the server's listings never do.
        path = folder.trimEnd('/').ifEmpty { "/" }
        rows = emptyList()
        filter = ""
        loaded = false
        viewModelScope.launch { list() }
    }

    /** Counts the readings of the folder: when several are under way, only the one started last may be shown. */
    private var readings = 0

    private suspend fun list() {
        val folder = path
        val mine = ++readings
        try {
            val listing = api.list(folder)
            // Sizes, dates and links come from the host's own listing, where there is one; without it the names still show.
            val details: Map<String, HostEntry> = if (manageable && listing.error == null) {
                try {
                    api.details(folder).entries.associateBy { it.name }
                } catch (_: HermesException) {
                    emptyMap()
                }
            } else {
                emptyMap()
            }
            // Another folder is on screen by now, or a later reading of this one is on its way: this answer is the
            // older one, and showing it would take a file just made off the screen again.
            if (folder != path || mine != readings) return
            rows = listing.entries.map { entry ->
                val more = details[entry.name]
                FileRow(
                    name = entry.name,
                    path = entry.path,
                    isDirectory = entry.isDirectory || more?.isDirectory == true,
                    size = more?.size,
                    modified = more?.mtime,
                    linkTo = more?.takeIf { isLink(it, folder) }?.path,
                    hasHostEntry = more != null,
                )
            }
            listError = listing.error
            error = null
        } catch (e: HermesException) {
            if (folder != path || mine != readings) return
            error = e
        }
        loaded = true
    }

    private companion object {
        /** What the rename route says, for this host and for an SSH machine alike, when the new name is taken. */
        const val NAME_TAKEN = "Path already exists"
    }
}
