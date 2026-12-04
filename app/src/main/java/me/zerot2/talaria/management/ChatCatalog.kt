package me.zerot2.talaria.management

import me.zerot2.talaria.R

internal val additionalChatOperations = listOf(
    Operation(R.string.review_launch_info, Method.RPC, "session.info", confidential = true),
    Operation(R.string.parity_command_catalog, Method.RPC, "commands.catalog", confidential = true),
    Operation(R.string.parity_recovery_checkpoints, Method.RPC, "rollback.list", listOf(
        Field("undo_since", R.string.parity_f_undo_since, Input.Decimal, required = false),
        Field("undo_message_id", R.string.parity_f_undo_message_id, Input.Integer, required = false),
    ), confidential = true),
    Operation(R.string.parity_preview_checkpoint_changes, Method.RPC, "rollback.diff", listOf(
        Field("hash", R.string.parity_f_hash),
    ), confidential = true),
    Operation(R.string.parity_restore_checkpoint, Method.RPC, "rollback.restore", listOf(
        Field("hash", R.string.parity_f_hash),
        Field("file_path", R.string.parity_f_file_path, required = false),
        Field("all", R.string.parity_f_all, Input.Boolean, required = false),
    ), confidential = true),
    Operation(R.string.parity_goals_loops_and_heartbeat, Method.RPC, "session.control.read", confidential = true),
    Operation(R.string.parity_change_chat_controls, Method.RPC, "session.control", listOf(
        Field("action", R.string.parity_f_action, options = listOf("goal.pause", "goal.resume", "goal.clear", "goal.unwait", "loop.pause", "loop.resume", "loop.stop", "subgoal.add", "subgoal.remove", "subgoal.clear", "heartbeat.pause", "heartbeat.resume", "heartbeat.clear")),
        Field("args", R.string.parity_f_args, Input.Object, required = false),
    ), confidential = true),
    Operation(R.string.parity_ask_a_side_question, Method.RPC, "prompt.btw", listOf(
        Field("text", R.string.parity_f_text),
    ), confidential = true),
    Operation(R.string.parity_start_a_background_turn, Method.RPC, "prompt.background", listOf(
        Field("text", R.string.parity_f_text),
    ), confidential = true),
    Operation(R.string.parity_reload_chat_skills, Method.RPC, "skills.reload", confidential = true),
    Operation(R.string.parity_reload_chat_mcp_servers, Method.RPC, "reload.mcp", listOf(
        Field("confirm", R.string.parity_f_confirm, Input.Boolean, required = false),
        Field("always", R.string.parity_f_always, Input.Boolean, required = false),
        Field("rev", R.string.parity_f_rev, required = false),
    ), confidential = true),
    Operation(R.string.parity_stop_active_foreground_process, Method.RPC, "process.stop", confidential = true),
    Operation(R.string.parity_event_replay_statistics, Method.RPC, "session.events.stats", confidential = true),
    Operation(R.string.parity_delegated_agent_roster, Method.RPC, "subagent.roster", confidential = true),
    Operation(R.string.parity_pending_approvals, Method.RPC, "approval.pending", confidential = true),
    Operation(R.string.parity_current_session_status, Method.RPC, "session.status", confidential = true),
    Operation(R.string.parity_undo_last_exchange, Method.RPC, "session.undo", listOf(
        Field("intent", R.string.parity_f_intent, required = false, options = listOf("retry", "undo")),
    ), confidential = true),
    Operation(R.string.parity_withdraw_queued_message, Method.RPC, "prompt.cancel", listOf(
        Field("admission_id", R.string.parity_f_admission_id),
    ), confidential = true),
    Operation(R.string.parity_edit_queued_message, Method.RPC, "prompt.replace_queued", listOf(
        Field("admission_id", R.string.parity_f_admission_id),
        Field("text", R.string.parity_f_text),
        Field("attachments", R.string.parity_f_attachments, Input.Records, required = false),
        Field("display_kind", R.string.parity_f_display_kind, required = false),
        Field("title_preview", R.string.parity_f_title_preview, required = false),
    ), confidential = true),
    Operation(R.string.parity_send_queued_message_into_current_turn, Method.RPC, "prompt.steer_queued", listOf(
        Field("admission_id", R.string.parity_f_admission_id),
    ), confidential = true),
    Operation(R.string.parity_discard_interrupted_admission, Method.RPC, "prompt.resolve_unknown", listOf(
        Field("admission_id", R.string.parity_f_admission_id),
        Field("execution_generation", R.string.parity_f_execution_generation, Input.Integer),
    ), confidential = true),
    Operation(R.string.parity_queued_message_receipt, Method.RPC, "prompt.receipt", listOf(
        Field("admission_id", R.string.parity_f_admission_id),
        Field("include_result", R.string.parity_f_include_result, Input.Boolean, required = false),
    ), confidential = true),
    Operation(R.string.parity_current_chat_file_changes, Method.RPC, "rollback.session_diff", confidential = true),
    Operation(R.string.parity_lock_an_answer_to_a_clarification_question, Method.RPC, "clarify.lock", listOf(
        Field("request_id", R.string.parity_f_request_id),
        Field("question_id", R.string.parity_f_question_id),
        Field("answer", R.string.parity_f_answer, required = false),
    ), confidential = true),
    Operation(R.string.parity_save_chat_state, Method.RPC, "session.save", confidential = true),
    Operation(R.string.parity_hand_off_this_chat_to_a_platform, Method.RPC, "handoff.request", listOf(
        Field("platform", R.string.parity_f_platform),
    ), confidential = true),
    Operation(R.string.parity_workspace_verification_evidence, Method.RPC, "verification.status", listOf(
        Field("cwd", R.string.parity_f_cwd, required = false),
    ), confidential = true),
    Operation(R.string.parity_usage_for_this_chat, Method.RPC, "session.account_usage", confidential = true),
)
