package me.zerot2.talaria.management

import me.zerot2.talaria.R

internal val modelsFieldOperations = listOf(
    Operation(R.string.review_filter_available_model_options, Method.GET, "/api/model/options", listOf(
        Field("refresh", R.string.review_field_refresh, Input.Boolean, required = false),
        Field("include_unconfigured", R.string.review_field_include_unconfigured, Input.Boolean, required = false),
        Field("explicit_only", R.string.review_field_explicit_only, Input.Boolean, required = false),
    ), confidential = true),
    Operation(R.string.review_apply_model_and_reasoning_options, Method.POST, "/api/model/set", listOf(
        Field("scope", R.string.review_field_scope),
        Field("provider", R.string.review_field_provider),
        Field("model", R.string.review_field_model),
        Field("task", R.string.review_field_task, required = false),
        Field("reasoning_effort", R.string.review_field_reasoning_effort, required = false),
        Field("base_url", R.string.review_field_base_url, required = false),
        Field("api_key", R.string.review_field_api_key, Input.Secret, required = false),
        Field("confirm_expensive_model", R.string.review_field_confirm_expensive_model, Input.Boolean, required = false),
    ), bodyProfile = true, confidential = true),
    Operation(R.string.review_configure_a_custom_model_endpoint, Method.POST, "/api/providers/custom-endpoints", listOf(
        Field("id", R.string.review_field_id, required = false),
        Field("name", R.string.review_field_name),
        Field("base_url", R.string.review_field_base_url),
        Field("model", R.string.review_field_model),
        Field("api_key", R.string.review_field_api_key, Input.Secret, required = false),
        Field("api_mode", R.string.review_field_api_mode, required = false),
        Field("context_length", R.string.review_field_context_length, Input.Integer, required = false),
        Field("discover_models", R.string.review_field_discover_models, Input.Boolean, required = false),
        Field("make_default", R.string.review_field_make_default, Input.Boolean, required = false),
        Field("models", R.string.review_field_models, Input.Array, required = false),
        Field("model_details", R.string.review_field_model_details, Input.Array, required = false),
    ), confidential = true),
    Operation(R.string.review_validate_endpoint_options, Method.POST, "/api/providers/custom-endpoints/validate", listOf(
        Field("id", R.string.review_field_id, required = false),
        Field("name", R.string.review_field_name),
        Field("base_url", R.string.review_field_base_url),
        Field("model", R.string.review_field_model),
        Field("api_key", R.string.review_field_api_key, Input.Secret, required = false),
        Field("api_mode", R.string.review_field_api_mode, required = false),
        Field("context_length", R.string.review_field_context_length, Input.Integer, required = false),
        Field("discover_models", R.string.review_field_discover_models, Input.Boolean, required = false),
        Field("make_default", R.string.review_field_make_default, Input.Boolean, required = false),
        Field("models", R.string.review_field_models, Input.Array, required = false),
        Field("model_details", R.string.review_field_model_details, Input.Array, required = false),
    ), hostWide = true, confidential = true),
    Operation(R.string.review_read_this_profile_s_credential_pool, Method.GET, "/api/credentials/pool", confidential = true),
    Operation(R.string.review_add_a_credential_to_this_profile, Method.POST, "/api/credentials/pool", listOf(
        Field("provider", R.string.review_field_provider),
        Field("api_key", R.string.review_field_api_key, Input.Secret),
        Field("label", R.string.review_field_label, required = false),
    ), confidential = true),
    Operation(R.string.review_remove_a_credential_by_index, Method.DELETE, "/api/credentials/pool/{provider}/{index}", listOf(
        Field("provider", R.string.review_field_provider),
        Field("index", R.string.review_field_index, Input.Integer),
    ), confidential = true),
    Operation(R.string.review_validate_a_provider_credential, Method.POST, "/api/providers/validate", listOf(
        Field("key", R.string.review_field_key),
        Field("value", R.string.review_field_value, Input.Secret),
        Field("api_key", R.string.review_field_api_key, Input.Secret, required = false),
        Field("provider_setup", R.string.review_field_provider_setup, Input.Boolean, required = false),
    ), bodyProfile = true, confidential = true),
)
