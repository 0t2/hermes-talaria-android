package me.zerot2.talaria.management

import me.zerot2.talaria.R

internal val additionalGitOperations = listOf(
    Operation(R.string.parity_github_sign_in_status, Method.GET, "/api/git/gh-auth", listOf(
        Field("refresh", R.string.parity_f_refresh, Input.Boolean, required = false),
    ), hostWide = true),
    Operation(R.string.parity_list_worktrees, Method.GET, "/api/git/worktrees", listOf(
        Field("path", R.string.parity_f_path),
    ), hostWide = true),
    Operation(R.string.parity_local_branches, Method.GET, "/api/git/branches", listOf(
        Field("path", R.string.parity_f_path),
    ), hostWide = true),
    Operation(R.string.parity_comparison_branches, Method.GET, "/api/git/base-branches", listOf(
        Field("path", R.string.parity_f_path),
    ), hostWide = true),
    Operation(R.string.parity_changed_files_for_review, Method.GET, "/api/git/review/list", listOf(
        Field("path", R.string.parity_f_path),
        Field("scope", R.string.parity_f_scope, required = false),
        Field("base", R.string.parity_f_base, required = false),
    ), hostWide = true),
    Operation(R.string.parity_compare_staged_or_branch_changes, Method.GET, "/api/git/review/diff", listOf(
        Field("path", R.string.parity_f_path),
        Field("file", R.string.parity_f_file),
        Field("scope", R.string.parity_f_scope, required = false),
        Field("base", R.string.parity_f_base, required = false),
        Field("staged", R.string.parity_f_staged, Input.Boolean, required = false),
    ), hostWide = true),
    Operation(R.string.parity_commit_context, Method.GET, "/api/git/review/commit-context", listOf(
        Field("path", R.string.parity_f_path),
    ), hostWide = true),
    Operation(R.string.parity_resolve_git_reference, Method.GET, "/api/git/review/rev-parse", listOf(
        Field("path", R.string.parity_f_path),
        Field("ref", R.string.parity_f_ref, required = false),
    ), hostWide = true),
    Operation(R.string.parity_publish_status, Method.GET, "/api/git/review/ship-info", listOf(
        Field("path", R.string.parity_f_path),
    ), hostWide = true),
    Operation(R.string.parity_find_pull_requests, Method.POST, "/api/git/review/pr-list", listOf(
        Field("path", R.string.parity_f_path),
        Field("branches", R.string.parity_f_branches, Input.Lines, required = false),
        Field("numbers", R.string.parity_f_numbers, Input.Integers, required = false),
    ), hostWide = true),
    Operation(R.string.parity_unstage_changes, Method.POST, "/api/git/review/unstage", listOf(
        Field("path", R.string.parity_f_path),
        Field("file", R.string.parity_f_file),
    ), hostWide = true),
    Operation(R.string.parity_discard_file_changes, Method.POST, "/api/git/review/revert", listOf(
        Field("path", R.string.parity_f_path),
        Field("file", R.string.parity_f_file),
    ), hostWide = true),
    Operation(R.string.parity_push_branch_to_its_remote, Method.POST, "/api/git/review/push", listOf(
        Field("path", R.string.parity_f_path),
    ), hostWide = true),
    Operation(R.string.parity_create_pull_request, Method.POST, "/api/git/review/create-pr", listOf(
        Field("path", R.string.parity_f_path),
    ), hostWide = true),
    Operation(R.string.parity_add_worktree, Method.POST, "/api/git/worktree/add", listOf(
        Field("path", R.string.parity_f_path),
        Field("name", R.string.parity_f_name, required = false),
        Field("branch", R.string.parity_f_branch, required = false),
        Field("base", R.string.parity_f_base, required = false),
        Field("existingBranch", R.string.parity_f_existing_branch, required = false),
    ), hostWide = true),
    Operation(R.string.parity_remove_worktree, Method.POST, "/api/git/worktree/remove", listOf(
        Field("path", R.string.parity_f_path),
        Field("worktreePath", R.string.parity_f_worktree_path),
        Field("force", R.string.parity_f_force, Input.Boolean, required = false),
    ), hostWide = true),
    Operation(R.string.parity_switch_branch, Method.POST, "/api/git/branch/switch", listOf(
        Field("path", R.string.parity_f_path),
        Field("branch", R.string.parity_f_branch),
    ), hostWide = true),
    Operation(R.string.parity_find_repository_root, Method.GET, "/api/fs/git-root", listOf(
        Field("path", R.string.parity_f_path),
    )),
)
