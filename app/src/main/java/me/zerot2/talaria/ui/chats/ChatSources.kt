package me.zerot2.talaria.ui.chats

import androidx.compose.ui.graphics.Color

/**
 * Where chats come from, as the chat list sorts, names and marks them. The chats made in an app or
 * at a command line are the user's own and make up the list; those that came in through a
 * messaging platform are kept apart from them and looked at only when wanted, as Hermes Desktop
 * does (`apps/desktop/src/lib/session-source.ts`).
 */
internal object ChatSources {
    /**
     * Sources that are simply "a chat with the agent": the apps and the command line. `gui` is what
     * a chat made in an app is stored as while its first reply is written; Hermes files it as `local`
     * once that reply ends, so without it a chat begun elsewhere stays out of the list until then.
     */
    val OWN = setOf("", "tui", "gui", "desktop", "cli", "local", "acp", "codex", "gateway")

    /** The sources of [OWN] a chat stays filed under, for choosing one to search in. */
    val OWN_FILED = OWN.filter { it.isNotEmpty() && it != "gui" }

    /** [OWN] as the server's `sources` and `exclude_sources` take it. */
    val OWN_QUERY = OWN.filter(String::isNotEmpty).joinToString(",")

    /** Runs that are not chats at all; no list of chats shows them. */
    const val HIDDEN_QUERY = "cron,kanban,oneshot,tool"

    private val NAMES = mapOf(
        "telegram" to "Telegram", "discord" to "Discord", "whatsapp" to "WhatsApp", "slack" to "Slack",
        "signal" to "Signal", "bluebubbles" to "iMessage", "photon" to "iMessage", "matrix" to "Matrix",
        "email" to "Email", "sms" to "SMS", "line" to "LINE", "weixin" to "WeChat", "wechat" to "WeChat",
        "qqbot" to "QQ", "yuanbao" to "Yuanbao", "mattermost" to "Mattermost", "homeassistant" to "Home Assistant",
        "feishu" to "Feishu", "dingtalk" to "DingTalk", "webhook" to "Webhook", "api_server" to "API",
    )

    /** The platform's own colour where it has a well-known one, so that mixed chats can be told apart at a glance. */
    private val COLORS = mapOf(
        "telegram" to Color(0xFF229ED9), "discord" to Color(0xFF5865F2), "whatsapp" to Color(0xFF25D366),
        "slack" to Color(0xFFE01E5A), "signal" to Color(0xFF3A76F0), "bluebubbles" to Color(0xFF0A84FF),
        "photon" to Color(0xFF0A84FF), "matrix" to Color(0xFF0DBD8B), "sms" to Color(0xFF34C759),
        "line" to Color(0xFF06C755), "weixin" to Color(0xFF07C160), "wechat" to Color(0xFF07C160),
    )

    /** A source the server names, as people call it. One this app has not heard of keeps its id, tidied. */
    fun name(source: String): String = NAMES[source] ?: source.replace('_', ' ').replaceFirstChar(Char::uppercase)

    /** Null for a source without a colour of its own: the theme's accent then. */
    fun color(source: String): Color? = COLORS[source]
}
