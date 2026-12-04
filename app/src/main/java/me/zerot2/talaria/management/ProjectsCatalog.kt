package me.zerot2.talaria.management

import me.zerot2.talaria.R

internal val additionalProjectsOperations = listOf(
    Operation(R.string.parity_project_details, Method.RPC, "projects.get", listOf(
        Field("id", R.string.parity_f_id),
    )),
    Operation(R.string.parity_list_projects_and_active_selection, Method.RPC, "projects.list"),
    Operation(R.string.parity_find_project_by_directory, Method.RPC, "projects.for_cwd", listOf(
        Field("cwd", R.string.parity_f_cwd, required = false),
    )),
    Operation(R.string.parity_discover_project_repositories, Method.RPC, "projects.discover_repos", listOf(
        Field("scan", R.string.parity_f_scan, Input.Boolean, required = false),
    )),
    Operation(R.string.parity_save_discovered_repositories, Method.RPC, "projects.record_repos", listOf(
        Field("repos", R.string.parity_f_repos, Input.Array, required = false),
        Field("discovery_policy", R.string.parity_f_discovery_policy, Input.Object, required = false),
    )),
    Operation(R.string.parity_project_facts, Method.RPC, "project.facts", listOf(
        Field("cwd", R.string.parity_f_cwd, required = false),
    )),
    Operation(R.string.parity_cross_profile_project_tree, Method.GET, "/api/profiles/projects/tree", listOf(
        Field("preview_limit", R.string.parity_f_preview_limit, Input.Integer, required = false),
        Field("session_limit", R.string.parity_f_session_limit, Input.Integer, required = false),
    )),
)
