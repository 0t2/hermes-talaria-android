package me.zerot2.talaria.management

import me.zerot2.talaria.R

internal val additionalBoardsOperations = listOf(
    Operation(R.string.parity_list_task_attachments, Method.GET, "/api/plugins/kanban/tasks/{task_id}/attachments", listOf(
        Field("task_id", R.string.parity_f_task_id),
        Field("board", R.string.parity_f_board, required = false),
    )),
    Operation(R.string.parity_delete_task_attachment, Method.DELETE, "/api/plugins/kanban/attachments/{attachment_id}", listOf(
        Field("attachment_id", R.string.parity_f_attachment_id, Input.Integer),
        Field("board", R.string.parity_f_board, required = false, query = true),
    )),
    Operation(R.string.parity_add_task_dependency, Method.POST, "/api/plugins/kanban/links", listOf(
        Field("board", R.string.parity_f_board, required = false, query = true),
        Field("parent_id", R.string.parity_f_parent_id),
        Field("child_id", R.string.parity_f_child_id),
    )),
    Operation(R.string.parity_remove_task_dependency, Method.DELETE, "/api/plugins/kanban/links", listOf(
        Field("parent_id", R.string.parity_f_parent_id, query = true),
        Field("child_id", R.string.parity_f_child_id, query = true),
        Field("board", R.string.parity_f_board, required = false, query = true),
    )),
    Operation(R.string.parity_board_diagnostics, Method.GET, "/api/plugins/kanban/diagnostics", listOf(
        Field("board", R.string.parity_f_board, required = false),
        Field("severity", R.string.parity_f_severity, required = false),
    )),
    Operation(R.string.parity_active_workers, Method.GET, "/api/plugins/kanban/workers/active", listOf(
        Field("board", R.string.parity_f_board, required = false),
    )),
    Operation(R.string.parity_run_details, Method.GET, "/api/plugins/kanban/runs/{run_id}", listOf(
        Field("run_id", R.string.parity_f_run_id, Input.Integer),
        Field("board", R.string.parity_f_board, required = false),
    )),
    Operation(R.string.parity_inspect_run, Method.GET, "/api/plugins/kanban/runs/{run_id}/inspect", listOf(
        Field("run_id", R.string.parity_f_run_id, Input.Integer),
        Field("board", R.string.parity_f_board, required = false),
    )),
    Operation(R.string.parity_terminate_run, Method.POST, "/api/plugins/kanban/runs/{run_id}/terminate", listOf(
        Field("run_id", R.string.parity_f_run_id, Input.Integer),
        Field("board", R.string.parity_f_board, required = false, query = true),
        Field("reason", R.string.parity_f_reason, required = false),
    )),
    Operation(R.string.parity_estimate_new_task, Method.POST, "/api/plugins/kanban/estimate", listOf(
        Field("title", R.string.parity_f_title, required = false),
        Field("body", R.string.parity_f_body, required = false),
    )),
    Operation(R.string.parity_estimate_existing_task, Method.POST, "/api/plugins/kanban/tasks/{task_id}/estimate", listOf(
        Field("task_id", R.string.parity_f_task_id),
        Field("board", R.string.parity_f_board, required = false, query = true),
    )),
    Operation(R.string.parity_board_configuration, Method.GET, "/api/plugins/kanban/config"),
    Operation(R.string.parity_task_delivery_channels, Method.GET, "/api/plugins/kanban/home-channels", listOf(
        Field("task_id", R.string.parity_f_task_id, required = false),
        Field("board", R.string.parity_f_board, required = false),
    )),
    Operation(R.string.parity_subscribe_to_task_notifications, Method.POST, "/api/plugins/kanban/tasks/{task_id}/home-subscribe/{platform}", listOf(
        Field("task_id", R.string.parity_f_task_id),
        Field("platform", R.string.parity_f_platform),
        Field("board", R.string.parity_f_board, required = false, query = true),
    )),
    Operation(R.string.parity_unsubscribe_from_task_notifications, Method.DELETE, "/api/plugins/kanban/tasks/{task_id}/home-subscribe/{platform}", listOf(
        Field("task_id", R.string.parity_f_task_id),
        Field("platform", R.string.parity_f_platform),
        Field("board", R.string.parity_f_board, required = false, query = true),
    )),
    Operation(R.string.parity_board_statistics, Method.GET, "/api/plugins/kanban/stats", listOf(
        Field("board", R.string.parity_f_board, required = false),
    )),
    Operation(R.string.parity_board_assignees, Method.GET, "/api/plugins/kanban/assignees", listOf(
        Field("board", R.string.parity_f_board, required = false),
    )),
    Operation(R.string.parity_dispatch_eligible_tasks, Method.POST, "/api/plugins/kanban/dispatch", listOf(
        Field("dry_run", R.string.parity_f_dry_run, Input.Boolean, required = false, query = true),
        Field("max", R.string.parity_f_max, Input.Integer, required = false, query = true),
        Field("board", R.string.parity_f_board, required = false, query = true),
    )),
    Operation(R.string.parity_export_board_to_host, Method.POST, "/api/plugins/kanban/boards/{slug}/export", listOf(
        Field("slug", R.string.parity_f_slug),
        Field("output", R.string.parity_f_output, required = false),
        Field("attachments", R.string.parity_f_attachments, Input.Boolean, required = false),
        Field("logs", R.string.parity_f_logs, Input.Boolean, required = false),
    )),
    Operation(R.string.parity_import_board_from_host, Method.POST, "/api/plugins/kanban/boards/import", listOf(
        Field("archive", R.string.parity_f_archive),
        Field("slug", R.string.parity_f_slug, required = false),
        Field("switch", R.string.parity_f_switch, Input.Boolean, required = false),
    )),
    Operation(R.string.parity_set_active_board, Method.POST, "/api/plugins/kanban/boards/{slug}/switch", listOf(
        Field("slug", R.string.parity_f_slug),
    )),
    Operation(R.string.parity_board_workflow, Method.GET, "/api/plugins/kanban/workflow"),
)
