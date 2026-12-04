package me.zerot2.talaria.management

import me.zerot2.talaria.R

internal val additionalConnectionsOperations = listOf(
    Operation(R.string.parity_list_available_connectors, Method.RPC, "connectors.list", listOf(
        Field("owner", R.string.parity_f_owner),
    )),
    Operation(R.string.parity_connector_tools, Method.RPC, "connectors.tools", listOf(
        Field("slug", R.string.parity_f_slug),
        Field("refresh", R.string.parity_f_refresh, Input.Boolean, required = false),
    )),
    Operation(R.string.parity_agent_handoff_status, Method.RPC, "handoff.state", listOf(
        Field("session_id", R.string.parity_f_session_id),
    )),
    Operation(R.string.parity_cancel_unclaimed_handoff, Method.RPC, "handoff.fail", listOf(
        Field("session_id", R.string.parity_f_session_id),
        Field("error", R.string.parity_f_error, required = false),
    )),
)
