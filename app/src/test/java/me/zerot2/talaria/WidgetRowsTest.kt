package me.zerot2.talaria

import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale
import me.zerot2.talaria.chat.SessionRow
import me.zerot2.talaria.integration.widget.WidgetContent
import me.zerot2.talaria.integration.widget.widgetContent
import me.zerot2.talaria.integration.widget.widgetLabel
import me.zerot2.talaria.integration.widget.widgetRows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WidgetRowsTest {
    private val zone = ZoneId.of("Asia/Taipei")
    private fun at(day: Int, hour: Int, minute: Int = 0) = ZonedDateTime.of(2026, 11, day, hour, minute, 0, 0, zone).toEpochSecond().toDouble()
    private val now = (at(30, 15) * 1000).toLong()

    private fun rows(vararg chats: SessionRow, limit: Int = 12) = widgetRows(chats.toList(), now, zone, Locale.US, limit)

    @Test
    fun pinnedChatsComeFirstAndTheRestKeepTheListsOrder() {
        val got = rows(
            SessionRow("a", title = "Newest", lastActive = at(30, 14)),
            SessionRow("b", title = "Older", lastActive = at(29, 9)),
            SessionRow("c", title = "Pinned", lastActive = at(1, 9), pinned = true),
        )
        assertEquals(listOf("c", "a", "b"), got.map { it.id })
    }

    @Test
    fun aChatFromTodayShowsAClockTimeAndAnEarlierOneADate() {
        val got = rows(SessionRow("a", title = "Today", lastActive = at(30, 9, 5)), SessionRow("b", title = "Before", lastActive = at(28, 23, 50)))
        // Never "5 minutes ago": that would be wrong as soon as it was drawn.
        assertTrue(got[0].time, got[0].time.startsWith("9:05"))
        assertEquals("Nov 28, 2026", got[1].time)
    }

    @Test
    fun aChatWithNoTimeShowsNone() {
        assertEquals("", rows(SessionRow("a", title = "No time")).single().time)
        // One that was never answered goes by when it started.
        assertTrue(rows(SessionRow("a", title = "Started", startedAt = at(30, 8))).single().time.startsWith("8:00"))
    }

    @Test
    fun anUntitledChatGoesByTheStartOfItsFirstMessageAndNoMore() {
        val long = "Please read the attached report and tell me which of the numbers in section four do not add up"
        assertEquals(long.take(40), widgetLabel(SessionRow("a", preview = "\n  $long\nsecond line")))
        assertEquals("A title", widgetLabel(SessionRow("a", title = "  A title ", preview = "words")))
        assertEquals(long.take(40), widgetLabel(SessionRow("a", title = " ", preview = long)))
    }

    @Test
    fun archivedDoubledAndNamelessChatsAreLeftOut() {
        val got = rows(
            SessionRow("a", title = "Kept"),
            SessionRow("a", title = "Kept"),
            SessionRow("b", title = "Archived", archived = true),
            SessionRow("c"),
        )
        assertEquals(listOf("a"), got.map { it.id })
    }

    @Test
    fun onlySoManyAreShown() {
        val many = (1..30).map { SessionRow("c$it", title = "Chat $it") }.toTypedArray()
        assertEquals(12, rows(*many).size)
        assertEquals(listOf("c1", "c2"), rows(*many, limit = 2).map { it.id })
    }

    @Test
    fun signedOutOrWithNothingKeptThereIsOnlyAWayIn() {
        assertEquals(WidgetContent.OpenApp, widgetContent(null, showTitles = true, now, zone, Locale.US))
        assertEquals(WidgetContent.OpenApp, widgetContent(null, showTitles = false, now, zone, Locale.US))
    }

    @Test
    fun withTitlesSwitchedOffOrOnALockScreenNoChatIsNamed() {
        val chats = listOf(SessionRow("a", title = "Private matter"))
        val hidden = widgetContent(chats, showTitles = false, now, zone, Locale.US) as WidgetContent.Chats
        assertTrue(hidden.rows.isEmpty())
        val shown = widgetContent(chats, showTitles = true, now, zone, Locale.US) as WidgetContent.Chats
        assertEquals(listOf("Private matter"), shown.rows.map { it.label })
        assertFalse(shown.rows.isEmpty())
    }
}
