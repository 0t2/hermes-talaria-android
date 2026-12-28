# Android integration

How Talaria meets the rest of Android: the share sheet, links, launcher shortcuts, widgets, large
screens, hardware keyboards, Quick Settings, notification actions, languages, and platform behaviour.

Status: a spec. Nothing here is built. Written 2026-11-30 against the code as it is today.

Ground rules:

- Stock Hermes only. Everything goes through the dashboard's REST routes and its chat WebSocket.
  Stock Hermes has no push service, so nothing can be pushed to the phone.
- No voice.
- Android's own mechanism is used each time.
- Content that arrives from another app is untrusted. Nothing is sent to Hermes until the user has
  seen it and tapped Send. Hermes acts on what it reads, so an unseen message is a command on the
  user's own computer.

Claims marked `[U n]` were not confirmed and are listed under [UNVERIFIED](#unverified). What was
checked today, and how:

| Checked | How |
|---|---|
| Android 16 and 17 "apps targeting" behaviour changes; Android 17 "all apps" changes | Read on developer.android.com |
| `ACCESS_LOCAL_NETWORK`, `Notification.ProgressStyle`, `setRequestPromotedOngoing`, `requestAddTileService`, `setWidgetPreview`, `LocaleManager` exist in API 37.2 | `javap` on the local `android-37.2/android.jar` |
| Compose BOM 2026.11.01 manages `androidx.compose.material3.adaptive:adaptive`, `adaptive-layout`, `adaptive-navigation` at 1.3.0 | The BOM's POM in the local Gradle cache |
| Glance: latest stable 1.2.0, newest 1.3.0-alpha02. Navigation 3: 1.2.2 stable | `maven-metadata.xml` on Google Maven |

Nothing was compiled or run for the original spec.

## Current background behavior

The app registers with the push distributor at every process start. When the endpoint and keys still match, it reuses a current dashboard pairing for up to 24 hours. A new endpoint or keys trigger pairing immediately, and a newly reported profile is paired at the next background check. Opening push settings explicitly verifies the pairing. Cold background starts reuse unchanged launcher shortcuts and widget account state. A background check still refreshes the widget when the stored list changes.

How often the background check runs is `CheckPace` (`notify/CheckPace.kt`), worked out by `checkPace` from the user's choice and from whether push covers everything:

| Choice | Push covers every dashboard | Pace |
|---|---|---|
| none | no | about every 15 minutes, and the wake-ups after scheduled runs |
| none | yes | once a day, no wake-ups |
| on | either | about every 15 minutes, and the wake-ups |
| off | either | never |

- *Covered* means that every dashboard signed in and not muted is registered, was checked at least once, has no profile refused or sending elsewhere, and has no other problem. `Unreachable` does not count as one: a Hermes the phone cannot reach (no Tailscale) still pushes.
- The daily check verifies the pairings. Nothing else would notice a stopped relay or a removed distributor while the app stays closed. A problem brings the regular checks back, and they end again once a sync succeeds.
- Setting the switch to what the app would choose clears the choice, so the app decides again. "On" stored by earlier versions was the default and is not taken as a choice.
- Hermes does not push the notice of a failed scheduled run, so it waits for the daily check. The Recent work widget is also read when a push arrives.

`NotifyTrace` (`notify/NotifyTrace.kt`) records what became of each notification: up to 400 lines and 7 days, in `noBackupFilesDir`, shown under Settings → Notifications → Notification record. Callers pass fixed English words and profile names only, never text, titles, session ids, addresses or keys. Signing out of a dashboard clears it.

## 0. Groundwork shared by every item

Five small pieces. Items 1 to 4 and 7 all land through them, so they come first.

**A new package, `integration/`.** Everything below lives in `me.zerot2.talaria.integration`.

**`Launch`: one type for "the app was asked to do something from outside".** It replaces `OpenChat`
in `ui/TalariaApp.kt`.

```kotlin
sealed interface Launch {
    /** Today's OpenChat: a notification, a shortcut, a widget row, talaria://chat/<id>. */
    data class Chat(val id: String, val title: String = "", val profile: String? = null) : Launch
    /** A new chat. [incoming] names text and attachments waiting in the Inbox. */
    data class NewChat(val incoming: String? = null) : Launch
    /** An existing chat with shared content for its composer. */
    data class ShareTo(val id: String, val title: String, val incoming: String) : Launch
    /** A bot's own chat, by profile name. */
    data class Bot(val profile: String) : Launch
}

/** Pure Kotlin: strings in, Launch out. No android.net.Uri, so it runs in a plain JVM test. */
fun parseLaunch(action: String?, data: String?, extras: Map<String, String?>): ParsedLaunch?
```

The parser takes strings because the test source set has no Robolectric: `android.net.Uri` does not
work there. `MainActivity` pulls the strings out of the `Intent` and calls it.

**`Inbox`: where untrusted content waits.** An in-memory holder on `AppContainer`:
`put(content): token`, `take(token): Incoming?`. `Incoming` is text plus prepared attachments
(`PickedImage`, `PickedFile` from `ui/Images.kt`). Only the token travels in an intent or a route.
Navigation saves route arguments in the activity's state bundle, which has a size limit of about
1 MB, so text of unknown length and file bytes must not go there. `TranscriptRoute` gains
`incoming: String? = null`. `TranscriptViewModel` gains `accept(incoming)`, which fills `draft`,
`picked` and `pickedFiles`. `take` removes the entry, so a recreated screen does not apply it twice.
The Inbox dies with the process, as the composer's draft does today.

**`MainActivity` must stop telling taps apart by timestamp.** Today `request()` ignores an intent
whose `"$id@$EXTRA_POSTED"` equals the last one handled. That works for notifications: each has a new
time. A widget row, a launcher shortcut and a link deliver the *same* intent every time, so the second
tap on the same chat would be ignored. Replace the rule with the standard one:

- `onCreate`: act on the intent only when `savedInstanceState == null` and the intent does not carry
  `FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY`.
- `onNewIntent`: always act.

`EXTRA_POSTED` and the saved `handled` string can then go.

**`RecentChats`: one reader for the cached chat list.** The cache key `"chats"` is private to
`ChatListViewModel` today. Move the read and write into a small object so the share picker, the
shortcuts and the widget use the same list: `read(container): List<SessionRow>?` waits for
`session.state` to leave `Loading` (as `ActivityCheckJob.check` does), then reads
`cache.read(session.dataScope, "chats", …)`. Signed out, `dataScope` is empty and the answer is null.

**One observer of `Session.state`** in `TalariaApplication.onCreate`. On every change (signed in,
signed out, expired, profile switched) it republishes shortcuts and refreshes widgets. This matters
for privacy: `DiskCache.clear()` runs only on the Settings tab's sign-out. A session the server ends
(`Session.expireLocked`) clears nothing, so surfaces outside the app must key off the session state.

What each surface needs:

| Surface | From `Session` | From `DiskCache` | Network |
|---|---|---|---|
| Links | `state` (signed in?) | none | none until the chat opens |
| Share picker | `state`, `dataScope` | chat list | refreshes the list when reachable |
| Launcher shortcuts | `state`, `dataScope` | chat list | none |
| Chats widget | `state`, `dataScope` | chat list | none of its own |
| Recent work widget | `state`, `accountScope` | counts and titles from the Recent page | the boards, by the background check while it is placed and by its button |
| Tile | none | none | none |
| Notification actions | `authorized`, `withTicket` | `seen` | REST, or the chat WebSocket |

## 1. Share target

**What the user does.** In any app: Share, then Talaria. A "Send to" screen opens with a preview of
what is being shared, "New chat" first, then recent chats (pinned first), with search. Picking one
opens that chat in Talaria with the text in the composer and the pictures and files attached. Nothing
is sent until the user taps Send. On Android 10 and later the share sheet also offers recent chats
directly; tapping one skips the picker.

**Mechanism.** A second activity, `integration/ShareActivity`:

```xml
<activity android:name=".integration.ShareActivity" android:exported="true"
    android:excludeFromRecents="true" android:label="@string/app_name">
    <intent-filter>
        <action android:name="android.intent.action.SEND" />
        <category android:name="android.intent.category.DEFAULT" />
        <data android:mimeType="*/*" />
    </intent-filter>
    <intent-filter>
        <action android:name="android.intent.action.SEND_MULTIPLE" />
        <category android:name="android.intent.category.DEFAULT" />
        <data android:mimeType="*/*" />
    </intent-filter>
</activity>
```

`*/*` covers text, links (which arrive as `text/plain`), pictures and any file.

Why a separate activity and not `MainActivity`: the share sheet starts its target inside the *sharing
app's* task. `MainActivity` there would be a second full copy of the app, with its own back stack,
sitting in Chrome's task. `ShareActivity` is only the picker. It reads the content, then hands over to
the one `MainActivity` in Talaria's own task and finishes.

Steps inside `ShareActivity`:

1. Not signed in: say so, offer "Open Talaria", drop the share.
2. Read the intent: `EXTRA_TEXT`, `EXTRA_SUBJECT`, `EXTRA_STREAM` (one `Uri` or a list), and `clipData`.
3. Deduplicate streams and ClipData. Accept external content URIs with a read grant, exclude the
   app's own providers and clean display names. Prepare small previews inline. Read only metadata
   for batches. A fresh ClipData carries read-only grants to the private main activity alias. No
   nested intents, write permissions or persistent grants are forwarded.
4. Show the picker: `RecentChats.read` at once, then `ChatApi.sessions(0)` when reachable.
   `ChatListViewModel` can be reused as it is (it already caches, refreshes and searches).
5. On a pick: `inbox.put(...)`, start `MainActivity` with `FLAG_ACTIVITY_NEW_TASK or
   FLAG_ACTIVITY_SINGLE_TOP` and extras naming the chat and the token, then `finish()`.

Content rules:

| Shared | Becomes |
|---|---|
| Text or a link | The composer's draft. With a subject (a page title), "title, new line, link" |
| Text over 20,000 characters | A `shared.txt` file attachment, so the composer stays usable |
| Pictures | Picture attachments, scaled as picked ones are; at most 4 |
| Other files | File attachments; at most 4, 10 MB each (`MAX_FILE_BYTES`) |
| More than fits, or larger than the inline file budget | Review the original files as one batch in the chat. Only after confirmation, stream them to the host (up to 100 MiB each) and add the paths to the draft. This also covers a draft with too few free attachment slots. |

**Direct share.** Sharing shortcuts, API 29 and later (Android 9 gets the plain target only; the
`androidx.sharetarget` back-port is not worth a dependency). They are the same shortcut objects as
item 3, published with `ShortcutManagerCompat` from `androidx.core`, which is already a dependency:
`setLongLived(true)`, `setIsConversation()`, `setLocusId(...)`, and the category
`me.zerot2.talaria.category.SHARE_TO_CHAT`. `res/xml/shortcuts.xml` declares the match:

```xml
<share-target android:targetClass="me.zerot2.talaria.integration.ShareActivity">
    <data android:mimeType="*/*" />
    <category android:name="me.zerot2.talaria.category.SHARE_TO_CHAT" />
</share-target>
```

The intent then carries `Intent.EXTRA_SHORTCUT_ID`. `ShareActivity` maps it back to a chat and skips
step 4. An id that is unknown, or belongs to another account or profile, falls back to the picker.
Call `pushDynamicShortcut` when the user sends in a chat, so the sheet ranks chats by use.

**Fit.** `ShareActivity` uses `AppContainer` (`session`, `cache`, `chats`, `attachments`, new `inbox`).
`MainActivity` parses the hand-over into `Launch.NewChat(incoming)` or `Launch.ShareTo(...)`.
`TalariaApp` navigates to `TranscriptRoute(id, title, incoming = token)`.

**Privacy and security.**

- Accept only `content://` URIs. A `file://` URI can point into Talaria's own private folder, and
  another app could use that to make the user attach their own saved session. Reject it at this
  boundary. (`AttachmentPreparer` takes any string today; that is fine for the system pickers.)
- The file name comes from the other app (`DISPLAY_NAME`). Strip path separators and control
  characters and cap it at 120 characters before it is sent to Hermes.
- `SecurityException` and `IOException` already become "unreadable" in `AttachmentPreparer`. Keep that.
- Never send from the share path. Shared text is as untrusted as a link's.
- The picker shows chat titles over another app. That needs an unlocked device, so it is the same
  exposure as the chat list.

## 2. Links into the app

**What the user does.** Taps a link, scans a QR code, or runs an automation.

| Link | Does |
|---|---|
| `talaria://new` | Opens a new chat with the keyboard up |
| `talaria://new?text=…` | The same, with the text in the composer |
| `talaria://new?text=…&send=1` | Shows the text in a dialog: Send, Edit, Cancel. Send needs one tap |
| `talaria://chat/<id>` | Opens that chat, on the profile in use |
| `talaria://bot/<profile>` | Opens that bot's chat if it has one; otherwise the Bots screen |

**Mechanism.** On `MainActivity`:

```xml
<intent-filter>
    <action android:name="android.intent.action.VIEW" />
    <category android:name="android.intent.category.DEFAULT" />
    <category android:name="android.intent.category.BROWSABLE" />
    <data android:scheme="talaria" />
</intent-filter>
```

`parseLaunch` accepts only the hosts `new`, `chat` and `bot`. `<id>` must match
`[A-Za-z0-9_-]{1,128}` and `<profile>` `[A-Za-z0-9_.-]{1,64}` [U 16]. Anything else opens the app
and does nothing more.

**Should `send=1` send by itself? No.** Recommendation: it never sends without one tap.

- Any web page, QR code, NFC tag or app can open a `talaria://` link. The app cannot tell who did:
  the referrer is supplied by the caller and can be forged.
- Hermes is an agent with tools on the user's computer. A sent message is not a search query. With
  "Always allow" approvals in place it can run commands with nobody asking.
- The cost of safety is one tap. `send=1` still saves typing and gives automations a single,
  predictable confirmation.

Details: text over 2,000 characters skips the dialog and waits in the composer, where all of it can
be read. The dialog shows the whole text, scrollable, exactly as it will be sent. A user who wants
unattended prompts has a proper tool already: scheduled tasks. A setting "let links send without
asking" is rejected for now; if it is ever added it must be off by default and say what it risks.

A link's title is ignored: a link must not be able to label a chat misleadingly. The chat screen
takes its title from the server. `talaria://bot/<profile>` only *finds* the bot's chat.
`BotChats.open` creates one when none exists, and a link from outside must not write to the server.

**App Links for a dashboard's https address: do not claim them.**

- App Links name their hosts in the manifest at build time. Every user's dashboard has its own
  address, often an IP or tailnet name with a port, often plain http.
- Verification needs `/.well-known/assetlinks.json` on that host over https. A stock dashboard does
  not serve it, and this app may not ask for server changes.
- Since Android 12 an unverified web link opens in the browser anyway.
- A wildcard claim would offer Talaria for links that have nothing to do with it.

The custom scheme does the job. Later, the share path could recognise a shared URL whose origin is
the signed-in dashboard and offer "Open this chat" [U 16].

**Fit.** `MainActivity.request()` reads `intent.action` and `intent.dataString` and calls
`parseLaunch`. Signed out, the request waits in memory until sign-in, as `openChat` does today.
Text goes through the Inbox. The confirm dialog belongs to `TranscriptScreen`; it calls the existing
`viewModel.send()` once `link == Link.Ready`.

**Privacy and security.** `MainActivity` is exported, so any app can already start it with the
notification extras. That stays harmless only while the extras do no more than open a chat. Rule for
all of `parseLaunch`: an outside intent may open a screen or fill the composer, nothing else. On
Android 16 and later, opt in to strict matching with `android:intentMatchingFlags="enforceIntentFilter"`
on `<application>`, so other apps' explicit intents must match a declared filter [U 19].

## 3. Launcher shortcuts

**What the user does.** Long-presses the icon: "New chat", then up to three chats. Any of them can be
dragged to the home screen.

**Mechanism.**

- Static: "New chat", in `res/xml/shortcuts.xml`, referenced from `MainActivity` with
  `<meta-data android:name="android.app.shortcuts" android:resource="@xml/shortcuts" />`.
  A static shortcut's `android:targetPackage` is a literal, and the debug build's application id is
  `me.zerot2.talaria.debug`. Keep a second copy in `app/src/debug/res/xml/shortcuts.xml` [U 8].
- Dynamic: `integration/ChatShortcuts.kt`, with `ShortcutManagerCompat`. Chats in the list's own
  order (pinned first, then most recent), capped at three so the menu stays short. Id
  `chat:<hash of dataScope>:<chat id>`; label: the title, else the start of the preview. Intent:
  explicit, to `MainActivity`, with the extras `ChatNotifications` uses.
- A bot's chat: "Add to home screen" in the Bots screen's menu, using
  `ShortcutManagerCompat.requestPinShortcut`. Its intent names the profile only. `BotChat.id` is "not
  an identity", so the chat is looked up when the shortcut is tapped.

**When they are published.** After a successful list read in `ChatListViewModel.refresh` (next to the
cache write), after `ActivityCheckJob` writes the list (item 4), and from the session observer. On
sign-out or expiry: `removeAllDynamicShortcuts()` and `disableShortcuts(...)` for pinned ones. On a
profile switch: republish. Chats belong to a profile, and a shortcut whose scope hash is not the
current one opens the chat list instead.

**Privacy.** Shortcut labels are chat titles shown by the launcher. That is the same exposure as the
widget, and the same setting (item 4) turns both off.

## 4. Home-screen widget

**What the user sees.** One resizable widget, "Talaria chats". Small: a New chat button and the most
recent chat. Larger: a header with New chat and a list of recent chats, pinned first, each with a
time. A row opens its chat; the button opens a new one. Signed out, or with no cached list:
"Open Talaria".

**Implementation: Jetpack Glance 1.2.0.** The app is Compose only and has no XML layout at all.
Glance keeps it that way, gives dynamic colour (`GlanceTheme`), and handles the list across API
levels. The price is its dependencies: WorkManager and DataStore come with it (from its POM), and the
app schedules its own job with `JobScheduler` today. They coexist [U 1]. Plain `RemoteViews` would
add no dependency but needs XML layouts and a `RemoteViewsService` for the list on API 28 to 30.
Use Glance; fall back to `RemoteViews` only if Glance does not build against this toolchain.

```xml
<receiver android:name=".integration.widget.ChatsWidgetReceiver" android:exported="true"
    android:label="@string/widget_chats_name">
    <intent-filter>
        <action android:name="android.appwidget.action.APPWIDGET_UPDATE" />
    </intent-filter>
    <meta-data android:name="android.appwidget.provider" android:resource="@xml/widget_chats_info" />
</receiver>
```

`widget_chats_info.xml`: `updatePeriodMillis="0"`, `widgetCategory="home_screen"`,
`resizeMode="horizontal|vertical"`, a description, a preview. Classes: `ChatsWidget : GlanceAppWidget`
with `SizeMode.Responsive`, `ChatsWidgetReceiver : GlanceAppWidgetReceiver`. Taps use
`actionStartActivity` with the same intents as the shortcuts [U 20].

**Where the data comes from when the app is not running.** The widget's process is the app's
process: `TalariaApplication.onCreate` builds the container and restores the session.
`provideGlance` calls `RecentChats.read`. No network call is ever made from the widget.

One change makes this useful. `ActivityCheckJob.check` already fetches `sessions(offset = 0)` about
every 15 minutes and throws the list away. Have it write that page to the cache (chats only, not the
task runs it appends; without touching `SeenStore`) and then call `ChatsWidget().updateAll(context)`.
The widget gets a fresh list at no extra network or battery cost.

**Staying fresh without draining the battery.**

| Trigger | Cost |
|---|---|
| Chat list refreshed in the app | None extra |
| Background check finished | None extra: the fetch already happens |
| A reply ended (`ReplyWatchService`, `TranscriptViewModel`) | One local re-render |
| Session state changed | One local re-render |

No timer of its own, no `updatePeriodMillis`, no extra job. Rows show a clock time today and a date
before that, never "5 min ago": a relative time is wrong as soon as it is drawn. With "Notify about
new replies" off, the widget only changes when the app is used. `cacheDir` can be emptied by the
system; the widget then shows "Open Talaria".

**Lock screen and privacy.**

- The widget is declared for the home screen only. Some devices can show widgets on the lock
  screen [U 4]. So the content also checks `OPTION_APPWIDGET_HOST_CATEGORY`: on a keyguard host it
  shows the New chat button only, no titles.
- Titles only, never message text. An untitled chat shows the first 40 characters of its preview.
- A new setting on the Settings tab, "Show chat titles outside the app", on by default. Off: the
  widget shows only New chat, and no chat shortcuts are published.
- No bot avatars in the first version. Apps targeting API 37 get an exception when a widget update
  exceeds the bitmap memory limit (checked today); text-only stays clear of it.

## 5. Large screens

**What the user sees.** On a tablet, an unfolded foldable in landscape, or a wide desktop window: the
chat list on the left, the open chat on the right. Narrower: exactly today's app.

**Mechanism.** `NavigableListDetailPaneScaffold` with `rememberListDetailPaneScaffoldNavigator` from
`androidx.compose.material3.adaptive:adaptive-navigation`, plus `adaptive` and `adaptive-layout`. The
Compose BOM already manages all three at 1.3.0, so they need catalog entries and no version [U 2].

**Fit with the existing `NavHost`.** Keep Navigation Compose. Put the scaffold *inside* the
`ChatsRoute` destination:

- List pane: `ChatListScreen`. Detail pane: `TranscriptScreen` for the selected chat.
- `onOpen`: on a wide window, `navigator.navigateTo(Detail, key)`. On a narrow one,
  `navController.navigate(TranscriptRoute(...))` as today. Nothing changes on phones.
- A `Launch.Chat` on a wide window selects the detail pane instead of pushing a route.
- Bots, scheduled-task runs and chats opened with a `profile` keep the full-screen `TranscriptRoute`.
- View models: today a `TranscriptViewModel` belongs to its back-stack entry. In a pane, give each
  selected chat its own `ViewModelStore`, held by a small view model on the `ChatsRoute` entry and
  cleared when the selection changes. Otherwise transcripts pile up.
- Back and predictive back inside the scaffold are the scaffold's own. `ChatListScreen`'s
  `BackHandler` for search and archive stays.

Two panes start at the expanded width class (840 dp). Many foldables are narrower than that when
unfolded in portrait. Try `calculatePaneScaffoldDirectiveWithTwoPanesOnMediumWidth` on a foldable
emulator before deciding. The hinge is avoided by the scaffold.

**How many panes, as built.** `ChatWorkspace` sets the navigator's directive itself rather than
taking the window's. The window allows three panes from the large width class (1200 dp, a tablet
held sideways), but a third pane is only for a second chat: without one the list and the chat share
the window, so nothing is left empty. With a second chat open and a window at least 1000 dp wide,
the list stays beside the two chats. Whenever the window has room for two panes, a button at the top
of the rail (`RailHeader` in `HomeTabs.kt`) hides the list and shows it again; hidden, one chat fills
the window, or two share it. With no chat chosen, the pane beside the list is a new chat in the
folder the + button would use, ready to be written in; opening a chat lets it go, and the next one
is new again. "Open beside" is offered then too: the new chat becomes the first chat and the one
chosen opens beside it. Hiding the list with none chosen navigates to a stand-in detail destination, which
back or showing the list removes, once two panes are back so the list never spans the window. The list's edge is the app's own `PaneBoundary` beside one
chat or two: let go more than 40% past its narrowest width, the list folds away and later comes back
as wide as it was. Material's anchored handle is kept only between two chats with the list hidden.
The scaffold moves to a new arrangement only when it navigates, so a change in the number of panes
alone is passed to `MutableThreePaneScaffoldState.animateTo`. Panes are 8 dp apart, over the app's
background rather than the window's, which follows the system's dark mode even when Talaria is drawn
light. The resize grip is a 4 dp line inside a 24 to 48 dp touch target.

