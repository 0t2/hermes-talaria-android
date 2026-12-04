package me.zerot2.talaria.management

import me.zerot2.talaria.R

internal val modelsOperations = listOf(
    Operation(R.string.native_local_status, Method.GET, "/api/local-models/status", hostWide = true),
    Operation(R.string.native_local_hardware, Method.GET, "/api/local-models/hardware", hostWide = true),
    Operation(R.string.native_local_catalog, Method.GET, "/api/local-models/catalog", hostWide = true),
    Operation(R.string.model_search, Method.GET, "/api/local-models/search", listOf(
        Field("q", R.string.model_search_term),
    ), hostWide = true),
    Operation(R.string.model_files, Method.GET, "/api/local-models/search/files", listOf(
        Field("repo", R.string.model_repository),
    ), hostWide = true),
    Operation(R.string.model_download_selected, Method.POST, "/api/local-models/download-browsed", listOf(
        Field("repo", R.string.model_repository), Field("paths", R.string.model_paths, Input.Lines),
    ), hostWide = true),
    Operation(R.string.model_sideload, Method.POST, "/api/local-models/sideload", listOf(
        Field("path", R.string.model_host_path),
    ), hostWide = true),
    Operation(R.string.native_local_runtime, Method.POST, "/api/local-models/runtime/install", listOf(
        Field("backend", R.string.native_field_backend, required = false),
    )),
    Operation(R.string.native_local_download, Method.POST, "/api/local-models/download", listOf(
        Field("model_id", R.string.native_field_model_id),
    ), hostWide = true),
    Operation(R.string.native_local_jobs, Method.GET, "/api/local-models/jobs", hostWide = true),
    Operation(R.string.native_local_pause, Method.POST, "/api/local-models/download/pause", listOf(
        Field("job_id", R.string.native_field_job_id),
    ), hostWide = true),
    Operation(R.string.native_local_resume, Method.POST, "/api/local-models/download/resume", listOf(
        Field("job_id", R.string.native_field_job_id),
    ), hostWide = true),
    Operation(R.string.native_local_server, Method.POST, "/api/local-models/server", listOf(
        Field("action", R.string.native_field_action, initial = "start", options = listOf("start", "stop")),
    ), hostWide = true),
    Operation(R.string.native_local_activate, Method.POST, "/api/local-models/activate", listOf(
        Field("model_id", R.string.native_field_model_id),
    )),
    Operation(R.string.native_local_eject, Method.POST, "/api/local-models/eject", listOf(
        Field("model_id", R.string.native_field_model_id),
    ), hostWide = true),
    Operation(R.string.native_local_delete, Method.DELETE, "/api/local-models/models/{model_id}", listOf(
        Field("model_id", R.string.native_field_model_id),
    ), hostWide = true),
)
