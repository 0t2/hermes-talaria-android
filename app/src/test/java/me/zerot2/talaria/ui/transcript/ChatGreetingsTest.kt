package me.zerot2.talaria.ui.transcript

import me.zerot2.talaria.R
import org.junit.Assert.*
import org.junit.Test

class ChatGreetingsTest {
    @Test fun followsLocalTimeIncludingMidnight() {
        for (hour in 0..23) {
            val expected = when (hour) {
                in 0..4, 22, 23 -> R.string.chat_greeting_night_1
                in 5..8 -> R.string.chat_greeting_dawn_1
                in 9..11 -> R.string.chat_greeting_morning_1
                in 12..17 -> R.string.chat_greeting_afternoon_1
                else -> R.string.chat_greeting_evening_1
            }
            assertTrue(expected in greetingsFor(hour))
        }
    }

    @Test fun rotatesWithoutRepeatingAndResetsOnChangingPeriod() {
        val picker = ChatGreetings()
        var last: Int? = null
        for (hour in listOf(23, 5, 9, 12, 18)) {
            repeat(3) {
                val round = List(8) { picker.next(hour) }
                assertEquals(8, round.distinct().size)
                assertTrue(round.first() in greetingsFor(hour))
                assertNotEquals(last, round.first())
                last = round.last()
            }
            picker.next(hour)
        }
    }
}