Alternative considered: move the whole graph to Navigation 3 and its list-detail scene strategy. It
is the newer design, but it rewrites every route in `TalariaApp.kt`. Not needed for this step.

**Two chats side by side, later.**

1. First, cheaply: "Open in new window" in a chat's long-press menu on large screens. It starts
   another `MainActivity` with `FLAG_ACTIVITY_NEW_TASK or FLAG_ACTIVITY_MULTIPLE_TASK or
   FLAG_ACTIVITY_LAUNCH_ADJACENT` and the chat's extras. `singleTop` allows it. The system does the
   split. Size S.
2. Then in-app: "Open beside" adds a second chat pane next to the first, each with its own view
   model and its own WebSocket (`ReplyWatchService` already runs several connections at once). Needs
   the per-pane `ViewModelStore` from above, a divider, and a clear focus rule for the two
   composers. Size L.

## 6. Hardware keyboard shortcuts

| Keys | Does | Where |
|---|---|---|
| Ctrl+N | New chat | Anywhere signed in |
| Ctrl+F | Search chats | Chat list (from a chat: back to the list, search open) |
| Ctrl+Enter | Send | Composer |
| Ctrl+. | Stop the reply | Chat |
| Ctrl+, | Settings tab | Anywhere signed in |
| Ctrl+= / Ctrl+- / Ctrl+0 | Text size up, down, reset | Chat |
| Ctrl+/ | Show the list of shortcuts | Anywhere |

