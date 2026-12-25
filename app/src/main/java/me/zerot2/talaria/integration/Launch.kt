package me.zerot2.talaria.integration

import java.net.URI
import me.zerot2.talaria.auth.ConnectLink
import java.net.URISyntaxException
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest

/**
 * Something the app was asked to do from outside: a tapped notification, a launcher shortcut,
 * a link, the share sheet. Whatever asks, the most it can do is open a screen and put words
 * into the message field: nothing here sends anything. Hermes acts on what it reads, so a
 * message nobody saw would be a command on the user's own computer.
 */
sealed interface Launch {
    /**
     * @param room [id] names a group chat's room, not a chat
     * @param incoming the token of shared content waiting in the [Inbox] for this chat's message field
     */
    data class Chat(
        val id: String,
        val title: String = "",
        val profile: String? = null,
        val room: Boolean = false,
        val incoming: String? = null,
        /** The saved dashboard the chat is on, when the request names one: a notification. Null means the one on screen. */
        val dashboard: String? = null,
        /** A launcher, share picker or widget row is valid only within its original account and profile. */
        val shortcut: String? = null,
        /** Only a reply tapped on the private notification entry point may clear the unread flag. */
        val reply: Boolean = false,
        val progress: Boolean = false,
    ) : Launch

    /**
     * A new chat.
     *
     * @param text words for the message field, from a link
     * @param confirmSend the link asked for the words to be sent: the app asks the user first
     * @param incoming the token of shared content waiting in the [Inbox]
     */
    data class NewChat(val text: String? = null, val confirmSend: Boolean = false, val incoming: String? = null) : Launch

    /**
     * A dashboard to sign in to, from a link. It only ever fills a sheet the user has to confirm.
     *
     * @param passwordDropped the link carried a password, which is not taken from a link that comes from outside
     */
    class Connect(val link: ConnectLink, val passwordDropped: Boolean) : Launch

    /**
     * A scheduled task's report in the inbox: [id] is the run's session, [profile] whose inbox
     * (null: the profile the dashboard is used as), [dashboard] the saved dashboard it is on.
     */
    data class Report(val id: String, val title: String = "", val profile: String? = null, val dashboard: String? = null) : Launch

    /** A bot's own chat, by the bot's profile. Opened if there is one; never created from outside. */
    data class Bot(val profile: String) : Launch

    /** The Recent page, with the matter [key] names open if it is still there. */
    data class Recent(val key: String? = null) : Launch

    /** The notification list, also opened by a summary with multiple items. */
    data object Notifications : Launch
    data class Summary(val dashboard: String) : Launch

    /** Snapshot taken on tap, before resuming a chat removes it from the background watcher. */
    data class Running(val replies: List<WatchedChat>) : Launch
    data class PrivateInbox(val dashboard: String) : Launch
}

data class WatchedChat(val chat: Launch.Chat, val bot: String) {
    fun label(untitled: String): String =
        listOf(bot, chat.title).filter { it.isNotBlank() }.distinct().joinToString(" · ").ifEmpty { untitled }
}

/** The names of the extras the app's own intents carry. */
object LaunchExtras {
    const val CHAT = "me.zerot2.talaria.chat"
    const val TITLE = "me.zerot2.talaria.title"

    /** The Hermes profile the chat belongs to, when it is not the one in use: a bot's own chat. */
    const val PROFILE = "me.zerot2.talaria.profile"

    /** "true" when [CHAT] names a group chat's room. */
    const val REPLY = "me.zerot2.talaria.REPLY_NOTIFICATION"
    const val ROOM = "me.zerot2.talaria.room"

    /** The id of the saved dashboard a notification is about. */
    const val DASHBOARD = "me.zerot2.talaria.dashboard"

    /** The session of a scheduled task's run, to open as a report in the inbox. Only the app's own notifications carry it. */
    const val REPORT = "me.zerot2.talaria.report"

    /** "true" to open the list of notifications. Only the app's own notifications carry it. */
    const val PRIVATE_INBOX = "me.zerot2.talaria.privateInbox"
    const val RUNNING = "me.zerot2.talaria.running"
    const val PROGRESS = "me.zerot2.talaria.progress"
    const val NOTIFICATIONS = "me.zerot2.talaria.notifications"

    /** The [Inbox] token of shared content. */
    const val INCOMING = "me.zerot2.talaria.incoming"
    const val SHORTCUT = "me.zerot2.talaria.shortcut"
}

/** The scheme of links into the app: `talaria://new`, `talaria://chat/<id>`, `talaria://bot/<profile>`, `talaria://recent`. */
const val LINK_SCHEME = "talaria"

/** Longer words than this are not offered for sending in a dialog: they wait in the field, where all of them can be read. */
const val MAX_CONFIRM_SEND = 2_000

/**
 * Reads what an intent asks for. Strings in, [Launch] out: no Android types, so that it can be
 * tested as plain code.
 *
 * @param action the intent's action
 * @param data the intent's data as text: a link, or null
 * @param extras the intent's extras as text
 * @return null when the intent asks for nothing the app does: the app then just opens
 */
