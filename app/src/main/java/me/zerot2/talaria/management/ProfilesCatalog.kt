package me.zerot2.talaria.management

import me.zerot2.talaria.R

internal val additionalProfilesOperations = listOf(
    Operation(R.string.parity_profile_details, Method.RPC, "profiles.describe", listOf(
        Field("name", R.string.parity_f_name, required = false),
    ), confidential = true),
    Operation(R.string.parity_edit_profile_description, Method.PUT, "/api/profiles/{name}/description", listOf(
        Field("name", R.string.parity_f_name),
        Field("description", R.string.parity_f_description, required = false),
    ), hostWide = true, confidential = true),
    Operation(R.string.parity_set_profile_model, Method.PUT, "/api/profiles/{name}/model", listOf(
        Field("name", R.string.parity_f_name),
        Field("provider", R.string.parity_f_provider),
        Field("model", R.string.parity_f_model),
    ), hostWide = true, confidential = true),
    Operation(R.string.parity_generate_profile_description, Method.POST, "/api/profiles/{name}/describe-auto", listOf(
        Field("name", R.string.parity_f_name),
        Field("overwrite", R.string.parity_f_overwrite, Input.Boolean, required = false),
    ), hostWide = true, confidential = true),
    Operation(R.string.parity_configuration_fields, Method.GET, "/api/config/schema", confidential = true),
    Operation(R.string.parity_configuration_defaults, Method.GET, "/api/config/defaults", hostWide = true, confidential = true),
    Operation(R.string.parity_export_a_profile_archive_on_the_host, Method.POST, "/api/profiles/{name}/export", listOf(
        Field("name", R.string.parity_f_name),
        Field("extra_files", R.string.parity_f_extra_files, Input.Object, required = false),
        Field("output", R.string.parity_f_output, required = false),
    ), hostWide = true, confidential = true),
    Operation(R.string.parity_import_a_profile_archive_from_the_host, Method.POST, "/api/profiles/import", listOf(
        Field("archive", R.string.parity_f_archive),
        Field("name", R.string.parity_f_name, required = false),
    ), hostWide = true, confidential = true),
    Operation(R.string.parity_view_effective_configuration, Method.GET, "/api/config", listOf(
        Field("include_defaults", R.string.parity_f_include_defaults, Input.Boolean, required = false),
    ), confidential = true),
    Operation(R.string.parity_update_configuration_keys, Method.PUT, "/api/config", listOf(
        Field("preserve_language", R.string.parity_f_preserve_language, Input.Boolean, required = false, query = true),
        Field("config", R.string.parity_f_config, Input.Object),
    ), bodyProfile = true, confidential = true),
    Operation(R.string.parity_read_configuration_yaml, Method.GET, "/api/config/raw", confidential = true),
    Operation(R.string.parity_replace_configuration_yaml, Method.PUT, "/api/config/raw", listOf(
        Field("yaml_text", R.string.parity_f_yaml_text),
    ), bodyProfile = true, confidential = true),
    Operation(R.string.parity_set_or_clear_profile_avatar, Method.RPC, "profiles.set_asset", listOf(
        Field("name", R.string.parity_f_name, required = false),
        Field("asset", R.string.parity_f_asset, required = false, options = listOf("avatar")),
        Field("data", R.string.parity_f_data, required = false),
        Field("clear", R.string.parity_f_clear, Input.Boolean, required = false),
    ), confidential = true),
    Operation(R.string.parity_profile_setup_instructions, Method.GET, "/api/profiles/{name}/setup-command", listOf(
        Field("name", R.string.parity_f_name),
    ), hostWide = true, confidential = true),
    Operation(R.string.parity_onboarding_status, Method.RPC, "onboarding.state", listOf(
        Field("assume_fresh", R.string.parity_f_assume_fresh, Input.Boolean, required = false),
    ), hostWide = true, confidential = true),
    Operation(R.string.parity_start_onboarding_chat, Method.RPC, "onboarding.start", listOf(
        Field("rerun", R.string.parity_f_rerun, Input.Boolean, required = false),
        Field("fresh_launch", R.string.parity_f_fresh_launch, Input.Boolean, required = false),
        Field("assume_fresh", R.string.parity_f_assume_fresh, Input.Boolean, required = false),
        Field("facts_source", R.string.parity_f_facts_source, required = false, options = listOf("local", "remote")),
        Field("locale", R.string.parity_f_locale, required = false),
    ), hostWide = true, confidential = true),
    Operation(R.string.parity_skip_onboarding_chat, Method.RPC, "onboarding.skip", listOf(
        Field("session_id", R.string.parity_f_session_id),
    ), confidential = true),
)
