package me.zerot2.talaria.management

import me.zerot2.talaria.R

internal val additionalGatewayOperations = listOf(
    Operation(R.string.parity_host_resource_usage, Method.GET, "/api/system/stats", hostWide = true),
    Operation(R.string.parity_host_identity, Method.GET, "/api/host/identity", hostWide = true),
    Operation(R.string.parity_idle_state, Method.GET, "/api/health/idle", hostWide = true),
    Operation(R.string.parity_outbound_connection_policy, Method.GET, "/api/egress/status"),
    Operation(R.string.parity_last_update_receipt, Method.GET, "/api/hermes/update/receipt", hostWide = true),
    Operation(R.string.parity_gateway_migration_plan, Method.GET, "/api/gateway/migrate/plan", hostWide = true),
    Operation(R.string.parity_backend_migration_preview, Method.GET, "/api/gateway/migrate/backends/plan", listOf(
        Field("address", R.string.parity_f_address, required = false),
        Field("keep_webapp_address", R.string.parity_f_keep_webapp_address, Input.Boolean, required = false),
        Field("force_interrupt", R.string.parity_f_force_interrupt, Input.Boolean, required = false),
    )),
    Operation(R.string.parity_backend_migration_status, Method.GET, "/api/gateway/migrate/backends/status"),
    Operation(R.string.parity_ping_gateway, Method.RPC, "ping", hostWide = true),
    Operation(R.string.parity_gateway_capabilities, Method.RPC, "gateway.capabilities", hostWide = true),
    Operation(R.string.parity_host_battery, Method.RPC, "system.battery"),
    Operation(R.string.parity_host_system_details, Method.RPC, "machine.facts", hostWide = true),
    Operation(R.string.parity_runtime_requirements, Method.RPC, "setup.runtime_check", listOf(
        Field("provider", R.string.parity_f_provider, required = false),
    )),
    Operation(R.string.parity_background_agents, Method.RPC, "agents.list"),
    Operation(R.string.parity_usage_insights, Method.RPC, "insights.get", listOf(
        Field("days", R.string.parity_f_days, Input.Integer, required = false),
    )),
    Operation(R.string.parity_run_host_security_audit, Method.POST, "/api/ops/security-audit", confidential = true),
    Operation(R.string.parity_list_configured_hooks, Method.GET, "/api/ops/hooks", confidential = true),
    Operation(R.string.parity_metrics_consent, Method.GET, "/api/shared-metrics/consent"),
    Operation(R.string.parity_change_metrics_consent, Method.PUT, "/api/shared-metrics/consent", listOf(
        Field("enabled", R.string.parity_f_enabled, Input.Boolean),
        Field("send", R.string.parity_f_send, Input.Boolean, required = false),
    )),
    Operation(R.string.parity_start_gateway, Method.POST, "/api/gateway/start"),
    Operation(R.string.parity_stop_gateway, Method.POST, "/api/gateway/stop", listOf(
        Field("interrupt", R.string.parity_f_interrupt, Input.Boolean, required = false, query = true),
    )),
    Operation(R.string.parity_drain_gateway, Method.POST, "/api/gateway/drain", hostWide = true),
    Operation(R.string.parity_start_gateway_migration, Method.POST, "/api/gateway/migrate", hostWide = true),
    Operation(R.string.parity_apply_backend_migration, Method.POST, "/api/gateway/migrate/backends/apply", listOf(
        Field("address", R.string.parity_f_address, required = false),
        Field("keep_webapp_address", R.string.parity_f_keep_webapp_address, Input.Boolean, required = false),
        Field("force_interrupt", R.string.parity_f_force_interrupt, Input.Boolean, required = false),
        Field("expect", R.string.parity_f_expect, required = false),
    )),
    Operation(R.string.parity_restore_previous_backend_settings, Method.POST, "/api/gateway/migrate/backends/restore"),
    Operation(R.string.parity_setup_status, Method.RPC, "setup.status"),
    Operation(R.string.parity_gateway_runtime_details, Method.RPC, "runtime.describe", hostWide = true),
    Operation(R.string.parity_computer_use_availability, Method.GET, "/api/tools/computer-use/status"),
    Operation(R.string.parity_voice_service_settings, Method.GET, "/api/audio/voice-config"),
    Operation(R.string.parity_web_app_access_status, Method.GET, "/api/webapp-access/status"),
    Operation(R.string.parity_enable_web_app_access, Method.POST, "/api/webapp-access/start", listOf(
        Field("mode", R.string.parity_f_mode),
        Field("public_url", R.string.parity_f_public_url, required = false),
    )),
    Operation(R.string.parity_stop_web_app_access, Method.POST, "/api/webapp-access/stop"),
    Operation(R.string.parity_restart_web_app_access, Method.POST, "/api/webapp-access/restart"),
    Operation(R.string.parity_saved_gateway_connections, Method.GET, "/api/gateway-connections", hostWide = true, confidential = true),
    Operation(R.string.parity_remove_saved_gateway_connection, Method.DELETE, "/api/gateway-connections/{connection_id}", listOf(
        Field("connection_id", R.string.parity_f_connection_id),
    ), hostWide = true, confidential = true),
    Operation(R.string.parity_set_primary_gateway, Method.POST, "/api/gateway-connections/{connection_id}/primary", listOf(
        Field("connection_id", R.string.parity_f_connection_id),
    ), hostWide = true, confidential = true),
    Operation(R.string.parity_test_gateway_connection, Method.POST, "/api/gateway-connections/{connection_id}/test", listOf(
        Field("connection_id", R.string.parity_f_connection_id),
    ), hostWide = true, confidential = true),
    Operation(R.string.parity_host_connection_ownership, Method.GET, "/api/ssh/ownership", hostWide = true),
    Operation(R.string.parity_analyze_prompt_size, Method.POST, "/api/ops/prompt-size"),
    Operation(R.string.parity_migrate_configuration, Method.POST, "/api/ops/config-migrate"),
    Operation(R.string.parity_gateway_sign_in_status, Method.GET, "/api/gateway-connections/{connection_id}/oauth", listOf(
        Field("connection_id", R.string.parity_f_connection_id),
    ), hostWide = true, confidential = true),
    Operation(R.string.parity_start_gateway_sign_in, Method.POST, "/api/gateway-connections/{connection_id}/oauth/start", listOf(
        Field("connection_id", R.string.parity_f_connection_id),
        Field("provider", R.string.parity_f_provider, required = false),
    ), hostWide = true, confidential = true),
    Operation(R.string.parity_finish_gateway_sign_in, Method.POST, "/api/gateway-connections/{connection_id}/oauth/complete", listOf(
        Field("connection_id", R.string.parity_f_connection_id),
        Field("url", R.string.parity_f_url, Input.Secret),
    ), hostWide = true, confidential = true),
    Operation(R.string.parity_disconnect_gateway_sign_in, Method.DELETE, "/api/gateway-connections/{connection_id}/oauth", listOf(
        Field("connection_id", R.string.parity_f_connection_id),
    ), hostWide = true, confidential = true),
    Operation(R.string.parity_gateway_ssh_tunnel_status, Method.GET, "/api/gateway-connections/{connection_id}/ssh", listOf(
        Field("connection_id", R.string.parity_f_connection_id),
    ), hostWide = true, confidential = true),
    Operation(R.string.parity_open_configured_ssh_tunnel, Method.POST, "/api/gateway-connections/{connection_id}/ssh", listOf(
        Field("connection_id", R.string.parity_f_connection_id),
    ), hostWide = true, confidential = true),
    Operation(R.string.parity_close_configured_ssh_tunnel, Method.DELETE, "/api/gateway-connections/{connection_id}/ssh", listOf(
        Field("connection_id", R.string.parity_f_connection_id),
    ), hostWide = true, confidential = true),
    Operation(R.string.parity_save_gateway_connection, Method.POST, "/api/gateway-connections", listOf(
        Field("id", R.string.parity_f_id, required = false),
        Field("kind", R.string.parity_f_kind, options = listOf("remote", "cloud", "ssh")),
        Field("label", R.string.parity_f_label),
        Field("url", R.string.parity_f_url, required = false),
        Field("authMode", R.string.parity_f_auth_mode, required = false),
        Field("token", R.string.parity_f_token, Input.Secret, required = false),
        Field("host", R.string.parity_f_host, required = false),
        Field("user", R.string.parity_f_user, required = false),
        Field("port", R.string.parity_f_port, Input.Integer, required = false),
        Field("keyPath", R.string.parity_f_key_path, required = false),
        Field("remoteHermesPath", R.string.parity_f_remote_hermes_path, required = false),
        Field("remoteProfile", R.string.parity_f_remote_profile, required = false),
    ), hostWide = true, confidential = true),
    Operation(R.string.parity_change_gateway_launch_mode, Method.POST, "/api/gateway-connections/launch-mode", listOf(
        Field("mode", R.string.parity_f_mode, options = listOf("last-used", "primary")),
    ), hostWide = true, confidential = true),
    Operation(R.string.parity_set_last_used_gateway, Method.POST, "/api/gateway-connections/last-used", listOf(
        Field("id", R.string.parity_f_id),
    ), hostWide = true, confidential = true),
    Operation(R.string.parity_generate_a_local_diagnostic_dump, Method.POST, "/api/ops/dump", confidential = true),
    Operation(R.string.parity_share_a_diagnostic_report, Method.POST, "/api/ops/debug-share", listOf(
        Field("consent", R.string.parity_f_consent, Input.Boolean, required = false),
        Field("redact", R.string.parity_f_redact, Input.Boolean, required = false),
        Field("lines", R.string.parity_f_lines, Input.Integer, required = false),
    ), confidential = true),
    Operation(R.string.parity_add_a_host_event_hook, Method.POST, "/api/ops/hooks", listOf(
        Field("event", R.string.parity_f_event),
        Field("command", R.string.parity_f_command),
        Field("matcher", R.string.parity_f_matcher, required = false),
        Field("timeout", R.string.parity_f_timeout, Input.Integer, required = false),
        Field("approve", R.string.parity_f_approve, Input.Boolean, required = false),
    ), confidential = true),
    Operation(R.string.parity_remove_a_host_event_hook, Method.DELETE, "/api/ops/hooks", listOf(
        Field("event", R.string.parity_f_event),
        Field("command", R.string.parity_f_command),
    ), confidential = true),
    Operation(R.string.parity_reload_environment_settings, Method.RPC, "reload.env", listOf(
        Field("session_id", R.string.parity_f_session_id, required = false),
    )),
)
