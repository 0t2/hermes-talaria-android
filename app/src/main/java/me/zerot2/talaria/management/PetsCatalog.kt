package me.zerot2.talaria.management

import me.zerot2.talaria.R

internal val additionalPetsOperations = listOf(
    Operation(R.string.parity_companion_gallery, Method.RPC, "pet.gallery", listOf(
        Field("localOnly", R.string.parity_f_local_only, Input.Boolean, required = false),
    )),
    Operation(R.string.parity_current_companion_details, Method.RPC, "pet.info.meta"),
    Operation(R.string.parity_choose_companion, Method.RPC, "pet.select", listOf(
        Field("slug", R.string.parity_f_slug),
    )),
    Operation(R.string.parity_rename_companion, Method.RPC, "pet.rename", listOf(
        Field("slug", R.string.parity_f_slug),
        Field("name", R.string.parity_f_name),
    )),
    Operation(R.string.parity_hide_companion, Method.RPC, "pet.disable"),
    Operation(R.string.parity_remove_companion, Method.RPC, "pet.remove", listOf(
        Field("slug", R.string.parity_f_slug),
    )),
    Operation(R.string.parity_companion_size, Method.RPC, "pet.scale", listOf(
        Field("scale", R.string.parity_f_scale, Input.Decimal, required = false),
    )),
    Operation(R.string.parity_generate_companion, Method.RPC, "pet.generate", listOf(
        Field("prompt", R.string.parity_f_prompt, required = false),
        Field("referenceImage", R.string.parity_f_reference_image, required = false),
        Field("count", R.string.parity_f_count, Input.Integer, required = false),
        Field("style", R.string.parity_f_style, required = false),
        Field("provider", R.string.parity_f_provider, required = false),
    )),
    Operation(R.string.parity_companion_generation_progress, Method.RPC, "pet.generate.status"),
    Operation(R.string.parity_cancel_companion_generation, Method.RPC, "pet.cancel", listOf(
        Field("token", R.string.parity_f_token, required = false),
    )),
    Operation(R.string.parity_hatch_companion, Method.RPC, "pet.hatch", listOf(
        Field("token", R.string.parity_f_token),
        Field("name", R.string.parity_f_name),
        Field("cancelToken", R.string.parity_f_cancel_token, required = false),
        Field("index", R.string.parity_f_index, Input.Integer, required = false),
        Field("description", R.string.parity_f_description, required = false),
        Field("prompt", R.string.parity_f_prompt, required = false),
        Field("style", R.string.parity_f_style, required = false),
        Field("provider", R.string.parity_f_provider, required = false),
    )),
    Operation(R.string.parity_preview_companion, Method.RPC, "pet.thumb", listOf(
        Field("slug", R.string.parity_f_slug),
        Field("url", R.string.parity_f_url, required = false),
    )),
    Operation(R.string.parity_export_companion_archive, Method.RPC, "pet.export", listOf(
        Field("slug", R.string.parity_f_slug),
    )),
    Operation(R.string.parity_play_current_companion_animation, Method.RPC, "pet.info", listOf(
        Field("knownRevision", R.string.parity_f_known_revision, required = false),
    )),
)
