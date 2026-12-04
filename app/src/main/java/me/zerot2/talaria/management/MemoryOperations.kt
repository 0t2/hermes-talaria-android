package me.zerot2.talaria.management

import me.zerot2.talaria.R

internal val memoryOperations = listOf(
    Operation(R.string.native_memory_status, Method.GET, "/api/memory"),
    Operation(R.string.native_memory_select, Method.PUT, "/api/memory/provider", listOf(
        Field("provider", R.string.native_field_provider),
    )),
    Operation(R.string.native_memory_config, Method.GET, "/api/memory/providers/{name}/config", listOf(
        Field("name", R.string.native_field_name),
    ), confidential = true),
    Operation(R.string.native_memory_setup, Method.POST, "/api/memory/providers/{name}/setup", listOf(
        Field("name", R.string.native_field_name),
        Field("values", R.string.native_field_values, type = Input.SecretProperties, required = false),
    ), confidential = true),
    Operation(R.string.native_memory_write, Method.PUT, "/api/memory/providers/{name}/config", listOf(
        Field("name", R.string.native_field_name),
        Field("values", R.string.native_field_values, type = Input.SecretProperties),
    ), confidential = true),
)
