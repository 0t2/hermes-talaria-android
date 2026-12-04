package me.zerot2.talaria.management

import me.zerot2.talaria.R

internal val additionalPluginsOperations = listOf(
    Operation(R.string.parity_dashboard_plugins, Method.GET, "/api/dashboard/plugins"),
    Operation(R.string.parity_rescan_dashboard_plugins, Method.GET, "/api/dashboard/plugins/rescan"),
    Operation(R.string.parity_update_installed_plugins, Method.POST, "/api/dashboard/agent-plugins/update-all", hostWide = true),
    Operation(R.string.parity_plugin_update_preferences, Method.GET, "/api/dashboard/plugins/auto-update", hostWide = true),
    Operation(R.string.parity_set_plugin_updates, Method.PUT, "/api/dashboard/plugins/auto-update", listOf(
        Field("enabled", R.string.parity_f_enabled, Input.Boolean),
    ), hostWide = true),
    Operation(R.string.parity_activate_plugin_for_profiles, Method.POST, "/api/dashboard/agent-plugins/activate", hostWide = true),
    Operation(R.string.parity_set_plugin_visibility, Method.POST, "/api/dashboard/plugins/{name}/visibility", listOf(
        Field("name", R.string.parity_f_name),
        Field("hidden", R.string.parity_f_hidden, Input.Boolean),
    )),
    Operation(R.string.parity_set_mcp_server_key, Method.RPC, "mcp.servers.set_api_key", listOf(
        Field("name", R.string.parity_f_name),
        Field("value", R.string.parity_f_value, Input.Secret),
        Field("env_var", R.string.parity_f_env_var, required = false),
    ), confidential = true),
    Operation(R.string.parity_mcp_server_status, Method.RPC, "mcp.servers.status"),
    Operation(R.string.parity_look_up_plugin, Method.RPC, "plugins.catalog.lookup", listOf(
        Field("name", R.string.parity_f_name),
    )),
    Operation(R.string.parity_lock_or_unlock_skill_edits, Method.PUT, "/api/skills/lock", listOf(
        Field("name", R.string.parity_f_name),
        Field("locked", R.string.parity_f_locked, Input.Boolean),
    ), bodyProfile = true),
    Operation(R.string.parity_select_plugin_providers, Method.PUT, "/api/dashboard/plugin-providers", listOf(
        Field("memory_provider", R.string.parity_f_memory_provider, required = false),
        Field("context_engine", R.string.parity_f_context_engine, required = false),
    )),
)
