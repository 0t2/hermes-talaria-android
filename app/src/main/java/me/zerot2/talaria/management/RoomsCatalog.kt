package me.zerot2.talaria.management

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import me.zerot2.talaria.R
import me.zerot2.talaria.groups.parseCapabilities

internal val additionalRoomsOperations = listOf(
    Operation(R.string.parity_list_hosted_rooms, Method.RPC, "groups.list", listOf(
        Field("include_disbanded", R.string.parity_f_include_disbanded, Input.Boolean, required = false),
        Field("limit", R.string.parity_f_limit, Input.Integer, required = false),
        Field("offset", R.string.parity_f_offset, Input.Integer, required = false),
    ), confidential = true),
    Operation(R.string.gateway_room_capabilities, Method.RPC, "groups.capabilities", confidential = true),
    Operation(R.string.gateway_create_linked_room, Method.RPC, "groups.create", listOf(
        Field("room_id", R.string.parity_f_room_id),
        Field("name", R.string.parity_f_name),
        Field("members", R.string.gateway_room_members, Input.Array),
    ), confidential = true),
    Operation(R.string.parity_issue_a_room_peer_grant, Method.RPC, "groups.peer.invite", listOf(
        Field("room_id", R.string.parity_f_room_id),
        Field("home_install_id", R.string.parity_f_home_install_id),
        Field("authority_gateway_id", R.string.parity_f_authority_gateway_id),
        Field("authority_epoch", R.string.parity_f_authority_epoch, Input.Integer),
        Field("member_id", R.string.parity_f_member_id),
        Field("grant_id", R.string.parity_f_grant_id, required = false),
        Field("ttl_seconds", R.string.parity_f_ttl_seconds, Input.Decimal, required = false),
        Field("status_ttl_seconds", R.string.parity_f_status_ttl_seconds, Input.Decimal, required = false),
    ), confidential = true),
    Operation(R.string.parity_register_a_peer_member, Method.RPC, "groups.peer.register", listOf(
        Field("room_id", R.string.parity_f_room_id),
        Field("member_id", R.string.parity_f_member_id),
        Field("target_url", R.string.parity_f_target_url),
        Field("target_profile", R.string.parity_f_target_profile),
        Field("grant", R.string.parity_f_grant, Input.Secret),
        Field("catalog", R.string.parity_f_catalog, Input.Object),
        Field("cancellation_scope_id", R.string.parity_f_cancellation_scope_id, required = false),
        Field("trace_id", R.string.parity_f_trace_id, required = false),
    ), confidential = true),
    Operation(R.string.parity_revoke_a_room_peer_grant, Method.RPC, "groups.peer.revoke", listOf(
        Field("grant", R.string.parity_f_grant, Input.Secret),
    ), confidential = true),
    Operation(R.string.parity_room_replica_status, Method.RPC, "groups.replica_state", listOf(
        Field("room_id", R.string.parity_f_room_id),
    ), confidential = true),
    Operation(R.string.parity_promote_a_room_replica, Method.RPC, "groups.promote", listOf(
        Field("room_id", R.string.parity_f_room_id),
        Field("confirm", R.string.parity_f_confirm, Input.Boolean, required = false),
        Field("reason", R.string.parity_f_reason, required = false),
    ), confidential = true),
    Operation(R.string.parity_demote_a_stale_room_host, Method.RPC, "groups.demote", listOf(
        Field("room_id", R.string.parity_f_room_id),
        Field("observed_gateway_id", R.string.parity_f_observed_gateway_id),
        Field("observed_epoch", R.string.parity_f_observed_epoch, Input.Integer),
    ), confidential = true),
)

internal val roomDiscovery = additionalRoomsOperations.single { it.route == "groups.capabilities" }

/** A lender must advertise RoomLink to issue a grant. A home can use a remote lender without hosting one. */
internal fun advertisedRoomOperations(snapshot: JsonObject?): List<Operation> {
    val capabilities = snapshot?.let(::parseCapabilities)
    val link = snapshot?.get("room_link") as? JsonObject
    val lending = (link?.get("enabled") as? JsonPrimitive)?.booleanOrNull
    return additionalRoomsOperations.filter { op ->
        op == roomDiscovery || (capabilities != null && op.route in capabilities.methods && when (op.route) {
            "groups.peer.invite" -> lending != false
            "groups.peer.register" -> capabilities.driver
            else -> true
        })
    }
}
