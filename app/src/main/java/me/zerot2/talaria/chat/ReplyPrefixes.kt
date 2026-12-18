package me.zerot2.talaria.chat

/** Unfinished reply text and accepted steers, never persisted or shared across logins. */
internal class ReplyPrefixes(private val now: () -> Long = System::nanoTime) {
    data class Key(val profile: String, val stored: String, val runtime: String, val epoch: String)
    data class Entry(val turn: String, val segment: Int, val text: String, val seq: Long)
    private val entries = linkedMapOf<Key, Pair<Long, Entry>>()

    // Direct session.steer may be acknowledged without a corresponding pending admission.
    private val steers = linkedMapOf<Key, Pair<Long, List<String>>>()

    @Synchronized
    fun accepted(key: Key, generation: Long, text: String) {
        if (generation <= 0 || key.epoch.isBlank() || text.isBlank()) return
        val words = steers[key]?.takeIf { it.first == generation }?.second.orEmpty()
        if (words.size >= 64 || words.sumOf { it.length } + text.length > 128 * 1024) return
        steers.remove(key)
        steers[key] = generation to (words + text)
        if (steers.size > 8) steers.remove(steers.keys.first())
    }

    @Synchronized
    fun forgetSteers(key: Key) {
        steers.remove(key)
    }

    @Synchronized
    fun acceptedFor(key: Key, generation: Long): List<String> {
        val saved = steers[key] ?: return emptyList()
        if (saved.first == generation) return saved.second
        steers.remove(key)
        return emptyList()
    }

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
    fun clear() {
        entries.clear()
        steers.clear()
    }
}
