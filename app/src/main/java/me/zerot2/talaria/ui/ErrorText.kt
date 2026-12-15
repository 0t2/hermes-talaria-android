package me.zerot2.talaria.ui

import me.zerot2.talaria.ops.CopyNotVerified
import me.zerot2.talaria.ops.TooLargeToCarry
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import me.zerot2.talaria.R
import me.zerot2.talaria.auth.BrowserSignInRefused
import me.zerot2.talaria.auth.BrowserSignInTimedOut
import me.zerot2.talaria.bots.BotChatUnclear
import me.zerot2.talaria.groups.GroupRefusal
import me.zerot2.talaria.ui.transcript.NothingToBranch
import me.zerot2.talaria.ui.groups.RoomFileTooLarge
import me.zerot2.talaria.ui.groups.TooManyRoomFiles
import me.zerot2.talaria.groups.SendNotRecorded
import me.zerot2.talaria.auth.HermesException
import me.zerot2.talaria.chat.ChatStoreUnavailable
import me.zerot2.talaria.gateway.RpcException
import me.zerot2.talaria.net.AddressException
import me.zerot2.talaria.net.AddressProblem

/** The message shown to the user for a failed sign-in or connection. */
@Composable
fun errorText(error: Throwable): String = when (error) {
    is me.zerot2.talaria.auth.TaskPlacementFailed -> stringResource(R.string.board_placement_failed, error.taskId.orEmpty())
    is AddressException -> when (error.problem) {
        AddressProblem.EMPTY -> stringResource(R.string.error_address_empty)
        AddressProblem.INVALID -> stringResource(R.string.error_address_invalid)
        AddressProblem.NEEDS_HTTPS -> stringResource(R.string.error_address_needs_https)
    }
    is HermesException.Unreachable -> stringResource(R.string.error_unreachable)
    is HermesException.NotHermes -> stringResource(R.string.error_not_hermes)
    is HermesException.NoSignIn -> stringResource(R.string.error_no_sign_in)
    is HermesException.NoPasswordProvider -> stringResource(R.string.error_no_password_provider)
    is HermesException.NoBrowserProvider -> stringResource(R.string.error_no_browser_provider)
    is BrowserSignInRefused -> stringResource(R.string.error_browser_refused, error.reason)
    is BrowserSignInTimedOut -> stringResource(R.string.error_browser_timed_out)
    is me.zerot2.talaria.auth.NoBrowserApp -> stringResource(R.string.error_no_browser_app)
    is HermesException.InvalidCredentials -> stringResource(R.string.error_invalid_credentials)
    is HermesException.RateLimited -> stringResource(R.string.error_rate_limited)
    is HermesException.SessionExpired -> stringResource(R.string.error_session_expired)
    is me.zerot2.talaria.ui.files.UploadTooLarge -> stringResource(R.string.files_too_large, error.name)
    is TooLargeToCarry -> stringResource(R.string.files_carry_too_large, error.name)
    is CopyNotVerified -> stringResource(R.string.files_carry_not_verified, error.name)
    is HermesException.RefusedByProxy -> stringResource(R.string.error_refused_by_proxy, error.status)
    is HermesException.WantsAddress -> stringResource(R.string.error_wants_address, error.address)
    is HermesException.ProviderUnavailable -> stringResource(R.string.error_provider_unavailable)
    is HermesException.Server if error.status == 422 && error.detail == null -> stringResource(R.string.error_secret_refused)
    is HermesException.Server ->
        if (error.detail?.startsWith("session_busy") == true) {
            stringResource(R.string.error_chat_busy)
        } else if (error.detail != null) {
            stringResource(R.string.error_server_detail, error.status, error.detail)
        } else {
            stringResource(R.string.error_server, error.status)
        }
    is me.zerot2.talaria.ui.transcript.RecordingUnreadable -> stringResource(R.string.attach_video_failed)
    is me.zerot2.talaria.ui.transcript.RecordingSlotsFull -> stringResource(R.string.attach_video_slots)
    is me.zerot2.talaria.ui.transcript.HostUnavailable -> stringResource(
        if (error.needsMount) R.string.host_upload_folder_needs_volume else R.string.host_upload_folder_unsupported,
    )
    is me.zerot2.talaria.ui.transcript.BatchFailures -> stringResource(
        R.string.host_upload_failed, error.names.size, error.names.joinToString(limit = 3),
    )
    is FileTooLarge -> stringResource(R.string.error_file_too_large, error.name, error.maxBytes / (1024 * 1024))
    is me.zerot2.talaria.ui.transcript.AttachmentSlotsFull -> stringResource(R.string.attach_slots_full)
    is me.zerot2.talaria.ui.transcript.AttachmentUnreadable -> stringResource(R.string.share_unreadable)
    is NothingToBranch -> stringResource(R.string.error_nothing_to_branch)
    is RoomFileTooLarge -> stringResource(R.string.error_room_file_too_large, error.name)
    is TooManyRoomFiles -> stringResource(R.string.error_room_files_too_many)
    is GroupRefusal -> groupRefusalText(error)
    is SendNotRecorded -> stringResource(R.string.group_error_not_recorded)
    is BotChatUnclear -> stringResource(R.string.error_bot_chat_unclear)
    // The subclass first: a lost name says so.
    is me.zerot2.talaria.bots.BotNameNotSaved -> stringResource(R.string.bot_name_not_saved)
    is me.zerot2.talaria.bots.BotMetaNotSaved -> stringResource(R.string.bot_setting_not_saved)
    is me.zerot2.talaria.ui.transcript.QuotedReplyUnavailable -> stringResource(R.string.quote_reply_unavailable)
    is me.zerot2.talaria.ui.transcript.PromptUnavailable -> stringResource(R.string.prompt_timeline_unavailable)
    is me.zerot2.talaria.ui.transcript.PinnedReplyUnavailable -> stringResource(R.string.reply_pins_unavailable)
    is me.zerot2.talaria.chat.HistoryChanged -> stringResource(R.string.history_changed)
    is me.zerot2.talaria.capabilities.McpToolsManaged -> stringResource(R.string.caps_server_tools_managed)
    is ChatStoreUnavailable -> stringResource(R.string.error_chat_store)
    // The gateway explains its refusals in its own words (English).
    is RpcException -> stringResource(R.string.error_gateway, error.message.orEmpty().ifEmpty { error.code.toString() })
    else -> stringResource(R.string.error_unknown)
}

