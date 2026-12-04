package me.zerot2.talaria.management

import me.zerot2.talaria.R

internal val boardsOperations = listOf(
    Operation(R.string.native_kanban_boards, Method.GET, "/api/plugins/kanban/boards", hostWide = true),
    Operation(R.string.native_kanban_show, Method.GET, "/api/plugins/kanban/board", listOf(
        Field("board", R.string.native_field_board, query = true),
    ), hostWide = true),
    Operation(R.string.native_kanban_create, Method.POST, "/api/plugins/kanban/boards", listOf(
        Field("slug", R.string.native_field_slug),
        Field("name", R.string.native_field_name),
        Field("description", R.string.native_field_description, required = false),
        Field("default_workdir", R.string.native_field_default_workdir, required = false),
    ), hostWide = true),
    Operation(R.string.native_kanban_rename, Method.PATCH, "/api/plugins/kanban/boards/{slug}", listOf(
        Field("slug", R.string.native_field_slug),
        Field("name", R.string.native_field_name),
    ), hostWide = true),
    Operation(R.string.native_kanban_archive, Method.DELETE, "/api/plugins/kanban/boards/{slug}", listOf(
        Field("slug", R.string.native_field_slug),
    ), hostWide = true),
    Operation(R.string.native_kanban_reassign, Method.POST, "/api/plugins/kanban/tasks/{task_id}/reassign", listOf(
        Field("task_id", R.string.native_field_task_id),
        Field("board", R.string.native_field_board, query = true),
        Field("profile", R.string.native_field_profile, required = false),
        Field("reclaim_first", R.string.native_field_reclaim_first, type = Input.Boolean, initial = "false"),
        Field("reason", R.string.native_field_reason, required = false),
    ), hostWide = true),
    Operation(R.string.native_kanban_bulk, Method.POST, "/api/plugins/kanban/tasks/bulk", listOf(
        Field("board", R.string.native_field_board, query = true),
        Field("ids", R.string.native_field_ids, type = Input.Lines),
        Field("status", R.string.native_field_status, required = false),
        Field("assignee", R.string.native_field_assignee, required = false),
        Field("summary", R.string.native_field_summary, required = false),
        Field("priority", R.string.native_priority, type = Input.Integer, required = false),
        Field("archive", R.string.native_bulk_archive, type = Input.Boolean, initial = "false"),
    ), hostWide = true),
    Operation(R.string.native_kanban_split, Method.POST, "/api/plugins/kanban/tasks/{task_id}/decompose", listOf(
        Field("task_id", R.string.native_field_task_id),
        Field("board", R.string.native_field_board, query = true),
    ), hostWide = true),
    Operation(R.string.native_kanban_specify, Method.POST, "/api/plugins/kanban/tasks/{task_id}/specify", listOf(
        Field("task_id", R.string.native_field_task_id),
        Field("board", R.string.native_field_board, query = true),
    ), hostWide = true),
    Operation(R.string.native_task_edit, Method.PATCH, "/api/plugins/kanban/tasks/{task_id}", listOf(
        Field("task_id", R.string.native_field_task_id),
        Field("board", R.string.native_field_board, query = true),
        Field("title", R.string.native_task_title, required = false),
        Field("body", R.string.native_field_description, required = false),
        Field("priority", R.string.native_priority, type = Input.Integer, required = false),
    ), hostWide = true),
    Operation(R.string.native_task_reclaim, Method.POST, "/api/plugins/kanban/tasks/{task_id}/reclaim", listOf(
        Field("task_id", R.string.native_field_task_id),
        Field("board", R.string.native_field_board, query = true),
        Field("reason", R.string.native_field_reason, required = false),
    ), hostWide = true),
    Operation(R.string.native_task_delete, Method.DELETE, "/api/plugins/kanban/tasks/{task_id}", listOf(
        Field("task_id", R.string.native_field_task_id),
        Field("board", R.string.native_field_board, query = true),
    ), hostWide = true),
    Operation(R.string.native_board_profiles, Method.GET, "/api/plugins/kanban/profiles", hostWide = true),
    Operation(R.string.native_board_projects, Method.GET, "/api/plugins/kanban/projects", hostWide = true),
    Operation(R.string.native_board_models, Method.GET, "/api/plugins/kanban/model-options", hostWide = true),
    Operation(R.string.native_board_orchestration, Method.GET, "/api/plugins/kanban/orchestration", hostWide = true),
    Operation(R.string.native_board_routing, Method.PUT, "/api/plugins/kanban/orchestration", listOf(
        Field("orchestrator_profile", R.string.native_orchestrator, required = false),
        Field("default_assignee", R.string.native_default_assignee, required = false),
        Field("auto_decompose", R.string.native_auto_decompose, type = Input.Boolean, required = false),
        Field("auto_promote_children", R.string.native_auto_promote, type = Input.Boolean, required = false),
    ), hostWide = true),
    Operation(R.string.native_board_describe, Method.PATCH, "/api/plugins/kanban/profiles/{profile_name}", listOf(
        Field("profile_name", R.string.native_field_profile),
        Field("description", R.string.native_field_description),
    ), hostWide = true),
    Operation(R.string.native_board_generate_description, Method.POST, "/api/plugins/kanban/profiles/{profile_name}/describe-auto", listOf(
        Field("profile_name", R.string.native_field_profile),
        Field("overwrite", R.string.native_overwrite, type = Input.Boolean, initial = "false"),
    ), hostWide = true),
    Operation(R.string.native_kanban_log, Method.GET, "/api/plugins/kanban/tasks/{task_id}/log", listOf(
        Field("task_id", R.string.native_field_task_id),
        Field("board", R.string.native_field_board, query = true),
    ), hostWide = true, confidential = true),
)
