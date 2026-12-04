package me.zerot2.talaria.chat

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * The longest text that is still typed into a message, in UTF-16 units. A longer run that
 * arrives in one change was pasted, and travels as a file instead: the message stays readable
 * and the agent gets the text whole. Hermes Desktop draws the line at the same place.
 */
const val PASTE_LIMIT = 3_000

/** A long run of text that was pasted into the message being written. */
class Pasted(
    /** What was pasted. */
    val text: String,
    /** The message without it. */
    val rest: String,
)

/**
 * What one change to the message field pasted, if it pasted more than [PASTE_LIMIT]. A text
 * field does not say "this was a paste"; one change that inserts that much is one.
 */
fun pastedRun(old: String, new: String): Pasted? {
    if (new.length - old.length <= PASTE_LIMIT && new.length <= PASTE_LIMIT) return null
    var prefix = 0
    val shortest = minOf(old.length, new.length)
    while (prefix < shortest && old[prefix] == new[prefix]) prefix++
    var suffix = 0
    while (suffix < shortest - prefix && old[old.length - 1 - suffix] == new[new.length - 1 - suffix]) suffix++
    val inserted = new.substring(prefix, new.length - suffix)
    if (inserted.length <= PASTE_LIMIT) return null
    // What the paste replaced (a selection) is gone either way.
    return Pasted(inserted, new.substring(0, prefix) + new.substring(new.length - suffix))
}

/**
 * The file name pasted text travels under. Every Hermes client uses this form, in UTC, and so
 * each can tell another's pasted text from a file the user picked.
 *
 * @param random any number; six hex digits of it tell apart two pastes in one millisecond
 */
fun pastedFileName(atMillis: Long, random: Int): String =
    "pasted_content_${PASTE_TIME.format(Instant.ofEpochMilli(atMillis))}_${"%06x".format(random and 0xFFFFFF)}.txt"

/** Whether a file was pasted text, by its name. */
fun isPastedName(name: String): Boolean = PASTED_NAME.matches(name.substringAfterLast('/'))

private val PASTE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss-SSS").withZone(ZoneOffset.UTC)
private val PASTED_NAME = Regex("""pasted_content_\d{4}-\d{2}-\d{2}_\d{2}-\d{2}-\d{2}-\d{3}_[0-9a-f]{6}(-\d+)?\.txt""")