Plain Enter stays a new line, as on the on-screen keyboard. Esc is not used for Stop: Android treats
it as Back.

**Mechanism.** `Modifier.onPreviewKeyEvent` at the root of `TalariaApp` for the global ones, and on
`TranscriptContent` for the chat ones. The mapping is a pure function over Android key codes and
modifier flags, `shortcutFor(keyCode, ctrl, shift): Shortcut?`, so it has a JVM test. Act on key-down
only and ignore repeats. Override `MainActivity.onProvideKeyboardShortcuts` so the system's shortcut
helper lists them; Ctrl+/ calls `requestShowKeyboardShortcuts()`.

**Text size is a new setting.** There is none today. Add `transcriptScale` to `Preferences`
(`TalariaApplication.kt`), in steps from 0.85 to 1.6, applied by providing a `LocalDensity` with a
scaled `fontScale` around the message list. It multiplies the system font size and does not replace it.

Also: when a hardware keyboard is attached, focus the composer on opening a chat.

## 7. Quick Settings tile and notification actions

**Tile.** "New chat" in Quick Settings; a tap opens Talaria on a new chat.

```xml
<service android:name=".integration.NewChatTile" android:exported="true"
    android:icon="@drawable/ic_notification" android:label="@string/chat_new"
    android:permission="android.permission.BIND_QUICK_SETTINGS_TILE">
    <intent-filter>
        <action android:name="android.service.quicksettings.action.QS_TILE" />
    </intent-filter>
</service>
```

`NewChatTile : TileService`. `onClick` starts `MainActivity` with `talaria://new`, using the
`PendingIntent` form of `startActivityAndCollapse` on API 34 and later and the `Intent` form below.
When the device is locked, wrap it in `unlockAndRun`. The Settings tab can offer to add the tile
with `StatusBarManager.requestAddTileService` (API 33 and later). The tile shows no state and no chat
data.

**Notification actions, cheap ones first.**

| Action | On | Needs | Size |
|---|---|---|---|
| Mark as read | "Hermes has replied", new activity | REST only: `ChatApi.markRead` from a `BroadcastReceiver` with `goAsync()` | S |
| Stop | The ongoing "waiting for Hermes" notification, while one chat is watched | `connection.interrupt()` in `ReplyWatchService`, which already holds the connection | S |
| Conversation style | Reply notifications | `MessagingStyle` and `setShortcutId` with item 3's shortcuts | S |

**Answering from "Hermes is waiting for your answer".** Tempting, and possible, but it is not a small
action. An answer is `approval.respond` or a response frame on the chat WebSocket; there is no REST
route for it. And `ReplyWatchService.watch` *closes* its connection as soon as it has posted that
notification. So an answer from the notification takes:

1. The pending request's id and kind in the notification's `PendingIntent`. Buttons differ by kind:
   an approval gets "Allow once" and "Deny"; a single question with choices gets up to three
   buttons, or a `RemoteInput` for free text; several questions, and every password or secret, get
   "Open" only. A typed secret must never pass through a notification. Before Android 12 a button
   cannot ask for the lock (`setAuthenticationRequired`), so there "Allow once" and a question's
   choices are left out and the notification opens the chat; "Deny" and the field stay.
2. The action starts `ReplyWatchService` (`PendingIntent.getForegroundService`) [U 5]. A broadcast
   receiver's ten seconds are not enough for: ticket, connect, `session.resume`, answer.
3. The service opens a new `ChatConnection`, waits for `Link.Ready`, and looks for the *same*
   request id in `state.live.pending`. If it is gone (answered elsewhere, timed out, server
   restarted), it answers nothing and says "already answered".
4. It calls `connection.answer(...)`, then keeps watching as it does today, and posts the final
   "Hermes has replied".
5. Every outcome updates the notification, or the inline-reply spinner never stops. Unreachable
   server: "Couldn't send your answer. Open the chat."

Safety for approvals: the notification must show the whole command (`ApprovalRequest.subject`). If
it does not fit, offer "Open" only. "Allow once" is marked `setAuthenticationRequired(true)` (API 31
and later), so it cannot be tapped on a locked phone; below API 31 offer "Deny" and "Open" only
[U 6]. "Always allow" is never offered outside the app.

