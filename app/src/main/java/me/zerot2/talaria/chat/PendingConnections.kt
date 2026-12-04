package me.zerot2.talaria.chat

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import me.zerot2.talaria.cache.DiskCache

/**
 * A connection a chat asked for and the user has not answered. The server's list of live chats does
 * not say a chat waits on one, so the chat list learns of it from the chat that showed the card.
 */
@Serializable
data class PendingConnection(val opId: String, val label: String, val action: String = "", val deadline: Double = 0.0)

@Serializable
internal data class PendingConnections(val chats: Map<String, PendingConnection> = emptyMap())

/** What a connection card still asks of the user, or null once every target is answered. */
internal fun JsonObject.pendingConnection(): PendingConnection? {
    val id = (this["op_id"] as? JsonPrimitive)?.contentOrNull ?: return null
    val open = (this["targets"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        .filter { (it["resolved"] as? JsonPrimitive)?.booleanOrNull != true }
    val first = open.firstOrNull() ?: return null
    fun text(name: String) = (first[name] as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null }
    val label = text("display") ?: text("name")?.replaceFirstChar { it.uppercase() } ?: return null
    return PendingConnection(id, label, text("action").orEmpty(), (this["deadline_at"] as? JsonPrimitive)?.doubleOrNull ?: 0.0)
}

internal object PendingConnectionStore {
    private const val KEY = "pending_connections"

    /** The unanswered connections of [scope]'s chats, without those past their deadline. */
    suspend fun read(cache: DiskCache, scope: String, nowSeconds: Double = System.currentTimeMillis() / 1000.0): Map<String, PendingConnection> =
        cache.read(scope, KEY, PendingConnections.serializer())?.chats.orEmpty()
            .filterValues { it.deadline <= 0 || it.deadline > nowSeconds }

    /** Records what chat [id] waits on; null forgets it. */
    suspend fun put(cache: DiskCache, scope: String, id: String, value: PendingConnection?) {
        val chats = read(cache, scope)
        if (chats[id] == value) return
        cache.write(scope, KEY, PendingConnections.serializer(), PendingConnections(if (value == null) chats - id else chats + (id to value)))
    }
}