fun parseLaunch(action: String?, data: String?, extras: Map<String, String?>): Launch? {
    val chat = extras[LaunchExtras.CHAT]?.takeIf { ID.matches(it) }
    val title = extras[LaunchExtras.TITLE].orEmpty().take(200)
    val profile = extras[LaunchExtras.PROFILE]?.takeIf { it.isEmpty() || PROFILE.matches(it) }
    val incoming = extras[LaunchExtras.INCOMING]?.takeIf { ID.matches(it) }
    val dashboard = extras[LaunchExtras.DASHBOARD]?.takeIf { ID.matches(it) }
    val shortcut = extras[LaunchExtras.SHORTCUT]
    val report = extras[LaunchExtras.REPORT]?.takeIf { ID.matches(it) }
    if (data != null) {
        val link = try {
            URI(data)
        } catch (_: URISyntaxException) {
            return null
        }
        if (!link.scheme.equals(LINK_SCHEME, ignoreCase = true)) return null
        val rest = link.rawPath.orEmpty().removePrefix("/")
        return when (link.host?.lowercase()) {
            "new" -> if (rest.isNotEmpty()) null else {
                val query = query(link.rawQuery)
                val text = query["text"]?.takeIf { it.isNotBlank() }
                Launch.NewChat(text = text, confirmSend = text != null && query["send"] == "1" && text.length <= MAX_CONFIRM_SEND, incoming = incoming)
            }
            // The link says which chat; what the app itself added to the intent may say the rest about that same chat.
            "chat" -> rest.takeIf { ID.matches(it) }?.let { id ->
                if (chat == id) Launch.Chat(id, title, profile, extras[LaunchExtras.ROOM] == "true", incoming, dashboard, shortcut) else Launch.Chat(id)
            }
            "recent" -> if (rest.isNotEmpty()) null else Launch.Recent(query(link.rawQuery)["matter"]?.takeIf { it.isNotBlank() && it.length <= 200 })
            "bot" -> rest.takeIf { PROFILE.matches(it) }?.let { Launch.Bot(it) }
            // Another app, a web page or the camera app handed this over: whatever password it has is left behind here.
            "connect" -> ConnectLink.parse(data)?.let { Launch.Connect(it.withoutPassword(), passwordDropped = it.password != null) }
            else -> null
        }
    }
    return when {
        report != null -> Launch.Report(report, title, profile?.ifEmpty { null }, dashboard)
        chat != null -> Launch.Chat(chat, title, profile, extras[LaunchExtras.ROOM] == "true", incoming, dashboard,
            progress = extras[LaunchExtras.PROGRESS] == "true",
            reply = dashboard != null && profile != null && extras[LaunchExtras.ROOM] != "true" && extras[LaunchExtras.REPLY] == "true")
        incoming != null -> Launch.NewChat(incoming = incoming)
        dashboard != null && extras[LaunchExtras.PRIVATE_INBOX] == "true" -> Launch.PrivateInbox(dashboard)
        extras[LaunchExtras.NOTIFICATIONS] == "true" -> dashboard?.let { Launch.Summary(it) } ?: Launch.Notifications
        else -> null
    }
}

private fun query(raw: String?): Map<String, String> = raw.orEmpty().split('&').mapNotNull { pair ->
    val name = pair.substringBefore('=')
    if (name.isEmpty()) return@mapNotNull null
    try {
        name to URLDecoder.decode(pair.substringAfter('=', ""), "UTF-8")
    } catch (_: IllegalArgumentException) {
        null
    }
}.toMap()

/** The link that opens chat [id]. */
fun chatLink(id: String): String = "$LINK_SCHEME://chat/$id"

/** The link that opens the Recent page, and there the matter with [key]. */
fun recentLink(key: String? = null): String = "$LINK_SCHEME://recent" + key?.let { "?matter=" + URLEncoder.encode(it, "UTF-8") }.orEmpty()

/** The link that opens the chat of the bot with [profile]. */
fun botLink(profile: String): String = "$LINK_SCHEME://bot/$profile"

// A chat's id, a room's id, an Inbox token: one path segment, nothing that could be a path.
private val ID = Regex("[A-Za-z0-9_-]{1,128}")
private val PROFILE = Regex("[A-Za-z0-9_-][A-Za-z0-9_.-]{0,63}")

/** The most chats the launcher's menu and the share sheet are given. */
const val MAX_SHORTCUT_CHATS = 3

/** The category that marks a shortcut as a chat content can be shared to. */
const val SHARE_CATEGORY = "me.zerot2.talaria.category.SHARE_TO_CHAT"

/**
 * The id of the shortcut for chat [chatId]. It names whose chat it is ([scope]: dashboard,
 * user, profile), so that a shortcut left over from another account or profile opens nothing.
 */
fun shortcutId(scope: String, chatId: String): String = "chat:${scopeHash(scope)}:$chatId"

/** The chat a shortcut id names, when the shortcut belongs to [scope]; else null. */
fun chatOfShortcut(shortcutId: String, scope: String): String? {
    val parts = shortcutId.split(':', limit = 3)
    return parts.getOrNull(2)?.takeIf { scope.isNotEmpty() && parts[0] == "chat" && parts[1] == scopeHash(scope) && ID.matches(it) }
}

private fun scopeHash(scope: String): String =
    MessageDigest.getInstance("SHA-256").digest(scope.toByteArray()).take(6).joinToString("") { "%02x".format(it) }
