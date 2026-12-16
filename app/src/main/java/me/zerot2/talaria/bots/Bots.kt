package me.zerot2.talaria.bots

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.chat.ChatApi
import me.zerot2.talaria.gateway.GatewaySocket
import me.zerot2.talaria.gateway.RpcException
import okhttp3.OkHttpClient

// Bot Mode, as Hermes Desktop has it: every Hermes profile is a bot, and each bot has one chat of
// its own. Protocol: docs/api/06-bots-groups.md, sections 1 and 2.

/** One bot: a Hermes profile, with what the roster says about its own chat. */
@Serializable
data class Bot(
    /** The profile's name, which is what requests name. */
    val profile: String,
    /** The name to show. */
    val title: String,
    val description: String = "",
    val model: String = "",
    /** A colour the user gave the bot on another client, as that client wrote it; often `#rrggbb`. */
    val color: String = "",
    val pinned: Boolean = false,
    /** The user hid this bot from the roster on another client. */
    val hidden: Boolean = false,
    val hasAvatar: Boolean = false,
    /** Null while the bot has no chat of its own yet. */
    val chat: BotChat? = null,
    /**
     * When a background worker of this bot (a Kanban task, a tool) last reported, in Unix seconds;
     * zero if none. Workers report at least once a minute while they run.
     */
    val workerActive: Double = 0.0,
)

/** A bot's own chat, as the roster summarises it. */
@Serializable
data class BotChat(
    /** The chat's stored id as of this roster read. Not an identity: the chat is found by name every time. */
    val id: String,
    val preview: String = "",
    /** Unix seconds. */
    val lastActive: Double = 0.0,
    val messageCount: Int = 0,
    val startedAt: Double = 0.0,
)

/** The title that makes a session a bot's own chat. One per profile, by a unique index in the profile's store. */
const val BOT_CHAT_TITLE = "Bot Chat"

/** The key under which Hermes Desktop keeps a bot's display settings in the profile's `ui_meta`. */
internal const val DESKTOP_META = "hermes-bots"

private fun JsonObject.text(key: String): String = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content.orEmpty()
private fun JsonObject.flag(key: String): Boolean = (this[key] as? JsonPrimitive)?.booleanOrNull == true

/**
 * Reads the answer of `profiles.list` into the roster to show: most recently active first, bots
 * that were never talked to after them by name, pinned ones before all.
 */
fun parseRoster(result: JsonObject): List<Bot> {
    val bots = (result["profiles"] as? JsonArray).orEmpty().mapNotNull { element ->
        val row = element as? JsonObject ?: return@mapNotNull null
        val name = row.text("name").ifEmpty { return@mapNotNull null }
        // Present only once another client has written something there.
        val meta = (row["ui_meta"] as? JsonObject)?.get(DESKTOP_META) as? JsonObject ?: JsonObject(emptyMap())
        val canonical = row["canonical_session"] as? JsonObject
        val worker = row["worker_session"] as? JsonObject
        Bot(
            profile = name,
            title = meta.text("title").ifBlank { row.text("display_name").ifBlank { name } },
            // Only the profile's own description (`PUT /api/profiles/{name}/description`), as Talaria
            // web and Hermes read it: Hermes routes board tasks by it, and a cleared one stays cleared.
            // A `description` an older Hermes Desktop kept in ui_meta is not shown.
            description = row.text("description"),
            model = row.text("model"),
            color = meta.text("color"),
            pinned = meta.flag("pinned"),
            hidden = meta.flag("hidden"),
            hasAvatar = row.flag("has_avatar"),
            workerActive = (worker?.get("last_active") as? JsonPrimitive)?.doubleOrNull ?: 0.0,
            chat = canonical?.let { chat ->
                // The tip of a compressed chat is the one to open.
                val id = chat.text("resolved_id").ifEmpty { chat.text("id") }.ifEmpty { return@let null }
                BotChat(
                    id = id,
                    preview = chat.text("preview"),
                    startedAt = (chat["started_at"] as? JsonPrimitive)?.doubleOrNull ?: 0.0,
                    lastActive = (chat["last_active"] as? JsonPrimitive)?.doubleOrNull ?: 0.0,
                    messageCount = ((chat["live_message_count"] ?: chat["message_count"]) as? JsonPrimitive)?.intOrNull ?: 0,
                )
            },
        )
    }
    return bots.sortedWith(ROSTER_ORDER)
}

/** The roster's order: pinned bots first, then the most recently active, then the rest by name. */
internal val ROSTER_ORDER: Comparator<Bot> = compareByDescending<Bot> { it.pinned }
    .thenByDescending { it.chat?.takeIf { chat -> chat.messageCount > 0 }?.lastActive ?: 0.0 }
    .thenBy { it.title.lowercase() }

