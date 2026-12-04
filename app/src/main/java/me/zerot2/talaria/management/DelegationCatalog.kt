package me.zerot2.talaria.management

import me.zerot2.talaria.R

internal val additionalDelegationOperations = listOf(
    Operation(R.string.parity_saved_delegation_trees, Method.RPC, "spawn_tree.list", listOf(
        Field("session_id", R.string.parity_f_session_id, required = false),
        Field("cross_session", R.string.parity_f_cross_session, Input.Boolean, required = false),
        Field("limit", R.string.parity_f_limit, Input.Integer, required = false),
    )),
    Operation(R.string.parity_load_delegation_tree, Method.RPC, "spawn_tree.load", listOf(
        Field("path", R.string.parity_f_path),
    )),
    Operation(R.string.parity_save_delegation_tree, Method.RPC, "spawn_tree.save", listOf(
        Field("subagents", R.string.parity_f_subagents, Input.Records),
        Field("session_id", R.string.parity_f_session_id, required = false),
        Field("started_at", R.string.parity_f_started_at, Input.Decimal, required = false),
        Field("finished_at", R.string.parity_f_finished_at, Input.Decimal, required = false),
        Field("label", R.string.parity_f_label, required = false),
    ), confidential = true),
    Operation(R.string.parity_outstanding_bot_deliveries, Method.RPC, "bot_delivery.list"),
)
