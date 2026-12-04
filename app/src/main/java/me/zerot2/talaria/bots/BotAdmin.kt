package me.zerot2.talaria.bots

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.gateway.GatewaySocket
import me.zerot2.talaria.groups.text
import me.zerot2.talaria.net.DashboardApi
import me.zerot2.talaria.net.Reply
import me.zerot2.talaria.net.failure
import me.zerot2.talaria.net.pathSegment
import okhttp3.OkHttpClient

/** The server could not take the bot's new name: another client kept changing it at the same time. */
class BotNameNotSaved : Exception()

/** What the server calls a profile: lower-case letters, digits, hyphens and underscores, starting with a letter or a digit. */
private val PROFILE_ID = Regex("[a-z0-9][a-z0-9_-]{0,63}")
private val RESERVED = setOf("hermes", "default", "test", "tmp", "root", "sudo")

/** Whether [name] can be the id of a new profile. The server checks again. */
fun isValidBotId(name: String): Boolean = PROFILE_ID.matches(name) && name !in RESERVED

/** A profile id made from what the user called the bot: "Research Bot" becomes "research-bot". */
fun botIdFrom(title: String): String =
    title.trim().lowercase().replace(Regex("[^a-z0-9_-]+"), "-").trim('-', '_').take(40).ifEmpty { "bot" }.let { if (it in RESERVED) "$it-bot" else it }

/**
 * What to send to give a bot the display name [title]: the whole of what other clients keep
 * about the bot there, with only the name changed, and the revision it was read at. The server
 * refuses the write when somebody else changed it meanwhile, which is how nobody's colours or
 * sections are lost to a rename.
 *
 * @param row the bot's row of `profiles.list`
 */
fun titleChange(row: JsonObject, title: String): JsonObject = metaChange(row, "title", JsonPrimitive(title.trim()))

/** The `profiles.configure` request that sets one of the bot's display settings and keeps the others. */
fun metaChange(row: JsonObject, key: String, value: JsonPrimitive): JsonObject {
    val current = (row["ui_meta"] as? JsonObject)?.get(DESKTOP_META) as? JsonObject ?: JsonObject(emptyMap())
    val revision = ((row["ui_meta_revisions"] as? JsonObject)?.get(DESKTOP_META) as? JsonPrimitive)?.intOrNull ?: 0
    return buildJsonObject {
        put("name", row.text("name"))
        putJsonObject("ui_meta") { put(DESKTOP_META, JsonObject(current + (key to value))) }
        putJsonObject("ui_meta_expected_revisions") { put(DESKTOP_META, revision) }
    }
}

/**
 * Sets one of [profile]'s display settings over this connection: read, change, write, and again
 * when somebody else wrote in between.
 *
 * @throws BotNameNotSaved when it could not be written
 */
internal suspend fun GatewaySocket.changeBotMeta(profile: String, key: String, value: JsonPrimitive) {
    repeat(3) {
        val roster = call("profiles.list", buildJsonObject { put("include_sessions", false) })
        val row = (roster["profiles"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }.firstOrNull { it.text("name") == profile }
            ?: throw HermesException.Server(404, "Profile '$profile' does not exist.")
        val applied = call("profiles.configure", metaChange(row, key, value))["applied"] as? JsonObject
        if ((applied?.get("ui_meta") as? JsonPrimitive)?.content == "true") return
    }
    throw BotNameNotSaved()
}

/**
 * Makes, names, describes and removes bots. A bot is a Hermes profile: making one makes a
 * profile on the host, and removing one deletes that profile and everything in it.
 */
class BotAdmin(private val api: DashboardApi, private val session: Session, private val http: OkHttpClient) {
    private fun Reply.ok(): Reply = if (status in 200..299) this else throw failure()

    /**
     * Makes a bot: a new profile copied from the default one, keys and sign-ins included, so that
     * it can answer at once.
     *
     * @param id the profile's id; see [isValidBotId]
     * @param soul who the bot is told to be, or blank for the default profile's
     * @throws HermesException `Server(400)` when the id is refused or taken
     */
    suspend fun create(id: String, soul: String) {
        api.postSlow(
            "/api/profiles",
            buildJsonObject {
                put("name", id)
                put("clone_from", "default")
                if (soul.isNotBlank()) put("soul", soul)
            },
        ).ok()
    }

    /**
     * Gives the bot the name people see. The profile keeps its id: renaming the profile itself
     * would stop whatever runs in it.
     *
     * @throws BotNameNotSaved
     */
    suspend fun setTitle(profile: String, title: String) {
        val socket = session.withTicket { server, ticket -> GatewaySocket.open(http, server, ticket) }
        try {
            socket.changeBotMeta(profile, "title", JsonPrimitive(title.trim()))
        } finally {
            socket.close()
        }
    }

    suspend fun displayName(profile: String): String? = titles()[profile]

    /** Each bot's name as the user gave it, by profile; the profile's own name where they gave none. */
    suspend fun titles(): Map<String, String> {
        val socket = session.withTicket { server, ticket -> GatewaySocket.open(http, server, ticket) }
        try {
            val roster = socket.call("profiles.list", buildJsonObject { put("include_sessions", false) })
            return parseRoster(roster).associate { it.profile to it.title }
        } finally {
            socket.close()
        }
    }

    /** Set the profile's native avatar. A null image removes its custom picture. */
    suspend fun setAvatar(profile: String, data: String?) {
        val socket = session.withTicket { server, ticket -> GatewaySocket.open(http, server, ticket) }
        try {
            socket.call("profiles.set_asset", buildJsonObject {
                put("name", profile)
                put("asset", "avatar")
                if (data == null) put("clear", true) else put("data", data)
            })
        } finally {
            socket.close()
        }
    }

    /** The bot's SOUL.md: who it is told to be. Empty when it has none. */
    suspend fun soul(profile: String): String = api.get("/api/profiles/${pathSegment(profile)}/soul").ok().string("content").orEmpty()

    /** Replaces the bot's SOUL.md. It is read at the start of each chat. */
    suspend fun setSoul(profile: String, content: String) {
        api.put("/api/profiles/${pathSegment(profile)}/soul", buildJsonObject { put("content", content) }).ok()
    }

    /**
     * Deletes the bot's profile on the host: its chats, memory, skills and keys. The default
     * profile cannot be deleted. Can take ten seconds while a gateway of its own stops.
     */
    suspend fun delete(profile: String) {
        api.delete("/api/profiles/${pathSegment(profile)}").ok()
    }
}
