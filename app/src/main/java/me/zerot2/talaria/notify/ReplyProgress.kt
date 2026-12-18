package me.zerot2.talaria.notify

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.core.app.NotificationCompat
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import me.zerot2.talaria.R
import me.zerot2.talaria.TalariaApplication
import me.zerot2.talaria.chat.AssistantItem
import me.zerot2.talaria.chat.LiveSnapshot
import me.zerot2.talaria.chat.ToolItem
import me.zerot2.talaria.chat.UserItem
import me.zerot2.talaria.net.HermesJson

internal enum class Phase(val label: Int) {
    Thinking(R.string.progress_thinking), Tool(R.string.progress_tool),
    Writing(R.string.progress_writing), Waiting(R.string.progress_waiting),
}

internal data class Progress(val phase: Phase, val calls: Int, val since: Long)

internal fun LiveSnapshot.progress(since: Long): Progress? {
    if (!running && pending.isEmpty()) return null
    var tools = 0
    var usingTool = false
    for (item in items) if (item is ToolItem) {
        tools++
        if (item.running) usingTool = true
    }
    val phase = when {
        pending.isNotEmpty() -> Phase.Waiting
        usingTool -> Phase.Tool
        (items.lastOrNull { it !is UserItem } as? AssistantItem)?.text?.isNotBlank() == true -> Phase.Writing
        else -> Phase.Thinking
    }
    return Progress(phase, tools, since)
}

internal fun NotificationCompat.Builder.showProgress(context: Context, entries: List<Progress>) {
    if (entries.isEmpty()) return
    val state = entries.singleOrNull()?.phase ?: entries.firstOrNull { it.phase == Phase.Waiting }?.phase
    val calls = context.getString(R.string.progress_calls, entries.sumOf { it.calls })
    setContentText(if (state == null) calls else context.getString(state.label) + " · " + calls)
    setWhen(entries.minOf { it.since })
    setUsesChronometer(true)
}

// The connector never includes chat titles, message text or tool arguments in activity v1.
@Serializable
private class Snapshot(
    val v: Int, val source: String, @SerialName("profile_key") val profile: String,
    val seq: Long, @SerialName("ttl_seconds") val ttl: Int, val agents: List<Agent>,
)

@Serializable
private class Agent(
    @SerialName("session_key") val session: String, @SerialName("started_at") val start: Long,
    @SerialName("tool_calls") val calls: Int, val attention: Boolean, val status: String,
    @SerialName("profile_key") val profile: String? = null,
)

private const val PREFIX = "talaria.activity.v1."
private val opaque = Regex("[0-9a-f]{16}")
private val sourceId = Regex("[0-9a-fA-F-]{32,36}")

/** Whole snapshots replace one process's state. Keep empty watermarks through the delivery window. */
internal class ProgressBook {
    private data class Source(val dashboard: String, val profile: String, val source: String)
    private data class Batch(val seq: Long, val sent: Long, val expires: Long, val entries: Map<String, Progress>)
    private val batches = mutableMapOf<Source, Batch>()

