package me.zerot2.talaria.management

import me.zerot2.talaria.R

internal val additionalModelsOperations = listOf(
    Operation(R.string.parity_local_model_job_details, Method.GET, "/api/local-models/jobs/{job_id}", listOf(
        Field("job_id", R.string.parity_f_job_id),
    ), hostWide = true),
    Operation(R.string.parity_quick_start_local_model, Method.POST, "/api/local-models/quickstart", listOf(
        Field("model_id", R.string.parity_f_model_id, required = false),
    )),
    Operation(R.string.parity_recommended_provider_model, Method.GET, "/api/model/recommended-default", listOf(
        Field("provider", R.string.parity_f_provider, required = false),
    )),
    Operation(R.string.parity_ensemble_model_settings, Method.GET, "/api/model/moa"),
    Operation(R.string.parity_configure_model_ensemble, Method.PUT, "/api/model/moa", listOf(
        Field("reference_timeout", R.string.parity_f_reference_timeout, Input.Decimal, required = false),
        Field("degraded_reference_policy", R.string.parity_f_degraded_reference_policy, required = false, options = listOf("loud", "silent")),
        Field("default_preset", R.string.parity_f_default_preset, required = false),
        Field("active_preset", R.string.parity_f_active_preset, required = false),
        Field("presets", R.string.parity_f_presets, Input.Object, required = false),
        Field("reference_models", R.string.parity_f_reference_models, Input.Records, required = false),
        Field("aggregator", R.string.parity_f_aggregator, Input.Object, required = false),
        Field("reference_temperature", R.string.parity_f_reference_temperature, Input.Decimal, required = false),
        Field("aggregator_temperature", R.string.parity_f_aggregator_temperature, Input.Decimal, required = false),
        Field("fanout", R.string.parity_f_fanout, required = false),
        Field("enabled", R.string.parity_f_enabled, Input.Boolean, required = false),
    ), bodyProfile = true),
    Operation(R.string.parity_activate_custom_endpoint, Method.POST, "/api/providers/custom-endpoints/{endpoint_id}/activate", listOf(
        Field("endpoint_id", R.string.parity_f_endpoint_id),
    )),
    Operation(R.string.parity_submit_provider_sign_in_code, Method.POST, "/api/providers/oauth/{provider_id}/submit", listOf(
        Field("provider_id", R.string.parity_f_provider_id),
        Field("session_id", R.string.parity_f_session_id),
        Field("code", R.string.parity_f_code, Input.Secret),
    )),
    Operation(R.string.parity_run_a_single_model_request, Method.RPC, "llm.oneshot", listOf(
        Field("template", R.string.parity_f_template, required = false),
        Field("instructions", R.string.parity_f_instructions, required = false),
        Field("input", R.string.parity_f_input, required = false),
        Field("variables", R.string.parity_f_variables, Input.Object, required = false),
        Field("task", R.string.parity_f_task, required = false),
        Field("temperature", R.string.parity_f_temperature, Input.Decimal, required = false),
        Field("max_tokens", R.string.parity_f_max_tokens, Input.Integer, required = false),
        Field("session_id", R.string.parity_f_session_id, required = false),
    ), confidential = true),
    Operation(R.string.parity_generate_an_image, Method.RPC, "image.generate", listOf(
        Field("prompt", R.string.parity_f_prompt, required = false),
        Field("aspect_ratio", R.string.parity_f_aspect_ratio, required = false),
        Field("probe", R.string.parity_f_probe, Input.Boolean, required = false),
        Field("max_bytes", R.string.parity_f_max_bytes, Input.Integer, required = false),
    ), hostWide = true, confidential = true),
)
