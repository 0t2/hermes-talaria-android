package me.zerot2.talaria.management

import me.zerot2.talaria.R

internal val gatewayOperations = listOf(
    Operation(R.string.native_usage, Method.GET, "/api/analytics/usage", listOf(
        Field("days", R.string.native_field_days, type = Input.Integer, initial = "7"),
    )),
    Operation(R.string.native_model_usage, Method.GET, "/api/analytics/models", listOf(
        Field("days", R.string.native_field_days, type = Input.Integer, initial = "7"),
    )),
    Operation(R.string.native_status, Method.GET, "/api/status"),
    Operation(R.string.native_logs, Method.GET, "/api/logs", listOf(
        Field("lines", R.string.native_field_lines, type = Input.Integer, initial = "80"),
        Field("file", R.string.native_log_file, initial = "gateway"),
        Field("component", R.string.native_field_component, required = false),
        Field("search", R.string.native_log_search, required = false),
    ), confidential = true),
    Operation(R.string.native_restart, Method.POST, "/api/gateway/restart"),
    Operation(R.string.native_update_check, Method.GET, "/api/hermes/update/check"),
    Operation(R.string.native_update, Method.POST, "/api/hermes/update", hostWide = true),
    Operation(R.string.native_action, Method.GET, "/api/actions/{name}/status", listOf(
        Field("name", R.string.native_field_name),
        Field("lines", R.string.native_field_lines, type = Input.Integer, initial = "40"),
    ), hostWide = true, confidential = true),
)
