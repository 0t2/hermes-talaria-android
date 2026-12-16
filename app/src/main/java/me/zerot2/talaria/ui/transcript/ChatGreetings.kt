package me.zerot2.talaria.ui.transcript

import me.zerot2.talaria.R

internal val commonGreetings = listOf(
    R.string.chat_greeting_start, R.string.chat_greeting_next, R.string.chat_greeting_idea, R.string.chat_greeting_try,
)

internal fun greetingsFor(hour: Int) = when (hour) {
    in 5..8 -> listOf(R.string.chat_greeting_dawn_1, R.string.chat_greeting_dawn_2,
        R.string.chat_greeting_dawn_3, R.string.chat_greeting_dawn_4)
    in 9..11 -> listOf(R.string.chat_greeting_morning_1, R.string.chat_greeting_morning_2,
        R.string.chat_greeting_morning_3, R.string.chat_greeting_morning_4)
    in 12..17 -> listOf(R.string.chat_greeting_afternoon_1, R.string.chat_greeting_afternoon_2,
        R.string.chat_greeting_afternoon_3, R.string.chat_greeting_afternoon_4)
    in 18..21 -> listOf(R.string.chat_greeting_evening_1, R.string.chat_greeting_evening_2,
        R.string.chat_greeting_evening_3, R.string.chat_greeting_evening_4)
    else -> listOf(R.string.chat_greeting_night_1, R.string.chat_greeting_night_2,
        R.string.chat_greeting_night_3, R.string.chat_greeting_night_4)
}

/** Shared across profiles in this app process. Start each round with a time-specific greeting. */
internal class ChatGreetings {
    private var period = emptyList<Int>()
    private val remaining = mutableListOf<Int>()
    private var last: Int? = null

    fun next(hour: Int): Int {
        val current = greetingsFor(hour)
        if (current != period || remaining.isEmpty()) {
            period = current
            remaining.clear()
            val first = period.filterNot { it == last }.random()
            remaining.addAll(((period - first) + commonGreetings).shuffled())
            remaining.add(first)
        }
        return remaining.removeAt(remaining.lastIndex).also { last = it }
    }
}
