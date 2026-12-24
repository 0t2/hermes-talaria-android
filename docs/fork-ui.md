# Customize a Talaria fork

Talaria builds as one Android application module, `:app`. The style, shared Compose components, feature screens and navigation each have their own source packages. The [feature map](features/README.md) lists the entry points for each part of the app.

## Change the app style

Choose **Appearance** on the sign-in screen or under Settings → General. In Settings, tapping an appearance updates the preview pinned above the scrollable list. Tap **Apply** to use it. **Change appearance at night** uses a second appearance from 7 in the evening until 7 in the morning. The device remembers the appearance across dashboards. **Light and dark** offers Light, Dark and Follow system for the app and its previews.

| Appearance | Inbox and conversation |
| --- | --- |
| Airy (default) | Hairline cards, generous corners and a periwinkle accent. |
| Material | Material 3 baseline colours and corners. |
| Classic | Warm paper or dark graphite, softly outlined controls, tonal message bubbles and full-width assistant replies. |
| Studio | Square panels, orange accents, ink-coloured outgoing messages and plain replies. |

The day and night pickers share `AppAppearance.offered` and show its order, the default first. `AppAppearance.Default` is what a new install wears, and what a saved appearance outside this list resolves to. To add an appearance, add an enum entry and include it in `offered`, supply the English and Traditional Chinese labels, and define its colours and shapes. [Looks.kt](../app/src/main/java/me/zerot2/talaria/ui/theme/Looks.kt) configures the shapes and typography for Material, Studio (`ZeroT2`) and Airy. Their palettes are defined in [HandColors.kt](../app/src/main/java/me/zerot2/talaria/ui/theme/HandColors.kt).

All appearances keep conversations free of portraits, including the title, waiting indicator and message rows. Chat list rows use the Hermes profile’s avatar when available. Opening a bot from the roster uses that bot’s profile regardless of the profile selected for the inbox.

Every appearance uses the same inbox sections and actions. The search bar contains Search, New chat and More, in that order. The profile name switches the inbox, and the adjacent chat icon opens that bot’s own conversation. Long-press a profile for its available overview, editing and ordering actions. The cover row shows pinned conversations or, when there are none, the five most recent conversations. Tap a cover to open its conversation. The full inbox follows below. Search, archived chats and chats from other platforms each have their own list.

The Boards tab opens on Recent, a list by day of what is stuck, under way or done, until a board is picked from its title. A board has columns side by side, cards that can be dragged between them, and a page of its own for each task and for a new one ([board notes](features/kanban-board.md)). Under Settings → General → Main menu, drag the handles or use the arrows to reorder destinations. Turn a destination off to move it into More. Chats stays visible and Settings stays last. Hiding Inbox moves its badge to More. Schedules and files are rows of the Hermes host group in Settings, next to administration: the agent arranges schedules itself, so they only need a way in. Each scheduled task shows its next occurrence in local time, its schedule and current state. A failed run or delivery is marked separately so a recurring job can show both the failure and its next occurrence.

Swipe an inbox row toward its leading edge to reveal Pin and Archive, then tap the action to apply it. Pinned and archived conversations offer the reverse actions. The same commands are available from the long-press menu and as accessibility actions.

Messages with several photos share the native `PhotoStack` in `ui/components`. Every appearance shows the remaining photo count. The first photo is on top, with the next photos visible toward the trailing edge in gallery order. Tapping an exposed photo opens that photo in the gallery. Video attachments show a thumbnail from the video with a centered play button. Tapping it streams in the same frame. The filename sits in the upper-right corner and the lower-right button opens the full file viewer. The controls hide when playback starts. Tapping the video briefly brings them back.

Tap the conversation title or choose **Bot details** from its menu to open the bot profile. Room messages and threads identify senders by name. Tap a member’s name for their details. Every appearance places reasoning and activity controls below the reply alongside its time and copy action. The tabs switch between thinking, delegated tasks and terminal output. The collapse button stays visible while long output scrolls.

Choose **Color theme** on the same page to change the accent. Talaria navy, the fork's own palette, is the Classic default. Ocean blue, Forest green and Terracotta are available in every appearance. On Android 12 and later, Wallpaper colours applies the system accent to each appearance and the home-screen widget. Classic and Material use the full system palette. Material chooses it by default on Android 12 and later.

Edit the preset hues in [AppPalette.kt](../app/src/main/java/me/zerot2/talaria/ui/theme/AppPalette.kt). [AppStyle.kt](../app/src/main/java/me/zerot2/talaria/ui/theme/AppStyle.kt) holds the app's palette: navy on warm paper, with gold for what is selected or current. Edit `lightColors` and `darkColors` together, and set every role you rely on: rows are transparent and show the page (`background`) or the card they lie on (`surfaceContainerLow`). Set `useDynamicColors` to `true` to make the wallpaper's colours the default on Android 12 and later. The window the app starts in is painted before any appearance is read, so `window_background` in [values](../app/src/main/res/values/colors.xml) and [values-night](../app/src/main/res/values-night/colors.xml) holds the page colour of the default appearance. Change it along with that appearance's `background`, or when you make another appearance the default, so that starting the app does not flash another colour. The example below gives the app a green accent and tints its background, primary buttons, outgoing messages and widget button.

