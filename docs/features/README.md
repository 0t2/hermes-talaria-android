# Features and source map

Kotlin paths in the table start at [me/zerot2/talaria](../../app/src/main/java/me/zerot2/talaria). Use the [fork UI guide](../fork-ui.md) to change a style shared across features.

| Feature | UI entry points | Behavior and data |
| --- | --- | --- |
| Sign-in, QR and connect links, saved dashboards and extra headers | `ui/signin/`, `ui/dashboards/` | `auth/`, `net/`, `ui/navigation/ConnectionDestinations.kt` |
| App lock, account, profile selection and background preferences | `ui/LockScreen.kt`, `ui/account/` | `security/AppLock.kt`, `TalariaApplication.kt`, `ui/navigation/AccountDestination.kt` |
| Chat list, project grouping, search, archive, wide panes and secondary windows | `ui/chats/`, `ui/navigation/ChatWorkspace.kt`, `ui/navigation/ChatWindow.kt` | `chat/ChatApi.kt`, `ui/ChatPanes.kt`, `MainActivity.kt` |
| Conversation, streaming, commands, attachments, approvals and message actions | `ui/transcript/`, `ui/ModelSheet.kt`, `ui/Images.kt` | `chat/`, `gateway/`, `ui/navigation/TranscriptDestination.kt` |
| Markdown, syntax highlighting, formulas, diagrams, HTML and image viewer | `ui/transcript/ReplyBody.kt`, `MessageMarkdown.kt`, `CodeBlock.kt`, `WebBlocks.kt`, `ui/ImageViewer.kt` | `chat/ReplySegments.kt`, `chat/WebPages.kt`, bundled assets in `app/src/main/assets/web/` |
| Bot roster, bot management, room creation, threads and room settings | `ui/bots/`, `ui/groups/` | `bots/`, `groups/`, `ui/navigation/BotDestinations.kt` |
| Bottom tabs, the Boards tab, scheduled tasks and Kanban boards ([board notes](kanban-board.md)) | `ui/navigation/HomeTabs.kt`, `ui/more/MoreScreens.kt`, `CronScreen.kt`, `BoardScreen.kt`, `LaneBoard.kt`, `TaskScreen.kt`, `NewTaskScreen.kt` | `ops/OpsApi.kt`, `ops/KanbanModels.kt`, `ui/more/MoreViewModels.kt`, `ui/more/BoardViewModels.kt` |
| Minimal mode: one bot's or group's conversation, a switcher and a side panel | `ui/navigation/MinimalDestination.kt`, `ui/components/ChatChrome.kt` | `ui/minimal/MinimalTarget.kt`, `Preferences.minimal` in `TalariaApplication.kt` ([notes](../fork-ui.md#minimal-mode)) |
| The Voice screen: one button to talk to one bot, opened from its chat | `ui/voice/VoiceHomeScreen.kt`, `ui/navigation/VoiceDestination.kt` | `voice/VoiceLoop.kt`, `voice/SpeechGate.kt`, `voice/VoiceModels.kt`, `voice/TurnFeatures.kt`, `voice/Speech.kt`, `scripts/voice-models.py` |
| File browser, file previews, transfers and chat artifacts | `ui/files/`, `ui/transcript/ArtifactsSheet.kt` | `ops/FilesApi.kt`, `ops/FileCache.kt`, `ops/FileMover.kt`, `chat/Artifacts.kt` |
| Skills, hub, tools, MCP, plugins, providers, helper models and profile info | `ui/capabilities/`, `ui/providers/` | `capabilities/`, `providers/`, `chat/SettingsApi.kt`, `ui/navigation/ProfileDestinations.kt` |
| Share picker, links, shortcuts, Quick Settings tile and widget | `integration/ShareActivity.kt`, `integration/widget/ChatsWidgetLayout.kt` | `integration/`, `integration/widget/WidgetRows.kt`, Android manifest and shortcut XML |
| Settings → About: open-source licences, generated at build time | `ui/account/OpenSourceLicences.kt` | `buildSrc/src/main/kotlin/OpenSourceLicenses.kt`, `app/licenses/` ([notes](open-source-licences.md)) |
| Notifications, reply watching and background checks | Notification channels and actions in `notify/ChatNotifications.kt`, preferences in `ui/account/` | `notify/`, dashboard-scoped sessions in `auth/Dashboard.kt` |
| Native administration, project tree, gateway, connectors, policy, vault, schedules and recovery | `ui/management/`, `ui/more/BlueprintScreen.kt` | `management/`, `ops/Blueprints.kt`, `ops/BoardEvents.kt` |
| Voice and bot desktop | `ui/transcript/VoiceDialog.kt`, `ui/management/DisplayViewer.kt` | `voice/`, `display/`, `net/BinarySocket.kt` |

In the chat list, **Browse by project** opens the selected profile’s Hermes project tree. Open a project to see its conversations or start one in its workspace. **New chat** offers the Hermes default, a project, or a directory on the host. On a writable dashboard host it can also create a folder. Select **Always use this folder for new chats** to remember a directory for this dashboard account and profile. Change the directory or restore **Ask every time** in Account. With a fixed directory configured, a new chat opened inside a project uses that project’s workspace. Long-press a chat to move its working directory to another project. Tap the conversation title or choose **Bot details** from its menu to open its bot profile, choose a picture or change its default model. **Opens on** under Settings → General → Interface chooses the chat list or the bot roster for the full interface.

The chat list holds the user's own chats only: those made in an app or at a command line (`ChatSources.OWN`, asked for with the server's `sources`). Chats that came in through a messaging platform (Discord, Telegram and the rest) are kept apart, as Hermes Desktop keeps them: **Chats from other platforms** in the list's menu shows them, each marked with its platform, with a chip per platform when there is more than one. Archived chats are listed together, wherever they came from.

In a chat, the details button below a reply opens its reasoning, delegated tasks, terminal commands and other tools (`ui/transcript/TranscriptRows.kt`). Each finished message has its stored time and a button to copy the entire message. The first message of each day has a date heading.

The [mobile coverage review](../api/mobile-parity.md) maps chat recovery, document transfers, scheduled runs, room administration and other Dashboard controls to their Android screens. Its fork guide points to the feature catalogs and their shared form renderer. The [native coverage matrix](../api/native-coverage.md) links named controls to upstream declarations and regression coverage.

## Feature specs

These notes began as proposals for the stock Hermes dashboard, based on the server source in
`refs/hermes-agent` (v0.23.5) and the Android client. The **Built** entries below describe what
shipped. Each note also records implementation decisions and checks that still need a device or server.

| File | Covers |
|---|---|
| [bots-tab.md](bots-tab.md) | The Bots tab laid out like the chat list: sections, search, unread dots, what a bot is doing, pinning, the new-bot button. **Built.** |
| [group-chats.md](group-chats.md) | Rooms of several bots, on top of the API in [../api/06-bots-groups.md](../api/06-bots-groups.md). **Built:** all 16 steps of its build order. Its last section says what running the later calls on a real server showed. |
| [chat-controls.md](chat-controls.md) | Steering and queuing while a reply runs, slash commands, usage and compression, branching, sub-agents and task lists, reactions. **Built:** all of its build order, the local, changeable queue included. Where a running server differed from the file, [../api/README.md](../api/README.md) says how. |
| [rich-rendering.md](rich-rendering.md) | Code highlighting, math, Mermaid, `::preview` HTML pages, a picture viewer, camera and long-paste attachments. **Built:** all 11 items of its build order; a formula inside a line is said in plain characters rather than drawn. Its last section says what was settled while building. |
| [capabilities-and-providers.md](capabilities-and-providers.md) | Skills, tools, MCP servers, plugins, model providers and keys, helper models, model pins on scheduled tasks. **Built:** all 14 steps of its build order, and later a toolset's set-up and the making and managing of bots. Its last section says what was found. |
| [files-and-artifacts.md](files-and-artifacts.md) | Creating, editing, uploading and deleting files; the files of one chat; previews of more file types. **Built:** all 12 items of its build order; rename, move and copy work for one file at a time, through the phone. Its last section says what was settled while building. |
| [connections-and-security.md](connections-and-security.md) | Several saved dashboards, QR and link sign-in, extra request headers, an app lock. **Built:** all 6 steps of its build order. Its last section says how the open questions were settled and what was found. |
| [android-integration.md](android-integration.md) | Share target, links into the app, launcher shortcuts, widgets, large screens, keyboard shortcuts, more languages. **Built:** all 14 steps of its build order. Its last two sections say what was found. |

One thing these files leave open is already settled: the test container of [../dev-environment.md](../dev-environment.md)
speaks the legacy chat dialect, although it is started with `gateway run` (see section 12 of the API file 06).
