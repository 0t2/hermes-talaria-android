package me.zerot2.talaria.management

import me.zerot2.talaria.R

internal val additionalLibraryOperations = listOf(
    Operation(R.string.parity_chat_statistics, Method.GET, "/api/sessions/stats", confidential = true),
    Operation(R.string.parity_chats_across_profiles, Method.GET, "/api/profiles/sessions", listOf(
        Field("limit", R.string.parity_f_limit, Input.Integer, required = false),
        Field("offset", R.string.parity_f_offset, Input.Integer, required = false),
        Field("min_messages", R.string.parity_f_min_messages, Input.Integer, required = false),
        Field("archived", R.string.parity_f_archived, required = false),
        Field("order", R.string.parity_f_order, required = false),
        Field("source", R.string.parity_f_source, required = false),
        Field("sources", R.string.parity_f_sources, required = false),
        Field("exclude_sources", R.string.parity_f_exclude_sources, required = false),
        Field("full", R.string.parity_f_full, Input.Boolean, required = false),
    ), confidential = true),
    Operation(R.string.parity_recent_chats_by_source, Method.GET, "/api/profiles/sessions/sidebar", listOf(
        Field("recents_profile", R.string.parity_f_recents_profile, required = false),
        Field("recents_limit", R.string.parity_f_recents_limit, Input.Integer, required = false),
        Field("recents_exclude", R.string.parity_f_recents_exclude, required = false),
        Field("cron_limit", R.string.parity_f_cron_limit, Input.Integer, required = false),
        Field("messaging_limit", R.string.parity_f_messaging_limit, Input.Integer, required = false),
        Field("messaging_exclude", R.string.parity_f_messaging_exclude, required = false),
    ), hostWide = true, confidential = true),
    Operation(R.string.parity_find_pull_requests_for_chats, Method.POST, "/api/profiles/sessions/pull-requests", listOf(
        Field("ids", R.string.parity_f_ids, Input.Lines, required = false),
    ), confidential = true),
    Operation(R.string.parity_count_empty_chats, Method.GET, "/api/sessions/empty/count", confidential = true),
    Operation(R.string.parity_delete_empty_chats, Method.DELETE, "/api/sessions/empty", confidential = true),
    Operation(R.string.parity_delete_selected_stored_chats, Method.POST, "/api/sessions/bulk-delete", listOf(
        Field("ids", R.string.parity_f_ids, Input.Lines),
    ), bodyProfile = true, confidential = true),
    Operation(R.string.parity_find_latest_branch, Method.GET, "/api/sessions/{session_id}/latest-descendant", listOf(
        Field("session_id", R.string.parity_f_session_id),
    ), confidential = true),
    Operation(R.string.parity_chat_timeline, Method.GET, "/api/sessions/{session_id}/timeline", listOf(
        Field("session_id", R.string.parity_f_session_id),
        Field("limit", R.string.parity_f_limit, Input.Integer, required = false),
        Field("after_row_id", R.string.parity_f_after_row_id, Input.Integer, required = false),
    ), confidential = true),
    Operation(R.string.parity_messages_around_a_row, Method.GET, "/api/sessions/{session_id}/messages/around", listOf(
        Field("session_id", R.string.parity_f_session_id),
        Field("row_id", R.string.parity_f_row_id, Input.Integer),
        Field("limit", R.string.parity_f_limit, Input.Integer, required = false),
    ), confidential = true),
    Operation(R.string.parity_attached_chats, Method.RPC, "session.active_list", listOf(
        Field("current_session_id", R.string.parity_f_current_session_id, required = false),
    ), confidential = true),
    Operation(R.string.parity_most_recent_chat, Method.RPC, "session.most_recent", confidential = true),
    Operation(R.string.parity_list_external_chat_histories, Method.RPC, "session.foreign.list", listOf(
        Field("source", R.string.parity_f_source, required = false, options = listOf("claude", "codex")),
        Field("offset", R.string.parity_f_offset, Input.Integer, required = false),
        Field("limit", R.string.parity_f_limit, Input.Integer, required = false),
    ), confidential = true),
    Operation(R.string.parity_preview_external_history, Method.RPC, "session.foreign.preview", listOf(
        Field("id", R.string.parity_f_id),
    ), confidential = true),
    Operation(R.string.parity_import_external_history, Method.RPC, "session.foreign.import", listOf(
        Field("id", R.string.parity_f_id),
    ), confidential = true),
    Operation(R.string.parity_chat_workspaces, Method.GET, "/api/chat/workspaces", listOf(
        Field("scan", R.string.parity_f_scan, Input.Boolean, required = false),
    ), confidential = true),
    Operation(R.string.parity_prune_stored_chats, Method.POST, "/api/sessions/prune", listOf(
        Field("older_than_days", R.string.parity_f_older_than_days, Input.Decimal, required = false),
        Field("source", R.string.parity_f_source, required = false),
        Field("started_before", R.string.parity_f_started_before, Input.Decimal, required = false),
        Field("started_after", R.string.parity_f_started_after, Input.Decimal, required = false),
        Field("title_like", R.string.parity_f_title_like, required = false),
        Field("end_reason", R.string.parity_f_end_reason, required = false),
        Field("cwd_prefix", R.string.parity_f_cwd_prefix, required = false),
        Field("min_messages", R.string.parity_f_min_messages, Input.Integer, required = false),
        Field("max_messages", R.string.parity_f_max_messages, Input.Integer, required = false),
        Field("model_like", R.string.parity_f_model_like, required = false),
        Field("provider", R.string.parity_f_provider, required = false),
        Field("user_id", R.string.parity_f_user_id, required = false),
        Field("chat_id", R.string.parity_f_chat_id, required = false),
        Field("chat_type", R.string.parity_f_chat_type, required = false),
        Field("branch_like", R.string.parity_f_branch_like, required = false),
        Field("min_tokens", R.string.parity_f_min_tokens, Input.Integer, required = false),
        Field("max_tokens", R.string.parity_f_max_tokens, Input.Integer, required = false),
        Field("min_cost", R.string.parity_f_min_cost, Input.Decimal, required = false),
        Field("max_cost", R.string.parity_f_max_cost, Input.Decimal, required = false),
        Field("min_tool_calls", R.string.parity_f_min_tool_calls, Input.Integer, required = false),
        Field("max_tool_calls", R.string.parity_f_max_tool_calls, Input.Integer, required = false),
        Field("include_archived", R.string.parity_f_include_archived, Input.Boolean, required = false),
        Field("dry_run", R.string.parity_f_dry_run, Input.Boolean, required = false),
    ), bodyProfile = true, confidential = true),
    Operation(R.string.parity_backfill_stored_chat_owners, Method.POST, "/api/sessions/owner-backfill", bodyProfile = true, confidential = true),
    Operation(R.string.parity_gateway_chat_statistics, Method.RPC, "session.stats", listOf(
        Field("session_id", R.string.parity_f_session_id),
    ), hostWide = true, confidential = true),
    Operation(R.string.parity_achievements, Method.GET, "/api/plugins/hermes-achievements/achievements", confidential = true),
    Operation(R.string.parity_recent_achievements, Method.GET, "/api/plugins/hermes-achievements/recent-unlocks", confidential = true),
    Operation(R.string.parity_achievement_scan_status, Method.GET, "/api/plugins/hermes-achievements/scan-status", confidential = true),
    Operation(R.string.parity_chat_achievement_badges, Method.GET, "/api/plugins/hermes-achievements/sessions/{session_id}/badges", listOf(
        Field("session_id", R.string.parity_f_session_id),
    ), confidential = true),
    Operation(R.string.parity_rescan_achievements, Method.POST, "/api/plugins/hermes-achievements/rescan", confidential = true),
    Operation(R.string.parity_reset_achievements, Method.POST, "/api/plugins/hermes-achievements/reset-state", confidential = true),
)
