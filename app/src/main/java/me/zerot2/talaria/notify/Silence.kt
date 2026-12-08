package me.zerot2.talaria.notify

/**
 * Whether [said] is one of Hermes's marks for "nothing to say": what a scheduled task answers
 * with when there is nothing to report. Hermes then delivers nothing, and so nothing that finds
 * such an answer by another way (a push, the run's own chat, a preview) announces it either.
 *
 * A mark opens the answer or is the whole of it. A report that only mentions silence is still one.
 */
internal fun isSilence(said: String): Boolean {
    val text = said.trim().uppercase()
    return text.startsWith("[SILENT]") || text in SILENCE_MARKS
}

private val SILENCE_MARKS = setOf("SILENT", "NO_REPLY", "NO REPLY")