Answers to a question, typed or tapped, are marked `setAuthenticationRequired(true)` as well, as the
reply field of a finished reply is: only "Deny" can be tapped on a locked phone. Below API 31 the
mark has no effect, and a question can still be answered from the lock screen there.

Size M to L, with tests against `FakeGateway`. Replying with a new message to a finished reply is
the same machinery (`connection.send` instead of `answer`) and comes almost free once this exists.
Recommendation: ship the three cheap actions first.

**Channels.** Three notification channels: **Replies** (`replies`, default importance) for finished
replies and background activity; **Needs your answer** (`requests`, high importance) for a pending
approval or question in a chat (`postRequest`) and an approval waiting in a group chat; and
**Waiting for a reply** (`watching`, low) for the ongoing watch. Requests have a channel of their own
so that the system's Do Not Disturb or Modes can let only them through; the app keeps no quiet hours
of its own. A note that replaces a request after it is answered (`postNote`) goes back on Replies.
Replies and requests use separate notification IDs under the chat's tag. When posting either one,
Talaria cancels the other. This lets Android accept the new channel while it processes the cancellation.

**Ongoing replies.** Tapping a single watch opens the original dashboard, profile and chat or
group. For several watches, the private activity alias takes a snapshot before resuming any
foreground chat. The Running dialog lists those targets, including other saved dashboards.
A watch tap is separate from a completed reply tap. Only a single unlocked, non-group watch
offers Stop. A disconnected watcher or a rejected interrupt shows a failure message.
The public notification and hidden previews omit bot names and chat titles.

**Lock screen.** Reply notifications show reply text. Set `VISIBILITY_PRIVATE` with a public version
that says only "Hermes has replied", so the user's "hide sensitive content" setting is honoured.

Optional, Android 16 and later: make the "waiting for Hermes" notification a Live Update with
`setRequestPromotedOngoing(true)` and a short status text. The API exists in the SDK; the rules for being promoted were not checked [U 7].

## 8. Localisation

English is the default in `app/src/main/res/values/`. The matching resource directories are
`values-zh-rTW`, `values-zh-rCN`, `values-ja`, `values-ko`, `values-es`, `values-pt-rBR`,
`values-fr`, `values-de` and `values-it`. Each contains the same feature files as the English
catalogue, including labels for notifications, shortcuts, widgets and the Quick Settings tile.

To add a language, mirror the translatable resources from each XML file in `values/` into a
`values-<qualifier>/` directory. Preserve formatting arguments such as `%1$s` and `%2$d`.
For counts, supply the plural forms used by the target language. Resources marked
`translatable="false"` are shared across locales. Chat titles, messages from Hermes, model
names and server error details retain the language of their source.

Use `pluralStringResource` for counted messages and keep each sentence in a single resource so
translators can change the word order. Format dates and times with `DateUtils` or
`android.text.format.DateFormat`. Keep shortcut labels short enough for the launcher.

Gradle generates the app's locale list from the resource directories. The default locale is
`en-US` in `res/resources.properties`. On Android 13 and later, Settings → General
→ Language opens Android's per-app language picker. Android 9 through 12 use the system language.

Run `./gradlew :app:lintDebug` to check the resources. To try a translation on an Android 13+
test device with the debug build installed, use, for example,
`adb shell cmd locale set-app-locales me.zerot2.talaria.debug --locales pt-BR`.

## 9. Platform behaviour checklist

Target SDK 36 (now):

- [x] Edge-to-edge: `enableEdgeToEdge()` in `MainActivity`; there is no opt-out any more. The
      transcript pads for the keyboard and the navigation bar.
- [ ] `ShareActivity` and every new screen call `enableEdgeToEdge()` and pad for system bars.
- [x] Predictive back is on by default at target 36. The app has no `onBackPressed` and no
      `KEYCODE_BACK` handling; its two `BackHandler`s (chat list, files) work with it.
- [ ] Try the back gesture slowly on every screen on an Android 16 emulator: list to home, chat to
      list, search to list, sheets and dialogs [U 3].
- [x] Orientation and size restrictions are ignored on screens 600 dp and wider. The manifest sets
      none. Item 5 makes use of the room.
- [ ] Rotate and resize with a draft, picked files and an open model sheet: nothing may be lost.
- [ ] Opt in to `intentMatchingFlags="enforceIntentFilter"` (item 2).
- [ ] The window theme is `Theme.Material.Light`: check for a white flash at start in dark mode.

Before raising the target to 37:

- [ ] **Local network permission.** Apps targeting 37 need the runtime permission
      `ACCESS_LOCAL_NETWORK` to reach LAN addresses. A dashboard on the home network stops working
      without it. Declare it, request it at sign-in when the address is local, and explain a refusal
      in `error_unreachable` terms. The background check and the widget cannot ask; they must fail
      quietly. Whether a tailnet address counts was not settled [U 11].
- [ ] **Cleartext.** `usesCleartextTraffic` is to be deprecated in a future release. Move to a
      network security config whose base config permits cleartext; the app's own rule in
      `net/ServerAddress.kt` stays the real guard [U 12].
- [ ] **Widget bitmaps.** Over the memory limit is an exception at target 37, a log line below.
- [ ] **Large-screen opt-out is gone** at 37. Nothing to do if item 5 is in.
- [ ] **Keyboard after rotation.** On Android 17 the on-screen keyboard is not shown again after a
      configuration change the app does not handle. Decide whether the composer asks for it [U 17].
- [ ] **Certificate transparency** is on by default at 37. Test a dashboard behind Tailscale Serve
      and one with a private certificate.
- [ ] Password fields hide every character while a hardware keyboard is in use. Check the sign-in
      and secret fields still read well.

## Test plan

**JVM unit tests** (plain JUnit, as the existing ones).

| Test | Covers |
|---|---|
| `LaunchTest` | Every link form; percent-decoding; `send=1` over 2,000 characters; unknown host; ids and profiles with `/`, `..`, spaces, 500 characters; `talaria://chat/` with no id; notification extras; an intent with both data and extras |
| `ShareContentTest` | Text with and without subject; text over the limit becomes a file; `file://` rejected; more than 4 pictures; a 10 MB + 1 byte file; names with `/`, control characters, 300 characters |
| `InboxTest` | `take` returns once; unknown token; two shares do not mix |
| `ChatShortcutsTest` | Pinned first, capped at three; stable ids; another profile's scope is not opened; signed out gives none |
| `RecentChatsTest`, and `ActivityTest` extended | The background check writes chats, not task runs, and does not mark anything seen |
| `KeyShortcutTest` | Each row of the table in item 6; no action without Ctrl; repeats ignored |
| `TranscriptViewModel` (in `ViewModelTest`) | `accept` fills draft and attachments; a failed send restores them |
| `ReplyActionTest` with `FakeGateway` | Answer delivered; request already gone; server unreachable |

**Manual checks on an emulator.** The debug build's package is `me.zerot2.talaria.debug`; its classes
stay in `me.zerot2.talaria`. None of these commands was run for this spec [U 10].

```bash
P=me.zerot2.talaria.debug

# Links (quote the whole command: & is special to the device shell)
adb shell "am start -W -a android.intent.action.VIEW -d 'talaria://new' $P"
adb shell "am start -W -a android.intent.action.VIEW -d 'talaria://new?text=Hello%20from%20adb' $P"
adb shell "am start -W -a android.intent.action.VIEW -d 'talaria://new?text=List%20my%20files&send=1' $P"
adb shell "am start -W -a android.intent.action.VIEW -d 'talaria://chat/20261129_101502_a1b2c3' $P"
adb shell "am start -W -a android.intent.action.VIEW -d 'talaria://chat/../../etc' $P"   # must do nothing

# Share: text, then one picture
adb shell "am start -a android.intent.action.SEND -t text/plain \
  --es android.intent.extra.TEXT 'https://example.com' --es android.intent.extra.SUBJECT 'Example' \
  -n $P/me.zerot2.talaria.integration.ShareActivity"
adb shell content query --uri content://media/external/images/media --projection _id
adb shell "am start -a android.intent.action.SEND -t image/jpeg \
  --eu android.intent.extra.STREAM content://media/external/images/media/<id> \
  --grant-read-uri-permission -n $P/me.zerot2.talaria.integration.ShareActivity"

# Shortcuts, widget, background check (job id 1), tile
adb shell dumpsys shortcut | grep -A 12 "$P"
adb shell dumpsys appwidget | grep -B 2 -A 12 "$P"
adb shell cmd jobscheduler run -f $P 1
adb shell cmd statusbar add-tile $P/me.zerot2.talaria.integration.NewChatTile
adb shell cmd statusbar click-tile $P/me.zerot2.talaria.integration.NewChatTile

# Languages (API 33+), window size, keyboard, local network (then reboot)
adb shell cmd locale set-app-locales $P --locales zh-TW
adb shell wm size 1280x800 && adb shell wm size reset
adb shell input keycombination 113 42      # Ctrl+N
adb shell am compat enable RESTRICT_LOCAL_NETWORK $P
```

