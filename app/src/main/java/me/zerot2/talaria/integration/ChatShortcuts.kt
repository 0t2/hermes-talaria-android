package me.zerot2.talaria.integration

import android.content.Context
import android.content.Intent
import androidx.core.content.edit
import java.security.MessageDigest
import androidx.core.content.LocusIdCompat
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.core.net.toUri
import me.zerot2.talaria.MainActivity
import me.zerot2.talaria.R
import me.zerot2.talaria.TalariaApplication
import me.zerot2.talaria.chat.SessionRow

/** The chats the launcher's menu and the share sheet offer: the first of the list, which has pinned ones on top. */
fun shortcutChats(chats: List<SessionRow>): List<SessionRow> = chats.filter { it.label().isNotBlank() }.take(MAX_SHORTCUT_CHATS)

/**
 * The launcher's shortcuts to chats (long-press on the app's icon), which are also what the
 * share sheet offers as "share straight to this chat". They show chat titles outside the app,
 * so they exist only while somebody is signed in, and name whose chats they are.
 */
object ChatShortcuts {
    /** Remember successful publications across background process starts. */
    private fun publication(context: Context) = context.getSharedPreferences("chat-shortcuts", Context.MODE_PRIVATE)

    /** Replaces the shortcuts with the first chats of [chats]. */
    fun publish(context: Context, scope: String, chats: List<SessionRow>) {
        val container = (context.applicationContext as TalariaApplication).container
        if (!container.preferences.titlesOutside) return clear(context)
        if (scope.isEmpty() || container.active?.session?.dataScope != scope) return
        // Asked for at every return to the chat list: the launcher is told only when there is something new to tell.
        val shown = shortcutChats(chats)
        val parts = listOf(scope) + shown.flatMap { listOf(it.id, it.label()) }
        val signature = MessageDigest.getInstance("SHA-256")
            .digest(parts.joinToString("") { "${it.length}:$it" }.encodeToByteArray())
            .joinToString("") { "%02x".format(it) }
        val published = publication(context)
        if (signature == published.getString("signature", null)) return
        val shortcuts = shown.mapIndexed { rank, chat ->
            ShortcutInfoCompat.Builder(context, shortcutId(scope, chat.id))
                .setShortLabel(chat.label().take(25))
                .setLongLabel(chat.label().take(60))
                .setIcon(IconCompat.createWithResource(context, R.drawable.ic_shortcut_chat))
                .setIntent(chatIntent(context, scope, chat.id, chat.label()))
                .setRank(rank)
                // Kept by the system for the share sheet even when it is no longer among the three.
                .setLongLived(true)
                .setLocusId(LocusIdCompat(chat.id))
                .setCategories(setOf(SHARE_CATEGORY))
                .build()
        }
        try {
            published.edit { remove("signature") }
            retire(context, published(context).filter { it.id.startsWith("chat:") && chatOfShortcut(it.id, scope) == null })
            if (ShortcutManagerCompat.setDynamicShortcuts(context, shortcuts)) published.edit { putString("signature", signature) }
        } catch (_: IllegalStateException) {
            // The launcher's limit on how often an app may change its shortcuts: the next refresh will do.
        } catch (_: IllegalArgumentException) {
        }
    }

    /** Chat [chatId] was just opened: the launcher and the share sheet put the chats used most first. */
    fun used(context: Context, scope: String, chatId: String) {
        if (scope.isNotEmpty()) ShortcutManagerCompat.reportShortcutUsed(context, shortcutId(scope, chatId))
    }

    /** Removes every chat's shortcut: nobody is signed in, and titles must not stay behind. */
    fun clear(context: Context) {
        publication(context).edit { remove("signature") }
        try {
            retire(context, published(context).filter { it.id.startsWith("chat:") || it.id.startsWith("bot:") })
            ShortcutManagerCompat.removeAllDynamicShortcuts(context)
        } catch (_: IllegalStateException) {
        } catch (_: IllegalArgumentException) {
        }
    }

    private fun published(context: Context) = ShortcutManagerCompat.getShortcuts(context,
        ShortcutManagerCompat.FLAG_MATCH_DYNAMIC or ShortcutManagerCompat.FLAG_MATCH_PINNED or ShortcutManagerCompat.FLAG_MATCH_CACHED)

    private fun retire(context: Context, shortcuts: List<ShortcutInfoCompat>) {
        if (shortcuts.isEmpty()) return
        val ids = shortcuts.map { it.id }
        val pinned = shortcuts.filter { it.isPinned && it.isEnabled }.map {
            val label = context.getString(R.string.app_name)
            ShortcutInfoCompat.Builder(context, it.id).setShortLabel(label).setLongLabel(label)
                .setIntent(Intent(Intent.ACTION_MAIN, null, context, MainActivity::class.java)).build()
        }
        if (pinned.isNotEmpty()) ShortcutManagerCompat.updateShortcuts(context, pinned)
        ShortcutManagerCompat.removeLongLivedShortcuts(context, ids)
        ShortcutManagerCompat.disableShortcuts(context, ids, context.getString(R.string.shortcut_signed_out))
    }

    /**
     * Offers to put a bot's chat on the home screen. The shortcut names the bot, not a chat: a
     * bot's chat is looked up when the shortcut is tapped.
     *
     * @return false when the launcher cannot pin shortcuts
     */
    fun pinBot(context: Context, profile: String, title: String): Boolean {
        if (!ShortcutManagerCompat.isRequestPinShortcutSupported(context)) return false
        val shortcut = ShortcutInfoCompat.Builder(context, "bot:$profile")
            .setShortLabel(title.take(25).ifBlank { profile })
            .setIcon(IconCompat.createWithResource(context, R.drawable.ic_shortcut_chat))
            .setIntent(Intent(Intent.ACTION_VIEW, botLink(profile).toUri(), context, MainActivity::class.java))
            .build()
        return ShortcutManagerCompat.requestPinShortcut(context, shortcut, null)
    }

    /** What opens chat [id]: a link the app itself declares, with the title the launcher showed. */
    fun chatIntent(context: Context, scope: String, id: String, title: String): Intent =
        Intent(Intent.ACTION_VIEW, chatLink(id).toUri()).setComponent(internalChatComponent(context))
            .putExtra(LaunchExtras.CHAT, id)
            .putExtra(LaunchExtras.TITLE, title)
            .putExtra(LaunchExtras.SHORTCUT, shortcutId(scope, id))
}