```kotlin
val lightColors = lightColorScheme(
    primary = Color(0xFF006A57),
    onPrimary = Color.White,
    primaryContainer = Color(0xFF9AF3DA),
    onPrimaryContainer = Color(0xFF002019),
    surface = Color(0xFFF1FAF4),
    background = Color(0xFFF1FAF4),
)
val darkColors = darkColorScheme(
    primary = Color(0xFF7AD7BF),
    onPrimary = Color(0xFF00382C),
    primaryContainer = Color(0xFF005141),
    onPrimaryContainer = Color(0xFF9AF3DA),
    surface = Color(0xFF101D18),
    background = Color(0xFF101D18),
)
```

| To change | Edit |
| --- | --- |
| Material text styles, rounded corners and code font | `AppStyle.typography`, `shapes` and `codeFont`. For example, `large = RoundedCornerShape(12.dp)` changes the cards that group rows. Outgoing chat bubbles have a shape of their own, `outgoingBubble`, and the tiles behind row icons use `iconTile`. |
| Space around content, message widths, bot portraits, full-screen media | `Spacing`, `AppStyle.messageMaxWidth`, `avatarShape`, `avatarText`, `mediaBackdrop` and `onMediaBackdrop` in the same file. Controls keep independent touch targets and window-size breakpoints. |
| Toolbars, list rows, cards, sheets, avatars, empty, loading and retry layouts | Edit the composables in [ui/components](../app/src/main/java/me/zerot2/talaria/ui/components). Their slots carry the screen's labels, actions, selection colors and accessibility modifiers. `TabBar` titles the top-level tabs, `SettingsCard` and `SettingsGroup` draw the cards of rows, `IconTile` the tinted icons, `EmptyState` what a screen shows without content, and `BrandMark` the launcher icon at sign-in and on the lock screen. Open a bottom sheet with `AppBottomSheet`, not Material's `ModalBottomSheet`: a Material sheet about as tall as the screen stops taking taps once it has been flung fully open. |
| Tabs and feature rows | Reorder or relabel the `HomeTab` entries in [HomeTabs.kt](../app/src/main/java/me/zerot2/talaria/ui/navigation/HomeTabs.kt). `HomeFrame` draws them as a bottom bar, or as a side rail from 600 dp of width. `LocalHomeMenu` supplies the saved order and visibility to both layouts and to the drawer in [minimal mode](#minimal-mode). Direct navigation temporarily shows a hidden destination. `MoreFeature` in [MoreScreens.kt](../app/src/main/java/me/zerot2/talaria/ui/more/MoreScreens.kt) labels the feature rows that the Settings tab places in its groups. |
| Settings groups and pages | [AccountScreen.kt](../app/src/main/java/me/zerot2/talaria/ui/account/AccountScreen.kt) lays out the Settings tab without captions: this phone's rows first, in an untitled card, since they are changed most; then the dashboard's status card, which opens what is kept on Hermes (the Agent group, the Hermes host); each row has its present state as the summary, and the licences row the app's version. A failed connection moves the card to the top. and an About group with the open-source licences ([how that list is made](features/open-source-licences.md)). `SettingsPage` in [SettingsPages.kt](../app/src/main/java/me/zerot2/talaria/ui/account/SettingsPages.kt) lists the pages those rows open and what each holds. The General page (`SettingsPage.Display`) is four cards without headings: look, interface (the full or minimal interface, the tab it opens on, the main menu), chats and system; hiding notification text sits under the app lock on the Privacy page, since it only works with the lock on. Section headings, rows and the model rows shared with a bot's page are in [SettingsRows.kt](../app/src/main/java/me/zerot2/talaria/ui/components/SettingsRows.kt). |
| Home-screen widget layout and text sizes | Edit [ChatsWidgetLayout.kt](../app/src/main/java/me/zerot2/talaria/integration/widget/ChatsWidgetLayout.kt). The installed widget follows the selected palette. The launcher picker shows a sample in the default palette. Glance uses its own text styles and corner radii. |
| App and shortcut icons, launch window | Set the icon colors in [colors.xml](../app/src/main/res/values/colors.xml), replace the vectors in [drawable](../app/src/main/res/drawable), and edit the platform window styles in [values](../app/src/main/res/values/themes.xml) and [values-night](../app/src/main/res/values-night/themes.xml). |
| App label and localized copy | Set `app_name` in [English strings](../app/src/main/res/values/strings.xml). Brand mentions in sentences and widget labels have translations in [Traditional Chinese strings](../app/src/main/res/values-zh-rTW/strings.xml). |

The main activity, secondary chat windows, share picker and screen previews use [TalariaTheme](../app/src/main/java/me/zerot2/talaria/ui/theme/Theme.kt). Markdown headings and code surfaces read Material styles. The app's formula and diagram pages receive CSS colors from the active scheme. Bot colors supplied by the dashboard and the contents of files and HTML previews belong to their respective sources.

## Minimal mode

**Minimal mode** under Settings → General replaces the tabs with one conversation: a bot's own Bot Chat, or a group chat. Choosing it, or the tab the full interface opens on, takes effect once the user is back at a top-level screen other than Settings, so the settings stay on screen; until then the choice says so (`LocalInterfacePending`). It is off by default; someone who had the old "Voice only" or "Voice as home screen" switch on gets it on upgrade. The bar's title is a switcher listing the bots and the group chats, never the chats themselves. A red dot on it, and "Needs approval" beside a bot in the list, say that another bot's chat waits for the user's approval (`BotsViewModel.readActivity`: `session.active_list`, then `approval.pending` for each waiting Bot Chat). In a Bot Chat the chart in the top bar opens Usage. The More menu offers **Talk out loud** to open the Voice screen and **New topic** to start a fresh chat with the same bot. The side panel holds **All chats** (the full chat list, opened over the conversation: back returns to it), **Boards** when the Boards tab is shown, and **Settings**. The app opens on the last conversation chosen on that dashboard (`Preferences.minimalTarget`), or on the bot in use when that one is gone. It never makes a bot's chat by being looked at: a bot without one shows **Start chatting**. Group approvals are not marked in the switcher; the roster does not read them.

`MinimalDestination` shows the conversation through the same `BotChat` and `RoomChat` composables, with the same view-model keys, as the screens of their own, and hands them a `ChatChrome` that replaces the bar's title and way back. `LocalMinimalMode` makes `HomeFrame` leave the tabs out, and `LocalTabBack` gives the top-level screens a way back to the conversation. From 840 dp of width the side panel stays open beside it.

## Replace a feature layout

For a conversation redesign, start with [TranscriptComposer.kt](../app/src/main/java/me/zerot2/talaria/ui/transcript/TranscriptComposer.kt) for the input bar, [TranscriptMessages.kt](../app/src/main/java/me/zerot2/talaria/ui/transcript/TranscriptMessages.kt) for bubbles and message actions, and [TranscriptTools.kt](../app/src/main/java/me/zerot2/talaria/ui/transcript/TranscriptTools.kt) for tool calls, tasks and delegated agents. The screen supplies state and callbacks. Its ViewModel owns the draft, stream and recovery.

For plugin cards, reference models and tool-risk details, change [GatewayEventCard.kt](../app/src/main/java/me/zerot2/talaria/ui/transcript/GatewayEventCard.kt). The display models live in [GatewayEventDetails.kt](../app/src/main/java/me/zerot2/talaria/chat/GatewayEventDetails.kt). [RequestCards.kt](../app/src/main/java/me/zerot2/talaria/ui/transcript/RequestCards.kt) owns batch question inputs and [ScheduledInboxPanel.kt](../app/src/main/java/me/zerot2/talaria/ui/management/ScheduledInboxPanel.kt) owns the scheduled-run list. Each composable reads the active Material theme. English and Traditional Chinese labels live in the matching `gateway_event_details.xml` and `scheduled_inbox_details.xml` resource files.

The inbox and Bot Chat share the report renderer in [ScheduledReportCard.kt](../app/src/main/java/me/zerot2/talaria/ui/transcript/ScheduledReportCard.kt). Keep file access scoped to the report's session when replacing attachment previews. [LaneBoard.kt](../app/src/main/java/me/zerot2/talaria/ui/more/LaneBoard.kt) renders the lane picker and page on both flat and hinged screens. Its caller supplies selection, open-task and refresh callbacks.

For a different feature, follow its row in the feature map. Keep route arguments and content-based ViewModel keys when substituting a screen. The [navigation package](../app/src/main/java/me/zerot2/talaria/ui/navigation) binds destinations to their dashboard, profile and file access. The [root](../app/src/main/java/me/zerot2/talaria/ui/TalariaApp.kt) handles the app lock, external launches and global shortcuts.

## Check the result

Use the existing Compose previews for sign-in, the chat list, bots, account and transcript in Android Studio. Build and run the app with the system in both light and dark mode. With `useDynamicColors` set to `true`, use Android 12 or later to see the wallpaper's palette. Check the share picker and widget on the launcher when changing their styles.

```sh
./gradlew :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

Manage Hermes uses [ManagementArea](../app/src/main/java/me/zerot2/talaria/management/ManagementArea.kt) for each area's group and one-line description, `ManagementGroup` in the same file for the order of the groups, and [ManagementScreen](../app/src/main/java/me/zerot2/talaria/ui/management/ManagementScreen.kt) for forms and results shared by those sections. Domain files in `management/` define the available operations, field types and profile scope. The voice dialog, desktop viewer and archive picker each have their own composable and transport.


The chat list opens with a search field in place of a title bar; its menu leads to the archive and the saved dashboards. Both conversation screens use [ChatScaffold](../app/src/main/java/me/zerot2/talaria/ui/components/ChatScaffold.kt) to position the transcript and input controls around a horizontal hinge.
