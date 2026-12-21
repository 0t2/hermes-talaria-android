package me.zerot2.talaria.ui

import kotlinx.serialization.Serializable

/** @param into the saved dashboard to sign in to again; null to add one */
@Serializable
internal data class SignInRoute(val into: String? = null)

@Serializable
internal data object DashboardsRoute

@Serializable
internal data object ChatsRoute

@Serializable
internal data class CombinedChatsRoute(
    val dashboardId: String? = null,
    val account: String? = null,
    val profile: String? = null,
    val words: String = "",
)

/**
 * [sessionId] is null for a chat that does not exist yet. [profile] is set for a chat that belongs
 * to a named Hermes profile whatever profile is in use: a bot's own chat.
 */
@Serializable
internal data class TranscriptRoute(
    val sessionId: String?,
    val title: String,
    val profile: String? = null,
    /** The token of content waiting in the Inbox for this chat's message field. */
    val incoming: String? = null,
    /** Tells one request for a new chat from the next: each gets a chat of its own. */
    val fresh: String? = null,
    val cwd: String? = null,
    /** Profile that owns an explicitly chosen workspace; empty selects the dashboard default. */
    val workspaceOwner: String? = null,
    /** Legacy argument retained for saved navigation back stacks. */
    val avatarOrigin: String? = null,
    /** A combined-inbox chat stays with the dashboard and account that listed it. */
    val dashboardId: String? = null,
    val dashboardAccount: String? = null,
    /** Exact item key from the local pinned replies of this chat. */
    val pinnedReply: String? = null,
    val findQuery: String? = null,
)

@Serializable
internal data class WorkspaceRoute(
    val profile: String?,
    val start: String? = null,
    /** Starts in [start] at once, unless it is gone. Without it, and without [pick], the default project's folder. */
    val useFixed: Boolean = false,
    /** Only picks a folder, for the new chat underneath, which starts over in it. */
    val pick: Boolean = false,
    val incoming: String? = null,
    val inPlace: Boolean = false,
)

@Serializable
internal data class MoveChatRoute(val profile: String?, val chatId: String)

/** Picks the folder for the project sheet over the chat list. */
@Serializable
internal data class ProjectFolderRoute(val profile: String?)

@Serializable
internal data object BotsRoute

@Serializable internal data object FilesHomeRoute
@Serializable internal data object InboxHomeRoute
@Serializable internal data object RoutinesHomeRoute

@Serializable
internal data class GroupRoute(val roomId: String, val name: String)

@Serializable
internal data object NewGroupRoute

@Serializable
internal data object AccountRoute

/** The Voice screen: talking to one bot out loud, opened from its chat. */
@Serializable
internal data object VoiceRoute

/** The minimal interface's home: one bot's or one group's conversation, with no tabs. */
@Serializable
internal data object MinimalRoute

/** One page of the Settings tab; [page] names a `SettingsPage`. */
@Serializable
internal data class SettingsPageRoute(val page: String, val target: String? = null)

@Serializable
internal data class EnvironmentSettingsRoute(val dashboardId: String, val profile: String)

/** The third-party components the app is built with, under Settings → About. */
@Serializable
internal data object OpenSourceLicencesRoute

/** One of them, with its licence in full; [key] is its group:artifact, or its name when bundled as an asset. */
@Serializable
internal data class OpenSourceLicenceRoute(val key: String)

@Serializable
internal data class CronRoute(val profile: String? = null, val jobId: String? = null, val create: Boolean = false)

/**
 * The inbox of scheduled reports of [profile] (null: the profile the dashboard itself runs as).
 * [report] is the run to open in it at once: a notification was tapped.
 */
@Serializable
internal data class InboxRoute(val profile: String?, val report: String? = null)

/** The list of notifications: what waits for the user, and what this phone was told lately. */
@Serializable
internal data class NotificationsRoute(val privateInbox: Boolean = false, val tab: me.zerot2.talaria.ui.notifications.InboxTab = me.zerot2.talaria.ui.notifications.InboxTab.Overview)

/** The Board tab: the Kanban board, shown unless hidden in Settings. */
@Serializable
internal data object BoardRoute

/** One Kanban task's own page. */
@Serializable
internal data class BoardTaskRoute(val board: String, val id: String)

/** The page for a new Kanban task, starting in [lane]. */
@Serializable
internal data class NewBoardTaskRoute(val board: String, val lane: String)

/** @param start the folder to open in, or null for the one new chats start in */
@Serializable
internal data class FilesRoute(
    val start: String? = null,
    val profile: String? = null,
    val dashboardId: String? = null,
    val dashboardAccount: String? = null,
)

/** A bot's page; [profile] null for a bot that is being made. */
@Serializable
internal data class BotManageRoute(val profile: String?, val title: String)

// The management screens are each opened for one profile, named in the route: null is the profile the dashboard itself runs as.
@Serializable
internal data class CapabilitiesRoute(val profile: String?, val tools: Boolean = false)

@Serializable
internal data class SkillHubRoute(val profile: String?)

@Serializable
internal data class ProvidersRoute(
    val profile: String?,
    val dashboardId: String? = null,
    val dashboardAccount: String? = null,
)

@Serializable
internal data class HelperModelsRoute(val profile: String?)

/** The host's status and the restart of its gateway, under Settings → Hermes host. About the machine, so for no profile. */
@Serializable
internal data object HostStatusRoute

/** How much one profile's chats used, by day and by model. */
@Serializable
internal data class UsageRoute(val profile: String?)

@Serializable
internal data class ProfileInfoRoute(val profile: String?)

@Serializable
internal data class BlueprintRoute(val profile: String?)

@Serializable
internal data class ManagementRoute(
    val profile: String?,
    val area: String? = null,
    val folder: String? = null,
    val dashboardId: String? = null,
    val dashboardAccount: String? = null,
)
