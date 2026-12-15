package me.zerot2.talaria.privateinbox

import me.zerot2.talaria.net.ServerAddress

/** Only suggest an origin accepted by the Mac client. Never drop a dashboard path or guess a port. */
internal fun inboxLoginCommand(server: ServerAddress, username: String): String? {
    if (!server.isHttps || '/' in server.value.substringAfter("://")) return null
    if (username.isBlank() || username.any { it.isISOControl() || it.category == CharCategory.FORMAT ||
            it == '\u2028' || it == '\u2029' }) return null
    fun argument(value: String): String =
        if (value.matches(Regex("[A-Za-z0-9_@./:-]+"))) value else "'" + value.replace("'", "'\\''") + "'"
    return "talaria login " + argument(server.value) + " " + argument(username)
}
