package me.zerot2.talaria.integration

import androidx.core.content.IntentCompat
import me.zerot2.talaria.ui.theme.FollowClock
import me.zerot2.talaria.ui.theme.Spacing
import android.content.ClipData
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import me.zerot2.talaria.ui.components.AppListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import me.zerot2.talaria.ui.components.AppTopBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.produceState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import kotlinx.coroutines.flow.first
import me.zerot2.talaria.AppContainer
import me.zerot2.talaria.MainActivity
import me.zerot2.talaria.R
import me.zerot2.talaria.TalariaApplication
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.SessionState
import me.zerot2.talaria.chat.ChatStoreUnavailable
import me.zerot2.talaria.chat.OutgoingFile
import me.zerot2.talaria.chat.SessionRow
import me.zerot2.talaria.ui.LargeFile
import me.zerot2.talaria.ui.Picked
import me.zerot2.talaria.ui.PickedFile
import me.zerot2.talaria.ui.PickedImage
import me.zerot2.talaria.ui.ProtectRecents
import me.zerot2.talaria.ui.theme.TalariaTheme

/** `Intent.EXTRA_SHORTCUT_ID`, which has a name only from Android 10 on; before that the share sheet offers no chats. */
private const val EXTRA_SHORTCUT = "android.intent.extra.shortcut.ID"

/** A fresh grant list for the private chat activity. Never forward an item's text or nested intent. */
internal fun shareGrants(originals: List<LargeFile>): ClipData? {
    val first = originals.firstOrNull() ?: return null
    return ClipData.newRawUri(null, first.uri.toUri()).apply {
        for (index in 1 until originals.size) addItem(ClipData.Item(originals[index].uri.toUri()))
    }
}

private class Shared(val incoming: Incoming, val leftOut: Int) {
    val empty: Boolean get() = incoming.run { text.isEmpty() && images.isEmpty() && files.isEmpty() && originals.isEmpty() }
}

/**
 * Where another app's Share lands: a list of chats to send the content to. Picking one opens
 * that chat in the app proper with the words in its message field and the files attached, and
 * nothing is sent until the user says so there.
 *
 * It is a screen of its own because the share sheet starts its target inside the sharing app's
 * window: the whole app there would be a second copy of it. This screen only picks, hands over
 * to the one main screen, and ends. An explicit read grant follows originals into the main activity.
 */
class ShareActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.action != Intent.ACTION_SEND && intent.action != Intent.ACTION_SEND_MULTIPLE) {
            finish()
            return
        }
        enableEdgeToEdge()
        val container = (application as TalariaApplication).container
        setContent {
            ProtectRecents(container.preferences.appLock)
            FollowClock(container.preferences)
            TalariaTheme(palette = container.preferences.palette, appearance = container.preferences.shownAppearance, colorMode = container.preferences.colorMode) {
                Surface(Modifier.fillMaxSize()) { ShareScreen(container) }
            }
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun ShareScreen(container: AppContainer) {
        // null = not known yet.
        var signedIn by remember { mutableStateOf<Boolean?>(null) }
        var shared by remember { mutableStateOf<Shared?>(null) }
        var chats by remember { mutableStateOf<List<SessionRow>>(emptyList()) }
        var chatScope by remember { mutableStateOf("") }
        var search by remember { mutableStateOf("") }
        val locked by container.appLock.locked.collectAsStateWithLifecycle()
        val prepared by produceState<Shared?>(null) { value = read(container) }
        LaunchedEffect(locked, prepared) {
            val content = prepared ?: return@LaunchedEffect
            // A picker already on screen can also become locked when returning from the background.
            if (locked) {
                if (content.empty) shared = content else handOver(container, content, null, "")
                return@LaunchedEffect
            }
            val shown = container.signedIn()
            signedIn = shown != null
            chatScope = shown?.session?.dataScope.orEmpty()
            chats = shown?.let { RecentChats.read(it.cache, chatScope) }.orEmpty()
            // Straight to a chat the share sheet itself offered, when it is one of this account's.
            val direct = intent.getStringExtra(EXTRA_SHORTCUT)?.let { chatOfShortcut(it, chatScope) }
            if (direct != null && !content.empty) {
                handOver(container, content, direct, chats.firstOrNull { it.id == direct }?.label().orEmpty(), chatScope)
                return@LaunchedEffect
            }
            shared = content
            try {
                chats = (shown ?: return@LaunchedEffect).chats.sessions(offset = 0).sessions
            } catch (_: HermesException) {
                // The list from last time will do.
            } catch (_: ChatStoreUnavailable) {
            }
        }
        Scaffold(
            topBar = {
                AppTopBar(
                    title = { Text(stringResource(R.string.share_title)) },
                    navigationIcon = { IconButton(onClick = ::finish) { Icon(painterResource(R.drawable.ic_close), stringResource(R.string.action_cancel)) } },
                )
            },
        ) { innerPadding ->
            val content = shared
            Box(Modifier.fillMaxSize().padding(innerPadding)) {
                when {
                    locked && content?.empty != true -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                    signedIn == false -> Note(stringResource(R.string.share_signed_out)) {
                        Button(onClick = { startActivity(Intent(this@ShareActivity, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); finish() }) {
                            Text(stringResource(R.string.share_open_app))
                        }
                    }
                    content == null -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                    content.empty -> Note(stringResource(if (content.leftOut > 0) R.string.share_unreadable else R.string.share_nothing)) {}
                    else -> Column {
                        Preview(content)
                        if (chats.size > 6 || search.isNotEmpty()) {
                            OutlinedTextField(
                                value = search,
                                onValueChange = { search = it },
                                modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.large, vertical = Spacing.extraSmall),
                                placeholder = { Text(stringResource(R.string.share_search)) },
                                singleLine = true,
                                shape = MaterialTheme.shapes.extraLarge,
                            )
                        }
                        LazyColumn(Modifier.fillMaxSize()) {
                            if (search.isBlank()) {
                                item(key = "new") {
                                    AppListItem(
                                        modifier = Modifier.clickable { handOver(container, content, null, "") },
                                        leadingContent = { Icon(painterResource(R.drawable.ic_add), null, tint = MaterialTheme.colorScheme.primary) },
                                        headlineContent = { Text(stringResource(R.string.chat_new)) },
                                    )
                                }
                            }
                            items(chats.filter { it.label().contains(search.trim(), ignoreCase = true) }.distinctBy { it.id }, key = { it.id }) { chat ->
                                AppListItem(
                                    modifier = Modifier.clickable { handOver(container, content, chat.id, chat.label(), chatScope) },
                                    headlineContent = { Text(chat.label(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                    supportingContent = if (chat.title.isNullOrBlank()) null else { { Text(chat.preview.lineSequence().firstOrNull().orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) } },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    /** What is about to be shared, so that the user picks a chat knowing what goes there. */
    @Composable
    private fun Preview(share: Shared) {
        val content = share.incoming
        Surface(
            modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.large, vertical = Spacing.small),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = MaterialTheme.shapes.large,
        ) {
            Column(Modifier.padding(Spacing.medium), verticalArrangement = Arrangement.spacedBy(Spacing.small)) {
                if (content.text.isNotEmpty()) Text(content.text, style = MaterialTheme.typography.bodyMedium, maxLines = 4, overflow = TextOverflow.Ellipsis)
                if (content.images.isNotEmpty()) {
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.small)) {
                        for (image in content.images) {
                            Image(image.preview, null, Modifier.size(56.dp).clip(MaterialTheme.shapes.small), contentScale = ContentScale.Crop)
                        }
                    }
                }
                for (file in content.files) {
                    Text(stringResource(R.string.transcript_attachment, file.name), style = MaterialTheme.typography.labelMedium, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
                }
                if (share.leftOut > 0) {
                    Text(
                        text = pluralStringResource(R.plurals.share_left_out, share.leftOut, share.leftOut),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (content.batch) {
                    Text(stringResource(R.string.share_originals, content.originals.size), style = MaterialTheme.typography.bodyMedium)
                    Text(content.originals.joinToString(limit = 3) { it.name }, maxLines = 2, overflow = TextOverflow.Ellipsis)
                } else Text(stringResource(R.string.share_not_sent_yet), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }

    @Composable
    private fun Note(text: String, action: @Composable () -> Unit) {
        Column(
            modifier = Modifier.fillMaxSize().padding(Spacing.roomy),
            verticalArrangement = Arrangement.spacedBy(Spacing.large, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
            action()
        }
    }

    private suspend fun read(container: AppContainer): Shared {
        val words = try {
            sharedText(intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString(), intent.getStringExtra(Intent.EXTRA_SUBJECT))
        } catch (_: RuntimeException) {
            SharedText.None
        }
        val text = (words as? SharedText.Draft)?.text.orEmpty()
        val extra = if (words is SharedText.AsFile) {
            listOf(PickedFile(OutgoingFile(words.name, "text/plain", words.text.toByteArray())))
        } else emptyList()
        @Suppress("DEPRECATION")
        val own = packageManager.getPackageInfo(packageName, PackageManager.GET_PROVIDERS).providers
            .orEmpty().flatMap { it.authority.orEmpty().split(';') }.toSet()
        val all = addresses()
        val allowed = all.filter { uri ->
            isSharedAddressAccepted(uri.scheme, uri.authority, own) &&
                checkUriPermission(uri, android.os.Process.myPid(), android.os.Process.myUid(),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED
        }
        var leftOut = all.size - allowed.size
        val originals = container.attachments.describeDocuments(allowed.map { it.toString() }).map {
            LargeFile(it.uri, sharedFileName(it.name).replace('`', '_'), it.mime, it.size)
        }
        fun batch() = Shared(Incoming(text, files = extra, originals = originals, batch = true, textFile = extra.firstOrNull()), leftOut)
        if (originals.shareAsOriginals(extra.size)) return batch()
        val images = ArrayList<PickedImage>()
        val files = ArrayList(extra)
        for (source in originals) {
            when (val read = container.attachments.prepareDocument(source.uri)) {
                is Picked.Picture -> if (images.size < MAX_SHARED_PICTURES) images += read.image else return batch()
                is Picked.Document -> if (files.size < MAX_SHARED_FILES) {
                    files += PickedFile(OutgoingFile(source.name, read.file.outgoing.mime, read.file.outgoing.bytes))
                } else return batch()
                is Picked.TooLarge -> return batch()
                Picked.Unreadable -> leftOut++
            }
        }
        return Shared(Incoming(text, images, files, originals = originals, textFile = extra.firstOrNull()), leftOut)
    }

    /** Every address the share names, once each: one file, several, or what the clipboard part of the intent holds. */
    private fun addresses(): List<Uri> {
        val named = ArrayList<Uri>()
        if (intent.action == Intent.ACTION_SEND_MULTIPLE) {
            named += streams().orEmpty()
        } else {
            stream()?.let { named += it }
        }
        intent.clipData?.let { clip -> for (i in 0 until clip.itemCount) clip.getItemAt(i).uri?.let { named += it } }
        return named.distinct()
    }

    // Whatever the sender put there: a wrong type is ignored, not trusted to be a Uri.
    private fun stream(): Uri? =
        try {
            IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        } catch (_: RuntimeException) {
            null
        }

    private fun streams(): List<Uri>? =
        try {
            IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.filterIsInstance<Uri>()
        } catch (_: RuntimeException) {
            null
        }

    /** Leaves the content for the chat to pick up, opens that chat in the app's own window, and ends. */
    private fun handOver(container: AppContainer, content: Shared, chatId: String?, title: String, chatScope: String = "") {
        val token = container.inbox.put(content.incoming)
        val open = Intent(Intent.ACTION_VIEW, (if (chatId != null) chatLink(chatId) else "$LINK_SCHEME://new").toUri())
            .setComponent(internalChatComponent(this))
            .putExtra(LaunchExtras.CHAT, chatId)
            .putExtra(LaunchExtras.TITLE, title)
            .putExtra(LaunchExtras.INCOMING, token)
            .putExtra(LaunchExtras.SHORTCUT, chatId?.let { shortcutId(chatScope, it) })
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        shareGrants(content.incoming.originals)?.let {
            open.clipData = it
            open.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(open)
        } catch (_: SecurityException) {
            container.inbox.take(token)
            android.widget.Toast.makeText(this, R.string.share_unreadable, android.widget.Toast.LENGTH_LONG).show()
        }
        finish()
    }
}
