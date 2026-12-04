package me.zerot2.talaria.ui.transcript

import androidx.compose.runtime.staticCompositionLocalOf
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import me.zerot2.talaria.chat.string

internal val LocalChatSurfaces = staticCompositionLocalOf<ChatSurfaces?> { null }

/** Only a surface in this chat's focused window may answer a tool request. */
internal class ChatSurfaces {
    private class Surface(val focused: () -> Boolean, val handle: suspend (String, JsonObject) -> JsonObject?)
    private var terminal: Surface? = null
    private var preview: Surface? = null

    fun addTerminal(focused: () -> Boolean, read: suspend (Int?, Int?) -> JsonObject?): () -> Unit {
        val surface = Surface(focused) { _, params -> read(params.number("start"), params.number("count")) }
        terminal = surface
        return { if (terminal === surface) terminal = null }
    }

    fun addPreview(focused: () -> Boolean, handle: suspend (String, JsonObject) -> JsonObject?): () -> Unit {
        val surface = Surface(focused, handle)
        preview = surface
        return { if (preview === surface) preview = null }
    }

    suspend fun request(method: String, params: JsonObject): JsonObject? {
        val surface = when (method) {
            "terminal.read" -> terminal
            "preview.read", "preview.act" -> preview
            else -> null
        } ?: return null
        if (!surface.focused()) return null
        val result = try {
            surface.handle(method, params)
        } catch (e: CancellationException) {
            throw e
        } catch (_: IllegalStateException) {
            // Android may have retired the rendering surface before Compose removed it.
            return null
        }
        val current = if (method == "terminal.read") terminal else preview
        return result?.takeIf { current === surface && surface.focused() }
    }
}

internal fun JsonObject.number(key: String): Int? = (get(key) as? JsonPrimitive)?.intOrNull

internal fun previewActionError(message: String) = buildJsonObject {
    put("success", false)
    put("error", message)
}

internal fun previewScroll(params: JsonObject): Int? {
    val amount = params.number("amount")?.coerceIn(-3000, 3000) ?: 600
    return when (params.string("to")) {
        "top" -> Int.MIN_VALUE
        "bottom" -> Int.MAX_VALUE
        "up" -> -kotlin.math.abs(amount)
        "down" -> kotlin.math.abs(amount)
        null, "" -> amount
        else -> null
    }
}
