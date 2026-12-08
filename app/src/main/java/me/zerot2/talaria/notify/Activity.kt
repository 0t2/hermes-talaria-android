package me.zerot2.talaria.notify

import kotlinx.serialization.Serializable
import me.zerot2.talaria.cache.DiskCache
import me.zerot2.talaria.chat.SessionRow

/**
 * How far the user has seen each chat, in the server's time (Unix seconds).
 *
 * @param since when watching began: chats unknown to [chats] count as seen up to here
 * @param chats by chat id, the time of the latest activity the user has seen or been told about
 */
@Serializable
data class Seen(val since: Double, val chats: Map<String, Double> = emptyMap())

/** A chat's latest activity, or its start for a chat that reports none. */
private val SessionRow.activeAt: Double get() = lastActive ?: startedAt

/**
 * Picks the chats of [rows] with activity the user has not seen, for a background check.
 *
 * Activity younger than [SETTLE_SECONDS] is left for the next check: a reply may still be
 * coming in, and a notification should come once, when it is there to read.
 *
 * @param now the current time in Unix seconds
 * @return the chats to tell the user about, and [seen] with those chats marked as told
 */
fun unseenActivity(seen: Seen, rows: List<SessionRow>, now: Double): Pair<List<SessionRow>, Seen> {
    val news = rows.filter { row ->
        val known = seen.chats[row.id] ?: seen.since
        row.activeAt > known + 1 && row.activeAt <= now - SETTLE_SECONDS
    }
    if (news.isEmpty()) return news to seen
    return news to seen.copy(chats = (seen.chats + news.associate { it.id to it.activeAt }).newest())
}

/**
 * Whether [rows] hold activity the user has not seen that [unseenActivity] left for later because
 * it is too young: a check that can look again soon then should.
 */
fun unsettledActivity(seen: Seen, rows: List<SessionRow>, now: Double): Boolean = rows.any { row ->
    row.activeAt > (seen.chats[row.id] ?: seen.since) + 1 && row.activeAt > now - SETTLE_SECONDS
}

/** Marks everything [rows] hold as seen: the user is looking at the chat list. */
fun Seen.withSeen(rows: List<SessionRow>): Seen =
    copy(chats = (chats + rows.associate { it.id to maxOf(it.activeAt, chats[it.id] ?: 0.0) }).newest())

/**
 * Marks chat [id] as seen up to [now] and a little beyond, because [now] is this device's clock
 * and the chat's times are the server's. The user was just looking at the chat, or was just
 * notified about it.
 */
fun Seen.withSeenNow(id: String, now: Double): Seen = copy(chats = (chats + (id to now + CLOCK_MARGIN_SECONDS)).newest())

private fun Map<String, Double>.newest(): Map<String, Double> =
    if (size <= MAX_TRACKED) this else entries.sortedByDescending { it.value }.take(MAX_TRACKED).associate { it.toPair() }

private const val SETTLE_SECONDS = 20
private const val CLOCK_MARGIN_SECONDS = 120
private const val MAX_TRACKED = 400

/**
 * Keeps [Seen] on the device, per account and profile. It lives with the cache: when it is lost,
 * watching simply starts again from that moment, and nothing old is announced.
 */
class SeenStore(private val cache: DiskCache, private val nowSeconds: () -> Double = { System.currentTimeMillis() / 1000.0 }) {
    suspend fun read(scope: String): Seen = cache.read(scope, KEY, Seen.serializer()) ?: Seen(since = nowSeconds())

    suspend fun update(scope: String, change: (Seen) -> Seen) {
        cache.write(scope, KEY, Seen.serializer(), change(read(scope)))
    }

    /** The chat list was just shown with [rows]. */
    suspend fun sawList(scope: String, rows: List<SessionRow>) = update(scope) { it.withSeen(rows) }

    /** Chat [id] was just on screen, or the user was just notified about it. */
    suspend fun sawChat(scope: String, id: String) = update(scope) { it.withSeenNow(id, nowSeconds()) }

    private companion object {
        const val KEY = "seen"
    }
}