    fun accept(dashboard: String, content: ByteArray, now: Long): Boolean {
        if (content.size > 4096) return false
        val wire = content.decodeToString()
        if (!wire.startsWith(PREFIX)) return false
        val body = wire.removePrefix(PREFIX)
        val sent = body.substringBefore('.').toLongOrNull() ?: return false
        if (sent !in (now / 1000 - 300)..(now / 1000 + 30)) return false
        val snapshot = try {
            HermesJson.decodeFromString<Snapshot>(body.substringAfter('.'))
        } catch (_: IllegalArgumentException) { return false }
        if (snapshot.v != 1 || snapshot.seq < 1 || snapshot.ttl !in 1..300 || snapshot.agents.size > 32 ||
            !sourceId.matches(snapshot.source) || !opaque.matches(snapshot.profile)) return false
        val expires = minOf(sent * 1000, now) + snapshot.ttl * 1000L
        if (expires <= now) return false
        val key = Source(dashboard, snapshot.profile, snapshot.source)
        prune(now)
        val previous = batches[key]
        if (previous != null && previous.seq >= snapshot.seq || previous == null && batches.size >= 128) return false
        val entries = mutableMapOf<String, Progress>()
        for (agent in snapshot.agents) {
            val profile = agent.profile ?: key.profile
            if (!opaque.matches(profile) || !opaque.matches(agent.session) || agent.start !in 1..(sent + 30) ||
                agent.calls !in 0..1_000_000) return false
            val phase = when (agent.status) {
                "thinking" -> Phase.Thinking
                "tool" -> Phase.Tool
                "writing" -> Phase.Writing
                "waiting" -> Phase.Waiting
                else -> return false
            }
            entries[profile + agent.session] = Progress(if (agent.attention) Phase.Waiting else phase,
                agent.calls, minOf(now, agent.start * 1000))
        }
        batches[key] = Batch(snapshot.seq, sent, expires, entries)
        return true
    }

    private fun prune(now: Long) {
        batches.entries.removeAll { (_, batch) -> (batch.sent + 300) * 1000 <= now }
    }

    fun forget(dashboard: String) { batches.keys.removeAll { it.dashboard == dashboard } }

    fun active(now: Long): Pair<List<Progress>, Long?> {
        prune(now)
        val live = batches.filterValues { it.expires > now && it.entries.isNotEmpty() }
        val unique = mutableMapOf<Pair<String, String>, Progress>()
        for ((source, batch) in live.entries.sortedBy { it.value.sent }) {
            for ((session, progress) in batch.entries) unique[source.dashboard to session] = progress
        }
        return unique.values.toList() to live.values.minOfOrNull { it.expires }
    }
}

/** Main thread only. The foreground watch owns the notification while it has live sockets. */
internal object ReplyProgress {
    private const val ID = 3
    private val book = ProgressBook()
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private var expiry: Runnable? = null
    private val prefix = PREFIX.encodeToByteArray()

    fun isSnapshot(content: ByteArray) = content.size >= prefix.size && prefix.indices.all { prefix[it] == content[it] }

    fun receive(app: Context, dashboard: String, content: ByteArray) {
        if (book.accept(dashboard, content, System.currentTimeMillis())) render(app)
    }

    fun forget(app: Context, dashboard: String) {
        book.forget(dashboard)
        render(app)
    }

    fun dismiss(app: Context) {
        expiry?.let { handler.removeCallbacks(it) }
        expiry = null
        app.getSystemService(NotificationManager::class.java).cancel(ID)
    }

    private fun render(app: Context) {
        val now = System.currentTimeMillis()
        val (entries, expires) = book.active(now)
        if (expires == null || ReplyWatchService.currentReplies.isNotEmpty()) return dismiss(app)
        val prefs = (app.applicationContext as TalariaApplication).container.preferences
        val hidden = prefs.appLock && prefs.hideNotificationText
        val generic = app.getString(R.string.notify_watching)
        val builder = NotificationCompat.Builder(app, ChatNotifications.CHANNEL_WATCHING)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if (hidden) generic else app.getString(R.string.progress_active, entries.size))
            .setSilent(true).setOnlyAlertOnce(true).setTimeoutAfter(expires - now)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(NotificationCompat.Builder(app, ChatNotifications.CHANNEL_WATCHING)
                .setSmallIcon(R.drawable.ic_notification).setContentTitle(generic).build())
        if (!hidden) builder.showProgress(app, entries)
        app.packageManager.getLaunchIntentForPackage(app.packageName)?.let {
            builder.setContentIntent(PendingIntent.getActivity(app, ID, it, PendingIntent.FLAG_IMMUTABLE))
        }
        app.getSystemService(NotificationManager::class.java).notify(ID, builder.build())
        expiry?.let { handler.removeCallbacks(it) }
        expiry = Runnable { render(app) }.also { handler.postDelayed(it, expires - now) }
    }
}
