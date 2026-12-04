package me.zerot2.talaria.management

import me.zerot2.talaria.R

internal val delegationOperations = listOf(
    Operation(R.string.native_routing_read, Method.GET, "/api/delegation/routing"),
    Operation(R.string.native_spawn_status, Method.RPC, "delegation.status", hostWide = true),
    Operation(R.string.native_spawn_pause, Method.RPC, "delegation.pause", listOf(
        Field("paused", R.string.native_paused, type = Input.Boolean, initial = "true"),
    ), hostWide = true),
    Operation(R.string.native_routing_set, Method.PUT, "/api/delegation/backend", listOf(
        Field("backend", R.string.native_field_backend),
    )),
    Operation(R.string.native_routing_models, Method.PUT, "/api/delegation/backends/model_map", listOf(
        Field("options", R.string.native_field_options, type = Input.Records),
        Field("default", R.string.native_field_default, required = false),
    ), confidential = true),
    Operation(R.string.native_routing_profiles, Method.PUT, "/api/delegation/backends/profile_routes", listOf(
        Field("profiles", R.string.native_field_profiles, type = Input.Records),
        Field("default", R.string.native_field_default, required = false),
    )),
)
