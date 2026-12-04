package me.zerot2.talaria.management

import me.zerot2.talaria.R

internal val additionalLearningOperations = listOf(
    Operation(R.string.parity_curator_status, Method.GET, "/api/curator"),
    Operation(R.string.parity_pause_or_resume_curator, Method.PUT, "/api/curator/paused", listOf(
        Field("paused", R.string.parity_f_paused, Input.Boolean),
    )),
    Operation(R.string.parity_run_curator, Method.POST, "/api/curator/run"),
    Operation(R.string.parity_learning_graph, Method.GET, "/api/learning/graph"),
    Operation(R.string.parity_learning_entry, Method.GET, "/api/learning/node", listOf(
        Field("id", R.string.parity_f_id),
    )),
    Operation(R.string.parity_edit_learning_entry, Method.PUT, "/api/learning/node", listOf(
        Field("id", R.string.parity_f_id),
        Field("content", R.string.parity_f_content),
    ), bodyProfile = true),
    Operation(R.string.parity_delete_learning_entry, Method.DELETE, "/api/learning/node", listOf(
        Field("id", R.string.parity_f_id),
    ), bodyProfile = true),
    Operation(R.string.parity_learning_frames, Method.RPC, "learning.frames", listOf(
        Field("cols", R.string.parity_f_cols, Input.Integer, required = false),
        Field("rows", R.string.parity_f_rows, Input.Integer, required = false),
        Field("frames", R.string.parity_f_frames, Input.Integer, required = false),
    ), hostWide = true),
    Operation(R.string.parity_learning_frame_details, Method.RPC, "learning.detail", listOf(
        Field("id", R.string.parity_f_id, required = false),
    ), hostWide = true),
)
