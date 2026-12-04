package me.zerot2.talaria.ui.minimal

/** Whose conversation the minimal interface shows: one bot's own chat, or one group. */
sealed interface MinimalTarget {
    data class Bot(val profile: String) : MinimalTarget
    data class Room(val id: String, val name: String) : MinimalTarget

    fun encode(): String = when (this) {
        is Bot -> "bot:$profile"
        is Room -> "room:$id|$name"
    }

    companion object {
        fun decode(value: String?): MinimalTarget? = when {
            value == null -> null
            value.startsWith("bot:") -> value.removePrefix("bot:").takeIf { it.isNotEmpty() }?.let(::Bot)
            value.startsWith("room:") -> value.removePrefix("room:").let { rest ->
                rest.substringBefore('|').takeIf { it.isNotEmpty() }?.let { Room(it, rest.substringAfter('|', "")) }
            }
            else -> null
        }
    }
}
