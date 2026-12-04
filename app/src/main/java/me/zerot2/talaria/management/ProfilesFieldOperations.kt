package me.zerot2.talaria.management

import me.zerot2.talaria.R

internal val profilesFieldOperations = listOf(
    Operation(R.string.review_create_a_profile_with_selected_resources, Method.POST, "/api/profiles", listOf(
        Field("name", R.string.review_field_name),
        Field("soul", R.string.review_field_soul, required = false),
        Field("clone_from", R.string.review_field_clone_from, required = false),
        Field("clone_from_default", R.string.review_field_clone_from_default, Input.Boolean, required = false),
        Field("clone_all", R.string.review_field_clone_all, Input.Boolean, required = false),
        Field("clone_channels", R.string.review_field_clone_channels, Input.Boolean, required = false),
        Field("no_skills", R.string.review_field_no_skills, Input.Boolean, required = false),
        Field("description", R.string.review_field_description, required = false),
        Field("provider", R.string.review_field_provider, required = false),
        Field("model", R.string.review_field_model, required = false),
        Field("mcp_servers", R.string.review_field_mcp_servers, Input.Array, required = false),
        Field("keep_skills", R.string.review_field_keep_skills, Input.Array, required = false),
        Field("mirror_credentials", R.string.review_field_mirror_credentials, Input.Boolean, required = false),
        Field("share_auth", R.string.review_field_share_auth, Input.Boolean, required = false),
        Field("hub_skills", R.string.review_field_hub_skills, Input.Array, required = false),
    ), hostWide = true, confidential = true),
    Operation(R.string.review_rename_a_profile, Method.PATCH, "/api/profiles/{name}", listOf(
        Field("name", R.string.review_field_name),
        Field("new_name", R.string.review_field_new_name),
    ), hostWide = true, confidential = true),
    Operation(R.string.review_switch_the_host_s_active_profile, Method.POST, "/api/profiles/active", listOf(
        Field("name", R.string.review_field_name),
    ), hostWide = true, confidential = true),
    Operation(R.string.review_configure_bot_resources_and_metadata, Method.RPC, "profiles.configure", listOf(
        Field("name", R.string.review_field_name, required = false),
        Field("ui_meta", R.string.review_field_ui_meta, Input.Object, required = false),
        Field("ui_meta_expected_revisions", R.string.review_field_ui_meta_expected_revisions, Input.Object, required = false),
        Field("soul", R.string.review_field_soul, required = false),
        Field("description", R.string.review_field_description, required = false),
        Field("model", R.string.review_field_model, required = false),
        Field("provider", R.string.review_field_provider, required = false),
        Field("confirm_expensive_model", R.string.review_field_confirm_expensive_model, Input.Boolean, required = false),
        Field("disabled_skills", R.string.review_field_disabled_skills, Input.Array, required = false),
        Field("enabled_toolsets", R.string.review_field_enabled_toolsets, Input.Array, required = false),
        Field("enabled_mcp_servers", R.string.review_field_enabled_mcp_servers, Input.Array, required = false),
    ), confidential = true),
)
