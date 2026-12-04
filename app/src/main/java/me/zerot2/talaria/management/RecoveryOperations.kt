package me.zerot2.talaria.management

import me.zerot2.talaria.R
import kotlinx.serialization.json.*

internal val recoveryOperations = listOf(
    Operation(R.string.native_checkpoints, Method.GET, "/api/ops/checkpoints"),
    Operation(R.string.native_doctor, Method.POST, "/api/ops/doctor"),
    Operation(R.string.native_backup, Method.POST, "/api/ops/backup"),
    Operation(R.string.native_import, Method.POST, "/api/ops/import", listOf(
        Field("archive", R.string.native_field_archive),
        Field("keep_host", R.string.native_field_keep_host, type = Input.Boolean, initial = "false"),
    ), fixed = Json.parseToJsonElement("""{"force":true}""").jsonObject),
    Operation(R.string.native_prune, Method.POST, "/api/ops/checkpoints/prune"),
    Operation(R.string.native_recovery_progress, Method.GET, "/api/actions/{name}/status", listOf(
        Field("name", R.string.native_field_name),
        Field("lines", R.string.native_field_lines, type = Input.Integer, initial = "80"),
    ), hostWide = true, confidential = true),
)
