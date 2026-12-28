# Everything Talaria does

The full list, for people who want the detail. The [README](../README.md) has the short version.

Talaria requires Hermes 1.0.0 or later. The server announces which chat protocol and features it offers on each connection. See the [test environment](test-environment.md) to run it locally.

- **Sign-in** with a dashboard username and password, or in a browser when the dashboard signs in
  through the Dashboard’s configured OIDC identity provider. The session is saved encrypted and renews itself.
- **Several dashboards**: each saved one has its own row (the card at the top of Settings → Dashboards, or the menu
  of the chat list's search field): switch, rename, mute, sign out (the row stays), remove. One is on screen at a
  time; the others are still checked for replies, and a notification names its dashboard and switches to
  it when tapped. A token is only ever sent to the dashboard it was issued by: each has its own session,
  HTTP client and kept files. "Ask which one at start" opens the list and connects to nothing until you pick.
- **Sign-in by link or QR code**: `talaria://connect?url=…&username=…`, scanned inside the app, pasted, or
  opened from elsewhere. It only fills in a sheet to confirm, and sends nothing until you continue. A
  password is taken from a code scanned inside the app, never from a link that arrives from outside. A
  link cannot change a saved dashboard. "Need help connecting?" builds a prompt to send to Hermes itself.
- **Extra headers** per dashboard, for a proxy in front of Hermes (a Cloudflare Access service token, or
  any header): sent to that dashboard only, over https only, and not readable once saved. A refusal by
  the proxy is told apart from Hermes ending the session, and does not sign you out.
- **App lock** (Settings → Privacy and security): fingerprint, face or the screen lock at start and after a set time away.
  Replies are still followed while locked; notifications then hide their content and have no buttons.
- **Chats**: list, search, pin, rename, archive, delete; new chats.
- **Live conversation**: replies stream in with Markdown, thinking and tool calls; Stop; approvals
  (allow once / for the chat / always / deny), questions from the agent, and requests for a sudo password
  or a secret value; pictures in both directions; files of any kind sent with a message (up to 10 MB each, 16 MB on a Webapp dashboard); a larger
  one, up to 100 MB, is uploaded to the Hermes host (asked first unless you turn that off), shown as a
  chip you can take off, and named to the agent by its path. Settings → Profile picks the folder,
  also one mounted in Docker, and opens it in Files for cleaning up.
- **Sending while a reply runs**: the send button asks what the message is for: answer it after this
  reply, hand it to the agent while it works (steer), or have the model drop what it is writing and
  follow it instead (redirect). Pictures and files can only wait. A message that waits is kept in the app
  until the reply ends, and can be changed or removed until then; stopping the reply ends only the reply,
  and what waits goes out next, one at a time. Leaving the chat hands what waits to Hermes's own queue,
  where it can no longer be changed. Stop discards it on a dashboard that runs the chats itself. On a
  gateway that runs the chats (Hermes 1.0 by default), Stop leaves the queue to run on; when another
  client has held it, a line above the message box says what waits, and **Send now** or the next
  message lets it run. An older gateway can continue with the next queued message after Stop. What
  waits in the app is lost if Android ends the app.
- **A reply lost to a restart**: when Hermes is killed in the middle of a reply, a gateway that runs the
  chats cannot say how that turn ended and starts nothing more in the chat. The app says so above the
  message box, and **Discard** gives the lost reply up so that what was sent since is answered.
- **Slash commands**: typing `/` lists the commands and skills of this Hermes; what a command prints is
  shown below the conversation, marked as not part of it. `/stop`, `/model`, `/compress`, `/queue` and
  `/steer` use the app's own controls.
- **Usage and compression** shows how much of the context window is in use. Open Usage from the chat's
  More menu or from the meter on wider screens to see tokens, requests, speed and cost. Where the
  gateway runs the chat, the sheet reads the usage reported with replies. Cost comes from the chat's stored record. “Compress now” has Hermes summarise older messages while keeping them readable.
- **The agent's task list**, when it keeps one, above the message field.
- **Replies drawn in full**: code blocks with the language, a Copy button and colours (17 languages;
  others get general colouring); task lists with checkboxes; `<details>` as a fold; `<mark>`, `<kbd>`,
  `<sub>`, `<sup>`, `<br>` and the like; formulas on lines of their own set by KaTeX; `mermaid` blocks
  drawn as diagrams. A formula or diagram that cannot be drawn is shown as its source. Formulas inside a
  line of text stay as written.
- **Interactive HTML files** open from a chat attachment or Files. On a wide screen the page can
  sit beside the chat. On a phone, tap the file to open it full screen. Switch to source to see the
  code. The file viewer runs self-contained pages up to 4 MiB and keeps incomplete pages as text.
- **Pages the agent makes**: when the agent writes an HTML file and points at it with `::preview`, the
  page is drawn in the reply, in the app's colours, and opens full screen on a tap. A page is shut in: it
  cannot reach the network (so not the dashboard or the tailnet either), has no storage, cannot navigate
  (a tapped link opens in the browser), and cannot talk back to the agent. A page that names scripts or
  styles on public hosts says so and loads them only after "Allow", for that page. HTML written straight
  into a reply is shown as a card and runs only when opened. New chats tell Hermes they are read by a
  desktop-style client: without that the model is not told about `::preview` at all.
- **Pictures**: a tap opens a picture on the whole screen: pinch or double-tap to zoom, swipe for the
  chat's other pictures, share, save to the device's pictures. Shared and saved as the original file.
- **Camera** opens a viewfinder with photo and video modes. Switch lenses and use flash when available.
  Confirm or retake the capture. Tap a draft image to browse the selection and zoom before sending.
- **Long pastes**: text of more than 3,000 characters pasted in one go becomes an attached file
  ("Pasted text"), named the way other Hermes clients name theirs; a tap opens it to change it, put it
  back into the message, or remove it.
- **Message menu** on a long press: copy, quote into the message being written, select text; on a reply
  also a row of emoji to react with, and "Branch from here".
- **Reactions**: one emoji a message, shown under it; the same emoji again, or a tap on it, takes it off.
  Hermes keeps them with the message, so other clients show them too. The agent is told about a reaction
  only when the server's `display.message_reactions` setting is on, which it is not by default.
- **Branching**: a new chat that holds the conversation up to the chosen reply, opened at once; the
  original stays as it is. The branch carries the text of the messages, not the tool calls between them.
- **Delegated agents**: when the agent hands work to another agent, that one gets a card under the call:
  what it was asked, what it is doing, how many tool calls, and its report when done. Such an agent works
  on after the reply that started it has ended; its card is there again when the chat is reopened.
- **Picking up a running reply**: when a chat is opened, or the connection comes back, while a reply is
  being written, the reply is shown from its beginning, not from where the app came in.
- **Bots**: every Hermes profile is a bot with one chat of its own, as in Hermes Desktop's Bot Mode.
  The Bots screen lists them with what each last said; tapping one opens its chat, created on first
  use. A bot's chat is found by its name on the server each time, never by a remembered id, so it is
  the same chat on every device.
- **Group chats**: rooms of two to six bots that Hermes runs itself. Listed on the Bots screen; in a
  room you send messages (to everyone, or to `@name`), with files (up to 8, 15 MB each), see who is
  writing, answer a bot's request to run something, stop the round, and disband the room. New rooms are
  made from this Hermes's own bots. A message whose arrival was not confirmed is kept on the phone and
  can be sent again without being posted twice.
  - A turn that did not finish cleanly holds the room up: the card for it offers Try again or Discard,
    whichever the server offers for that turn, after a question.
  - A discussion that stopped at its limit of rounds can be given more.
  - Details: rename the room; set what it is for, the notes every member reads, and who answers a
    message that names nobody (everyone, one member first, or picked by Hermes).
  - Files in a message open through another app. "View thread" on a message shows its thread alone.
  - Leaving a room while its members work has the app follow the round and notify when it ends, or when
    a member needs consent. The periodic check also covers rooms: one whose log has grown is announced
    with what a member said last.
- **Models and profiles**: switch a chat's model and thinking level, set a profile's default model,
  switch between Hermes profiles.
- **Scheduled tasks**: list, create, edit, pause, run now, delete, past runs. **Run now** follows the task until it finishes. The bell at the top opens
  the report inbox, with the number of unread reports; the same number is on the Scheduled tasks row
  in Settings.
- **Recent**: what is stuck, under way and finished lately across all boards, by day, with a timeline for each; Multica issues too, with the optional Focus plugin.
- **Boards**: the Kanban plugin's boards as columns with draggable cards; assigning tasks to bots, subtasks and dependencies, files, comments, worker logs and the AI helpers on each task's page.
- **Files** on the computer Hermes runs on: browse folders with sizes and dates, filter a folder, go up;
  make a file or folder, upload from the phone, delete. Nothing is replaced or deleted without a yes: an
  upload whose name is taken asks (replace, keep both, skip), a folder that is not empty asks a second
  time, and a link is not deleted at all, since deleting it would delete what it points to. A profile
  that works on another machine over SSH can be browsed and read but not managed: the routes that manage
  act on the dashboard's own disk.
- **Opening a file**: text, with Edit for a file that was read whole (saving checks first that nobody
  changed it meanwhile); Markdown, drawn or as source; pictures with zoom; PDF pages; audio and video,
  played from the server as they load; anything else is offered to other apps. Every viewer has Open
  with, Share, Save to the device and Copy path. Fetched files are kept on the phone (up to 256 MB,
  emptied at sign-out), a fetch that broke off goes on from where it stopped, and a large one on a metered
  connection asks first.
- **File paths in a chat** are links: a path in a reply, in code or in running text, a Markdown link to a
  file, a file the agent sent, and the path a file tool worked on. A tap opens the file, read as that
  chat sees it, or the file browser for a folder.
- **Files in this chat** (the folder button in a chat's top bar): what the chat was sent, what the agent
  wrote, sent and drew, and the links in its replies, newest first, each with its size or "no longer on
  the server". Worked out on the phone from the chat's messages: a stock Hermes keeps no such list, so
  there is none across all chats.
- **Notifications**: after signing in on Android 13 or later, you can choose **Enable message
  notifications** to open Android's permission prompt. Once allowed, you can open Android's battery
  settings from the follow-up or choose **Later**. Both settings are available under Settings →
  Notifications. When a reply is still running as you leave its chat, the app keeps listening and
  tells you when it is done or needs an answer. Talaria schedules checks for new replies and scheduled
  task results about every 15 minutes, and Android may run the checks later. Once real-time
  notifications are paired for every profile of every dashboard that notifies, the checks turn
  themselves off, except for one a day, and come back when the pairing stops working. A choice made
  under Settings → Notifications is kept over that. A notification is drawn as a message of its chat, says only "Hermes has
  replied" on a locked screen, and has buttons: **Mark as read**; **Stop the reply** on the notice shown
  while a reply is being waited for; and, when Hermes waits for you, the answer itself. A command to
  approve offers "Allow once" (after unlocking) and "Deny", and only when the whole command fits in the
  notification; a question with up to three short answers offers them, an open question a field to type
  in. Allowing for longer, several questions at once and passwords need the chat. On Android 9 to 11,
  where a button cannot ask for the phone to be unlocked, "Allow once" and a question's answers are not
  offered: the notification opens the chat.

  Tap a summary with one notification to open its chat, group or report directly. With several
  notifications, tapping the summary opens Inbox and leaves the notifications in place. The **bell**
  at the top of the Chats tab also opens Inbox. It lists requests to answer, unread reports from
  every bot shown and unread replies, followed by the last 30 days of notifications on this phone.
  A "Waiting for you" shelf in the chat list shows up to three unread reports and replies of other
  bots. The recent list is kept on the phone only, sealed, and without the words when the app lock
  hides notification text.
  **Real-time notifications** (Settings → Notifications) are optional and off until you turn them on
  for a dashboard. They need a UnifiedPush distributor app on the phone, such as ntfy; Hermes 1.0.0 or
  newer; and the Talaria Notify plugin installed on that Hermes. Scheduled reports and replies are then
  announced within seconds, also while the phone is idle, and no Google service is involved. Without
  them Talaria's own checks find the same news a few minutes later. Several devices can receive from
  the same Hermes profile; a profile paired with the Hermes Mobile app is taken over from it. The page
  says what is missing when the plugin is not installed, not running, or of another version.
  A scheduled task that files its report in the inbox is announced on a channel of its own,
  "Scheduled reports": within seconds while Talaria is open, and not at all once you have read the
  report on another device. While Talaria is closed it wakes about a minute after a task was due
  to look for the report, at most once in five minutes; Android may deliver that wake-up some
  minutes late, and the periodic check finds whatever it missed. It follows the same switch. Tapping it opens that report in the inbox.
- **From other apps**: Share to Talaria from anywhere (text, links, pictures, files). A "Send to" screen
  shows what is being shared and the chats to send it to, with "New chat" first; the share sheet also
  offers the three most recent chats directly. The content lands in that chat's message field and is
  sent only when you tap Send there.
- **Links**: `talaria://new`, `talaria://new?text=…`, `talaria://chat/<id>`, `talaria://bot/<profile>`.
  A link can open a chat and fill the message field, never send: `…&send=1` shows the words and asks.
  Hermes acts on what it reads, and anybody can make a link.
- **Launcher shortcuts**: a long press on the icon offers "New chat" and the three most recent chats; a
  long press on a bot (Bots screen) offers to put it on the home screen. Shortcuts show chat titles
  outside the app, so they go when the session ends.
- **Home-screen widget** ("Talaria chats"): a New chat button and the most recent chats, by title, pinned
  first, each with a time. It shows what the app last read and never asks the server itself: it is drawn
  again when the app or the background check has read the chat list. Titles only, never message text.
- **Quick Settings tile** "New chat" (Settings → General: "Add New chat to Quick Settings", Android 13+).
- **"Show chat titles outside the app"** (Settings → Privacy and security, on by default). Off: no chat shortcuts, and
  the widget shows only New chat.
- **Large screens**: on a window at least 840 dp wide the chat list stays on the left and the chat
  opens beside it. A long press on a chat offers **Open in new window** on tablets and foldables, for
  two chats side by side.
- **Keyboard**: Ctrl+N new chat, Ctrl+F search chats, Ctrl+Enter send, Ctrl+. stop the reply, Ctrl+,
  Account, Ctrl+= / Ctrl+- / Ctrl+0 chat text size, Ctrl+/ the list of shortcuts. Plain Enter stays a new
  line. With a keyboard attached a chat opens with the message field focused.
- **Chat text size** (Settings → General, or the keys above): 85% to 160% of the system's text size.
- **Language**. Talaria supports English, Traditional Chinese, Simplified Chinese, Japanese, Korean,
  Spanish, Brazilian Portuguese, French, German and Italian. On Android 13 or later, choose
  Settings → General → Language. Earlier Android versions follow the system language.
- **Capabilities** (Settings → Capabilities), for one profile: skills (read a SKILL.md, switch on or off),
  toolsets, MCP servers (add by address or command, test, sign in, switch, remove, install from the
  catalog), plugins (switched only for the profile the dashboard itself runs as), and the apps connected
  through Nous Portal (read-only). The catalog sheet says when Hermes has no catalog. The **skills hub**: browse, search, look at a skill and the host's
  security scan of it, and install only what the scan allows outright; uninstall.
- **Providers** (Account → Providers), for one profile: which providers work now and their quota when the
  server reports one; an API key per provider (add, replace, remove); device-code sign-in for supported
  providers; and custom OpenAI-compatible endpoints, each of which can be made the profile's default
  model from its details. Configure the Nous model provider on the Hermes
  host. A stored key is never shown, in whole or in part, and the key form
  cannot be captured. The model sheet offers "Add a key" when a model is refused for want of one.
- **Helper models** (Account): the side models for titles, compaction, pictures and more, each automatic
  or pinned. **About this profile**: its SOUL.md, memory backend and model, read-only.
- **Host status** (Settings → Hermes host): the Hermes version, the gateway and its messaging platforms,
  disk and memory, read again every 10 seconds while shown. **Restart gateway** asks first, then follows
  the restart until a new gateway runs, even after the screen is left. Replies the gateway is writing
  are cut off, messaging platforms included; chats and bots that lost the gateway reconnect at once.
- **Usage statistics** (Settings → Agent), for one profile: tokens in and out, chats, requests and cost
  over 7, 30 or 90 days, a bar per day and a row per model.
- **Scheduled tasks** can pin a model and a thinking level, and say where the result is delivered.
- **Bots can be made and managed** (Bots → "New bot", or long press a bot → Manage): its name, its
  SOUL.md, its default model, and the same pages about its profile (capabilities, providers, helper
  models, about). Deleting a bot deletes its profile on the host, after a confirmation.
- **Toolset setup**: a tap on a toolset shows the services it can use, which is in use, and the keys
  each needs; a key can be saved, a service chosen, an install on the host started.
- **A key for every profile**: a provider's key can be kept in the default profile, where every
  profile without its own key for that provider finds it.
- **Two chats side by side** on a wide window: long press a chat, "Open beside the open chat".
- A **file** can be renamed, moved or copied through the phone (Hermes has no such call: the file is
  fetched and sent back; one file of up to 100 MB at a time).
- A **formula inside a line** of a reply is shown in plain characters where they exist (x², α ≤ β).
- The hub can **update** installed skills; the **plugin catalog** can be searched (read-only).
- **Offline**: the last chat list and the last page of each chat, as of its last reply, are shown without
  a connection. That includes a chat that was only just created.

Chat supports both dashboard and gateway-hosted sessions. With a speech provider configured, the
Voice action dictates into a draft or reads a reply aloud. Group rooms use bots on the same Hermes
instance. The [mobile coverage review](api/mobile-parity.md) lists Android entry points and version
requirements. The [feature map](features/) links each area to its implementation.