/** A refused group chat call, in words. The reason is the server's code for it; a raw code is never shown when it is a known one. */
@Composable
private fun groupRefusalText(refusal: GroupRefusal): String = when {
    refusal.unknownMethod -> stringResource(R.string.group_error_too_old)
    membersRefusal(refusal) != null -> {
        val words = stringResource(membersRefusal(refusal)!!)
        // A bot the server will not seat is named in its own words.
        if (refusal.reason == "invalid_params") listOf(words, refusal.detail).filter { it.isNotBlank() }.joinToString(" ") else words
    }
    refusal.reason == "invalid_params" -> listOf(stringResource(R.string.group_error_invalid), refusal.detail).filter { it.isNotBlank() }.joinToString(" ")
    refusal.gone && refusal.reason == "room_history_expired" -> stringResource(R.string.group_error_expired)
    refusal.gone -> stringResource(R.string.group_error_gone)
    refusal.reason == "runtime_coordination_required" -> stringResource(R.string.group_error_worker)
    refusal.reason == "room_stop_pending" || "still stopping" in refusal.text -> stringResource(R.string.group_error_stopping)
    refusal.reason == "room_disbanding_retry" -> stringResource(R.string.group_error_disbanding)
    refusal.reason == "member_home_unknown" -> stringResource(R.string.group_error_member_home)
    refusal.reason == "peer_unreachable" -> stringResource(R.string.group_error_peer)
    refusal.reason == "peer_revoke_unsupported" -> stringResource(R.string.group_error_peer_old)
    refusal.reason == "session_busy" -> stringResource(R.string.group_error_busy)
    refusal.reason == "unknown_execution" -> stringResource(R.string.group_error_unknown_run)
    refusal.reason == "stale_generation" -> stringResource(R.string.group_error_stale)
    refusal.reason == "authority_conflict" -> stringResource(R.string.group_error_authority)
    refusal.reason == "profile_mismatch" -> stringResource(R.string.group_error_profile)
    refusal.reason == "storage_unavailable" -> stringResource(R.string.group_error_storage)
    refusal.code == 5124 -> stringResource(R.string.group_error_no_answer)
    refusal.reason.isNotEmpty() -> stringResource(R.string.group_error_other, refusal.reason)
    else -> stringResource(R.string.error_gateway, refusal.text.ifEmpty { refusal.code.toString() })
}

/**
 * The sentence for a refused change of a room's members (`groups.members.update`, and the bots
 * of `groups.create`), or null when [refusal] is about something else. Where two cases share a
 * reason, the server's own words tell them apart.
 */
@StringRes
internal fun membersRefusal(refusal: GroupRefusal): Int? = when (refusal.reason) {
    "room_membership_busy" -> R.string.group_error_members_busy
    "room_membership_conflict" -> R.string.group_error_members_changed
    "room_membership_lead" -> R.string.group_error_members_lead
    "room_membership_peer" -> if ("removed" in refusal.text) R.string.group_error_members_peer_remove else R.string.group_error_members_peer_add
    "room_membership_identity" -> if ("former member" in refusal.text) R.string.group_error_members_former else R.string.group_error_members_kept
    "invalid_params" -> R.string.group_error_members_invalid.takeIf { refusal.field == "members" }
    else -> null
}
