package me.zerot2.talaria.management

import me.zerot2.talaria.R

internal val boardsFieldOperations = listOf(
    Operation(R.string.review_read_task_run_state, Method.GET, "/api/plugins/kanban/tasks/{task_id}", listOf(
        Field("task_id", R.string.review_field_task_id),
        Field("board", R.string.review_field_board, required = false),
        Field("run_state_type", R.string.review_field_run_state_type, required = false),
        Field("run_state_name", R.string.review_field_run_state_name, required = false),
    ), confidential = true),
    Operation(R.string.review_create_a_task_with_scheduling_options, Method.POST, "/api/plugins/kanban/tasks", listOf(
        Field("board", R.string.review_field_board, required = false, query = true),
        Field("title", R.string.review_field_title),
        Field("body", R.string.review_field_body, required = false),
        Field("assignee", R.string.review_field_assignee, required = false),
        Field("tenant", R.string.review_field_tenant, required = false),
        Field("priority", R.string.review_field_priority, Input.Integer, required = false),
        Field("workspace_kind", R.string.review_field_workspace_kind, required = false),
        Field("workspace_path", R.string.review_field_workspace_path, required = false),
        Field("parents", R.string.review_field_parents, Input.Array, required = false),
        Field("triage", R.string.review_field_triage, Input.Boolean, required = false),
        Field("idempotency_key", R.string.review_field_idempotency_key, required = false),
        Field("max_runtime_seconds", R.string.review_field_max_runtime_seconds, Input.Integer, required = false),
        Field("skills", R.string.review_field_skills, Input.Array, required = false),
        Field("goal_mode", R.string.review_field_goal_mode, Input.Boolean, required = false),
        Field("goal_max_turns", R.string.review_field_goal_max_turns, Input.Integer, required = false),
        Field("model_override", R.string.review_field_model_override, required = false),
        Field("provider_override", R.string.review_field_provider_override, required = false),
        Field("reasoning_effort", R.string.review_field_reasoning_effort, required = false),
        Field("project_id", R.string.review_field_project_id, required = false),
    ), confidential = true),
    Operation(R.string.review_add_an_attributed_comment, Method.POST, "/api/plugins/kanban/tasks/{task_id}/comments", listOf(
        Field("task_id", R.string.review_field_task_id),
        Field("board", R.string.review_field_board, required = false, query = true),
        Field("body", R.string.review_field_body),
        Field("author", R.string.review_field_author, required = false),
    ), confidential = true),
)
