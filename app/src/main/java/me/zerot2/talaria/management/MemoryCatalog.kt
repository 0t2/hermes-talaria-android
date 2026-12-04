package me.zerot2.talaria.management

import me.zerot2.talaria.R

internal val additionalMemoryOperations = listOf(
    Operation(R.string.parity_reset_profile_memory, Method.POST, "/api/memory/reset", listOf(
        Field("target", R.string.parity_f_target, required = false),
    )),
    Operation(R.string.parity_sign_in_to_a_memory_provider, Method.POST, "/api/memory/providers/{provider}/oauth/start", listOf(
        Field("provider", R.string.parity_f_provider),
    )),
    Operation(R.string.parity_memory_provider_sign_in_status, Method.GET, "/api/memory/providers/{provider}/oauth/status", listOf(
        Field("provider", R.string.parity_f_provider),
    )),
)
