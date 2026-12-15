package me.zerot2.talaria.notify

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/** Only routing metadata. The password, site, prompt and chat title stay out of this index. */
internal data class CredentialTarget(val account: String, val profile: String?, val chat: String)

internal class CredentialRequests {
    val pending = MutableStateFlow<Map<Any, CredentialTarget>>(emptyMap())

    fun set(owner: Any, target: CredentialTarget?) {
        pending.update { old ->
            when {
                old[owner] == target -> old
                target == null -> old - owner
                else -> old + (owner to target)
            }
        }
    }
}

internal fun Attention.withCredentials(targets: Collection<CredentialTarget>, account: String,
                                      selected: String?, label: String): Attention {
    val needed = targets.filter { it.account == account && it.account.isNotEmpty() }.distinct().map {
        AttentionItem(NoteKind.Request, it.profile.takeIf { name -> name != selected }, it.chat,
            label, owner = it.profile.orEmpty(), credential = true)
    }
    if (needed.isEmpty()) return this
    val occupied = needed.mapTo(hashSetOf()) { it.profile to it.target }
    return copy(items = needed + items.filter { it.kind == NoteKind.Report || (it.profile to it.target) !in occupied })
}
