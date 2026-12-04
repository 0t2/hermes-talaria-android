package me.zerot2.talaria.management

import me.zerot2.talaria.R

internal val schedulesFieldOperations = listOf(
    Operation(R.string.review_list_scheduled_jobs, Method.GET, "/api/cron/jobs", confidential = true),
    Operation(R.string.review_read_a_scheduled_job, Method.GET, "/api/cron/jobs/{job_id}", listOf(
        Field("job_id", R.string.review_field_job_id),
    ), confidential = true),
    Operation(R.string.review_browse_job_runs, Method.GET, "/api/cron/jobs/{job_id}/runs", listOf(
        Field("job_id", R.string.review_field_job_id),
        Field("limit", R.string.review_field_limit, Input.Integer, required = false),
    ), confidential = true),
    Operation(R.string.review_create_a_scheduled_job_with_options, Method.POST, "/api/cron/jobs", listOf(
        Field("paused", R.string.review_field_paused, Input.Boolean, required = false),
        Field("paused_reason", R.string.review_field_paused_reason, required = false),
        Field("prompt", R.string.review_field_prompt, required = false),
        Field("schedule", R.string.review_field_schedule),
        Field("name", R.string.review_field_name, required = false),
        Field("deliver", R.string.review_field_deliver, required = false),
        Field("repeat", R.string.review_field_repeat, required = false),
        Field("skills", R.string.review_field_skills, Input.Array, required = false),
        Field("model", R.string.review_field_model, required = false),
        Field("provider", R.string.review_field_provider, required = false),
        Field("base_url", R.string.review_field_base_url, required = false),
        Field("script", R.string.review_field_script, required = false),
        Field("context_from", R.string.review_field_context_from, Input.JsonValue, required = false),
        Field("enabled_toolsets", R.string.review_field_enabled_toolsets, Input.Array, required = false),
        Field("workdir", R.string.review_field_workdir, required = false),
        Field("no_agent", R.string.review_field_no_agent, Input.Boolean, required = false),
        Field("timezone", R.string.review_field_timezone, required = false),
        Field("grace_minutes", R.string.review_field_grace_minutes, required = false),
        Field("catch_up", R.string.review_field_catch_up, Input.Boolean, required = false),
        Field("wrap_response", R.string.review_field_wrap_response, Input.Boolean, required = false),
    ), confidential = true),
    Operation(R.string.review_update_job_fields, Method.PUT, "/api/cron/jobs/{job_id}", listOf(
        Field("job_id", R.string.review_field_job_id),
        Field("updates", R.string.review_field_updates, Input.Object),
    ), confidential = true),
)
