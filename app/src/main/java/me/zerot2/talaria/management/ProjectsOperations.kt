package me.zerot2.talaria.management

import me.zerot2.talaria.R

private val projectId = Field("id", R.string.native_field_project_id)
private val projectFolder = listOf(projectId, Field("path", R.string.project_folder_path))

internal val projectTree = Operation(R.string.native_project_tree, Method.RPC, "projects.tree")
internal val projectSessions = Operation(R.string.native_project_chats, Method.RPC, "projects.project_sessions", listOf(
    Field("project_id", R.string.native_field_project_id),
))
internal val moveWorkspace = Operation(R.string.native_workspace_move, Method.RPC, "session.workspace.move", listOf(
    Field("session_key", R.string.native_field_session_key),
    Field("cwd", R.string.native_field_cwd),
))

internal val projectGet = Operation(R.string.parity_project_details, Method.RPC, "projects.get", listOf(projectId))
internal val projectCreate = Operation(R.string.native_project_create, Method.RPC, "projects.create", listOf(
    Field("name", R.string.native_field_name),
    Field("folders", R.string.native_field_folders, type = Input.Lines, required = false),
    Field("primary_path", R.string.native_field_primary_path, required = false),
    Field("use", R.string.project_default_set, Input.Boolean, required = false),
))
internal val projectRename = Operation(R.string.native_project_rename, Method.RPC, "projects.update", listOf(
    Field("id", R.string.native_field_id),
    Field("name", R.string.native_field_name),
))
internal val projectAddFolder = Operation(R.string.project_folder_add, Method.RPC, "projects.add_folder", projectFolder + listOf(
    Field("label", R.string.native_field_label, required = false),
    Field("is_primary", R.string.project_primary, Input.Boolean, initial = "false"),
))
internal val projectRemoveFolder = Operation(R.string.project_folder_remove, Method.RPC, "projects.remove_folder", projectFolder)
internal val projectSetPrimary = Operation(R.string.project_folder_primary, Method.RPC, "projects.set_primary", projectFolder)
internal val projectArchive = Operation(R.string.project_archive, Method.RPC, "projects.archive", listOf(
    projectId, Field("restore", R.string.project_restore, Input.Boolean, initial = "false"),
))
internal val projectDelete = Operation(R.string.native_project_delete, Method.RPC, "projects.delete", listOf(
    Field("id", R.string.native_field_id),
))

/** Makes a project the default one, or clears the default when no ID is given. */
internal val projectSetActive = Operation(R.string.project_set_active, Method.RPC, "projects.set_active", listOf(
    Field("id", R.string.project_active_optional, required = false),
))

internal val projectsOperations = listOf(
    projectTree,
    projectSessions,
    projectCreate,
    projectRename,
    projectAddFolder,
    projectRemoveFolder,
    projectSetPrimary,
    projectArchive,
    projectSetActive,
    projectDelete,
    moveWorkspace,
)