/**
 * The colours a bot can be given, written as they are to `ui_meta["hermes-bots"].color`. They are
 * Hermes Desktop's twelve swatches (`PROFILE_SWATCHES`: every 30° of hue at 68% saturation and 58%
 * lightness), written as `#rrggbb` rather than Desktop's `hsl(...)`, because Talaria web and this
 * app only read hex colours. Desktop's classic look draws a hex colour as it is; its newer default
 * look rounds any colour to the nearest of its own eight.
 */
val BOT_COLORS: List<String> = listOf(
    "#dd4b4b", "#dd944b", "#dddd4b", "#94dd4b", "#4bdd4b", "#4bdd94",
    "#4bdddd", "#4b94dd", "#4b4bdd", "#944bdd", "#dd4bdd", "#dd4b94",
)

/**
 * The server's answers do not say for certain whether the bot has a chat of its own. Nothing was
 * created: a second chat under the same bot is worse than asking the user to try again.
 */
class BotChatUnclear : Exception("Could not tell whether the bot already has a chat")

/**
 * Finds a bot's own chat and creates it when the bot has none, following docs/api/06, section 2.
 *
 * The chat is identified by its name within the bot's profile, never by a remembered id: it is
 * looked up on every open. Each call uses a connection of its own and leaves nothing attached to it.
 *
 * @param chats the stored-chat API for a given profile
 */
class BotChats(
    private val session: Session,
    private val http: OkHttpClient,
    private val chats: (profile: String) -> ChatApi,
) {
    /**
     * @param listed the chat id the roster last showed for this bot, or null if it showed none
     * @return the stored id of the chat to open
     * @throws HermesException
     * @throws RpcException
     * @throws BotChatUnclear
     */
    suspend fun open(profile: String, listed: String?): String {
        val socket = session.withTicket { server, ticket -> GatewaySocket.open(http, server, ticket) }
        try {
            if (socket.hello.sessionAuthority) {
                // A titled create is atomic on the owner. It resumes the existing canonical chat on a race.
                val result = socket.call("session.create", buildJsonObject {
                    put("request_id", java.util.UUID.randomUUID().toString())
                    put("source", "gui")
                    put("profile", profile)
                    put("title", BOT_CHAT_TITLE)
                    put("hidden", true)
                    put("follow_profile_config", true)
                })
                return result.text("stored_session_id").ifEmpty { throw BotChatUnclear() }
            }
            // A failed lookup throws; it is never read as "the bot has no chat".
            find(socket, profile)?.let { return it }
            if (listed != null) {
                // The roster knew a chat that the lookup does not find: the server may be in the
                // middle of something. Create only if that chat is really gone.
                if (isBotChat(profile, listed)) throw BotChatUnclear()
                find(socket, profile)?.let { return it }
            }
            return create(socket, profile)
        } finally {
            socket.close()
        }
    }

    internal suspend fun preview(bot: Bot): me.zerot2.talaria.chat.VisibleChatPreview? =
        bot.chat?.let { chats(bot.profile).latestPreview(it.id) }

    /** The bot's chat by its name, or null when the profile has none. */
    private suspend fun find(socket: GatewaySocket, profile: String): String? {
        val result = socket.call(
            "session.list",
            buildJsonObject {
                put("profile", profile)
                put("title", BOT_CHAT_TITLE)
                put("include_hidden", true)
                put("limit", 200)
            },
        )
        val row = (result["sessions"] as? JsonArray).orEmpty().firstNotNullOfOrNull { element ->
            (element as? JsonObject)?.takeIf { it.text("root_title").ifEmpty { it.text("title") } == BOT_CHAT_TITLE }
        } ?: return null
        return row.text("resolved_id").ifEmpty { row.text("id") }.ifEmpty { null }
    }

    private suspend fun isBotChat(profile: String, id: String): Boolean {
        val row = chats(profile).row(id) ?: return false
        return row.title == BOT_CHAT_TITLE && !row.archived
    }

    private suspend fun create(socket: GatewaySocket, profile: String): String {
        val created = socket.call(
            "session.create",
            buildJsonObject {
                put("profile", profile)
                put("title", BOT_CHAT_TITLE)
                // A bot's chat is never in the ordinary chat list.
                put("hidden", true)
                put("follow_profile_config", true)
                put("cols", 80)
            },
        )
        val runtime = created.text("session_id").ifEmpty { throw HermesException.NotHermes() }
        try {
            // Writes the row now, under its name: until then nothing stops a second chat being made,
            // and the server's own titling could name this one something else.
            socket.call(
                "session.title",
                buildJsonObject {
                    put("session_id", runtime)
                    put("title", BOT_CHAT_TITLE)
                },
            )
        } catch (e: RpcException) {
            // Somebody else created it in the meantime: theirs is the bot's chat.
            if (e.code == TITLE_IN_USE) return find(socket, profile) ?: throw BotChatUnclear()
            // Without its name the new session is not the bot's chat and must not be used as one.
            throw e
        }
        return find(socket, profile) ?: created.text("stored_session_id").ifEmpty { throw BotChatUnclear() }
    }

    private companion object {
        const val TITLE_IN_USE = 4022
    }
}
