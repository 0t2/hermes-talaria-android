package me.zerot2.talaria.chat

/** Only the contiguous text of an unfinished segment, never persisted or shared across logins. */
internal class ReplyPrefixes(private val now: () -> Long = System::nanoTime) {
    data class Key(val profile: String, val stored: String, val runtime: String, val epoch: String)
    data class Entry(val turn: String, val segment: Int, val text: String, val seq: Long)
    private val entries = linkedMapOf<Key, Pair<Long, Entry>>()

    @Synchronized
    fun save(key: Key, entry: Entry) {
        if (entry.text.length > 128 * 1024) return
        entries.remove(key)
        entries[key] = now() to entry
        if (entries.size > 8) entries.remove(entries.keys.first())
    }

    @Synchronized
    fun take(key: Key): Entry? {
        val time = now()
        entries.values.removeAll { time - it.first >= 600_000_000_000L }
        return entries.remove(key)?.second
    }

    @Synchronized
    fun clear() = entries.clear()
}
