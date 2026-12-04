package me.zerot2.talaria.integration.widget

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import me.zerot2.talaria.chat.SessionRow

/** One chat on the widget: a title and when it was last active. Never any of what was said in it. */
data class WidgetRow(val id: String, val label: String, val time: String)

/** What the widget shows. */
sealed interface WidgetContent {
    /** Nobody is signed in, or no chat list was kept on the phone: there is nothing to show but a way in. */
    data object OpenApp : WidgetContent

    /** The "New chat" button and the chats, which may be none. */
    data class Chats(val rows: List<WidgetRow>, val scope: String = "") : WidgetContent
}

/**
 * Decides what the widget shows.
 *
 * @param chats the chat list as it was last kept; null when signed out or nothing was kept
 * @param showTitles false when the user switched off "Show chat titles outside the app", or
 *   the widget sits on a lock screen: then no chat is named, and only "New chat" is left
 */
fun widgetContent(chats: List<SessionRow>?, showTitles: Boolean, nowMillis: Long, zone: ZoneId, locale: Locale, scope: String = ""): WidgetContent = when {
    chats == null -> WidgetContent.OpenApp
    !showTitles -> WidgetContent.Chats(emptyList())
    else -> WidgetContent.Chats(widgetRows(chats, nowMillis, zone, locale), scope)
}

/** The chats for the widget: pinned ones first, otherwise in the list's own order, archived ones left out. */
fun widgetRows(chats: List<SessionRow>, nowMillis: Long, zone: ZoneId, locale: Locale, limit: Int = MAX_WIDGET_ROWS): List<WidgetRow> {
    val today = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()
    val clock = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale)
    val day = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
    return chats.asSequence()
        .filter { !it.archived }
        .distinctBy { it.id }
        .sortedByDescending { it.pinned }
        .mapNotNull { chat ->
            val label = widgetLabel(chat).ifEmpty { return@mapNotNull null }
            val at = ((chat.lastActive ?: chat.startedAt) * 1000).toLong().takeIf { it > 0 }?.let { Instant.ofEpochMilli(it).atZone(zone) }
            // A clock time today and a date before: "5 minutes ago" would be wrong as soon as it was drawn.
            val time = when {
                at == null -> ""
                at.toLocalDate() == today -> clock.format(at)
                else -> day.format(at)
            }
            WidgetRow(chat.id, label, time)
        }
        .take(limit)
        .toList()
}

/** A chat's title; an untitled chat goes by the start of its first message. */
fun widgetLabel(chat: SessionRow): String =
    chat.title?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_TITLE)
        ?: chat.preview.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty().take(MAX_UNTITLED)

const val MAX_WIDGET_ROWS = 12
private const val MAX_TITLE = 80
private const val MAX_UNTITLED = 40
