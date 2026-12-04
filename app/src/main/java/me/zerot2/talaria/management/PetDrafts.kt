package me.zerot2.talaria.management

import kotlinx.serialization.json.*

/** Previews from one generation socket. The host assigns its token before publishing any images. */
internal data class PetDrafts(val token: String, val count: Int, val images: Map<Int, String> = emptyMap()) {
    companion object {
        fun receive(previous: PetDrafts?, data: JsonObject): PetDrafts? {
            val token = (data["token"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.length in 1..128 } ?: return previous
            if (previous != null && token != previous.token) return previous
            val count = (data["count"] as? JsonPrimitive)?.intOrNull?.takeIf { it in 1..4 } ?: return previous
            val current = previous ?: PetDrafts(token, count)
            if (current.count != count) return current
            val index = (data["index"] as? JsonPrimitive)?.intOrNull?.takeIf { it in 0 until count } ?: return current
            val uri = (data["dataUri"] as? JsonPrimitive)?.contentOrNull
                ?.takeIf { it.length <= 4 * 1024 * 1024 && it.startsWith("data:image/png;base64,") } ?: return current
            return current.copy(images = current.images + (index to uri))
        }
    }
}
