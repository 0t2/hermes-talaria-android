package me.zerot2.talaria.management

import androidx.annotation.StringRes
import me.zerot2.talaria.R

/** The groups of the management index, in the order they are shown: everyday work first, the host's upkeep last. */
internal enum class ManagementGroup(@StringRes val label: Int) {
    Work(R.string.manage_group_work),
    Agent(R.string.manage_group_agent),
    Bots(R.string.manage_group_bots),
    Host(R.string.manage_group_host),
}

/** @param about one line on what the area holds, shown under its name in the index */
internal enum class ManagementArea(@StringRes val label: Int, @StringRes val about: Int, val group: ManagementGroup, val operations: List<Operation>) {
    Git(R.string.git_workspace, R.string.manage_about_git, ManagementGroup.Work, gitOperations + additionalGitOperations),
    Projects(R.string.native_projects, R.string.manage_about_projects, ManagementGroup.Work, projectsOperations + additionalProjectsOperations),
    Delegation(R.string.native_delegation, R.string.manage_about_delegation, ManagementGroup.Agent, delegationOperations + additionalDelegationOperations),
    Boards(R.string.native_boards, R.string.manage_about_boards, ManagementGroup.Work, boardsOperations + additionalBoardsOperations + boardsFieldOperations),
    Plugins(R.string.native_plugins, R.string.manage_about_plugins, ManagementGroup.Agent, pluginsOperations + additionalPluginsOperations + pluginsFieldOperations),
    Connections(R.string.native_connections, R.string.manage_about_connections, ManagementGroup.Agent, connectionsOperations + additionalConnectionsOperations + connectionsFieldOperations),
    Gateway(R.string.native_gateway, R.string.manage_about_gateway, ManagementGroup.Host, gatewayOperations + additionalGatewayOperations),
    Memory(R.string.native_memory, R.string.manage_about_memory, ManagementGroup.Agent, memoryOperations + additionalMemoryOperations),
    Display(R.string.native_display, R.string.manage_about_display, ManagementGroup.Bots, listOf(
        Operation(R.string.native_display_status, Method.RPC, "display.status"),
        Operation(R.string.native_display_start, Method.RPC, "display.start"),
        Operation(R.string.native_display_stop, Method.RPC, "display.stop"),
    ) + additionalDisplayOperations),
    Models(R.string.native_models, R.string.manage_about_models, ManagementGroup.Agent, modelsOperations + additionalModelsOperations + modelsFieldOperations),
    Messaging(R.string.native_messaging, R.string.manage_about_messaging, ManagementGroup.Host, messagingOperations),
    Rooms(R.string.parity_rooms, R.string.manage_about_rooms, ManagementGroup.Bots, additionalRoomsOperations),
    Library(R.string.parity_library, R.string.manage_about_library, ManagementGroup.Work, additionalLibraryOperations + libraryFieldOperations),
    Learning(R.string.parity_learning, R.string.manage_about_learning, ManagementGroup.Agent, additionalLearningOperations),
    Pairing(R.string.parity_pairing, R.string.manage_about_pairing, ManagementGroup.Host, additionalPairingOperations),
    Profiles(R.string.parity_profiles, R.string.manage_about_profiles, ManagementGroup.Bots, additionalProfilesOperations + profilesFieldOperations),
    Pets(R.string.parity_pets, R.string.manage_about_pets, ManagementGroup.Bots, additionalPetsOperations),
    Schedules(R.string.review_schedules, R.string.manage_about_schedules, ManagementGroup.Work, schedulesFieldOperations),
    Recovery(R.string.native_recovery, R.string.manage_about_recovery, ManagementGroup.Host, recoveryOperations),
}
