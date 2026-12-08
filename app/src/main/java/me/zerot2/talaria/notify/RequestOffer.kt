package me.zerot2.talaria.notify

import me.zerot2.talaria.chat.ApprovalRequest
import me.zerot2.talaria.chat.ClarifyRequest
import me.zerot2.talaria.chat.PendingRequest
import me.zerot2.talaria.chat.SecretRequest

/** What a notification about something the agent waits for lets the user do without opening the chat. */
sealed interface RequestOffer {
    /** What the notification says is being asked. */
    val body: String

    /** Buttons, each answering with one of [choices] as it is. */
    data class Choices(override val body: String, val choices: List<String>) : RequestOffer

    /** A field to type the answer into. */
    data class Text(override val body: String) : RequestOffer

    /** Nothing but opening the chat: the question cannot be shown whole, or its answer must not pass through a notification. */
    data class OpenOnly(override val body: String) : RequestOffer
}

/**
 * Decides what to offer for [request].
 *
 * - A command to approve is offered only when all of it fits in the notification: nobody may
 *   allow what they could not read. "Allow once" needs a device that can ask for the lock first
 *   ([canRequireUnlock]); allowing for the whole chat, or for good, is never offered here.
 * - One question with up to three short answers gets them as buttons, on a device that can ask
 *   for the lock first: a button answers at one touch, and before Android 12 it does so on a
 *   locked phone too. One open question gets a field, which Android does not let anyone type
 *   into on a locked phone; several questions need the chat.
 * - A password or a key is never typed into a notification.
 */
fun offerFor(request: PendingRequest, canRequireUnlock: Boolean): RequestOffer = when (request) {
    is ApprovalRequest -> {
        val body = listOf(request.subject, request.description).filter { it.isNotBlank() }.joinToString("\n")
        val choices = listOf("once", "deny").filter { it in request.choices && (it == "deny" || canRequireUnlock) }
        if (request.subject.isBlank() || body.length > MAX_SHOWN || choices.isEmpty()) RequestOffer.OpenOnly(body.take(MAX_SHOWN)) else RequestOffer.Choices(body, choices)
    }
    is ClarifyRequest -> {
        val only = request.questions.singleOrNull()
        when {
            request.owner != null -> RequestOffer.OpenOnly(only?.question.orEmpty().take(MAX_SHOWN))
            only == null || only.multiSelect || only.question.length > MAX_SHOWN -> RequestOffer.OpenOnly(request.questions.firstOrNull()?.question.orEmpty().take(MAX_SHOWN))
            only.choices.isEmpty() -> RequestOffer.Text(only.question)
            canRequireUnlock && only.choices.size <= 3 && only.choices.all { it.length <= MAX_BUTTON } -> RequestOffer.Choices(only.question, only.choices)
            else -> RequestOffer.OpenOnly(only.question)
        }
    }
    is SecretRequest, is me.zerot2.talaria.chat.SetupRequest -> RequestOffer.OpenOnly("")
}

/**
 * Whether [answer] may be given to [request] from a notification: the request must be the kind
 * that was offered, and the answer one of those it was offered with.
 */
fun acceptsFromNotification(request: PendingRequest, answer: String): Boolean = when (val offer = offerFor(request, canRequireUnlock = true)) {
    is RequestOffer.Choices -> answer in offer.choices
    is RequestOffer.Text -> answer.isNotBlank()
    is RequestOffer.OpenOnly -> false
}

/**
 * What tells this request from any other, by what it asks rather than by the number the
 * connection gave it: a notification's answer travels on a new connection, where the same
 * request may carry another number. An answer is only ever given to what the user was shown.
 */
fun PendingRequest.mark(): String = when (this) {
    is ApprovalRequest -> "approval:" + requestId.ifEmpty { "$kind:$subject" }
    is ClarifyRequest -> (owner?.let { "plugin:$it:" } ?: "clarify:") + questions.joinToString("\u0000") { it.question + "\u0001" + it.choices.joinToString("\u0001") }
    is me.zerot2.talaria.chat.SetupRequest -> "setup:$id"
    is SecretRequest -> "secret:$kind:$subject"
}

/** As much of a command or a question as a notification shows in full. */
private const val MAX_SHOWN = 400
private const val MAX_BUTTON = 24