By hand, because `am` cannot build them: several pictures at once from Photos (`SEND_MULTIPLE`); a
PDF from Files; a direct-share target in the sheet; the same widget row tapped twice in a row
(the groundwork's `MainActivity` change); a share while signed out; sign out, then look at the
launcher menu, the widget and the share sheet (no titles may remain); the widget after "Clear cache"
in system settings; a tablet or foldable emulator for item 5; an attached keyboard for item 6; an
approval answered on a second device before the notification's button is tapped.

## Build order

| # | Item | Size | Why here |
|---|---|---|---|
| 1 | Groundwork (section 0) and links (2) | S | Everything else lands through `Launch` and the Inbox |
| 2 | Launcher shortcuts (3) | S | Small, and the share sheet and notifications reuse the same shortcut objects |
| 3 | Share target with direct share (1) | M | The most used way into a chat app from elsewhere |
| 4 | Target 36 checklist (9) | S | Should not wait for features |
| 5 | Quick Settings tile (7) | S | One class once links exist |
| 6 | Large screens: list and chat (5) | M | Contained in `ChatsRoute` |
| 7 | Keyboard shortcuts and text size (6) | S to M | Most useful once item 6 is in |
| 8 | Widget (4) | M | Needs the job's cache write; adds Glance |
| 9 | Notification actions: read, stop, conversation style (7) | S | REST and an existing connection |
| 10 | Locale config and the Language row (8) | S | Then each language is translation work, S each |
| 11 | "Open in new window" (5) | S | Two chats side by side from the system |
| 12 | Answer from a notification (7) | M to L | Needs the service to connect, answer, then watch |
| 13 | Target 37: local network permission, cleartext config (9) | M | Before the target is raised |
| 14 | Two chats in one window (5) | L | Last: the new-window route covers most of the need |

## Not in this spec

Wear OS (a watch app or tiles, and what a watch could do without push), Android Auto (messaging
templates need a conversation model and voice replies), and voice in any form are separate projects.
Each needs its own spec: none of them is an extension of the items above, and Auto in particular
depends on the voice work this app has ruled out for now.

## UNVERIFIED

1. Glance 1.2.0 builds and runs with this toolchain (Kotlin 2.4.21, Compose BOM 2026.11.01,
   compileSdk 37.2), and its WorkManager and DataStore dependencies sit well beside the app's own
   `JobScheduler` job. Its effect on APK size was not measured. Only the version number was checked.
2. The material3 adaptive API at 1.3.0: the names used in item 5 are from earlier releases
   (`NavigableListDetailPaneScaffold`, `rememberListDetailPaneScaffoldNavigator`, the two-pane
   directive for medium widths), as is what type the navigator's key must be to be saved.
3. How Navigation Compose 2.10.2 animates predictive back between `NavHost` destinations, and how
   `launchSingleTop` treats the same route with different arguments.
4. Whether a lock-screen widget host can show a widget declared `home_screen` only, and what
   `OPTION_APPWIDGET_HOST_CATEGORY` reports there.
5. That a notification action may start a `dataSync` foreground service
   (`PendingIntent.getForegroundService`) while the app is in the background, on Android 12 to 17.
6. How `setAuthenticationRequired` and `RemoteInput` behave on a locked device across manufacturers.
7. Live Updates: the manifest permission (believed `POST_PROMOTED_NOTIFICATIONS`), what a
   notification must have to be promoted, and whether `NotificationCompat` in core 1.19.1 covers it.
8. That a static shortcut's `targetPackage` must be a literal (hence the debug copy), and that a
   `share-target`'s `targetClass` resolves in the `.debug` build.
9. How many sharing shortcuts the system sheet shows, how it ranks them, and the per-activity
   shortcut limit on current devices.
10. Every adb command in the test plan: none was run. In doubt in particular: granting a MediaStore
    URI from the shell, `input keycombination`, `cmd statusbar add-tile` and `click-tile`,
    `cmd locale set-app-locales`, and the arguments of `cmd jobscheduler run`.
11. Local network protection and Tailscale: the Android 16 page lists 100.64.0.0/10 as local and
    also says VPN connections are excluded. Which wins for a tailnet address, and how the
    emulator's `10.0.2.2` is treated, needs a device.
12. When `usesCleartextTraffic` is actually deprecated, and that a base config permitting cleartext
    remains allowed.
13. Android 16 changes to `JobScheduler` for all apps (quotas, jobs running beside a foreground
    service): not re-read today, and they affect how often the widget's data is refreshed.
14. That AGP 9.5.3 still spells it `androidResources { generateLocaleConfig = true }` with
    `resources.properties`.
15. That Hong Kong and Macau Chinese fall back to `values-zh-rTW` and not to English.
16. Hermes side: the characters allowed in stored chat ids and profile names (the patterns in item 2
    are a guess from the id format in `docs/api/02-chat-streaming.md`), and whether the stock
    dashboard has a per-chat web address a shared link could be recognised by.
17. What Android 17's "keyboard not restored after rotation" means for a Compose text field in
    practice.
18. That the per-app language (API 33 and later) reaches strings read through the application
    context: widget, notifications, tile.
19. `intentMatchingFlags="enforceIntentFilter"`: that it leaves the app's own notification,
    shortcut and widget intents alone, and what it does below Android 16.
20. That Glance's `actionStartActivity` from a list row still starts the activity under Android 14
    and later background-launch rules without extra options.

## Settled while building steps 1 to 4 (2026-11-30)

Run on the emulator (API 36) with the debug build.

- **Built as planned**: `integration/Launch.kt` (`Launch`, `parseLaunch`), `Inbox`, `RecentChats`,
  `ChatShortcuts`, `ShareContent`, `ShareActivity`; the `talaria://` filter and `shortcuts.xml` (with its
  twin for the debug build); `MainActivity` acts on a fresh start and on every `onNewIntent`, and no
  longer tells taps apart by a timestamp.
- **One thing the plan missed.** Opening a chat with `launchSingleTop` while another chat is on top
  reuses that screen's place in the stack, and with it the first chat's view model: the new title over
  the old conversation, and shared content in the wrong chat. It was there for notification taps before
  this work. Chats and rooms are now keyed by what they show (`viewModel(key = …)`), and each request for
  a new chat gets a key of its own.
- **`[U 8]`** The static shortcut needs the debug build's own package: the twin file works
  (`dumpsys shortcut` shows `new_chat` with the `.debug` component).
- **`[U 19]`** `android:intentMatchingFlags="enforceIntentFilter"` is set. Notifications (the app's own
  pending intents), the launcher, shortcuts, links and the share sheet all still open the app. The app's
  own intents to `MainActivity` are links (`ACTION_VIEW`, `talaria://…`) so that they match a declared
  filter whoever delivers them. From `adb`, an explicit start needs an action and category now:
  `am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n …`.
- **Direct share works**: the system share sheet listed the three chats with "Talaria" under each, and
  picking one skipped the picker. A picture shared that way arrived prepared in the message field.
- **`am start … --grant-read-uri-permission` from the shell does not give the read grant** a real share
  gives: a picture shared that way is unreadable, and the share screen says so. Share from the Files app
  to try pictures.
- **Checklist for target 36**: `ShareActivity` calls `enableEdgeToEdge()`; a draft survives rotation;
  `values-night/themes.xml` gives the window a dark background before the first frame.

Decisions taken where the file left a choice:

- A link with `send=1` asks only when the message field is otherwise empty. With words already there
  the link's words are added to them and nothing is offered for sending.
- `talaria://bot/<profile>` reads the roster once and opens the bot's chat when it has one, else the
  Bots screen. Nothing is created for a request from outside.
- Shortcut use is reported when a chat is opened, not when a message is sent.

Not done from these four steps: the slow predictive-back pass over every screen `[U 3]`, and a look at
the start in dark mode on a real device.

## Settled while building steps 5 to 13 (2026-11-30)

Run on the emulator (API 36, debug build) unless a line says otherwise.

**Built**

- Tile: `integration/NewChatTile.kt`. `cmd statusbar add-tile` and `click-tile` work; the tap opens a
  new chat.
- Language: `generateLocaleConfig` with `res/resources.properties`; the Settings tab has a Language
  row (API 33+). `cmd locale set-app-locales` switches the app `[U 14]`.
- "Show chat titles outside the app": `Preferences.titlesOutside`. Off clears the chat shortcuts and
  leaves the widget with New chat only.
- Notifications: `notify/RequestOffer.kt` (what may be answered from a notification, pure and tested),
  `ChatNotifications.post` / `postRequest` / `postNote`, `NotificationActionReceiver` (Mark as read),
  and `ReplyWatchService` (Stop on the ongoing notice while one reply is followed; an answer starts the
  service, which connects, answers, and goes on following the reply).
- Keyboard: `integration/Shortcut.kt` (`shortcutFor`, pure and tested), `ui/Keys.kt`, text size in
  `Preferences.transcriptScale`, also as a row on the Settings tab.
- Widget: `integration/widget/` (`WidgetRows.kt` pure and tested, `ChatsWidget.kt`). The background
  check now keeps the first page of the chat list and redraws the widget.
- Large screens: `NavigableListDetailPaneScaffold` inside `ChatsRoute`; `ui/ChatPanes.kt`
  (`ChatPane`, `PaneStores`). "Open in new window" on screens 600 dp and wider.
- Target 37: `res/xml/network_security_config.xml` replaces `usesCleartextTraffic`;
  `ACCESS_LOCAL_NETWORK` is declared; the sign-in screen asks for it and explains a refusal, but only
  on Android 17 with the app targeting 37, so that code does nothing yet.

**Where the plan was wrong, or said nothing**

- **Shortcuts are caught by the activity, not by a Compose modifier.** `Modifier.onPreviewKeyEvent`
  hears a key only while something inside it has focus; on the chat list nothing has. `MainActivity`
  overrides `dispatchKeyEvent`, and the UI tells it what a shortcut means.
- **"Open in new window" needs an activity of its own.** A start of the activity that is already on
  top of the task is handed to that one when its launch mode is `singleTop`, whatever the flags
  (`START_DELIVERED_TO_TOP`). `WindowActivity` is `MainActivity` under another name, not exported.
- **WorkManager and the app's job shared a number.** Glance draws through WorkManager, whose job ids
  start at 0 by default; `ActivityCheckJob` is job 1, and two jobs with one number replace each other.
  WorkManager now gets 100000 to 200000 (`TalariaApplication.workManagerConfiguration`, and its
  start-up initialiser removed in the manifest). `work-runtime` is named at 2.12.0 for that `[U 1]`.
- **A request is matched by what it asks, not by its id.** The answer travels on a new connection,
  where the same request may carry another id: `PendingRequest.mark()`.
- **The widget reads its data inside the composition.** `updateAll` on a widget that is showing does
  not run `provideGlance` again, so the content re-reads the kept list when the app says it changed.
- **A chat in a pane keeps its state in `PaneStores`**, on the chat list's back-stack entry, cleared
  after another chat is shown. A draft survives rotation, and is dropped on choosing another chat, as
  it is on a phone when leaving a chat.

**Answers to the open points**

- `[U 1]` Glance 1.2.0 builds and runs with this toolchain. APK size not measured.
- `[U 2]` Adaptive 1.3.0: the names are as written; `navigateTo` and `navigateBack` suspend; the
  navigator's key is saved as a `java.io.Serializable` data class.
- `[U 5]` A notification's button started the `dataSync` service from the background (Android 16).
- `[U 10]` `input keycombination`, `cmd statusbar add-tile` / `click-tile` and
  `cmd locale set-app-locales` work as written.
- `[U 18]` With the app's language set to zh-TW the Settings tab is in Chinese; the tile, widget
  and notifications were not looked at in that language.
- `[U 20]` A tap on a widget row opens that chat, and New chat a new one (Android 16).
- Two panes start at 840 dp. The medium-width variant was not tried: there is no foldable image here.

**Seen working**: every shortcut in the table (send, stop, the three text sizes, new chat, search,
Account); the tile; the widget placed on the home screen from the picker, its rows and its button;
list and chat side by side at 1280 dp with the open chat marked, switching chats, a link selecting
the pane, Ctrl+N, the back arrow; a second window as a task of its own; a draft kept through
rotation; "Stop the reply" on the ongoing notice; a command denied from the notification, after which
the reply was followed and announced; Mark as read.

**Not verified**

- "Allow once" from a notification, and the lock it asks for `[U 6]`; a typed answer and choice
  buttons for a question (the agent did not ask one); the "already answered" and "could not send"
  notes.
- The widget picker showed the app's icon, not the generated preview, although the system reported
  the preview as set.
- The widget on a lock screen `[U 4]`, in dark mode, and at its one-line size.
- A real hardware keyboard: the composer's focus on opening a chat, and Android's shortcut list.
- Two windows side by side on a tablet or foldable: the emulator is a phone and put the second
  window on top.
- Everything about Android 17: the local-network permission `[U 11]`, cleartext `[U 12]`, the keyboard
  after rotation `[U 17]`. There is no API 37 system image here.
- The slow predictive-back pass `[U 3]`, now also inside the two panes.

**Step 14, two chats in one window, added later.** A long press on a chat offers "Open beside the open
chat" on a wide window with a chat open. The second chat is the scaffold's third pane
(`ListDetailPaneScaffoldRole.Extra`):

- At 1280 dp the window holds three panes: list, first chat, second chat. At 900 dp it holds two, and
  the list is a step back. Seen on the emulator at both widths.
- Each chat has state of its own (`PaneStores.keepOnly` takes the set of keys on screen). One chat is
  not shown twice: the menu leaves the open one out.
- Keyboard shortcuts go to the chat that has the focus (`ChatKeys.prefer`); Ctrl+Enter sent from the
  second chat in the try.
- **Back is one step at a time** (`BackNavigationBehavior.PopLatest`). The scaffold's default pops until
  the layout changes, which closed both chats when the second was closed. A chat opened the ordinary
  way now takes the place of whatever chats are open, so the history is never longer than list, first
  chat, second chat.

## Three passes over the whole app (2026-11-30, later)

On the emulator (API 36), after everything above was built.

**Traditional Chinese.** Every screen looked at in zh-TW.

- The translations are all in `values-zh-rTW/strings.xml`, and no text is written into the code
  (checked by search; the two files hold the same names). What had drifted was the wording inside
  that one file: "聊天" early and "對話" later for a chat, and "profile" left in English in places.
  One word each now, and a glossary heads the file.
- Five capability tabs did not fit a phone: the last name was cut. The row scrolls.
- Rows inside sheets and dialogs had a background of their own, a lighter patch on the sheet.
- The task editor's delivery targets were the server's English names; "save only" and a bot's chat
  are named by the app. Their rows were too low to hit.
- Not translated because the server sends them: toolset names, skill and plugin descriptions.

**The back gesture**, as an edge swipe, finished and begun-then-taken-back.

- A chat, the account screen, a sheet and a dialog each close by themselves; the list leaves the
  app; a gesture taken back leaves the chat and its draft as they were.
- With the search open the first gesture puts the keyboard away and the second closes the search.
  That is Android's order, not the app's.
- **Found and fixed:** inside a subfolder of Files the gesture left Files altogether. The folder
  history was not observable state, so the screen's back handler never heard that it had something
  to go back to.

**Dark mode.** The list, a chat with a preview page, a diagram, formulas and code, the account,
providers, capabilities, a bot's page and the widget: nothing to fix.

**Found on the way: the key forms could be captured.** The window was marked secure, but a dialog or
a sheet is a window of its own, and those were not. `SECURE_DIALOG` and `SECURE_SHEET`
(`ui/SecureWindow.kt`) mark the form itself; a screenshot of the key form is now black. The extra
headers sheet got the same.



## Profile-specific notifications and tabletop conversations

Notifications and their tap, read, reply and approval actions carry their originating dashboard and profile. A room has its own notification identity even when a chat shares the same ID. Signing out removes the dashboard's notifications, including entries posted by earlier versions.

On Android 13 or later, Talaria offers notification setup once on the signed-in home screen when Android's notification permission is pending. Tapping **Enable message notifications** requests the system permission. Dismissing the offer or answering the system prompt leaves the Android notification settings reachable from Settings → Notifications. After permission is granted, users who are subject to battery optimisation can answer Android's own dialog asking to let Talaria run in the background (`ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, so they need not find the app in a list) or dismiss the follow-up. The battery row under Settings → Notifications asks the same way, and once the exemption is granted opens the app's own page, where it can be taken back. Android handles the user's battery choice.

The foreground watcher follows a reply after the user leaves its chat. Periodic checks for other replies and scheduled task results use a separate 15-minute schedule; a scheduled report is also looked for about a minute after its task was due ([Scheduled report notifications](#scheduled-report-notifications)). Android decides when the scheduled work runs, including on devices where the user adjusts battery settings.

Private and group conversations use the same horizontal-hinge layout. The upper pane contains the transcript and the lower pane contains the pending cards and composer. The phone layout uses the available height when the keyboard leaves too little room below the hinge. The Android instrumentation suite simulates posture transitions and exercises profile chip dragging and accessible moves. [Mobile coverage review](../api/mobile-parity.md)

## Scheduled report notifications

A scheduled task whose result is delivered to the inbox (`deliver: inbox`, Hermes after v0.23.5) files its run as an unread item of its profile's inbox. Unless [real-time notifications](#real-time-notifications-over-unifiedpush) are set up, Hermes cannot push to a phone, so the app looks; what it does when it has looked is one step, `ScheduledReports.check` in `notify/ScheduledReports.kt`.

**The step.** One gateway connection: `profiles.list`, then `inbox.list` (limit 50) for the profile in use and for every bot that is not hidden, at most twelve profiles. For each inbox the pure function `newReports` decides what is news: an item that is unread on the server, finished, and not yet in this device's `ReportMarks` (kept by `ReportStore` in the dashboard's cache, per account and profile). Unread is the server's word, shared by every client, so a report read on the web is not announced; the marks only stop a second announcement here. The first look at an inbox announces nothing. A run that still reads as running is left unrecorded and is announced once it reads as finished. The step also takes away the notification of a report that has been read meanwhile, and publishes the unread counts (`ReportStore.unread`).

On a server without `inbox.list` (RPC error -32601, Hermes 0.23.5) the step does what the background check always did: `GET /api/sessions?source=cron` for the profile in use, new runs told apart by `Seen`, announced as chats on the Replies channel with the last words of the transcript. On a server with an inbox, the periodic check still announces that way the runs no inbox holds.

**Who calls it.**

| Caller | When |
|---|---|
| `ActivityCheckJob` | About every 15 minutes, for every signed-in dashboard that is not muted. For the dashboard on screen it runs this step only: the chat list shows the rest. |
| `ReportWatch` (`notify/ReportWatch.kt`, started by `TalariaApplication`) | While an activity is started: once on coming to the screen, then about 2.5 seconds after each `cron.changed` broadcast on the dashboard in use, and again every 10 seconds, up to a minute, while an item still reads as running. One listening connection, closed when the app is left. |
| `ReportWakeJob`, started by the alarm of `ReportAlarms` (`notify/ReportAlarms.kt`) | About a minute after a task's `next_run_at`, for the dashboards whose run was due. See below. |

`cron.changed` is watched on the profile the gateway itself runs as. A task of another bot that finishes while the app is open may therefore wait for the wake-up after its run, or for the periodic check.

**The wake-up after a run is due.** Each task says when it runs next (`next_run_at` of `GET /api/cron/jobs`), so the app need not wait for the periodic check. The arithmetic is in `notify/ReportPlan.kt`, pure functions with `ReportPlanTest`; `notify/ReportAlarms.kt` keeps the result and talks to Android.

- *Learning the next run.* After `ScheduledReports.check`, the periodic check, `ReportWatch` (so also after every `cron.changed`) and the wake-up itself call `ReportAlarms.learn`: one `GET /api/cron/jobs` without a profile, which lists every profile's tasks. `upcoming` takes the tasks that are enabled and not paused and that the check covers (`coveredBy`: the profile in use and every bot not hidden; on a server without an inbox the profile in use only) and returns the earliest `next_run_at`, moved back to take along runs due within a minute of it. The schedules screen hands over the list it reads (`ReportAlarms.noted`), which only ever brings the next run forward: it may hold one profile's tasks. The result is a `ReportPlan` per dashboard id in the app's private `report-wakes` preferences, so a wake-up is planned without the network and without unsealing the saved dashboards.
- *The alarm.* `nextWake` picks the earliest plan over all dashboards, one minute after the run is due (Hermes starts due tasks once a minute and moves `next_run_at` on as it starts one), and not within five minutes of the last wake-up: a task that runs every minute wakes the device every five. Two alarms are set for that moment, and whichever fires first cancels the other: `setAndAllowWhileIdle`, which Android lets through while the device is idle but may deliver late by three quarters of the wait it was set with, an hour at most; and `setWindow`, held back while idle but otherwise late by ten minutes at most however far ahead it was set. Neither needs a permission. An exact alarm would need `SCHEDULE_EXACT_ALARM`, which the app does not ask for. A one-off job with a minimum latency was not used: its delay is timed by the same inexact alarms, it does not run at all while the device is idle, and an expedited job, which does, may not carry a delay. Every `learn` sets the alarms anew, so each periodic check that runs before a task is due shortens the wait and with it the lateness.
- *The work.* The receiver has seconds, so it records the wake-up and starts `ReportWakeJob` (job id 2): expedited from Android 12 on, which runs at once and also while idle, an ordinary job before that or when the day's expedited time is used up. `ReportAlarms.wake` takes the plan of each dashboard that is due (so a server that cannot be reached is not asked again five minutes later), looks the dashboard up by id, and runs `ScheduledReports.check`. While a run is still going (`live_execution` of a covered task, an inbox item that reads as running, or a task due in the last ten minutes that has not started) it looks again every 20 seconds, six looks and 100 seconds at most, and once more five seconds after the run has ended. A run still going after that gets another wake-up five minutes later, twice at most; a longer run is left to the periodic check. What is new is decided by `ScheduledReports.check` alone, under its lock per dashboard, so a wake-up and a periodic check at the same moment announce a report once.
- *Staying in step.* The alarms follow "Check for new activity" and each dashboard's own mute. Switching the checks off clears the plans and cancels alarms and job; signing out or removing a dashboard drops its plan (`onGone`); muting one drops it too, and unmuting reads its tasks again (`ReportAlarms.follow`). A session ended by the server is noticed at the next wake-up, which drops the plan. Android forgets alarms at a restart and at an update of the app: `ReportAlarmReceiver` sets them again on `BOOT_COMPLETED` and `MY_PACKAGE_REPLACED`, and a run that was due meanwhile is looked for as soon as the five minutes allow.
- *What stays with the periodic check.* Tasks made or changed on another device while the app is closed, tasks of a hidden bot, a run longer than about a quarter of an hour, a dashboard that could not be reached at its wake-up, and everything that is not a scheduled report.

**The notification.** Channel `reports` ("Scheduled reports", default importance), created beside the existing channels, which are left as they are. Title: the task's name; text: the inbox item's `preview` through `ChatNotifications.plain`; no transcript is fetched. Behind the app lock it names only the dashboard, as a reply does. While the app is open it is still a system notification, as a reply in a chat that is not on screen is; the one exception is the inbox of that profile being on screen, which reads itself again instead.

**The tap.** The intent goes to the private `InternalChatLaunch` alias with `LaunchExtras.REPORT` (the run's session id), the dashboard id and the profile; `parseLaunch` makes it a `Launch.Report`, and no link from outside can. `TalariaApp` first shows the dashboard it names, as for a chat, then opens `InboxRoute(profile, report)`: the report expanded and marked read (`inbox.read`) under its original profile. The notification opens only the matching session among the latest 200 runs. If the run is absent, the screen says so and offers a retry. The title bar opens the full inbox. While viewing one run, other reports can still notify the user.

**In the app.** On a server with an inbox, the Scheduled tasks screen has it behind a bell with the unread count; the Scheduled tasks row in Settings carries the same count. The count is the sum over the profiles the step read; the inbox screen lists the other profiles that have unread reports and opens theirs.

## Private inbox

Open Notifications and tap the lock icon at the far right of the toolbar to open Private inbox. A device credential or biometric check gates access.
Choose **Ask a bot to help set up** or **Pair manually**. The bot picker uses the current
dashboard’s visible profiles. Selecting one opens an editable new chat on that account and
profile. A pre-existing draft or attachment blocks insertion. Only the localized request and
a link to the reviewed Talaria skill at a fixed revision are supplied. The action never submits the draft or installs a skill.
After pairing, use **Teach another bot** under the info icon. The environment value picker
keeps its separate pairing and selection flow.

For manual setup, tap the info icon at the top right. Install the required CLI with `make install`
from the Mac’s `talaria-cli` directory. Pairing and fingerprint confirmation work offline.
Choose a local device alias, such as `phone` or `tablet`, and use it for `NAME` throughout.
Run `talaria pair NAME` on the Mac, scan the QR or enter the code, then compare the
fingerprint and run `talaria confirm NAME FINGERPRINT`. Use `talaria devices` to look up an alias.
Run `echo Test | talaria send --to NAME`. The first send prompts in Terminal for the same
dashboard HTTPS origin, username and password. For unattended sends the guide shows an
optional advance login command for compatible HTTPS origins. The pairing code contains the shared
secret. Android imports it as a non-exportable AES key under a per-dashboard account alias.
The dialog blocks screenshots and closes on backgrounding, except during QR scanning or export.
Only explicit actions copy, export or offer a regular chat draft.

The client lists `Talaria-Inbox-v1` through `GET /api/files`, downloads selected compact JWE
objects with `GET /api/files/download`, and verifies the authenticated id and expiry before
trusting the filename. For a one-time item it requires a successful `DELETE /api/files`
before display. In the key picker, selecting a message checks its type and format without
showing its title or contents. Going back, selecting a file or choosing invalid text leaves
the message in place. Only **Use this value** consumes a valid one-time message, and a failed
deletion keeps the field unchanged. Expiry is local with opportunistic cleanup, with no guarantees about backups
or concurrent access.

An optional Android wake-up uses the existing UnifiedPush registration. Enable `private_inbox`
in Talaria Notify and use the separate `talaria push NAME CODE` shown in the paired inbox.
Use `talaria push NAME off` to stop. Only the CLI calls the authenticated
`POST /api/plugins/talaria-notify/private-inbox`. The app accepts only a Web Push decrypted
for this installation containing exactly `talaria.inbox.v1.` and the current 24-hex key id.
This is an untrusted hint. It never opens a file, marks it read, supplies a title or navigates
to a sender-chosen chat. Tapping opens the locked inbox on the matching dashboard.

## Bot credentials and login requests

The chat overflow menu opens **Keys and website logins** for that chat’s profile. In Providers
the website login row opens a secure dialog. The list reads only login metadata from
`vault.list`. A new entry through `vault.add` has an HTTPS origin and a login secret containing
the identifier, identifier type and password. Use an international number starting with + for
phone identifiers. Removal uses `vault.remove` with the returned id and the same profile.
Model keys use the existing provider settings and `PUT /api/env`. Sharing a key with other
profiles is a separate choice, off when the dialog opens. A key selected from the private
inbox can be saved only to the current profile. Remove that selection to enter a shared key.

During a conversation Hermes can request `secret`, `vault.save_login`, `vault.unlock_prompt`
or `vault.code`. The answer uses the request id on the original gateway connection.
The interactive login payload has only identifier and password. Declining sends an empty
value. A login for an invalid or non-HTTPS origin can only be declined. Never put credentials
in the prompt text. Saving a login authorizes the host vault to retain it. Whether a site can
complete login depends on the agent’s browser, vault backend and the site’s own challenges.

After you choose **Use this value**, the form shows a fixed mask. The selected value stays
out of the editable field, keyboard, accessibility tree, clipboard and chat draft. You still
need to submit the form. At this point a one-time message has been consumed, even if you
cancel the form. Selecting a file or invalid text leaves it in the inbox.

On a phone with a screen lock, submitting a Hermes credential request, saving a provider
key or changing a website login opens the system verification prompt. Cancelling it sends
nothing. Pairing and opening the private inbox always require a screen lock.

The bell overlays credential requests from live transcripts on the dashboard’s waiting
sessions. Only routing information is collected. Closing a transcript, losing its connection
or settling the request clears that local indication. Background alerts use the existing
reply watcher and open the chat. They cannot submit a credential from a notification.

## Real-time notifications over UnifiedPush

Optional, off by default, per dashboard. Everything above keeps working without it and stays on as the fallback; with it, a scheduled report or a reply is announced when Hermes says so and not when the app next looks.

**The path.** Hermes's bundled plugin `hermes-mobile-app-connector` (Hermes 0.23.6) posts each notification to `{relay_url}/notify`, where the relay address is what a profile was paired with. The plugin `talaria-notify` ([hermes-talaria-notify](https://github.com/0t2/hermes-talaria-notify)), installed on the same Hermes, listens there on loopback and forwards the body, encrypted as RFC 8291 Web Push, to the UnifiedPush endpoint of every device registered for that profile; the distributor app the user chose (ntfy, for one) hands it to `PushEvents` (`push/Push.kt`), the app's `PushService` of the UnifiedPush connector library, which has already taken the Web Push layer off. The app itself talks to the dashboard only. No Google service is involved: the connector has no FCM part.

**Silent progress.** A local reply watch uses the chat connection's live tools and text, even without a push plugin. Its clock starts when the watch starts. The notification combines watched chats and offers Stop only for a single eligible chat. Lock-screen text stays generic.

For work on other clients, enable **Live progress** separately on each device and dashboard. This option requires an active protocol 1 relay advertising `activity: true` with matching builds. Changing it replaces the device registration with or without `"activity": true` and leaves an existing verified profile pairing alone. Older connectors may send no snapshots. Each update uses a push from the distributor's quota.

`ReplyProgress` accepts only decrypted Web Push snapshots for a signed-in dashboard with notifications and progress enabled. The connector's `/activity` snapshots contain opaque identifiers, time, phase and tool counts. A newer sequence replaces that source's state. An empty snapshot clears it. Stale, malformed and unknown versions are ignored. Remote progress expires within five minutes of forwarding and never enters notification history. A local watch takes priority to avoid duplicate notifications. Tapping a remote summary opens the app because opaque IDs cannot directly open a specific chat.

**Pairing** (`Push` in `push/Push.kt`; `NotifyPairer`, `PushApi` and `NotifyApi` in `push/PushApi.kt`). Each dashboard registers with the distributor under its own instance, the dashboard's id, so each has an endpoint of its own and a message says which dashboard it is for. The phone names itself to each Hermes with a random device id, made once per dashboard and kept in `push.bin`. On an endpoint (`onNewEndpoint`, which also answers the registration the app repeats at every start):

1. `GET /api/plugins/hermes-mobile-app-connector/setup` lists the profiles; a 404 means that plugin is absent (`PushHost.NoConnector`).
2. `GET /api/plugins/talaria-notify/agents/default/status`: a 404 means Talaria Notify is not installed (`NoNotify`); a `protocol` other than 1 is a version one side cannot talk to (`Mismatch`); `relay.listening` and `relay.restart_needed` say whether it runs. The plugin calls a profile an agent, since Hermes takes a parameter named `profile` as its own.
3. For each profile not yet registered with this very endpoint: `GET …/agents/<name>/status` for its `relay_url`, `PUT …/agents/<name>/devices/<device id>` with `{"endpoint", "p256dh", "auth"}`, then `POST /api/plugins/hermes-mobile-app-connector/pair?profile=<name>` with `{"relay_url": …}`. An endpoint that is not `https://` is refused by the app itself unless the status says `allow_http_endpoints`. The answer's `install_id` and `preview_key` are kept per dashboard and profile in `push.bin` (`PushStore`), sealed with the Keystore key as the saved dashboards are, with a mark of what was registered (`NotifyPairer.mark`: a hash of the device id, the endpoint and its keys). A profile that is paired already keeps its keys, so every device of a profile opens its notifications alike.

`Push.sync` runs when the distributor answers, after every periodic check, and when the settings page opens. It skips dashboard requests for a pairing checked successfully in the past 24 hours when the registration and any known profile roster match. A changed endpoint or keys triggers a dashboard sync immediately. A missing distributor and an unreachable dashboard are shown as pairing problems. From the settings page it also asks whether each profile still sends here (`NotifyPairer.holds`): `GET …/pair?profile=` for the relay address and `install_id`, and the plugin's status for the device id. What is gone is made again (the plugin drops a registration its push server no longer knows); a profile whose relay address is no longer the plugin's, because the Hermes Mobile app was paired since, is shown as such and left to it until the user pairs again. Turning the feature off, signing out or removing the dashboard (`Dashboards.onLeaving`, while the session can still say so) sends `DELETE …/agents/<name>/devices/<device id>` for each profile; where the answer says no device is left and the profile still sends to the plugin, `DELETE …/pair?profile=` follows. Then the app unregisters from the distributor.

What the page says when something is missing, by `PushHost` and `PushProblem`: the Hermes Mobile plugin absent; Talaria Notify not installed, with the command that installs it; a plugin too old, with the command that updates it; a plugin newer than the app; a plugin that is installed and not running; an endpoint that is not `https://`.

**A message** (`push/PushMessages.kt`, pure functions with `PushMessagesTest`). `openPush` reads `hermes.sealed.data`: base64, twelve bytes of nonce, then AES-256-GCM under `preview_key` with `hermes-preview-v1:<install_id>` bound in. Every pairing of the dashboard is tried, since which profile it is from is inside. Only what was sealed is believed. `routePush` then decides:

| Pushed | Becomes |
|---|---|
| `delivery` with source `cron` | `ScheduledReports.pushed`: the scheduled-report notification, same channel, same tap into the inbox item. The task's name (the `subtitle`) is its title. |
| `reply` | The chat's notification as the periodic check posts it (`ChatNotifications.post`), titled from the cached chat list where the chat is in it. Not while the app shows that dashboard, and not when the chat's notification is a reply posted within the last minute, as the reply watcher's is (`showsPush` over `ChatNotifications.shown`); one that still says the agent waits for an answer is replaced. The chat is marked seen so the periodic check stays quiet. |
| A body that is a mark of silence (`[SILENT]…`, `NO_REPLY`, …) | Dropped. `isSilence` (`notify/Silence.kt`) is the one test, shared with the app's own checks: `newReports` leaves a silent run out of what the inbox announces, and `isAnnounced` keeps a scheduled run's own chat that ended on silence from being announced where there is no inbox or the run was not filed. Both still record it, so it is never mentioned later. Hermes 0.23.6 does not deliver a silent run, so it files none in the inbox (filing is part of delivery in `cron/scheduler_delivery.py`, and a silent run is logged as "skipping delivery"; `inbox.list` itself was not asked). |
| `approval`, `clarify` | The chat's notification on the "Needs your answer" channel, without answer buttons: a push does not carry the request an answer needs, so tapping it opens the chat. Not while the app shows that dashboard, and not over a request the reply watcher already shows with its answers; it does take the place of a reply's notification, however new.
 Not yet seen from a running Hermes: the kinds are the plugin's, the test is `PushMessagesTest`. |
| `input`, `sudo`, `secret`, `system`, `turn_error`, `credits`, a `delivery` from anything but a scheduled task | Logged by kind and ignored. |

**Once, not twice.** `ScheduledReports.pushed` and `ScheduledReports.check` share the lock per dashboard. A pushed run is recorded by its session id (`ReportStore.pushed`, per account, since a push names the profile in its own way: `default` where the app has none chosen) and `newReports` leaves those out; a run the check has already recorded is not announced again by its push. Both use the same notification tag where they name the profile alike.

**Limits.** One profile holds one relay address: several Talaria devices through the plugin, or the Hermes Mobile app, not both. The plugin keeps at most 16 devices per profile. Whether a push reached the distributor's server shows in the plugin's status and in `hermes talaria-notify doctor` on the Hermes host; the page names that command and does not show the last result itself. Of the three forms the plugin's protocol describes, the app opens the sealed one; an open or trimmed message and the plugin's test message are ignored, and the app's own checks find the news. A message is at most 4096 bytes after encryption. No VAPID key is sent; a distributor that wants one fails the registration.

## The list of notifications

Everything that waits for the user in one place, reached from the Chats tab: the bell on Agents, Recent chats and Projects and history, a "Waiting for you" shelf in the chat list, and the summary of a group with multiple notifications. The bells and the notification list share a count, refreshed when the screen opens, when local alerts or report counts change, and every 30 seconds while visible.

**What waits** (`notify/Attention.kt`; `attention` is a pure function with `AttentionTest`). `readAttention` asks the server each time, with routes the app already used: `GET /api/sessions` for the chats of the profile in use and, with `profile`, of every other bot shown (`unread`; at most twelve bots, asked together), `session.active_list` and `approval.pending` for those where the agent waits, `profiles.list` for the bots, and `inbox.list` for the profile in use and every bot shown (`ScheduledReports.read`, at most twelve). Requests come first, then unread reports, then replies, newest first within each group. A bot's own chat goes by the server's `unread` when the bot's list of chats holds it; when it does not, or the list could not be read, it counts as unread the way the Bots tab says it (`bots-seen` in the cache): the roster carries no unread flag. Whether another bot's chat waits for the user is asked with `session.active_list` and `approval.pending` carrying that bot's `profile`, over a socket per bot, three at a time; a gateway that does not serve the bot answers `profile_mismatch` and the chat is then listed by `unread` alone. Another bot's chats are listed, not watched: the background check still reads only the profile in use, so no notification is posted for them. Group chats have no unread state on the server, so a room appears only among the recent notifications. A dashboard without `inbox.list` lists no reports as unread; its report notifications still land among the recent ones. A part that cannot be read leaves the others, and the screen says so.

**What was shown** (`notify/NotificationLog.kt`, with `NotificationLogTest`). Each notification the app posts about a chat, a request, a report or a room is kept as a `Note`: at most 200, for 30 days, one per chat, room or report (a later one replaces the earlier, as its notification does). The file is `notifications.bin` in storage that is not backed up, sealed with the Keystore like the saved dashboards. With the app lock on and "hide notification text" set, a note is kept without its words, and turning that setting on strips the words already kept. A dashboard's notes go when it is signed out of or removed. The log belongs to this phone only; it is never the source of what is unread.

**The screen** (`ui/notifications/Notifications.kt`, `NotificationsRoute`). The lock icon in the top bar opens the private inbox. Each unread category shows its count. Swipe or hold a readable row to mark it read, or use the checkmark. A failed update can be retried. "Recent on this phone" is the log without what is listed above it. A report opens in the inbox of its profile, a chat or a room opens as its notification would. An unread reply opened from the list, shelf, agent feed or an Android notification is marked read on its original profile once the active chat loads its contents. Opening a request leaves it pending. A report is marked by the inbox when opened. The tick marks one read (`inbox.read`, or `PATCH /api/sessions/{id}` with `unread: false`, and the mark the Bots tab keeps for a bot's own chat); "Mark all as read" does that for everything but requests, which are answered in their chat. `AttentionViewModel` is kept with the dashboard's list screens, so the Chats tab and the screen show one reading. The shelf on the Chats tab shows at most three of what the list does not show itself (reports, and other bots' replies): unread chats are already bold there, and chats that wait already have their card.

**The group** (`ChatNotifications.show`, `summarise`, `tidy`). Every notification about a chat or a report is in one group with a summary of the app's own. Before, Android bundled four or more under a summary that opened the app and, being auto-cancelled, took every notification of the bundle with it when tapped. With one item, the summary uses that item's tap action, including after a larger group shrinks to one. With several, it opens the dashboard's Inbox overview. The summary never auto-cancels the group. It is taken away when its last notification goes: after the app cancels one, when one is swiped off (the delete intent), and when the app comes to the screen, since a tapped notification is gone by then. Cancelling a summary cancels its children, so it is never cancelled while one is left.
