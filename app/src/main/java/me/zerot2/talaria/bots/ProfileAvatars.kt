package me.zerot2.talaria.bots

import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.zerot2.talaria.auth.Session
import me.zerot2.talaria.gateway.GatewaySocket
import me.zerot2.talaria.gateway.RpcException
import okhttp3.OkHttpClient

/** Reads the same profile asset for the roster and for ordinary chats. */
internal suspend fun GatewaySocket.readAvatar(profile: String): ByteArray? {
    val asset = call("profiles.get_asset", buildJsonObject { put("name", profile); put("asset", "avatar") })
    val data = (asset["data"] as? JsonPrimitive)?.content ?: return null
    return withContext(Dispatchers.Default) {
        try { Base64.getDecoder().decode(data.substringAfter(',')) } catch (_: IllegalArgumentException) { null }
    }
}

internal fun decodeAvatar(bytes: ByteArray): ImageBitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    options.inJustDecodeBounds = false
    options.inSampleSize = Integer.highestOneBit((maxOf(options.outWidth, options.outHeight) / 384).coerceAtLeast(1))
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
}

/** Each bot's display name, and the colour chosen for it where there is one, by profile. */
internal data class ProfileLooks(val titles: Map<String, String> = emptyMap(), val colors: Map<String, String> = emptyMap()) {
    companion object {
        fun of(bots: List<Bot>) = ProfileLooks(
            titles = bots.associate { it.profile to it.title },
            colors = bots.filter { it.color.isNotBlank() }.associate { it.profile to it.color },
        )
    }
}

/** Recent portraits for this dashboard. A named bot and the dashboard's own chats may share one. */
internal class ProfileAvatars(private val session: Session, private val http: OkHttpClient) {
    private val images = LruCache<Pair<String, String>, ImageBitmap>(12)
    private val reads = Mutex()
    // Most recently resolved dashboard profile, before a new screen resumes and rechecks it.
    private val owners = LruCache<String, String>(1)

    fun cachedOwner(account: String): String? = owners.get(account)

    fun rememberOwner(account: String, profile: String) {
        owners.put(account, profile)
    }

    fun cached(account: String, profile: String): ImageBitmap? = images.get(account to profile)

    // Each bot's display name and chosen colour, by profile, as the Bots tab shows them.
    private val looks = LruCache<String, ProfileLooks>(2)

    fun cachedLooks(account: String): ProfileLooks = looks.get(account) ?: ProfileLooks()

    /**
     * Reads every bot's display name and colour again, so a portrait without a picture shows the
     * same initial on the same colour as on the Bots tab. The same `profiles.list` read as before.
     */
    suspend fun refreshLooks(account: String): ProfileLooks {
        val socket = session.withTicket { server, ticket -> GatewaySocket.open(http, server, ticket) }
        val read = try {
            ProfileLooks.of(parseRoster(socket.call("profiles.list", buildJsonObject { put("include_sessions", false) })))
        } finally {
            socket.close()
        }
        looks.put(account, read)
        return read
    }

    suspend fun refresh(account: String, profile: String): ImageBitmap? = reads.withLock {
        val socket = session.withTicket { server, ticket -> GatewaySocket.open(http, server, ticket) }
        val bytes = try {
            socket.readAvatar(profile)
        } catch (e: RpcException) {
            if (e.code != 4064 && e.code != -32601) throw e
            null
        } finally {
            socket.close()
        }
        val image = bytes?.let { withContext(Dispatchers.Default) { decodeAvatar(it) } }
        val key = account to profile
        if (image == null) images.remove(key) else images.put(key, image)
        image
    }
}
