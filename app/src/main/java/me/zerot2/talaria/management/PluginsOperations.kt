package me.zerot2.talaria.management

import me.zerot2.talaria.R

internal val pluginsOperations = listOf(
    Operation(R.string.native_installed, Method.GET, "/api/dashboard/plugins/hub"),
    Operation(R.string.native_plugin_install, Method.POST, "/api/dashboard/agent-plugins/install", listOf(
        Field("identifier", R.string.native_field_identifier),
        Field("catalog_name", R.string.native_field_catalog_name, required = false),
        Field("ref", R.string.native_field_ref, required = false),
    ), hostWide = true),
    Operation(R.string.native_plugin_update, Method.POST, "/api/dashboard/agent-plugins/{name}/update", listOf(
        Field("name", R.string.native_field_name),
        Field("accept_capabilities", R.string.native_field_accept_capabilities, type = Input.Boolean, initial = "false"),
        Field("force", R.string.native_field_force, type = Input.Boolean, initial = "false"),
    ), hostWide = true),
    Operation(R.string.native_plugin_remove, Method.DELETE, "/api/dashboard/agent-plugins/{name}", listOf(
        Field("name", R.string.native_field_name),
    ), hostWide = true),
    Operation(R.string.native_toolsets, Method.GET, "/api/tools/toolsets"),
    Operation(R.string.native_tool_models, Method.GET, "/api/tools/toolsets/{name}/models", listOf(
        Field("name", R.string.native_field_name),
    )),
    Operation(R.string.native_tool_model, Method.PUT, "/api/tools/toolsets/{name}/model", listOf(
        Field("name", R.string.native_field_name),
        Field("model", R.string.native_field_model),
        Field("provider", R.string.native_field_provider, required = false),
    )),
    Operation(R.string.native_terminals, Method.GET, "/api/tools/terminal/backends"),
    Operation(R.string.native_terminal_set, Method.PUT, "/api/tools/terminal/backend", listOf(
        Field("backend", R.string.native_field_backend),
    )),
)
