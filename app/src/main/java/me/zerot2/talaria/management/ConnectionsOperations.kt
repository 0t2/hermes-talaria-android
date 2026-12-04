package me.zerot2.talaria.management

import me.zerot2.talaria.R
import kotlinx.serialization.json.*

internal val connectionsOperations = listOf(
    Operation(R.string.native_connector_catalog, Method.RPC, "connectors.catalog"),
    Operation(R.string.native_policy, Method.RPC, "connectors.policy.get"),
    Operation(R.string.native_policy_access, Method.RPC, "connectors.policy.set", listOf(
        Field("expected_revision", R.string.native_member_revision),
        Field("connector", R.string.native_connector_id, group = "change"),
        Field("enabled", R.string.native_field_enabled, type = Input.Boolean, initial = "true", group = "change"),
    ), fixed = buildJsonObject { putJsonObject("change") { put("type", "connector") } }),
    Operation(R.string.native_policy_tools, Method.RPC, "connectors.policy.set", listOf(
        Field("expected_revision", R.string.native_member_revision),
        Field("connector", R.string.native_connector_id, group = "change"),
        Field("disabled_tools", R.string.native_disabled_tools, type = Input.Lines, required = false, group = "change"),
    ), fixed = buildJsonObject { putJsonObject("change") { put("type", "tools"); putJsonArray("disabled_tools") {} } }),
    Operation(R.string.native_connector_accounts, Method.RPC, "connectors.accounts"),
    Operation(R.string.native_connector_connect, Method.RPC, "connectors.connect", listOf(
        Field("connectors", R.string.native_field_connectors, type = Input.Lines),
        Field("connection_id", R.string.native_field_connection_id, required = false),
        Field("reconnect", R.string.native_field_reconnect, type = Input.Boolean, initial = "false"),
        Field("alias", R.string.native_field_alias, required = false),
    ), fixed = Json.parseToJsonElement("""{"owner":{"type":"account"}}""").jsonObject, confidential = true),
    Operation(R.string.native_connector_status, Method.RPC, "connectors.operation.status", listOf(
        Field("op_id", R.string.native_field_op_id),
    ), fixed = Json.parseToJsonElement("""{"owner":{"type":"account"}}""").jsonObject, confidential = true),
    Operation(R.string.native_connector_resume, Method.RPC, "connectors.operation.wake", listOf(
        Field("op_id", R.string.native_field_op_id),
    ), fixed = Json.parseToJsonElement("""{"owner":{"type":"account"}}""").jsonObject, confidential = true),
    Operation(R.string.native_connector_finish, Method.RPC, "connection.respond", listOf(
        Field("op_id", R.string.native_field_op_id),
    ), fixed = Json.parseToJsonElement("""{"owner":{"type":"account"},"result":{"targets":[],"settled_by":"continue"}}""").jsonObject, confidential = true),
    Operation(R.string.native_connector_rename, Method.RPC, "connectors.accounts.rename", listOf(
        Field("connection_id", R.string.native_field_connection_id),
        Field("alias", R.string.native_field_alias),
    )),
    Operation(R.string.native_connector_remove, Method.RPC, "connectors.accounts.remove", listOf(
        Field("connection_id", R.string.native_field_connection_id),
    )),
    Operation(R.string.native_vault_list, Method.RPC, "vault.list", confidential = true),
    Operation(R.string.native_vault_sources, Method.RPC, "vault.sources", confidential = true),
    Operation(R.string.native_vault_enable, Method.RPC, "vault.source.set", listOf(
        Field("name", R.string.native_field_name),
        Field("enabled", R.string.native_field_enabled, type = Input.Boolean, initial = "true"),
    ), confidential = true),
    Operation(R.string.native_vault_unlock, Method.RPC, "vault.unlock", listOf(
        Field("name", R.string.native_field_name),
        Field("password", R.string.native_field_password, type = Input.Secret),
    ), confidential = true),
    Operation(R.string.native_vault_lock, Method.RPC, "vault.lock", listOf(
        Field("name", R.string.native_field_name),
    ), confidential = true),
    Operation(R.string.native_vault_add, Method.RPC, "vault.add", listOf(
        Field("kind", R.string.native_field_kind, initial = "login", options = listOf("login", "payment", "address")),
        Field("label", R.string.native_field_label),
        Field("origin", R.string.native_field_origin, required = false),
        Field("secret", R.string.native_field_secret, type = Input.SecretProperties),
    ), confidential = true),
    Operation(R.string.native_vault_remove, Method.RPC, "vault.remove", listOf(
        Field("id", R.string.native_field_id),
    ), confidential = true),
)
