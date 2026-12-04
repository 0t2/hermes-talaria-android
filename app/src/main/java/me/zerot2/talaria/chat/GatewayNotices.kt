package me.zerot2.talaria.chat

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import me.zerot2.talaria.gateway.Inbound

internal data class GatewayNotice(val key: String, val text: String, val detail: String, val expiresAt: Long?)

/** One dashboard login. A keyed notice can be claimed by multiple chats in the same profile. */
internal class GatewayNotices(private val now: () -> Long = { System.nanoTime() / 1_000_000 }) {
    private data class Claim(val notice: GatewayNotice, val sessions: Set<String>)
    private val claims = MutableStateFlow(emptyMap<Pair<String, String>, Claim>())
    private val lastSeen = mutableMapOf<Triple<String, String, String>, Long>()

    @Synchronized fun cursor(profile: String, epoch: String, session: String) = lastSeen[Triple(profile, epoch, session)]

    @Synchronized
    fun apply(profile: String, epoch: String, event: Inbound.Event): Boolean {
        if (event.type != "notification.show" && event.type != "notification.clear") return false
        val show = event.type == "notification.show"
        val key = event.payload.string("key")?.takeIf(String::isNotBlank)
            ?: event.payload.string("id")?.takeIf { show && it.isNotBlank() }
            ?: return false
        val id = profile to key
        val eventEpoch = event.replayEpoch ?: epoch
        val order = Triple(profile, eventEpoch, event.sessionId)
        if (eventEpoch.isNotEmpty() && event.sessionId.isNotEmpty() && event.seq != null) {
            if (event.seq <= (lastSeen[order] ?: -1)) return true
            lastSeen[order] = event.seq
        }
        val time = now()
        val active = claims.value.filterValues { (it.notice.expiresAt ?: Long.MAX_VALUE) > time }
        val claim = active[id]
        if (show) {
            val text = event.payload.string("text")?.takeIf(String::isNotBlank) ?: return true
            val ttl = if (event.payload.string("kind") == "ttl")
                (event.payload["ttl_ms"] as? JsonPrimitive)?.longOrNull?.takeIf { it > 0 } else null
            val expiresAt = ttl?.let { if (time > Long.MAX_VALUE - it) Long.MAX_VALUE else time + it }
            val notice = GatewayNotice(key, text, event.payload.string("detail").orEmpty(), expiresAt)
            claims.value = active + (id to Claim(notice, claim?.sessions.orEmpty() + event.sessionId))
        } else if (event.payload.string("scope") == "session") {
            if (claim != null && event.sessionId.isNotEmpty()) {
                val remaining = claim.sessions - event.sessionId
                claims.value = if (remaining.isEmpty()) active - id else active + (id to claim.copy(sessions = remaining))
            }
        } else {
            // An account clear (and a release gateway's unscoped clear) withdraws the whole key.
            claims.value = active - id
        }
        return true
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun observe(profile: String): Flow<List<GatewayNotice>> = claims.map { current ->
        current.filterKeys { it.first == profile }.values.map { it.notice }
    }.distinctUntilChanged().transformLatest { notices ->
        while (true) {
            val time = now()
            val visible = notices.filter { (it.expiresAt ?: Long.MAX_VALUE) > time }
            emit(visible)
            val next = visible.mapNotNull { it.expiresAt }.minOrNull() ?: break
            delay(next - time)
        }
    }

    @Synchronized fun dismiss(profile: String, notice: GatewayNotice) {
        val id = profile to notice.key
        if (claims.value[id]?.notice == notice) claims.value -= id
    }

    /** A truncated journal cannot reconstruct this viewer's previous notification claims. */
    @Synchronized fun releaseSession(profile: String, epoch: String, session: String, sequence: Long) {
        claims.value = claims.value.mapNotNull { (id, claim) ->
            if (id.first != profile || session !in claim.sessions) id to claim
            else (claim.sessions - session).takeIf { it.isNotEmpty() }?.let { id to claim.copy(sessions = it) }
        }.toMap()
        lastSeen[Triple(profile, epoch, session)] = sequence
    }

    @Synchronized fun clear() {
        lastSeen.clear()
        claims.value = emptyMap()
    }
}
