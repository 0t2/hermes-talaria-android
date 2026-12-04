package me.zerot2.talaria.management

import me.zerot2.talaria.R

internal val connectionsFieldOperations = listOf(
    Operation(R.string.review_install_a_catalog_server_with_options, Method.POST, "/api/mcp/catalog/install", listOf(
        Field("name", R.string.review_field_name),
        Field("env", R.string.review_field_env, Input.SecretObject, required = false),
        Field("enable", R.string.review_field_enable, Input.Boolean, required = false),
    ), bodyProfile = true, confidential = true),
    Operation(R.string.review_add_an_authenticated_mcp_server, Method.POST, "/api/mcp/servers", listOf(
        Field("name", R.string.review_field_name),
        Field("url", R.string.review_field_url, required = false),
        Field("command", R.string.review_field_command, required = false),
        Field("args", R.string.review_field_args, Input.Array, required = false),
        Field("env", R.string.review_field_env, Input.SecretObject, required = false),
        Field("auth", R.string.review_field_auth, required = false),
        Field("bearer_token", R.string.review_field_bearer_token, Input.Secret, required = false),
    ), bodyProfile = true, confidential = true),
    Operation(R.string.review_replace_this_profile_s_mcp_server_map, Method.PUT, "/api/mcp/servers", listOf(
        Field("servers", R.string.review_field_servers, Input.SecretObject),
    ), bodyProfile = true, confidential = true),
)
