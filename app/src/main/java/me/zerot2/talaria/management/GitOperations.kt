package me.zerot2.talaria.management

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import me.zerot2.talaria.R

private val repository = Field("path", R.string.git_repository_path)
private val trackedFile = listOf(repository, Field("file", R.string.git_file_path))

internal val gitOperations = listOf(
    Operation(R.string.git_status, Method.GET, "/api/git/status", listOf(repository), hostWide = true),
    Operation(R.string.git_diff, Method.GET, "/api/git/file-diff", trackedFile, hostWide = true),
    Operation(R.string.git_stage, Method.POST, "/api/git/review/stage", trackedFile, hostWide = true),
    Operation(R.string.git_commit, Method.POST, "/api/git/review/commit", listOf(
        repository, Field("message", R.string.git_commit_message),
    ), hostWide = true, fixed = buildJsonObject { put("push", false) }),
)
